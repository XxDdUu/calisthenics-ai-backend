package com.calisthenics.backend.recovery.dto;

import java.time.LocalDate;
import java.time.ZonedDateTime;

public record MonitoringSessionDto(
        Long id,
        String status,
        int durationDays,
        LocalDate startDate,
        LocalDate endDate,
        int daysElapsed,
        int checkinsSubmitted,
        int expectedCheckins,
        boolean planUnchanged,
        Long planId,
        RecoveryAssessmentDto latestAssessment,
        RecoveryAssessmentDto finalAssessment,
        RecommendationDto finalRecommendation,
        ZonedDateTime createdAt,
        ZonedDateTime completedAt) {
}
