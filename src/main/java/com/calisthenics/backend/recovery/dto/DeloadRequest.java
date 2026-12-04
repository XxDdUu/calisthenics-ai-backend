package com.calisthenics.backend.recovery.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/** Request body for POST /deload/preview and input of DeloadPlanGenerator. All fields optional. */
public record DeloadRequest(
        Long assessmentId,
        Long sessionId,
        @Min(value = 3, message = "durationDays must be between 3 and 14")
        @Max(value = 14, message = "durationDays must be between 3 and 14")
        Integer durationDays) {

    public int durationDaysOrDefault() {
        return durationDays == null ? 7 : durationDays;
    }
}
