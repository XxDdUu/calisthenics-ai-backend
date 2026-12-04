package com.calisthenics.backend.recovery.entity;

import com.calisthenics.backend.recovery.type.*;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

@Entity
@Table(name = "recovery_monitoring_sessions")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RecoveryMonitoringSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MonitoringStatus status;

    @Column(name = "duration_days", nullable = false)
    private int durationDays;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    /** Snapshot reference only; the plan is never modified by monitoring. */
    @Column(name = "plan_id")
    private Long planId;

    @Column(name = "baseline_assessment_id")
    private Long baselineAssessmentId;

    @Column(name = "final_assessment_id")
    private Long finalAssessmentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "final_action", length = 30)
    private RecommendedAction finalAction;

    @Column(name = "created_at", nullable = false, updatable = false)
    private ZonedDateTime createdAt;

    @Column(name = "completed_at")
    private ZonedDateTime completedAt;

    @Column(name = "cancelled_at")
    private ZonedDateTime cancelledAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = ZonedDateTime.now(ZoneOffset.UTC);
        }
    }
}
