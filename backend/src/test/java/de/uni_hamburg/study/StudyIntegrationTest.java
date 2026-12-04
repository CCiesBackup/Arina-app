package de.uni_hamburg.study;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.nio.file.*;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class StudyIntegrationTest {
    @Container static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:17-alpine");
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired StudyData data;
    @MockitoSpyBean VideoCatalog videos;
    @MockitoSpyBean Clock clock;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry props) {
        props.add("spring.datasource.url", DATABASE::getJdbcUrl);
        props.add("spring.datasource.username", DATABASE::getUsername);
        props.add("spring.datasource.password", DATABASE::getPassword);
        props.add("study.pdf-font", () -> Files.isRegularFile(Path.of("C:/Windows/Fonts/arial.ttf"))
                ? "C:/Windows/Fonts/arial.ttf" : "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf");
    }

    @BeforeEach
    void reset() {
        db.update("delete from study_sessions");
        db.update("delete from study_invitations");
        db.update("update study_settings set real_mode=false");
    }

    @Test
    void flywayAndConcurrentCreationAndAdvancementAreIdempotent() throws Exception {
        assertThat(db.queryForObject("select count(*) from flyway_schema_history where success", Integer.class)).isPositive();
        String key = key();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> start(key));
            var second = pool.submit(() -> start(key));
            var a = first.get().getResponse().getCookie("STUDY_SESSION");
            assertThat(second.get().getResponse().getCookie("STUDY_SESSION").getValue()).isEqualTo(a.getValue());
            assertThat(db.queryForObject("select count(*) from study_sessions", Integer.class)).isEqualTo(1);
            var view = claim(a, issue(login(), "Concurrent_1"));
            assertThat(view.path("status").asText()).isEqualTo("UNINITIALIZED");
            var transition1 = pool.submit(() -> advance(a, view, Map.of()));
            var transition2 = pool.submit(() -> advance(a, view, Map.of()));
            assertThat(transition1.get().path("step").path("id").asText()).isEqualTo("compensation");
            assertThat(transition2.get().path("step").path("id").asText()).isEqualTo("compensation");
            assertThat(db.queryForObject("select count(*) from session_events where event_type='STEP_COMPLETED'", Integer.class)).isEqualTo(1);
        }
    }

    @Test
    void assignsTokensToTheirOwnIntroductionsAndExportsTheGroup() throws Exception {
        var a = start(key()).getResponse().getCookie("STUDY_SESSION");
        var admin = login();
        var b = start(key()).getResponse().getCookie("STUDY_SESSION");
        assertThat(current(a).path("groupId").isNull()).isTrue();
        JsonNode state = activate(a, issue(admin, "Study-007"));
        JsonNode other = activate(b, result(mvc.perform(invitation("Group-2", 2).session(admin))).path("code").asText());
        assertThat(state.path("groupId").asInt()).isEqualTo(1);
        assertThat(other.path("groupId").asInt()).isEqualTo(2);
        assertThat(state.path("total").asInt()).isEqualTo(108);
        assertThat(other.path("total").asInt()).isEqualTo(109);
        other = advance(b, other, Map.of());
        assertThat(other.path("step").toString()).contains("wissenschaftliche Datenerhebung").doesNotContain("Ikonizität");
        other = advance(b, other, Map.of());
        other = advance(b, other, questionnaire());
        assertThat(other.path("step").path("id").asText()).isEqualTo("group-2-intro-1");
        other = advance(b, other, Map.of());
        other = advance(b, other, Map.of());
        String illustration = other.path("step").path("illustration").path("url").asText();
        assertThat(illustration).endsWith("group-2-slide-3.png");
        mvc.perform(get(illustration).cookie(b)).andExpect(status().isOk());
        mvc.perform(get(illustration).cookie(a)).andExpect(status().isNotFound());
        for (int i = 0; i < 2; i++) state = advance(a, state, Map.of());
        assertThat(state.path("step").path("id").asText()).isEqualTo("demographics");
        mvc.perform(post("/api/study/session/advance").cookie(a).header("X-Study-Request", "1").contentType("application/json")
                .content(change(state, Map.of(), 0))).andExpect(status().isBadRequest());
        for (int seq : new int[]{2, 1}) {
            mvc.perform(put("/api/study/session/draft-answers").cookie(a).header("X-Study-Request", "1").contentType("application/json")
                    .content(change(state, Map.of("field", seq == 2 ? "Sprachwissenschaft" : "Old"), seq))).andExpect(status().isNoContent());
        }
        assertThat(current(a).path("draft").path("field").asText()).isEqualTo("Sprachwissenschaft");
        var detailedQuestionnaire = new java.util.HashMap<>(questionnaire());
        detailedQuestionnaire.put("highest-degree", "Sonstiges");
        detailedQuestionnaire.put("education", "Sonstiges");
        mvc.perform(post("/api/study/session/advance").cookie(a).header("X-Study-Request", "1").contentType("application/json")
                .content(change(state, detailedQuestionnaire, 3))).andExpect(status().isBadRequest());
        detailedQuestionnaire.put("highest-degree-other", "Staatlich geprüfte Übersetzerin");
        detailedQuestionnaire.put("education-other", "Berufsbegleitende Weiterbildung");
        state = advance(a, state, detailedQuestionnaire);
        String reportId = db.queryForObject("select id::text from study_sessions where identifier='Study-007'", String.class);
        byte[] pdf = mvc.perform(get("/api/admin/sessions/" + reportId + "/report.pdf").session(admin).header("X-Study-Proxy", "researcher"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var doc = org.apache.pdfbox.Loader.loadPDF(pdf)) {
            assertThat(doc.getNumberOfPages()).isGreaterThan(2);
            assertThat(new org.apache.pdfbox.text.PDFTextStripper().getText(doc))
                    .contains("Study-007", "Gruppe 1", "Experimentelle Antworten",
                            "Staatlich geprüfte Übersetzerin", "Berufsbegleitende Weiterbildung");
        }
        mvc.perform(get("/api/admin/sessions/" + reportId + "/answers.csv").session(admin).header("X-Study-Proxy", "researcher"))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.startsWith(
                        "\"participant_id\",\"group_id\",\"gesture_number\",\"gesture_meaning\",\"participant_answer\"\r\n\"Study-007\",\"1\",\"1\",")));
        mvc.perform(get("/api/admin/exports/answers.csv?excel=true").session(admin).header("X-Study-Proxy", "researcher"))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.startsWith("\ufeff\"participant_id\";\"group_id\";\"gesture_number\";\"gesture_meaning\";\"participant_answer\"\r\n"),
                        org.hamcrest.Matchers.containsString("\"Study-007\";\"1\";\"1\";"),
                        org.hamcrest.Matchers.containsString("\"Group-2\";\"2\";\"1\";"))));
        mvc.perform(get("/api/admin/sessions/" + reportId + "/participants.csv").session(admin).header("X-Study-Proxy", "researcher"))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("\"Study-007\",\"1\","),
                        org.hamcrest.Matchers.containsString("\"highest-degree-other\",\"Bitte geben Sie Ihren höchsten Bildungsabschluss an.\",\"Staatlich geprüfte Übersetzerin\""),
                        org.hamcrest.Matchers.containsString("\"education-other\",\"Bitte beschreiben Sie Ihren aktuellen Bildungsstatus.\",\"Berufsbegleitende Weiterbildung\""))));
        mvc.perform(get("/api/admin/exports/events.csv").session(admin).header("X-Study-Proxy", "researcher"))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("\"Group-2\",\"2\",")));
        assertThat(state.path("step").path("id").asText()).isEqualTo("explanation-5");
    }

    @Test
    void mediaRequiresCurrentSessionAndHandlesRangesEventsExpireAndDeduplicate() throws Exception {
        mvc.perform(get("/api/admin/sessions").header("X-Study-Proxy", "researcher")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/sessions")).andExpect(status().isNotFound());
        var a = start(key()).getResponse().getCookie("STUDY_SESSION");
        JsonNode state = activate(a, issue(login(), "Media_1"));
        for (int i = 0; i < 2; i++) state = advance(a, state, Map.of());
        state = advance(a, state, questionnaire());
        while (!state.path("step").path("id").asText().equals("explanation-7")) state = advance(a, state, Map.of());
        String video = state.path("step").path("video").path("url").asText();
        assertThat(video).matches("/api/study/media/[a-f0-9-]{36}");
        mvc.perform(get(video)).andExpect(status().isNotFound());
        mvc.perform(get("/api/study/media/../../videos/development.mp4").cookie(a)).andExpect(status().isBadRequest());
        byte[] fullVideo = mvc.perform(get(video).cookie(a)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(fullVideo.length).isGreaterThan(32);
        mvc.perform(get(video).cookie(a).header("Range", "bytes=0-31"))
                .andExpect(status().isPartialContent()).andExpect(header().doesNotExist("Content-Disposition"))
                .andExpect(content().bytes(Arrays.copyOf(fullVideo, 32)));
        String event = json.writeValueAsString(Map.of("id", UUID.randomUUID(), "stepId", "explanation-7", "type", "VIDEO_LOADED",
                "revision", state.path("revision").asInt(), "clientAt", Instant.now().toString()));
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/study/session/events").cookie(a).header("X-Study-Request", "1")
                    .contentType("application/json").content(event)).andExpect(status().isNoContent());
        }
        assertThat(db.queryForObject("select count(*) from session_events where event_type='VIDEO_LOADED'", Integer.class)).isEqualTo(1);
        advance(a, state, Map.of());
        mvc.perform(get(video).cookie(a)).andExpect(status().isNotFound());
        db.update("update study_sessions set expires_at=now()-interval '1 second'");
        mvc.perform(get("/api/study/session").cookie(a)).andExpect(status().isGone());
    }

    private static Map<String, String> questionnaire() {
        return Map.ofEntries(
                Map.entry("age", "31 - 45 Jahre"),
                Map.entry("sex", "keine Angabe"),
                Map.entry("highest-degree", "Bachelor"),
                Map.entry("field", "Sprachwissenschaft"),
                Map.entry("native-languages", "Deutsch"),
                Map.entry("active-languages", "Englisch"),
                Map.entry("birth-country", "Deutschland"),
                Map.entry("childhood-countries", "Deutschland"),
                Map.entry("parents-non-german", "Nein"),
                Map.entry("sign-language", "Nein"),
                Map.entry("deaf-people", "Nein"),
                Map.entry("similar-studies", "Nein"));
    }

    @Test
    void refusesRealModeBeforePreflightAndServesSseOnlyToResearcher() throws Exception {
        doReturn(new VideoCatalog.Inventory(95, 94, List.of("study-87"), List.of(), false, true, Map.of()))
                .when(videos).scan(any(), eq(true));
        mvc.perform(post("/api/admin/login").header("X-Study-Request", "1").header("X-Study-Proxy", "researcher")
                .contentType("application/json").content("{\"password\":\"wrong-password\"}"))
                .andExpect(status().isUnauthorized());
        var admin = login();
        mvc.perform(patch("/api/admin/settings").session(admin).header("X-Study-Proxy", "researcher").header("X-Study-Request", "1")
                .contentType("application/json").content("{\"realMode\":true,\"confirmed\":true}")).andExpect(status().isConflict());
        mvc.perform(get("/api/admin/live").header("X-Study-Proxy", "researcher")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/live").session(admin).header("X-Study-Proxy", "researcher"))
                .andExpect(request().asyncStarted());
    }

    @Test
    void reopensOnlyOneStepAndCommitsTheCorrectionWhileRestoringTheCurrentDraft() throws Exception {
        Cookie cookie = startAt(21);
        JsonNode previous = current(cookie);
        JsonNode frontier = advance(cookie, previous, Map.of("interpretation", "Erste Antwort"));
        assertThat(frontier.path("position").asInt()).isEqualTo(22);
        assertThat(frontier.path("canBack").asBoolean()).isTrue();

        String request = change(frontier, Map.of("interpretation", "Entwurf"), 1);
        JsonNode review = result(mvc.perform(post("/api/study/session/back").cookie(cookie).header("X-Study-Request", "1")
                .contentType("application/json").content(request)));
        assertThat(review.path("position").asInt()).isEqualTo(21);
        assertThat(review.path("draft").path("interpretation").asText()).isEqualTo("Erste Antwort");
        assertThat(current(cookie).path("canBack").asBoolean()).isFalse();
        mvc.perform(post("/api/study/session/back").cookie(cookie).header("X-Study-Request", "1").contentType("application/json")
                .content(change(review, Map.of(), 1))).andExpect(status().isConflict());

        JsonNode resumed = advance(cookie, review, Map.of("interpretation", "Korrigierte Antwort"));
        assertThat(resumed.path("position").asInt()).isEqualTo(22);
        assertThat(resumed.path("draft").path("interpretation").asText()).isEqualTo("Entwurf");
        assertThat(resumed.path("canBack").asBoolean()).isFalse();
        assertThat(db.queryForObject("select answer #>> '{}' from session_answers", String.class)).isEqualTo("Korrigierte Antwort");
        assertThat(db.queryForObject("select count(*) from answer_revisions where stage='COMMITTED'", Integer.class)).isEqualTo(2);
        JsonNode advanced = advance(cookie, resumed, Map.of("interpretation", "Zweite Antwort"));
        assertThat(advanced.path("position").asInt()).isEqualTo(23);
        assertThat(advanced.path("canBack").asBoolean()).isTrue();
    }

    @Test
    void studyConsoleJumpsAndResetsInBothModes() throws Exception {
        Cookie cookie = startAt(21);
        JsonNode state = current(cookie);
        JsonNode end = result(mvc.perform(post("/api/study/session/jump").cookie(cookie).header("X-Study-Request", "1")
                .contentType("application/json").content(json.writeValueAsString(Map.of("position", 108, "revision", state.path("revision").asInt())))));
        assertThat(end.path("position").asInt()).isEqualTo(108);
        assertThat(end.path("status").asText()).isEqualTo("COMPLETED");
        mvc.perform(post("/api/study/session/reset").cookie(cookie).header("X-Study-Request", "1"))
                .andExpect(status().isOk()).andExpect(cookie().maxAge("STUDY_SESSION", 0))
                .andExpect(jsonPath("$.step.id").value("welcome"));
        assertThat(db.queryForObject("select status from study_sessions", String.class)).isEqualTo("COMPLETED");

        Cookie live = start(key()).getResponse().getCookie("STUDY_SESSION");
        JsonNode active = activate(live, issue(login(), "Live_20"));
        db.update("update study_sessions set real_mode=true where identifier='Live_20'");
        var jumped = result(mvc.perform(post("/api/study/session/jump").cookie(live).header("X-Study-Request", "1")
                .contentType("application/json").content(json.writeValueAsString(Map.of("position", 20, "revision", active.path("revision").asInt())))));
        assertThat(jumped.path("position").asInt()).isEqualTo(20);
        mvc.perform(post("/api/study/session/reset").cookie(live).header("X-Study-Request", "1"))
                .andExpect(status().isOk()).andExpect(cookie().maxAge("STUDY_SESSION", 0))
                .andExpect(jsonPath("$.step.id").value("welcome"));
        assertThat(db.queryForObject("select status from study_sessions where real_mode", String.class)).isEqualTo("ABANDONED");

        db.update("update study_settings set real_mode=true");
        mvc.perform(post("/api/study/session/reset").header("X-Study-Request", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.step.id").value("welcome"));
    }

    @Test
    void enforcesSingleUseAndGivesAnIndependentThreeHourWindowAfterActivation() throws Exception {
        Instant issuedAt = Instant.parse("2026-12-03T10:00:00Z");
        doReturn(issuedAt).when(clock).instant();
        var admin = login();
        mvc.perform(invitation("P with spaces").session(admin)).andExpect(status().isBadRequest());
        mvc.perform(invitation("bad/ID").session(admin)).andExpect(status().isBadRequest());
        mvc.perform(invitation("NoGroup", null).session(admin)).andExpect(status().isBadRequest());
        mvc.perform(invitation("BadGroup", 3).session(admin)).andExpect(status().isBadRequest());
        mvc.perform(invitation("Unauthorized")).andExpect(status().isUnauthorized());
        var invited = result(mvc.perform(invitation("P_001").session(admin)));
        String code = invited.path("code").asText();
        assertThat(code).matches("[0-9]{6}");
        Instant originalExpiry = issuedAt.plus(Duration.ofHours(3));
        assertThat(invited.path("expiresAt").asText()).isEqualTo(originalExpiry.toString());
        String replaced = issue(admin, "Replaceable_01");
        assertThat(issue(admin, "Replaceable_01")).isNotEqualTo(replaced);
        String expiresUnclaimed = issue(admin, "Unclaimed_1");
        String expiresAfterClaim = issue(admin, "Pending_1");

        var a = start(key()).getResponse().getCookie("STUDY_SESSION");
        var b = start(key()).getResponse().getCookie("STUDY_SESSION");
        assertThat(current(a).path("position").asInt()).isEqualTo(2);
        mvc.perform(post("/api/study/session/jump").cookie(a).header("X-Study-Request", "1")
                .contentType("application/json").content("{\"position\":6,\"revision\":0}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/study/session/advance").cookie(a).header("X-Study-Request", "1")
                .contentType("application/json").content(change(current(a), Map.of(), 0))).andExpect(status().isForbidden());
        mvc.perform(accessRequest(a, replaced, 0)).andExpect(status().isGone());
        mvc.perform(accessRequest(a, "abc123", 0)).andExpect(status().isBadRequest());

        Instant activatedAt = originalExpiry.minusSeconds(1);
        doReturn(activatedAt).when(clock).instant();
        var pendingSession = start(key()).getResponse().getCookie("STUDY_SESSION");
        var pending = claim(pendingSession, expiresAfterClaim);
        var consent = claim(a, code);
        assertThat(consent.path("position").asInt()).isEqualTo(3);
        assertThat(consent.path("status").asText()).isEqualTo("UNINITIALIZED");
        assertThat(current(a)).isEqualTo(consent);
        assertThat(result(mvc.perform(accessRequest(a, code, 0)))).isEqualTo(consent);
        mvc.perform(accessRequest(b, code, 0)).andExpect(status().isForbidden());
        mvc.perform(invitation("P_001").session(admin)).andExpect(status().isConflict());
        mvc.perform(get("/api/admin/exports/answers.csv").session(admin).header("X-Study-Proxy", "researcher"))
                .andExpect(status().isOk()).andExpect(content().string(
                        "\"participant_id\",\"group_id\",\"gesture_number\",\"gesture_meaning\",\"participant_answer\"\r\n"));
        var active = advance(a, consent, Map.of());
        Instant sessionExpiry = activatedAt.plus(Duration.ofHours(3));
        assertThat(active.path("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(active.path("expiresAt").asText()).isEqualTo(sessionExpiry.toString());
        assertThat(advance(a, consent, Map.of())).isEqualTo(active);

        doReturn(originalExpiry).when(clock).instant();
        mvc.perform(accessRequest(b, expiresUnclaimed, 0)).andExpect(status().isGone());
        mvc.perform(post("/api/study/session/advance").cookie(pendingSession).header("X-Study-Request", "1")
                .contentType("application/json").content(change(pending, Map.of(), 0))).andExpect(status().isGone());
        assertThat(current(a).path("expiresAt").asText()).isEqualTo(sessionExpiry.toString());

        doReturn(sessionExpiry.minusSeconds(1)).when(clock).instant();
        mvc.perform(post("/api/study/session/heartbeat").cookie(a).header("X-Study-Request", "1")).andExpect(status().isNoContent());
        assertThat(current(a).path("expiresAt").asText()).isEqualTo(sessionExpiry.toString());
        doReturn(sessionExpiry).when(clock).instant();
        mvc.perform(get("/api/study/session").cookie(a)).andExpect(status().isGone());
        assertThat(db.queryForObject("select count(*) from study_sessions where identifier='P_001'", Integer.class)).isEqualTo(1);
    }

    @Test
    void aCodeCanOnlyBeClaimedByOneBrowserConcurrently() throws Exception {
        var a = start(key()).getResponse().getCookie("STUDY_SESSION");
        var b = start(key()).getResponse().getCookie("STUDY_SESSION");
        String code = issue(login(), "Concurrent_Claim");
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> mvc.perform(accessRequest(a, code, 0)).andReturn().getResponse().getStatus());
            var second = pool.submit(() -> mvc.perform(accessRequest(b, code, 0)).andReturn().getResponse().getStatus());
            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(200, 403);
        }
    }

    @Test
    void olderSnapshotsCanResumeAndExportWithoutExposingNames() throws Exception {
        Cookie cookie = start(key()).getResponse().getCookie("STUDY_SESSION");
        var original = data.snapshot(db.queryForObject("select configuration_id from study_sessions", String.class));
        var steps = new ArrayList<>(original.steps());
        steps.set(1, new Protocol.Step("identify", Protocol.Type.PARTICIPANT_IDENTIFICATION, "Vor- und Nachname",
                null, null, null, null, null, null, null, null, null,
                List.of(new Protocol.Question("first-name", "Vorname", Protocol.Field.TEXT, true, null, null, 100, null, null)), null, null));
        String oldConfiguration = data.preserve(new Protocol.Snapshot("1.2.2", original.questionnaireVersion(),
                original.manifestVersion(), steps, original.assets(), original.illustrations()));
        db.update("""
                update study_sessions set token_required=false, identifier='Former_Name#1', status='IN_PROGRESS',
                    draft='{"first-name":"Former"}'::jsonb, configuration_id=?
                """, oldConfiguration);
        var state = current(cookie);
        assertThat(state.path("step").path("questions").isEmpty()).isTrue();
        assertThat(state.path("draft").isEmpty()).isTrue();
        assertThat(advance(cookie, state, Map.of()).path("step").path("id").asText()).isEqualTo("consent");
        long sessionNumber = db.queryForObject("select session_number from study_sessions", Long.class);
        mvc.perform(get("/api/admin/exports/answers.csv").session(login()).header("X-Study-Proxy", "researcher"))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("legacy-" + sessionNumber),
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Former_Name")))));
    }

    private MockHttpServletRequestBuilder invitation(String participantId) throws Exception {
        return invitation(participantId, 1);
    }

    private MockHttpServletRequestBuilder invitation(String participantId, Integer groupId) throws Exception {
        return post("/api/admin/invitations").header("X-Study-Proxy", "researcher").header("X-Study-Request", "1")
                .contentType("application/json").content(json.writeValueAsString(new ResearcherController.InvitationRequest(participantId, groupId)));
    }

    private String issue(MockHttpSession admin, String id) throws Exception {
        return result(mvc.perform(invitation(id).session(admin))).path("code").asText();
    }

    private MockHttpServletRequestBuilder accessRequest(Cookie cookie, String code, int revision) throws Exception {
        return post("/api/study/session/access").cookie(cookie).header("X-Study-Request", "1")
                .contentType("application/json").content(json.writeValueAsString(Map.of("code", code, "revision", revision)));
    }

    private JsonNode claim(Cookie cookie, String code) throws Exception {
        return result(mvc.perform(accessRequest(cookie, code, 0)));
    }

    private JsonNode activate(Cookie cookie, String code) throws Exception {
        return advance(cookie, claim(cookie, code), Map.of());
    }

    private Cookie startAt(int step) throws Exception {
        Cookie cookie = start(key()).getResponse().getCookie("STUDY_SESSION");
        JsonNode active = activate(cookie, issue(login(), "Jump_" + step));
        result(mvc.perform(post("/api/study/session/jump").cookie(cookie).header("X-Study-Request", "1")
                .contentType("application/json").content(json.writeValueAsString(Map.of("position", step, "revision", active.path("revision").asInt())))));
        return cookie;
    }

    private MvcResult start(String key) throws Exception {
        return mvc.perform(post("/api/study/sessions").header("X-Study-Request", "1").contentType("application/json")
                .content(json.writeValueAsString(Map.of("startKey", key)))).andExpect(status().isOk()).andReturn();
    }
    private MockHttpSession login() throws Exception {
        return (MockHttpSession) mvc.perform(post("/api/admin/login").header("X-Study-Request", "1").header("X-Study-Proxy", "researcher")
                .contentType("application/json").content("{\"password\":\"Oktopus!\"}"))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }
    private JsonNode current(Cookie cookie) throws Exception {
        return result(mvc.perform(get("/api/study/session").cookie(cookie)));
    }
    private JsonNode advance(Cookie cookie, JsonNode state, Map<String, ?> answers) throws Exception {
        return result(mvc.perform(post("/api/study/session/advance").cookie(cookie).header("X-Study-Request", "1")
                .contentType("application/json").content(change(state, answers, 0))));
    }
    private String change(JsonNode state, Map<String, ?> answers, int seq) throws Exception {
        return json.writeValueAsString(Map.of("stepId", state.path("step").path("id").asText(),
                "revision", state.path("revision").asInt(), "draftSequence", seq, "answers", answers));
    }
    private JsonNode result(ResultActions result) throws Exception {
        return json.readTree(result.andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }
    private static String key() { return UUID.randomUUID().toString().replace("-", "").repeat(2); }
}
