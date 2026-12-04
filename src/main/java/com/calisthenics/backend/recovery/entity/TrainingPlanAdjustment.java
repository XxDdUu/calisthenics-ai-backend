package com.calisthenics.backend.recovery.entity;

import com.calisthenics.backend.recovery.type.*;
import jakarta.persistence.*;
import lombok.*;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;

@Entity
@Table(name = "training_plan_adjustments")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TrainingPlanAdjustment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "source_plan_id")
    private Long sourcePlanId;

    @Column(name = "new_plan_id")
    private Long newPlanId;

    @Column(name = "session_id")
    private Long sessionId;

    @Column(name = "assessment_id")
    private Long assessmentId;

    @Column(name = "plan_type", nullable = false, length = 20)
    @Builder.Default
    private String planType = "DELOAD";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AdjustmentStatus status;

    @Column(name = "duration_days", nullable = false)
    private int durationDays;

    @Column(name = "volume_target_percent", nullable = false)
    private int volumeTargetPercent;

    @Column(nullable = false, length = 20)
    private String intensity;

    @Column(name = "payload_json", nullable = false, columnDefinition = "TEXT")
    private String payloadJson;

    @Column(name = "requires_confirmation", nullable = false)
    @Builder.Default
    private boolean requiresConfirmation = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private ZonedDateTime createdAt;

    @Column(name = "decided_at")
    private ZonedDateTime decidedAt;

    @Column(name = "expires_at")
    private ZonedDateTime expiresAt;

    @Column(name = "return_schedule_json", columnDefinition = "TEXT")
    private String returnScheduleJson;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = ZonedDateTime.now(ZoneOffset.UTC);
        }
    }
}
