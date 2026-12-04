package com.calisthenics.backend.recovery.dto;

import com.calisthenics.backend.recovery.type.CheckinSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZonedDateTime;

public record CheckinResponse(
        Long id,
        LocalDate checkinDate,
        Integer energy,
        Integer fatigue,
        BigDecimal sleepHours,
        Integer sleepQuality,
        Integer soreness,
        Integer motivation,
        Integer painLevel,
        String painArea,
        String notes,
        CheckinSource source,
        Long sessionId,
        ZonedDateTime createdAt,
        ZonedDateTime updatedAt) {
}
