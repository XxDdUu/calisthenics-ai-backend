package com.calisthenics.backend.recovery.entity;

import com.calisthenics.backend.recovery.type.*;
import jakarta.persistence.*;
import lombok.*;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;

@Entity
@Table(name = "recovery_assessments")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RecoveryAssessment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "session_id")
    private Long sessionId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private RecoveryStatus status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private RecoveryTrend trend;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Confidence confidence;

    @Enumerated(EnumType.STRING)
    @Column(name = "fatigue_class", nullable = false, length = 40)
    private FatigueClass fatigueClass;

    @Column(name = "observations_json", columnDefinition = "TEXT")
    private String observationsJson;

    @Enumerated(EnumType.STRING)
    @Column(name = "recommendation_action", nullable = false, length = 30)
    private RecommendedAction recommendationAction;

    @Column(name = "recommendation_duration_days")
    private Integer recommendationDurationDays;

    @Column(name = "requires_confirmation", nullable = false)
    @Builder.Default
    private boolean requiresConfirmation = true;

    @Column(name = "data_points", nullable = false)
    @Builder.Default
    private int dataPoints = 0;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    @Builder.Default
    private AssessmentSource source = AssessmentSource.RULES;

    @Column(name = "created_at", nullable = false, updatable = false)
    private ZonedDateTime createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = ZonedDateTime.now(ZoneOffset.UTC);
        }
    }
}
