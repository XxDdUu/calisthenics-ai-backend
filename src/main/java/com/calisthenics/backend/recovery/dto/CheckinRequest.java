package com.calisthenics.backend.recovery.dto;

import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.LocalDate;

/** At least one signal (energy..painArea) is required; omitted values stay "not reported". */
public record CheckinRequest(
        LocalDate checkinDate,
        @Min(1) @Max(5) Integer energy,
        @Min(1) @Max(5) Integer fatigue,
        @DecimalMin("0.0") @DecimalMax("14.0") @Digits(integer = 2, fraction = 1) BigDecimal sleepHours,
        @Min(1) @Max(5) Integer sleepQuality,
        @Min(1) @Max(5) Integer soreness,
        @Min(1) @Max(5) Integer motivation,
        @Min(0) @Max(10) Integer painLevel,
        @Size(max = 100) String painArea,
        @Size(max = 1000) String notes) {

    public boolean hasAnySignal() {
        return energy != null || fatigue != null || sleepHours != null || sleepQuality != null
                || soreness != null || motivation != null || painLevel != null
                || (painArea != null && !painArea.isBlank())
                || (notes != null && !notes.isBlank());
    }
}
