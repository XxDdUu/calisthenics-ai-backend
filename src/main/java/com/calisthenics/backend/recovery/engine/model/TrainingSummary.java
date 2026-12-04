package com.calisthenics.backend.recovery.engine.model;

import java.util.List;

/**
 * Training load facts. recentSessions/recentSets cover the 7 days ending asOf;
 * baselineWeeklySets/baselineWeeklySessions are the weekly averages over the preceding baseline window
 * (null when the user has no prior history, so nothing is invented).
 */
public record TrainingSummary(int recentSessions, int recentSets, double recentIntensityScore,
                              Double baselineWeeklySessions, Double baselineWeeklySets,
                              List<ExerciseDrop> performanceDrops) {

    public static TrainingSummary empty() {
        return new TrainingSummary(0, 0, 0, null, null, List.of());
    }

    /** dropFraction e.g. 0.2 = 20% below personal baseline. */
    public record ExerciseDrop(String exerciseName, double dropFraction) {}
}
