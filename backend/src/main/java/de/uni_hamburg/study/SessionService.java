package de.uni_hamburg.study;

import static de.uni_hamburg.study.Protocol.*;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.EntityManager;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class SessionService {
    private static final Set<String> CLIENT_EVENTS = Set.of("STEP_DISPLAYED", "VIDEO_LOADING", "VIDEO_LOADED", "VIDEO_FAILED",
            "VIDEO_PLAYING", "VIDEO_PAUSED", "VIDEO_ENDED", "VIDEO_REPLAYED", "PAGE_RELOADED", "SESSION_RESUMED",
            "CONNECTION_INTERRUPTED", "CONNECTION_RESTORED");
    private final SessionRepository sessions;
    private final SettingsRepository settings;
    private final StudyData data;
    private final ContentCatalog content;
    private final VideoCatalog videos;
    private final StudyAccess access;
    private final StudyApplication.Options options;
    private final EntityManager em;
    private final Clock clock;
    private final LiveUpdates live;

    record Started(String token, State state) {}

    SessionService(SessionRepository sessions, SettingsRepository settings, StudyData data, ContentCatalog content,
                   VideoCatalog videos, StudyAccess access, StudyApplication.Options options, EntityManager em, Clock clock, LiveUpdates live) {
        this.sessions = sessions;
        this.settings = settings;
        this.data = data;
        this.content = content;
        this.videos = videos;
        this.access = access;
        this.options = options;
        this.em = em;
        this.clock = clock;
        this.live = live;
    }

    Welcome welcome() {
        var steps = content.read().steps();
        int total = (int) steps.stream().filter(step -> step.included(1, true)).count();
        return new Welcome(view(steps.getFirst(), null, null), total);
    }

    @Transactional
    Started create(Create request) {
        if (request.startKey() == null || !request.startKey().matches("[a-f0-9]{64}")) {
            throw StudyError.invalid("Die Sitzung konnte nicht begonnen werden.");
        }
        StudySettings setting = settings.lock();
        String startHash = VideoCatalog.hash(request.startKey());
        var previous = sessions.findByStartHash(startHash);
        if (previous.isPresent()) {
            var session = previous.get();
            available(session);
            return new Started(token(session.id, request.startKey()), state(session));
        }
        String configurationId = captureConfiguration(setting.realMode);
        var now = clock.instant();
        var session = new StudySession();
        session.id = UUID.randomUUID();
        session.startHash = startHash;
        String token = token(session.id, request.startKey());
        session.credentialHash = VideoCatalog.hash(token);
        session.sessionNumber = data.nextSessionNumber();
        session.identifier = "uninitialized#" + session.sessionNumber;
        session.tokenRequired = true;
        session.status = Status.UNINITIALIZED;
        session.realMode = setting.realMode;
        session.explanationEnabled = true;
        session.configurationId = configurationId;
        session.stepIndex = 1;
        session.createdAt = now;
        session.lastActivity = now;
        session.expiresAt = now.plus(StudyAccess.WINDOW);
        em.persist(session);
        em.flush();
        var state = state(session);
        data.audit("SESSION_CONFIGURATION", Map.of("sessionNumber", session.sessionNumber, "configuration", configurationId,
                "realMode", session.realMode));
        log(session, state.step().id(), "SESSION_CREATED", now);
        log(session, state.step().id(), "STEP_ENTERED", now);
        live.changed();
        return new Started(token, state);
    }

    private String captureConfiguration(boolean realMode) {
        var config = content.read();
        var inventory = videos.scan(config, realMode);
        if (realMode && !inventory.ready()) {
            throw new StudyError(HttpStatus.SERVICE_UNAVAILABLE, "Die Studie ist noch nicht freigegeben. Bitte wenden Sie sich an die Studienleitung.");
        }
        return data.preserve(new Snapshot(config.workflow().version(), config.questionnaire().version(),
                config.manifest().version(), config.steps(), inventory.assets(), config.illustrations()));
    }

    @Transactional
    State claim(String token, AccessCode request) {
        var session = session(token, true);
        available(session);
        if (request.revision() < session.revision) return state(session);
        Step step = currentStep(session);
        if (request.revision() != session.revision || step.type() != Type.ACCESS_CODE) throw StudyError.conflict();
        var invitation = access.claim(request.code());
        // A browser may still be on the code screen with a snapshot from before group assignments existed.
        if (data.snapshot(session.configurationId).steps().stream().noneMatch(s -> GROUP_TWO_INTRO.equals(s.condition()))) {
            session.configurationId = captureConfiguration(session.realMode);
        }
        session.groupId = invitation.groupId();
        session.pendingParticipantId = invitation.participantId();
        session.expiresAt = invitation.expiresAt();
        session.stepIndex++;
        Instant now = clock.instant();
        data.audit("SESSION_GROUP_ASSIGNED", Map.of("sessionNumber", session.sessionNumber, "groupId", session.groupId,
                "configuration", session.configurationId));
        log(session, step.id(), "ACCESS_ACCEPTED", now);
        return enter(session, now);
    }

    @Transactional(readOnly = true)
    State current(String token) {
        var session = session(token, false);
        available(session);
        return state(session);
    }

    @Transactional
    State advance(String token, Change request) {
        var session = session(token, true);
        available(session);
        if (request.revision() < session.revision) return state(session);
        Step current = currentStep(session);
        requireCurrent(session, current, request);
        if (current.type() == Type.ACCESS_CODE) throw accessRequired();
        boolean reviewing = session.returnDraft != null;
        if (session.status == Status.COMPLETED && !reviewing) return state(session);
        var answers = validate(current, request.answers(), true);
        if (session.status == Status.UNINITIALIZED) {
            if (session.pendingParticipantId == null) throw accessRequired();
            // Use the same lock as issuance so an expiring invitation cannot be reissued during activation.
            settings.lock();
            available(session);
        }
        var now = clock.instant();
        if (session.status == Status.UNINITIALIZED) {
            if (!now.isBefore(session.expiresAt)) throw expired();
            session.identifier = session.pendingParticipantId;
            session.pendingParticipantId = null;
            session.expiresAt = now.plus(StudyAccess.WINDOW);
            session.status = Status.IN_PROGRESS;
            log(session, current.id(), "SESSION_ACTIVATED", now);
        }
        data.commit(session, current.id(), answers, now);
        if (!answers.isEmpty()) log(session, current.id(), "ANSWER_SUBMITTED", now);
        log(session, current.id(), reviewing ? "STEP_CORRECTED" : "STEP_COMPLETED", now);
        session.draft = reviewing ? session.returnDraft : new LinkedHashMap<>();
        session.returnDraft = null;
        session.canReviewPrevious = !reviewing;
        session.stepIndex++;
        var result = enter(session, now);
        if (!reviewing && result.step().type() == Type.COMPLETION) {
            session.status = Status.COMPLETED;
            session.completedAt = now;
            log(session, result.step().id(), "SESSION_COMPLETED", now);
            return state(session);
        }
        return result;
    }

    @Transactional
    State back(String token, Change request) {
        var session = session(token, true);
        available(session);
        if (request.revision() < session.revision) return state(session);
        var current = currentStep(session);
        requireCurrent(session, current, request);
        if (!canBack(session)) throw StudyError.conflict();
        var now = clock.instant();
        session.returnDraft = request.draftSequence() < session.draftSequence
                ? session.draft : validate(current, request.answers(), false);
        session.canReviewPrevious = false;
        session.stepIndex--;
        session.draft = savedInputs(session, currentStep(session));
        var state = enter(session, now);
        log(session, state.step().id(), "STEP_REOPENED", now);
        return state;
    }

    @Transactional
    State jump(String token, Jump request) {
        var session = session(token, true);
        available(session);
        if (session.status == Status.UNINITIALIZED) throw accessRequired();
        if (request.revision() < session.revision) return state(session);
        if (request.revision() != session.revision) throw StudyError.conflict();
        var steps = data.snapshot(session.configurationId).forGroup(session.groupId, session.explanationEnabled);
        int first = session.tokenRequired ? 3 : 2;
        if (request.position() < first || request.position() > steps.size()) {
            throw StudyError.invalid("Bitte wählen Sie einen Schritt von " + first + " bis " + steps.size() + ".");
        }
        int target = request.position() - 1;
        var now = clock.instant();
        session.stepIndex = target;
        session.returnDraft = null;
        session.canReviewPrevious = target > 1;
        var step = steps.get(target);
        session.draft = savedInputs(session, step);
        session.status = step.type() == Type.COMPLETION ? Status.COMPLETED : Status.IN_PROGRESS;
        session.completedAt = session.status == Status.COMPLETED ? now : null;
        var state = enter(session, now);
        log(session, step.id(), "CONSOLE_JUMP", now);
        return state;
    }

    @Transactional
    Welcome reset(String token) {
        var previous = token == null ? Optional.<StudySession>empty() : sessions.findForUpdate(VideoCatalog.hash(token));
        previous.ifPresent(session -> {
            Status status = status(session);
            if (status == Status.UNINITIALIZED || status == Status.IN_PROGRESS) {
                session.status = Status.ABANDONED;
                log(session, currentStep(session).id(), "CONSOLE_RESET", clock.instant());
                live.changed();
            }
        });
        return welcome();
    }

    private State enter(StudySession session, Instant now) {
        session.lastActivity = now;
        session.revision++;
        session.draftSequence = 0;
        var state = state(session);
        log(session, state.step().id(), "STEP_ENTERED", now);
        live.changed();
        return state;
    }

    private Map<String, JsonNode> savedInputs(StudySession session, Step step) {
        return step.type() == Type.PARTICIPANT_IDENTIFICATION ? Map.of() : data.savedForStep(session.id, step.id());
    }

    private boolean canBack(StudySession session) {
        return session.stepIndex > (session.tokenRequired ? 2 : 1) && session.canReviewPrevious && session.returnDraft == null
                && clock.instant().isBefore(session.expiresAt);
    }

    @Transactional
    void draft(String token, Change request) {
        var session = session(token, true);
        available(session);
        var step = currentStep(session);
        requireCurrent(session, step, request);
        if ((session.status == Status.COMPLETED && session.returnDraft == null) || request.draftSequence() <= session.draftSequence) return;
        var next = validate(step, request.answers(), false);
        session.draftSequence = request.draftSequence();
        if (next.equals(session.draft)) return;
        var now = clock.instant();
        session.draft = next;
        session.lastActivity = now;
        data.revision(session, step.id(), "DRAFT", next, now);
        log(session, step.id(), "ANSWER_UPDATED", now);
        live.changed();
    }

    @Transactional
    void clientEvent(String token, ClientEvent event) {
        if (!CLIENT_EVENTS.contains(Objects.toString(event.type(), "")) || event.id() == null || event.clientAt() == null) {
            throw StudyError.invalid("Ungültiges Ereignis.");
        }
        var session = session(token, true);
        available(session);
        if (event.revision() < 0 || event.revision() > session.revision) return;
        if (!data.entered(session.id, event.stepId(), event.revision())) return;
        var now = clock.instant();
        if (data.recentClientEvents(session.id, now.minusSeconds(60)) >= 120) {
            throw new StudyError(HttpStatus.TOO_MANY_REQUESTS, "Zu viele Ereignisse.");
        }
        Instant client = event.clientAt().isBefore(now.minus(Duration.ofDays(1))) || event.clientAt().isAfter(now.plusSeconds(60))
                ? now : event.clientAt();
        if (data.event(event.id(), session.id, event.stepId(), event.type(), client, now, event.revision())) {
            session.lastActivity = now;
            live.changed();
        }
    }

    @Transactional
    void heartbeat(String token) {
        var session = session(token, true);
        available(session);
        if (session.status != Status.COMPLETED) {
            session.lastActivity = clock.instant();
            live.changed();
        }
    }

    @Transactional(readOnly = true)
    Path video(String token, UUID id) {
        var session = session(token, false);
        available(session);
        var snapshot = data.snapshot(session.configurationId);
        var step = snapshot.forGroup(session.groupId, session.explanationEnabled).get(session.stepIndex);
        Asset asset = step.videoId() == null ? null : snapshot.assets().get(step.videoId());
        if (asset == null || !opaque(session, asset).equals(id)) throw StudyError.missing();
        return videos.resolve(asset);
    }

    @Transactional(readOnly = true)
    Path illustration(String token, String name) {
        var session = session(token, false);
        available(session);
        var snapshot = data.snapshot(session.configurationId);
        var step = snapshot.forGroup(session.groupId, session.explanationEnabled).get(session.stepIndex);
        if (!name.equals(step.image())) throw StudyError.missing();
        try {
            var path = content.image(name);
            if (!VideoCatalog.fileDigest(path).equals(snapshot.illustrations().get(name))) throw new IOException("Image changed");
            return path;
        } catch (IOException error) { throw StudyError.missing(); }
    }

    Status status(StudySession session) {
        return switch (session.status) {
            case IN_PROGRESS, UNINITIALIZED -> clock.instant().isBefore(session.expiresAt) ? session.status : Status.EXPIRED;
            default -> session.status;
        };
    }

    @Scheduled(fixedDelay = 30_000)
    @Transactional
    void expire() {
        if (!data.expire(clock.instant()).isEmpty()) live.changed();
    }

    private State state(StudySession session) {
        var snapshot = data.snapshot(session.configurationId);
        var steps = snapshot.forGroup(session.groupId, session.explanationEnabled);
        var step = steps.get(session.stepIndex);
        Asset asset = step.videoId() == null ? null : snapshot.assets().get(step.videoId());
        return new State(status(session), session.revision, session.draftSequence, session.stepIndex + 1, steps.size(),
                session.expiresAt, view(step, session, asset),
                step.type() == Type.PARTICIPANT_IDENTIFICATION ? Map.of() : session.draft,
                canBack(session), session.groupId);
    }

    private View view(Step step, StudySession session, Asset asset) {
        if (step.type() == Type.PARTICIPANT_IDENTIFICATION) {
            // Older sessions keep their saved step indices without showing the retired name fields.
            return new View(step.id(), Type.INFORMATION, "Teilnahme", List.of(), List.of(), null, null, null);
        }
        Player player = asset == null ? null : new Player("/api/study/media/" + opaque(session, asset), options.mediaMode(),
                step.playback().autoplay(), step.playback().seek());
        Picture picture = step.image() == null ? null : new Picture("/api/study/image/" + step.image(), step.imageAlt());
        Integer groupId = session == null ? null : session.groupId;
        boolean explanation = session == null || session.explanationEnabled;
        return new View(step.id(), step.type(), step.title(), step.paragraphs(groupId != null || explanation),
                step.questions(), player, picture, step.presentation(groupId, explanation));
    }

    private Step currentStep(StudySession session) {
        return data.snapshot(session.configurationId).forGroup(session.groupId, session.explanationEnabled).get(session.stepIndex);
    }

    private StudySession session(String token, boolean lock) {
        if (token == null || !token.matches("[a-f0-9]{64}")) throw StudyError.missing();
        String hash = VideoCatalog.hash(token);
        return (lock ? sessions.findForUpdate(hash) : sessions.findByCredentialHash(hash)).orElseThrow(StudyError::missing);
    }

    private void available(StudySession session) {
        if (session.status == Status.ABANDONED) {
            throw new StudyError(HttpStatus.GONE, "Ihre Sitzung wurde beendet. Bitte wenden Sie sich an die Studienleitung.");
        }
        if (status(session) == Status.EXPIRED || (session.tokenRequired && !clock.instant().isBefore(session.expiresAt))) throw expired();
    }

    private static StudyError expired() {
        return new StudyError(HttpStatus.GONE, "Ihr Zugang ist abgelaufen. Bitte wenden Sie sich an die Studienleitung.");
    }

    private static StudyError accessRequired() {
        return new StudyError(HttpStatus.FORBIDDEN, "Bitte bestätigen Sie zuerst Ihren Teilnahme-Code und klicken Sie auf der nächsten Seite auf Weiter.");
    }

    private static Map<String, JsonNode> validate(Step step, Map<String, JsonNode> answers, boolean commit) {
        return Answers.validate(step.type() == Type.PARTICIPANT_IDENTIFICATION ? step.withQuestions(List.of()) : step, answers, commit);
    }

    private static void requireCurrent(StudySession session, Step step, Change request) {
        if (request.revision() != session.revision || !step.id().equals(request.stepId())) throw StudyError.conflict();
    }

    private void log(StudySession session, String step, String event, Instant now) {
        data.event(UUID.randomUUID(), session.id, step, event, null, now, session.revision);
    }

    private static UUID opaque(StudySession session, Asset asset) {
        return UUID.nameUUIDFromBytes(bytes(session.credentialHash + ":" + asset.opaqueId()));
    }

    private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
    private static String token(UUID id, String startKey) { return VideoCatalog.hash("study-token:" + id + ":" + startKey); }
}
