package com.calisthenics.backend.recovery.engine;

import com.calisthenics.backend.recovery.engine.model.CheckinData;
import com.calisthenics.backend.recovery.type.RecoveryTrend;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.OptionalDouble;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class RecoveryTrendCalculatorTest {

    private final RecoveryTrendCalculator calc = new RecoveryTrendCalculator();
    private final LocalDate base = LocalDate.of(2026, 4, 1);

    @Test
    void wellnessUsesOnlyReportedMetrics() {
        CheckinData empty = new CheckinData(base, null, null, null, null, null, null, null, null);
        assertThat(calc.wellness(empty)).isEmpty();

        // energy=4, fatigue=2 (6-2=4) -> average 4.0
        CheckinData partial = new CheckinData(base, 4, 2, null, null, null, null, null, null);
        OptionalDouble w = calc.wellness(partial);
        assertThat(w).isPresent();
        assertThat(w.getAsDouble()).isCloseTo(4.0, within(0.001));
    }

    @Test
    void trendReturnsInsufficientDataWhenBelowMinPoints() {
        List<CheckinData> two = List.of(
                new CheckinData(base, 4, 2, 8.0, 4, 2, 4, null, null),
                new CheckinData(base.plusDays(1), 2, 4, 6.0, 2, 4, 2, null, null)
        );
        assertThat(calc.trend(two, 3)).isEqualTo(RecoveryTrend.INSUFFICIENT_DATA);
    }

    @Test
    void trendDetectsDecliningImprovingAndStable() {
        List<CheckinData> declining = List.of(
                new CheckinData(base, 5, 1, 8.0, 5, 1, 5, null, null),
                new CheckinData(base.plusDays(1), 4, 2, 7.5, 4, 2, 4, null, null),
                new CheckinData(base.plusDays(2), 2, 4, 6.0, 2, 4, 2, null, null),
                new CheckinData(base.plusDays(3), 1, 5, 5.5, 1, 5, 1, null, null)
        );
        assertThat(calc.trend(declining, 3)).isEqualTo(RecoveryTrend.DECLINING);

        List<CheckinData> improving = List.of(
                new CheckinData(base, 2, 4, 6.0, 2, 4, 2, null, null),
                new CheckinData(base.plusDays(1), 2, 4, 6.5, 2, 4, 2, null, null),
                new CheckinData(base.plusDays(2), 4, 2, 8.0, 4, 2, 4, null, null),
                new CheckinData(base.plusDays(3), 5, 1, 8.5, 5, 1, 5, null, null)
        );
        assertThat(calc.trend(improving, 3)).isEqualTo(RecoveryTrend.IMPROVING);

        List<CheckinData> stable = List.of(
                new CheckinData(base, 3, 3, 7.0, 3, 3, 3, null, null),
                new CheckinData(base.plusDays(1), 3, 3, 7.0, 3, 3, 3, null, null),
                new CheckinData(base.plusDays(2), 3, 3, 7.0, 3, 3, 3, null, null),
                new CheckinData(base.plusDays(3), 3, 3, 7.0, 3, 3, 3, null, null)
        );
        assertThat(calc.trend(stable, 3)).isEqualTo(RecoveryTrend.STABLE);
    }

    @Test
    void halfDeltaComputesLaterMinusEarlier() {
        List<CheckinData> list = List.of(
                new CheckinData(base.plusDays(2), null, 5, null, null, null, null, null, null),
                new CheckinData(base, null, 2, null, null, null, null, null, null),
                new CheckinData(base.plusDays(3), null, 5, null, null, null, null, null, null),
                new CheckinData(base.plusDays(1), null, 2, null, null, null, null, null, null)
        );
        OptionalDouble delta = calc.halfDelta(list, CheckinData::fatigue);
        assertThat(delta).isPresent();
        assertThat(delta.getAsDouble()).isCloseTo(3.0, within(0.001));
    }
}
