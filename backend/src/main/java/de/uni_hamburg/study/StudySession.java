package de.uni_hamburg.study;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "study_sessions")
class StudySession {
    @Id UUID id;
    long sessionNumber;
    String startHash;
    String credentialHash;
    String identifier;
    boolean tokenRequired;
    String pendingParticipantId;
    Integer groupId;
    @Enumerated(EnumType.STRING) Protocol.Status status;
    boolean explanationEnabled;
    boolean realMode;
    String configurationId;
    int stepIndex;
    boolean canReviewPrevious;
    @JdbcTypeCode(SqlTypes.JSON) Map<String, JsonNode> returnDraft;
    int revision;
    int draftSequence;
    @JdbcTypeCode(SqlTypes.JSON) Map<String, JsonNode> draft = new LinkedHashMap<>();
    Instant createdAt;
    Instant lastActivity;
    Instant expiresAt;
    Instant completedAt;

    protected StudySession() {}
}
