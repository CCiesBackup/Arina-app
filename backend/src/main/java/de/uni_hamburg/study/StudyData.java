package de.uni_hamburg.study;

import static de.uni_hamburg.study.Protocol.*;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class StudyData {
    record Saved(String stepId, String questionId, JsonNode answer, Instant submittedAt) {}
    record Event(UUID id, String stepId, String type, Instant clientAt, Instant receivedAt, int revision) {}
    private final JdbcTemplate db;
    private final ObjectMapper json;

    StudyData(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    String preserve(Snapshot snapshot) {
        String body = encode(snapshot);
        String id = VideoCatalog.hash(body);
        db.update("insert into study_configuration_versions(fingerprint,snapshot) values (?,?::jsonb) on conflict do nothing", id, body);
        return id;
    }

    Snapshot snapshot(String id) {
        return decode(db.queryForObject("select snapshot::text from study_configuration_versions where fingerprint = ?", String.class, id),
                Snapshot.class);
    }

    long nextSessionNumber() { return db.queryForObject("select nextval('study_session_number')", Long.class); }

    void revision(StudySession session, String step, String stage, Object values, Instant at) {
        db.update("insert into answer_revisions(session_id,step_id,revision,stage,answers,saved_at) values (?,?,?,?,?::jsonb,?)",
                session.id, step, session.revision, stage, encode(values), Timestamp.from(at));
    }

    void commit(StudySession session, String step, Map<String, JsonNode> values, Instant at) {
        Map<String, JsonNode> previous = savedForStep(session.id, step);
        if (previous.equals(values)) return;
        previous.keySet().stream().filter(question -> !values.containsKey(question)).forEach(question ->
                db.update("delete from session_answers where session_id = ? and step_id = ? and question_id = ?",
                        session.id, step, question));
        values.forEach((question, answer) -> {
            if (answer.equals(previous.get(question))) return;
            db.update("""
                    insert into session_answers(session_id,step_id,question_id,answer,submitted_at) values (?,?,?,?::jsonb,?)
                    on conflict (session_id,step_id,question_id) do update
                    set answer = excluded.answer, submitted_at = excluded.submitted_at
                    """, session.id, step, question, encode(answer), Timestamp.from(at));
        });
        revision(session, step, "COMMITTED", values, at);
    }

    Map<String, JsonNode> savedForStep(UUID session, String step) {
        return db.query("select question_id, answer from session_answers where session_id = ? and step_id = ?",
                result -> {
                    Map<String, JsonNode> answers = new java.util.LinkedHashMap<>();
                    while (result.next()) answers.put(result.getString("question_id"), decode(result.getString("answer"), JsonNode.class));
                    return answers;
                }, session, step);
    }

    boolean entered(UUID session, String step, int revision) {
        return Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from session_events where session_id = ? and step_id = ?
                and revision = ? and event_type = 'STEP_ENTERED')
                """, Boolean.class, session, step, revision));
    }

    boolean event(UUID id, UUID session, String step, String type, Instant client, Instant received, int revision) {
        return db.update("""
                insert into session_events(event_id,session_id,step_id,event_type,client_at,received_at,revision)
                values (?,?,?,?,?,?,?) on conflict(event_id) do nothing
                """, id, session, step, type, client == null ? null : Timestamp.from(client),
                Timestamp.from(received), revision) == 1;
    }

    int recentClientEvents(UUID session, Instant after) {
        return db.queryForObject("select count(*) from session_events where session_id=? and client_at is not null and received_at>=?",
                Integer.class, session, Timestamp.from(after));
    }

    List<Saved> saved(UUID session) {
        return db.query("select * from session_answers where session_id = ? order by submitted_at, question_id",
                (r, n) -> new Saved(r.getString("step_id"), r.getString("question_id"),
                        decode(r.getString("answer"), JsonNode.class), r.getTimestamp("submitted_at").toInstant()), session);
    }

    List<Event> events(UUID session) {
        return db.query("select * from session_events where session_id = ? order by sequence",
                (r, n) -> new Event(r.getObject("event_id", UUID.class), r.getString("step_id"), r.getString("event_type"),
                        r.getTimestamp("client_at") == null ? null : r.getTimestamp("client_at").toInstant(),
                        r.getTimestamp("received_at").toInstant(), r.getInt("revision")), session);
    }

    List<String> expire(Instant now) {
        return db.query("""
                update study_sessions set status='EXPIRED' where status in ('UNINITIALIZED','IN_PROGRESS') and expires_at<=?
                returning id,revision
                """, (r, n) -> r.getString("id") + ":" + r.getInt("revision"), Timestamp.from(now));
    }

    void audit(String type, Object payload) {
        db.update("insert into configuration_change_events(event_type,payload) values (?,?::jsonb)", type, encode(payload));
    }

    int check() { return db.queryForObject("select 1", Integer.class); }

    private String encode(Object data) {
        try { return json.writeValueAsString(data); }
        catch (JsonProcessingException error) { throw new IllegalStateException("Cannot serialize study data", error); }
    }

    private <T> T decode(String contents, Class<T> target) {
        try { return json.readValue(contents, target); }
        catch (JsonProcessingException error) { throw new IllegalStateException("Cannot read study data", error); }
    }
}
