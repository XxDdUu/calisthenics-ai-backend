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

public interface RecoveryAssessmentRepository extends JpaRepository<RecoveryAssessment, Long> {

    Optional<RecoveryAssessment> findByIdAndUserId(Long id, Long userId);

    List<RecoveryAssessment> findByUserIdOrderByCreatedAtDescIdDesc(Long userId, Pageable pageable);

    Optional<RecoveryAssessment> findFirstByUserIdAndSessionIdOrderByCreatedAtDescIdDesc(Long userId, Long sessionId);
}
