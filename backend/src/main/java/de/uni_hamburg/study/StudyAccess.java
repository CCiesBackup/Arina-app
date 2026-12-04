package de.uni_hamburg.study;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class StudyAccess {
    static final Duration WINDOW = Duration.ofHours(3);
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcTemplate db;
    private final SettingsRepository settings;
    private final Clock clock;

    record Invitation(String participantId, int groupId, String code, Instant expiresAt) {}
    record Claim(String participantId, int groupId, Instant expiresAt, boolean claimed) {}

    StudyAccess(JdbcTemplate db, SettingsRepository settings, Clock clock) {
        this.db = db;
        this.settings = settings;
        this.clock = clock;
    }

    @Transactional
    Invitation issue(String participantId, Integer groupId) {
        if (participantId == null || !participantId.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")) {
            throw StudyError.invalid("Die Teilnehmer-ID muss mit einem Buchstaben oder einer Ziffer beginnen und darf nur A–Z, a–z, 0–9, Bindestriche und Unterstriche enthalten (maximal 64 Zeichen).");
        }
        if (groupId == null || (groupId != 1 && groupId != 2)) {
            throw StudyError.invalid("Bitte wählen Sie Gruppe 1 oder Gruppe 2.");
        }
        settings.lock();
        Instant now = clock.instant();
        db.update("""
                update study_invitations set expires_at = ? where participant_id = ? and not claimed and expires_at > ?
                """, Timestamp.from(now), participantId, Timestamp.from(now));
        boolean assigned = Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from study_sessions
                    where (token_required and identifier = ?) or (not token_required and 'legacy-' || session_number = ?))
                    or exists(select 1 from study_invitations where participant_id = ? and expires_at > ?)
                """, Boolean.class, participantId, participantId, participantId, Timestamp.from(now)));
        if (assigned) throw new StudyError(HttpStatus.CONFLICT, "Für diese Teilnehmer-ID besteht bereits ein gültiger Code oder eine Sitzung.");

        Instant expires = now.plus(WINDOW);
        for (int attempt = 0; attempt < 64; attempt++) {
            String code = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
            int inserted = db.update("""
                    insert into study_invitations(code_hash, participant_id, group_id, expires_at) values (?, ?, ?, ?)
                    on conflict (code_hash) do nothing
                    """, VideoCatalog.hash(code), participantId, groupId, Timestamp.from(expires));
            if (inserted == 1) return new Invitation(participantId, groupId, code, expires);
        }
        throw new StudyError(HttpStatus.SERVICE_UNAVAILABLE, "Es konnte kein Teilnahme-Code erstellt werden. Bitte versuchen Sie es erneut.");
    }

    Claim claim(String code) {
        if (code == null || !code.matches("[0-9]{6}")) throw StudyError.invalid("Bitte geben Sie einen sechsstelligen Teilnahme-Code ein.");
        String hash = VideoCatalog.hash(code);
        var claim = db.query("""
                select participant_id, group_id, expires_at, claimed from study_invitations where code_hash = ? for update
                """, (row, index) -> new Claim(row.getString(1), row.getInt(2), row.getTimestamp(3).toInstant(), row.getBoolean(4)), hash)
                .stream().findFirst().orElseThrow(StudyAccess::invalidCode);
        if (!clock.instant().isBefore(claim.expiresAt())) {
            throw new StudyError(HttpStatus.GONE, "Ihr Teilnahme-Code ist abgelaufen. Bitte bitten Sie die Studienleitung um einen neuen Code.");
        }
        if (claim.claimed()) throw invalidCode();
        db.update("update study_invitations set claimed = true where code_hash = ?", hash);
        return claim;
    }

    private static StudyError invalidCode() {
        return new StudyError(HttpStatus.FORBIDDEN, "Der Teilnahme-Code ist ungültig oder wurde bereits verwendet.");
    }
}
