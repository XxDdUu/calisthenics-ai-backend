package com.calisthenics.backend.recovery.ai;

import java.math.BigDecimal;

/**
 * Recovery signals extracted from a free-text chat message. Every field is null unless the user
 * actually stated it (never defaulted).
 */
public record RecoverySignals(
        Integer energy,
        Integer fatigue,
        BigDecimal sleepHours,
        Integer sleepQuality,
        Integer soreness,
        Integer motivation,
        Integer painLevel,
        String painArea,
        boolean painMentioned,
        boolean persistent,
        boolean afterHardSession,
        String notes) {

    public static RecoverySignals empty() {
        return new RecoverySignals(null, null, null, null, null, null, null, null, false, false, false, null);
    }

    /** True if at least one persistable check-in field was stated. */
    public boolean hasPersistableSignal() {
        return energy != null || fatigue != null || sleepHours != null || sleepQuality != null
                || soreness != null || motivation != null || painLevel != null
                || (painArea != null && !painArea.isBlank());
    }

    /** True if the message says anything recovery related, including a pain mention without a level. */
    public boolean hasAnySignal() {
        return hasPersistableSignal() || painMentioned;
    }
}
