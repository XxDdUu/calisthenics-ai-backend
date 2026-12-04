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

public interface TrainingPlanAdjustmentRepository extends JpaRepository<TrainingPlanAdjustment, Long> {

    Optional<TrainingPlanAdjustment> findByIdAndUserId(Long id, Long userId);

    @Query(value = "select * from training_plan_adjustments where id = :id and user_id = :userId for update", nativeQuery = true)
    Optional<TrainingPlanAdjustment> findByIdAndUserIdForUpdate(@Param("id") Long id, @Param("userId") Long userId);

    List<TrainingPlanAdjustment> findByUserIdOrderByCreatedAtDescIdDesc(Long userId, Pageable pageable);
}
