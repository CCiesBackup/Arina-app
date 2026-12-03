package de.uni_hamburg.study;

import static de.uni_hamburg.study.Protocol.*;

import java.nio.file.Files;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ResearchData {
    record Summary(UUID id, long number, String participantId, Status status, String condition,
                   boolean realMode, String workflowVersion, String questionnaireVersion, String stepId, String stepTitle,
                   Type section, Integer gesture, int position, int total, int progress, Instant createdAt, Instant lastActivity,
                   Instant completedAt, Instant expiresAt, boolean connected, long answers, String videoState,
                   List<StudyData.Event> recentErrors) {}
    record Response(String stepId, String questionId, String question, String answer, Instant submittedAt) {}
    record Gesture(int number, String meaning, String answer, Instant submittedAt) {}
    record Detail(Summary session, List<Response> questionnaire, List<Response> examples,
                  List<Gesture> gestures, List<StudyData.Event> events) {}
    record Configuration(boolean explanationEnabled, boolean realMode, String workflowVersion, String questionnaireVersion,
                         boolean backend, boolean database, String reportZone, Instant latestBackup) {}
    record Readiness(int expected, int available, List<String> missing, List<String> errors, boolean placeholders,
                     boolean questionnaireFinalized, boolean ready, List<VideoRow> videos) {}
    record VideoRow(String slot, long size, boolean available, boolean placeholder) {}
    record SettingsChange(Boolean explanationEnabled, Boolean realMode, boolean confirmed) {}

    private final SessionRepository sessions;
    private final SettingsRepository settings;
    private final StudyData data;
    private final SessionService lifecycle;
    private final ContentCatalog content;
    private final VideoCatalog videos;
    private final StudyApplication.Options options;
    private final LiveUpdates live;
    private final Clock clock;
    private Readiness lastReadiness;
    private boolean lastReal;
    private Instant lastScan = Instant.MIN;

    ResearchData(SessionRepository sessions, SettingsRepository settings, StudyData data, SessionService lifecycle,
                 ContentCatalog content, VideoCatalog videos, StudyApplication.Options options, LiveUpdates live, Clock clock) {
        this.sessions = sessions;
        this.settings = settings;
        this.data = data;
        this.lifecycle = lifecycle;
        this.content = content;
        this.videos = videos;
        this.options = options;
        this.live = live;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    List<Summary> summaries() {
        var snapshots = new HashMap<String, Snapshot>();
        return sessions.findAllByOrderBySessionNumberDesc().stream().map(s -> {
            var snapshot = snapshots.computeIfAbsent(s.configurationId, data::snapshot);
            return summary(s, snapshot, data.saved(s.id), data.events(s.id));
        }).toList();
    }

    @Transactional(readOnly = true)
    Detail detail(UUID id) { return detail(sessions.findById(id).orElseThrow(StudyError::missing)); }

    @Transactional(readOnly = true)
    List<Detail> details() {
        return sessions.findAllByOrderBySessionNumberDesc().stream().filter(s -> participantId(s) != null).map(this::detail).toList();
    }

    private Detail detail(StudySession session) {
        var snapshot = data.snapshot(session.configurationId);
        var saved = data.saved(session.id);
        var events = data.events(session.id);
        List<Response> questionnaire = new ArrayList<>();
        List<Response> examples = new ArrayList<>();
        List<Gesture> gestures = new ArrayList<>();
        var grouped = saved.stream().collect(java.util.stream.Collectors.groupingBy(StudyData.Saved::stepId));
        for (Step step : snapshot.forCondition(session.explanationEnabled)) {
            var answers = grouped.getOrDefault(step.id(), List.of());
            if (step.type() == Type.QUESTIONNAIRE || step.type() == Type.EXAMPLE_QUESTION) {
                for (Question question : step.questions()) {
                    answers.stream().filter(a -> a.questionId().equals(question.id())).findFirst().ifPresent(a -> {
                        var response = new Response(step.id(), question.id(), question.label(), display(a.answer()), a.submittedAt());
                        (step.type() == Type.QUESTIONNAIRE ? questionnaire : examples).add(response);
                    });
                }
            }
            if (step.type() == Type.STUDY_QUESTION) {
                var asset = snapshot.assets().get(step.videoId());
                String answer = answers.isEmpty() ? null : answers.stream().map(a -> display(a.answer()))
                        .collect(java.util.stream.Collectors.joining("\n"));
                gestures.add(new Gesture(asset.number(), asset.meaning(), answer,
                        answers.isEmpty() ? null : answers.getFirst().submittedAt()));
            }
        }
        gestures.sort(Comparator.comparingInt(Gesture::number));
        return new Detail(summary(session, snapshot, saved, events), questionnaire, examples, gestures, events);
    }

    private Summary summary(StudySession s, Snapshot snapshot, List<StudyData.Saved> saved, List<StudyData.Event> events) {
        var steps = snapshot.forCondition(s.explanationEnabled);
        var step = steps.get(s.stepIndex);
        String condition = s.explanationEnabled ? "WITH_EXPLANATION" : "WITHOUT_EXPLANATION";
        Status status = lifecycle.status(s);
        boolean connected = (status == Status.UNINITIALIZED || status == Status.IN_PROGRESS)
                && s.lastActivity.isAfter(clock.instant().minusSeconds(55));
        String videoState = events.reversed().stream().filter(e -> e.stepId().equals(step.id()) && e.type().startsWith("VIDEO_"))
                .map(StudyData.Event::type).findFirst().orElse(null);
        List<StudyData.Event> errors = events.reversed().stream()
                .filter(e -> e.type().equals("VIDEO_FAILED") || e.type().equals("CONNECTION_INTERRUPTED")).limit(3).toList();
        return new Summary(s.id, s.sessionNumber, participantId(s),
                status, condition, s.realMode, snapshot.workflowVersion(), snapshot.questionnaireVersion(), step.id(), step.title(),
                step.type(), step.type() == Type.STUDY_QUESTION ? snapshot.assets().get(step.videoId()).number() : null,
                s.stepIndex + 1, steps.size(), status == Status.COMPLETED ? 100 : Math.round(s.stepIndex * 100f / (steps.size() - 1)),
                s.createdAt, s.lastActivity, s.completedAt, s.expiresAt, connected, saved.size(), videoState, errors);
    }

    private static String participantId(StudySession session) {
        if (!session.tokenRequired) return "legacy-" + session.sessionNumber;
        return session.identifier.startsWith("uninitialized#") ? null : session.identifier;
    }

    Configuration configuration() {
        var setting = settings.findById(1).orElseThrow();
        var config = content.read();
        return new Configuration(setting.explanationEnabled, setting.realMode, config.workflow().version(),
                config.questionnaire().version(), true, data.check() == 1, options.reportZone().toString(), latestBackup());
    }

    synchronized Readiness readiness(boolean real, boolean force) {
        Instant now = clock.instant();
        if (!force && lastReadiness != null && real == lastReal && now.isBefore(lastScan.plusSeconds(60))) return lastReadiness;
        try {
            var inventory = videos.scan(content.read(), real);
            var rows = inventory.assets().values().stream()
                    .map(a -> new VideoRow(a.key(), a.size(), a.file() != null && !a.placeholder(), a.placeholder())).toList();
            lastReadiness = new Readiness(inventory.expected(), inventory.available(), inventory.missing(), inventory.errors(),
                    inventory.placeholders(), inventory.questionnaireFinalized(), real && inventory.ready(), rows);
        } catch (StudyError error) {
            lastReadiness = new Readiness(0, 0, List.of(), List.of(error.getReason()), false, false, false, List.of());
        }
        lastReal = real;
        lastScan = now;
        return lastReadiness;
    }

    boolean realMode() { return settings.findById(1).orElseThrow().realMode; }

    @Transactional
    Configuration configure(SettingsChange change) {
        var current = settings.lock();
        boolean beforeExplanation = current.explanationEnabled;
        boolean beforeMode = current.realMode;
        if (change.realMode() != null && change.realMode() != beforeMode) {
            if (!change.confirmed()) throw StudyError.invalid("Bitte bestätigen Sie den Wechsel des Studienmodus.");
            if (change.realMode() && !readiness(true, true).ready()) {
                throw new StudyError(HttpStatus.CONFLICT, "Der Wechsel ist erst nach erfolgreicher Prüfung möglich.");
            }
            current.realMode = change.realMode();
        }
        if (change.explanationEnabled() != null) current.explanationEnabled = change.explanationEnabled();
        if (current.realMode != beforeMode || current.explanationEnabled != beforeExplanation) {
            data.audit("SETTINGS_CHANGED", Map.of("previousExplanation", beforeExplanation, "previousRealMode", beforeMode,
                    "explanationEnabled", current.explanationEnabled, "realMode", current.realMode));
            live.changed();
        }
        return configuration();
    }

    @Transactional
    void abandon(UUID id) {
        var session = sessions.lockById(id).orElseThrow(StudyError::missing);
        if (!Set.of(Status.IN_PROGRESS, Status.UNINITIALIZED).contains(lifecycle.status(session))) throw StudyError.conflict();
        session.status = Status.ABANDONED;
        var step = data.snapshot(session.configurationId).forCondition(session.explanationEnabled).get(session.stepIndex);
        data.event(UUID.randomUUID(), id, step.id(), "SESSION_ABANDONED", null, clock.instant(), session.revision);
        live.changed();
    }

    @Transactional
    void delete(UUID id) {
        var session = sessions.lockById(id).orElseThrow(StudyError::missing);
        if (Set.of(Status.IN_PROGRESS, Status.UNINITIALIZED).contains(lifecycle.status(session))) throw StudyError.conflict();
        sessions.delete(session);
        data.audit("SESSION_DELETED", Map.of("sessionNumber", session.sessionNumber));
        live.changed();
    }

    private Instant latestBackup() {
        try (var files = Files.list(options.backupDir())) {
            return files.filter(p -> p.getFileName().toString().matches("hamburg-study-.*[.]dump") && Files.isRegularFile(p))
                    .map(p -> {
                        try { return Files.getLastModifiedTime(p).toInstant(); }
                        catch (java.io.IOException error) { return Instant.MIN; }
                    }).filter(i -> !i.equals(Instant.MIN)).max(Comparator.naturalOrder()).orElse(null);
        } catch (java.io.IOException error) { return null; }
    }

    private static String display(com.fasterxml.jackson.databind.JsonNode answer) {
        if (!answer.isArray()) return answer.asText();
        var values = new ArrayList<String>();
        answer.forEach(item -> values.add(item.asText()));
        return String.join(" | ", values);
    }
}
