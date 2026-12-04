package com.calisthenics.backend.recovery.engine;

import com.calisthenics.backend.recovery.engine.model.CheckinData;
import com.calisthenics.backend.recovery.engine.model.RuleResult;
import com.calisthenics.backend.recovery.engine.model.TrainingSummary;
import com.calisthenics.backend.recovery.type.*;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RecoveryRuleEvaluatorTest {

    private final RecoveryRuleEvaluator evaluator = new RecoveryRuleEvaluator(new RecoveryTrendCalculator());
    private final LocalDate d = LocalDate.of(2026, 4, 10);

    @Test
    void insufficientDataNeverRecommendsDeload() {
        List<CheckinData> twoTiredDays = List.of(
                new CheckinData(d.minusDays(1), 1, 5, 4.5, 1, 5, 1, null, null),
                new CheckinData(d, 1, 5, 4.5, 1, 5, 1, null, null)
        );
        RuleResult res = evaluator.evaluate(twoTiredDays, List.of(), TrainingSummary.empty());

        assertThat(res.trend()).isEqualTo(RecoveryTrend.INSUFFICIENT_DATA);
        assertThat(res.confidence()).isEqualTo(Confidence.LOW);
        assertThat(res.status()).isNotEqualTo(RecoveryStatus.CONSIDER_DELOAD);
        assertThat(res.status()).isEqualTo(RecoveryStatus.MONITORING);
        assertThat(res.action()).isEqualTo(RecommendedAction.MONITOR_FIRST);
        assertThat(res.fatigueClass()).isEqualTo(FatigueClass.TEMPORARY_FATIGUE);
    }

    @Test
    void zeroCheckinsReturnsNormalInsufficientDataLowConfidence() {
        RuleResult res = evaluator.evaluate(List.of(), List.of(), TrainingSummary.empty());

        assertThat(res.status()).isEqualTo(RecoveryStatus.NORMAL);
        assertThat(res.trend()).isEqualTo(RecoveryTrend.INSUFFICIENT_DATA);
        assertThat(res.confidence()).isEqualTo(Confidence.LOW);
        assertThat(res.fatigueClass()).isEqualTo(FatigueClass.NONE);
        assertThat(res.action()).isEqualTo(RecommendedAction.CONTINUE);
    }

    @Test
    void painAtLeastFiveOverridesEverythingEvenWithSingleCheckin() {
        List<CheckinData> singlePain = List.of(
                new CheckinData(d, 4, 2, 8.0, 4, 2, 4, 6, "left shoulder")
        );
        RuleResult res = evaluator.evaluate(singlePain, List.of(), TrainingSummary.empty());

        assertThat(res.status()).isEqualTo(RecoveryStatus.PAIN_REQUIRES_ATTENTION);
        assertThat(res.fatigueClass()).isEqualTo(FatigueClass.POTENTIAL_INJURY);
        assertThat(res.action()).isEqualTo(RecommendedAction.SEEK_ATTENTION);
        assertThat(res.observations()).anyMatch(o -> "PAIN_REPORTED".equals(o.code()) && "ALERT".equals(o.severity()));
    }

    @Test
    void normalRecoveryProducesAllClearAndContinue() {
        List<CheckinData> healthy = List.of(
                new CheckinData(d.minusDays(4), 4, 2, 8.0, 4, 2, 4, 0, null),
                new CheckinData(d.minusDays(3), 4, 2, 7.5, 4, 2, 4, 0, null),
                new CheckinData(d.minusDays(2), 5, 2, 8.0, 4, 2, 5, 0, null),
                new CheckinData(d.minusDays(1), 4, 2, 8.0, 5, 2, 4, 0, null),
                new CheckinData(d, 4, 2, 8.0, 4, 2, 4, 0, null)
        );
        RuleResult res = evaluator.evaluate(healthy, List.of(), TrainingSummary.empty());

        assertThat(res.status()).isEqualTo(RecoveryStatus.NORMAL);
        assertThat(res.fatigueClass()).isEqualTo(FatigueClass.NONE);
        assertThat(res.action()).isEqualTo(RecommendedAction.CONTINUE);
        assertThat(res.confidence()).isEqualTo(Confidence.MEDIUM);
        assertThat(res.observations()).anyMatch(o -> "ALL_CLEAR".equals(o.code()));
    }

    @Test
    void insufficientSleepClassifiedWhenPoorSleepDrivesFatigueWithoutLoadSpike() {
        List<CheckinData> poorSleep = List.of(
                new CheckinData(d.minusDays(3), 2, 4, 5.0, 2, 2, 3, null, null),
                new CheckinData(d.minusDays(2), 2, 4, 5.5, 2, 2, 3, null, null),
                new CheckinData(d.minusDays(1), 2, 4, 5.0, 2, 2, 3, null, null),
                new CheckinData(d, 2, 4, 5.0, 2, 2, 3, null, null)
        );
        RuleResult res = evaluator.evaluate(poorSleep, List.of(), TrainingSummary.empty());

        assertThat(res.status()).isEqualTo(RecoveryStatus.RECOVERY_CONCERN);
        assertThat(res.fatigueClass()).isEqualTo(FatigueClass.INSUFFICIENT_SLEEP);
        assertThat(res.action()).isEqualTo(RecommendedAction.MONITOR_FIRST);
    }

    @Test
    void incompleteMuscleRecoveryClassifiedWhenOnlySorenessIsHigh() {
        List<CheckinData> soreOnly = List.of(
                new CheckinData(d.minusDays(2), 4, 2, 8.0, 4, 4, 4, null, null),
                new CheckinData(d.minusDays(1), 4, 2, 8.0, 4, 5, 4, null, null),
                new CheckinData(d, 4, 2, 8.0, 4, 4, 4, null, null)
        );
        RuleResult res = evaluator.evaluate(soreOnly, List.of(), TrainingSummary.empty());

        assertThat(res.status()).isEqualTo(RecoveryStatus.MONITORING);
        assertThat(res.fatigueClass()).isEqualTo(FatigueClass.INCOMPLETE_MUSCLE_RECOVERY);
        assertThat(res.action()).isEqualTo(RecommendedAction.MONITOR_FIRST);
    }

    @Test
    void accumulatedFatigueOverFiveDaysTriggersConsiderDeload() {
        List<CheckinData> decliningWeek = List.of(
                new CheckinData(d.minusDays(6), 3, 3, 7.0, 3, 3, 3, null, null),
                new CheckinData(d.minusDays(5), 3, 3, 7.0, 3, 3, 3, null, null),
                new CheckinData(d.minusDays(4), 2, 4, 6.5, 3, 4, 2, null, null),
                new CheckinData(d.minusDays(3), 2, 4, 6.5, 3, 4, 2, null, null),
                new CheckinData(d.minusDays(2), 2, 5, 6.5, 3, 4, 2, null, null),
                new CheckinData(d.minusDays(1), 1, 5, 6.5, 3, 4, 2, null, null),
                new CheckinData(d, 1, 5, 6.5, 3, 4, 1, null, null)
        );
        TrainingSummary heavy = new TrainingSummary(6, 70, 11.6, 4.0, 45.0,
                List.of(new TrainingSummary.ExerciseDrop("Pull-up", 0.25)));

        RuleResult res = evaluator.evaluate(decliningWeek, List.of(), heavy);

        assertThat(res.status()).isEqualTo(RecoveryStatus.CONSIDER_DELOAD);
        assertThat(res.fatigueClass()).isEqualTo(FatigueClass.ACCUMULATED_FATIGUE);
        assertThat(res.trend()).isEqualTo(RecoveryTrend.DECLINING);
        assertThat(res.confidence()).isEqualTo(Confidence.HIGH);
        assertThat(res.action()).isEqualTo(RecommendedAction.CREATE_DELOAD);
        assertThat(res.durationDays()).isEqualTo(7);
        assertThat(res.observations()).extracting(o -> o.code())
                .contains("HIGH_FATIGUE", "LOW_ENERGY", "PERFORMANCE_DROP", "LOAD_SPIKE");
    }
}
