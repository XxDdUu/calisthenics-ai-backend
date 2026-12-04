package com.calisthenics.backend.recovery.engine;

import com.calisthenics.backend.recovery.engine.model.CheckinData;
import com.calisthenics.backend.recovery.type.RecoveryTrend;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.OptionalDouble;
import java.util.function.Function;

/** Pure, deterministic trend maths over check-ins. Only reported values are used. */
@Component
public class RecoveryTrendCalculator {

    /** Minimum wellness delta (1-5 scale) between halves to call a trend. */
    static final double TREND_THRESHOLD = 0.4;

    /** Wellness 1(worst)..5(best) from the reported energy/fatigue/soreness/motivation; empty when none reported. */
    public OptionalDouble wellness(CheckinData c) {
        double sum = 0;
        int n = 0;
        if (c.energy() != null) { sum += c.energy(); n++; }
        if (c.fatigue() != null) { sum += 6 - c.fatigue(); n++; }
        if (c.soreness() != null) { sum += 6 - c.soreness(); n++; }
        if (c.motivation() != null) { sum += c.motivation(); n++; }
        return n == 0 ? OptionalDouble.empty() : OptionalDouble.of(sum / n);
    }

    /** Compare mean wellness of the earlier half vs later half (middle check-in ignored when odd). */
    public RecoveryTrend trend(List<CheckinData> checkins, int minPoints) {
        List<Double> w = checkins.stream()
                .sorted(Comparator.comparing(CheckinData::date))
                .map(this::wellness).filter(OptionalDouble::isPresent).map(OptionalDouble::getAsDouble).toList();
        if (w.size() < Math.max(2, minPoints)) return RecoveryTrend.INSUFFICIENT_DATA;
        int half = w.size() / 2;
        double early = w.subList(0, half).stream().mapToDouble(d -> d).average().orElse(0);
        double late = w.subList(w.size() - half, w.size()).stream().mapToDouble(d -> d).average().orElse(0);
        double diff = late - early;
        if (diff >= TREND_THRESHOLD) return RecoveryTrend.IMPROVING;
        if (diff <= -TREND_THRESHOLD) return RecoveryTrend.DECLINING;
        return RecoveryTrend.STABLE;
    }

    public OptionalDouble average(List<CheckinData> list, Function<CheckinData, Number> f) {
        return list.stream().map(f).filter(v -> v != null).mapToDouble(Number::doubleValue).average();
    }

    /** later-half mean minus earlier-half mean of a metric; empty if fewer than 2 reported values. */
    public OptionalDouble halfDelta(List<CheckinData> list, Function<CheckinData, Number> f) {
        List<Double> v = list.stream().sorted(Comparator.comparing(CheckinData::date)).map(f)
                .filter(x -> x != null).map(Number::doubleValue).toList();
        if (v.size() < 2) return OptionalDouble.empty();
        int half = v.size() / 2;
        double early = v.subList(0, half).stream().mapToDouble(d -> d).average().orElse(0);
        double late = v.subList(v.size() - half, v.size()).stream().mapToDouble(d -> d).average().orElse(0);
        return OptionalDouble.of(late - early);
    }
}
