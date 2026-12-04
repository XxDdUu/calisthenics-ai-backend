package com.calisthenics.backend.recovery.dto;

import com.calisthenics.backend.recovery.type.*;

import java.time.ZonedDateTime;
import java.util.List;

public record RecoveryAssessmentDto(
        Long id,
        RecoveryStatus status,
        RecoveryTrend trend,
        Confidence confidence,
        FatigueClass fatigueClass,
        List<ObservationDto> observations,
        int dataPoints,
        RecommendationDto recommendation,
        ZonedDateTime createdAt,
        Long sessionId) {

    public RecoveryAssessmentDto withPersisted(Long newId, ZonedDateTime newCreatedAt, Long newSessionId) {
        return new RecoveryAssessmentDto(newId, status, trend, confidence, fatigueClass, observations,
                dataPoints, recommendation, newCreatedAt, newSessionId);
    }

    public RecoveryAssessmentDto withRecommendation(RecommendationDto newRecommendation) {
        return new RecoveryAssessmentDto(id, status, trend, confidence, fatigueClass, observations,
                dataPoints, newRecommendation, createdAt, sessionId);
    }
}
