package com.calisthenics.backend.recovery.repository;

import com.calisthenics.backend.recovery.entity.*;
import com.calisthenics.backend.recovery.type.*;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.*;

public interface RecoveryMonitoringSessionRepository extends JpaRepository<RecoveryMonitoringSession, Long> {

    Optional<RecoveryMonitoringSession> findByIdAndUserId(Long id, Long userId);

    Optional<RecoveryMonitoringSession> findFirstByUserIdAndStatus(Long userId, MonitoringStatus status);

    @Query(value = "select * from recovery_monitoring_sessions where id = :id and user_id = :userId for update", nativeQuery = true)
    Optional<RecoveryMonitoringSession> findByIdAndUserIdForUpdate(@Param("id") Long id, @Param("userId") Long userId);

    List<RecoveryMonitoringSession> findByStatusAndEndDateLessThan(MonitoringStatus status, LocalDate date);
}
