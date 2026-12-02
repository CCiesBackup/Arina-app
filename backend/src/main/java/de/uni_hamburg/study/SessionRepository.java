package de.uni_hamburg.study;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

interface SessionRepository extends JpaRepository<StudySession, UUID> {
    Optional<StudySession> findByStartHash(String hash);
    Optional<StudySession> findByCredentialHash(String hash);
    List<StudySession> findAllByOrderBySessionNumberDesc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from StudySession s where s.credentialHash = :hash")
    Optional<StudySession> findForUpdate(@Param("hash") String hash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from StudySession s where s.id = :id")
    Optional<StudySession> lockById(@Param("id") UUID id);
}
