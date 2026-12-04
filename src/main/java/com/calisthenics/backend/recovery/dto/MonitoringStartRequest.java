package com.calisthenics.backend.recovery.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record MonitoringStartRequest(
        @NotNull(message = "durationDays is required")
        @Min(value = 3, message = "durationDays must be between 3 and 5")
        @Max(value = 5, message = "durationDays must be between 3 and 5")
        Integer durationDays,
        Long conversationId) {
}
