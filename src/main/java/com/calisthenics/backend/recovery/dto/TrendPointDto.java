package com.calisthenics.backend.recovery.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Null values mean "not reported"/"no data"; they are never invented. */
public record TrendPointDto(
        LocalDate date,
        Integer energy,
        Integer fatigue,
        BigDecimal sleepHours,
        Integer soreness,
        Double trainingLoad) {
}
