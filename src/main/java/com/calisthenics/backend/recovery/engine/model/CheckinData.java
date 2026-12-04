package com.calisthenics.backend.recovery.engine.model;

import java.time.LocalDate;

/** Engine-internal check-in. Null = not reported (never defaulted). */
public record CheckinData(LocalDate date, Integer energy, Integer fatigue, Double sleepHours,
                          Integer sleepQuality, Integer soreness, Integer motivation,
                          Integer painLevel, String painArea) {
    public boolean hasAnySignal() {
        return energy != null || fatigue != null || sleepHours != null || sleepQuality != null
                || soreness != null || motivation != null || painLevel != null;
    }
}
