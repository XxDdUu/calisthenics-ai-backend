package com.calisthenics.backend.recovery.dto;

import com.calisthenics.backend.recovery.type.RecommendedAction;

public record RecommendationDto(RecommendedAction action, Integer durationDays, boolean requiresConfirmation) {
}
