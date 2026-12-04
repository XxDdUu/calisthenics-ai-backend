package com.calisthenics.backend.recovery.engine.model;

import java.time.LocalDate;

/** One performed exercise on one day; score = best-set performance (reps adjusted for load, or hold seconds). */
public record ExercisePerformancePoint(String exerciseKey, String exerciseName, LocalDate date, double score) {}
