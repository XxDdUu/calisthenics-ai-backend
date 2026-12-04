package com.calisthenics.backend.recovery.engine.model;

import com.calisthenics.backend.recovery.type.*;
import java.util.List;

public record RuleResult(RecoveryStatus status, RecoveryTrend trend, Confidence confidence,
                         FatigueClass fatigueClass, List<Observation> observations, int dataPoints,
                         RecommendedAction action, Integer durationDays, int flagCount) {}
