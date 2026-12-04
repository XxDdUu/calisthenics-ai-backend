package com.calisthenics.backend.recovery.engine;

import com.calisthenics.backend.recovery.engine.TrainingLoadCalculator.SessionData;
import com.calisthenics.backend.recovery.engine.model.ExercisePerformancePoint;
import com.calisthenics.backend.recovery.engine.model.TrainingSummary;
import com.calisthenics.backend.workout.WorkoutSessionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

@ExtendWith(MockitoExtension.class)
class TrainingLoadCalculatorTest {

    @Mock
    private WorkoutSessionRepository sessionRepository;

    @InjectMocks
    private TrainingLoadCalculator calculator;

    private final LocalDate asOf = LocalDate.of(2026, 4, 10);

    @Test
    void summarizeCalculatesVolumeAndExercisePerformanceDropsAgainstBaseline() {
        List<SessionData> data = List.of(
                // Baseline sessions (older than 7d window)
                new SessionData(asOf.minusDays(20), 12, List.of(
                        new ExercisePerformancePoint("id:1", "Pull-up", asOf.minusDays(20), 12.0),
                        new ExercisePerformancePoint("id:2", "Tuck Planche", asOf.minusDays(20), 20.0)
                )),
                new SessionData(asOf.minusDays(14), 12, List.of(
                        new ExercisePerformancePoint("id:1", "Pull-up", asOf.minusDays(14), 12.0),
                        new ExercisePerformancePoint("id:2", "Tuck Planche", asOf.minusDays(14), 20.0)
                )),
                // Recent sessions (within 7d window)
                new SessionData(asOf.minusDays(3), 18, List.of(
                        new ExercisePerformancePoint("id:1", "Pull-up", asOf.minusDays(3), 9.0),
                        new ExercisePerformancePoint("id:2", "Tuck Planche", asOf.minusDays(3), 14.0)
                )),
                new SessionData(asOf.minusDays(1), 18, List.of(
                        new ExercisePerformancePoint("id:1", "Pull-up", asOf.minusDays(1), 9.0),
                        new ExercisePerformancePoint("id:2", "Tuck Planche", asOf.minusDays(1), 14.0)
                ))
        );

        TrainingSummary summary = calculator.summarize(data, asOf);

        assertThat(summary.recentSessions()).isEqualTo(2);
        assertThat(summary.recentSets()).isEqualTo(36);
        assertThat(summary.baselineWeeklySets()).isCloseTo(6.0, within(0.01));
        assertThat(summary.performanceDrops()).hasSize(2);
        // Tuck Planche dropped 30% (14 vs 20), Pull-up dropped 25% (9 vs 12)
        assertThat(summary.performanceDrops().get(0).exerciseName()).isEqualTo("Tuck Planche");
        assertThat(summary.performanceDrops().get(0).dropFraction()).isCloseTo(0.30, within(0.01));
        assertThat(summary.performanceDrops().get(1).exerciseName()).isEqualTo("Pull-up");
        assertThat(summary.performanceDrops().get(1).dropFraction()).isCloseTo(0.25, within(0.01));
    }

    @Test
    void summarizeDoesNotInventBaselineWithSingleHistoricalSession() {
        List<SessionData> data = List.of(
                new SessionData(asOf.minusDays(15), 10, List.of(
                        new ExercisePerformancePoint("id:1", "Dips", asOf.minusDays(15), 15.0)
                )),
                new SessionData(asOf.minusDays(1), 10, List.of(
                        new ExercisePerformancePoint("id:1", "Dips", asOf.minusDays(1), 8.0)
                ))
        );

        TrainingSummary summary = calculator.summarize(data, asOf);

        assertThat(summary.baselineWeeklySets()).isNull();
        assertThat(summary.baselineWeeklySessions()).isNull();
        assertThat(summary.performanceDrops()).isEmpty();
    }

    @Test
    void scoreHandlesHoldDurationAndWeightedReps() {
        assertThat(TrainingLoadCalculator.score(null, 15, null, null)).isEqualTo(15.0);
        assertThat(TrainingLoadCalculator.score(10, null, BigDecimal.valueOf(15), null)).isCloseTo(15.0, within(0.01));
        assertThat(TrainingLoadCalculator.score(10, null, null, BigDecimal.valueOf(15))).isCloseTo(5.0, within(0.01));
    }
}
