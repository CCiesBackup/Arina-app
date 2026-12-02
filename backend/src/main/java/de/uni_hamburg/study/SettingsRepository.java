package de.uni_hamburg.study;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;

interface SettingsRepository extends JpaRepository<StudySettings, Integer> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from StudySettings s where s.id = 1")
    StudySettings lock();
}
