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

public interface UserRecoveryCheckinRepository extends JpaRepository<UserRecoveryCheckin, Long> {

    Optional<UserRecoveryCheckin> findByUserIdAndCheckinDate(Long userId, LocalDate checkinDate);

    List<UserRecoveryCheckin> findByUserIdAndCheckinDateBetweenOrderByCheckinDateAsc(Long userId, LocalDate from, LocalDate to);

    long countByUserIdAndCheckinDateBetween(Long userId, LocalDate from, LocalDate to);
}
