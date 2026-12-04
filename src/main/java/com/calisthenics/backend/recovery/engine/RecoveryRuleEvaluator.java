package com.calisthenics.backend.recovery.engine;

import com.calisthenics.backend.recovery.engine.model.*;
import com.calisthenics.backend.recovery.type.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Pure rules engine. Inputs: check-ins in the rolling window (normally 7 days), older baseline check-ins
 * (personal baseline, may be empty) and a training summary. No I/O, no clock.
 */
@Component
@RequiredArgsConstructor
public class RecoveryRuleEvaluator {

    static final int MIN_FOR_TREND = 3;
    static final int MIN_FOR_DELOAD = 5;
    static final int MIN_BASELINE = 3;

    private final RecoveryTrendCalculator trends;

    public RuleResult evaluate(List<CheckinData> window, List<CheckinData> baseline, TrainingSummary training) {
        return evaluate(window, baseline, training, MIN_FOR_TREND);
    }

    /** minPoints: check-ins required before anything other than INSUFFICIENT_DATA is reported (3 normally, 2 for short monitoring windows). */
    public RuleResult evaluate(List<CheckinData> window, List<CheckinData> baseline, TrainingSummary training, int minPoints) {
        List<CheckinData> w = window.stream().filter(CheckinData::hasAnySignal)
                .sorted(Comparator.comparing(CheckinData::date)).toList();
        List<CheckinData> base = baseline == null ? List.of()
                : baseline.stream().filter(CheckinData::hasAnySignal).toList();
        TrainingSummary t = training == null ? TrainingSummary.empty() : training;
        int n = w.size();
        Confidence confidence = n < MIN_FOR_TREND ? Confidence.LOW : n < MIN_FOR_DELOAD ? Confidence.LOW
                : n < 7 ? Confidence.MEDIUM : Confidence.HIGH;
        RecoveryTrend trend = trends.trend(w, minPoints);
        List<Observation> obs = new ArrayList<>();

        // ---- Safety override: pain
        int maxPain = w.stream().map(CheckinData::painLevel).filter(Objects::nonNull).mapToInt(i -> i).max().orElse(-1);
        String painArea = w.stream().filter(c -> c.painLevel() != null && c.painLevel() == maxPain)
                .map(CheckinData::painArea).filter(a -> a != null && !a.isBlank()).findFirst().orElse(null);
        if (maxPain >= 5) {
            obs.add(new Observation("PAIN_REPORTED", "Pain level " + maxPain + "/10"
                    + (painArea != null ? " (" + painArea + ")" : "")
                    + " was reported. Rest that area and consider seeing a qualified professional; this is not a diagnosis.",
                    "ALERT"));
            return new RuleResult(RecoveryStatus.PAIN_REQUIRES_ATTENTION, trend, confidence,
                    FatigueClass.POTENTIAL_INJURY, obs, n, RecommendedAction.SEEK_ATTENTION, null, 99);
        }
        boolean mildPain = maxPain >= 3;
        if (maxPain >= 1) {
            obs.add(new Observation("MILD_PAIN", "Mild pain (" + maxPain + "/10)"
                    + (painArea != null ? " in " + painArea : "") + " was noted; stop if it increases.",
                    mildPain ? "WARNING" : "INFO"));
        }

        if (n < minPoints) {
            return insufficient(w, n, obs, mildPain);
        }

        // ---- Signals
        int flags = 0;
        boolean highFatigue = false, lowEnergy = false, highSoreness = false, poorSleep = false,
                fatigueRising = false, perfDrop = false, loadSpike = false, lowMotivation = false;

        OptionalDouble fat = trends.average(w, CheckinData::fatigue);
        if (fat.isPresent() && fat.getAsDouble() >= 4.0) {
            highFatigue = true;
            obs.add(new Observation("HIGH_FATIGUE", String.format(Locale.ROOT,
                    "Average fatigue is %.1f/5 over the last %d check-ins.", fat.getAsDouble(), n), "WARNING"));
        }
        OptionalDouble en = trends.average(w, CheckinData::energy);
        if (en.isPresent() && en.getAsDouble() <= 2.0) {
            lowEnergy = true;
            obs.add(new Observation("LOW_ENERGY", String.format(Locale.ROOT,
                    "Average energy is low (%.1f/5).", en.getAsDouble()), "WARNING"));
        }
        OptionalDouble sore = trends.average(w, CheckinData::soreness);
        if (sore.isPresent() && sore.getAsDouble() >= 4.0) {
            highSoreness = true;
            obs.add(new Observation("HIGH_SORENESS", String.format(Locale.ROOT,
                    "Average soreness is high (%.1f/5).", sore.getAsDouble()), "WARNING"));
        }
        OptionalDouble sleepH = trends.average(w, CheckinData::sleepHours);
        OptionalDouble sleepQ = trends.average(w, CheckinData::sleepQuality);
        long shortNights = w.stream().filter(c -> c.sleepHours() != null && c.sleepHours() < 6.0).count();
        long reportedNights = w.stream().filter(c -> c.sleepHours() != null).count();
        if ((reportedNights >= 2 && sleepH.isPresent() && sleepH.getAsDouble() < 6.0)
                || shortNights >= 3 || (sleepQ.isPresent() && sleepQ.getAsDouble() <= 2.0)) {
            poorSleep = true;
            obs.add(new Observation("POOR_SLEEP", sleepH.isPresent()
                    ? String.format(Locale.ROOT, "Sleep averages %.1f h (%d short nights).", sleepH.getAsDouble(), shortNights)
                    : "Sleep quality is reported as poor.", "WARNING"));
        }
        OptionalDouble mot = trends.average(w, CheckinData::motivation);
        if (mot.isPresent() && mot.getAsDouble() <= 2.0) {
            lowMotivation = true;
            obs.add(new Observation("LOW_MOTIVATION", "Motivation has been low.", "INFO"));
        }
        // fatigue rising: within window, or vs personal baseline
        OptionalDouble fd = trends.halfDelta(w, CheckinData::fatigue);
        OptionalDouble baseFat = trends.average(base, CheckinData::fatigue);
        long baseFatCount = base.stream().filter(c -> c.fatigue() != null).count();
        boolean aboveBaseline = fat.isPresent() && baseFat.isPresent() && baseFatCount >= MIN_BASELINE
                && fat.getAsDouble() - baseFat.getAsDouble() >= 1.0;
        if ((fd.isPresent() && fd.getAsDouble() >= 1.0) || aboveBaseline) {
            fatigueRising = true;
            obs.add(new Observation("FATIGUE_RISING", aboveBaseline
                    ? String.format(Locale.ROOT, "Fatigue is %.1f points above your personal baseline.",
                    fat.getAsDouble() - baseFat.getAsDouble())
                    : "Fatigue has been climbing through the week.", "WARNING"));
        }
        // performance vs personal baseline
        List<TrainingSummary.ExerciseDrop> drops = t.performanceDrops();
        if (!drops.isEmpty()) {
            TrainingSummary.ExerciseDrop worst = drops.stream()
                    .max(Comparator.comparingDouble(TrainingSummary.ExerciseDrop::dropFraction)).get();
            if (drops.size() >= 2 || worst.dropFraction() >= 0.2) {
                perfDrop = true;
                obs.add(new Observation("PERFORMANCE_DROP", String.format(Locale.ROOT,
                        "%s is down %.0f%% versus your personal baseline%s.", worst.exerciseName(),
                        worst.dropFraction() * 100, drops.size() > 1 ? " (and " + (drops.size() - 1) + " more)" : ""),
                        "WARNING"));
            }
        }
        // load
        boolean highFrequency = t.recentSessions() >= 6;
        if (highFrequency || (t.baselineWeeklySets() != null && t.baselineWeeklySets() > 0
                && t.recentSets() > t.baselineWeeklySets() * 1.3)) {
            loadSpike = true;
            obs.add(new Observation("LOAD_SPIKE", highFrequency
                    ? t.recentSessions() + " sessions in 7 days leaves little recovery time."
                    : String.format(Locale.ROOT, "Weekly volume (%d sets) is well above your usual %.0f.",
                    t.recentSets(), t.baselineWeeklySets()), "WARNING"));
        }

        flags = (highFatigue ? 1 : 0) + (lowEnergy ? 1 : 0) + (highSoreness ? 1 : 0) + (poorSleep ? 1 : 0)
                + (fatigueRising ? 1 : 0) + (perfDrop ? 1 : 0) + (loadSpike ? 1 : 0) + (lowMotivation ? 1 : 0);
        if (mildPain) flags++;

        // ---- Status
        long highFatigueDays = w.stream().filter(c -> c.fatigue() != null && c.fatigue() >= 4).count();
        boolean sustained = highFatigueDays >= 3 || perfDrop;
        RecoveryStatus status;
        if (flags == 0) status = RecoveryStatus.NORMAL;
        else if (flags == 1) status = RecoveryStatus.MONITORING;
        else if (flags >= 3 && n >= MIN_FOR_DELOAD && sustained
                && (fatigueRising || highFatigue || trend == RecoveryTrend.DECLINING)) status = RecoveryStatus.CONSIDER_DELOAD;
        else status = RecoveryStatus.RECOVERY_CONCERN;

        // ---- Fatigue class
        FatigueClass fc;
        if (flags == 0) fc = FatigueClass.NONE;
        else if (poorSleep && !loadSpike && !perfDrop && (highFatigue || lowEnergy || fatigueRising)) fc = FatigueClass.INSUFFICIENT_SLEEP;
        else if (highSoreness && !highFatigue && !fatigueRising) fc = FatigueClass.INCOMPLETE_MUSCLE_RECOVERY;
        else if (status == RecoveryStatus.CONSIDER_DELOAD || (sustained && (highFatigue || fatigueRising))) fc = FatigueClass.ACCUMULATED_FATIGUE;
        else if (highSoreness) fc = FatigueClass.INCOMPLETE_MUSCLE_RECOVERY;
        else fc = FatigueClass.TEMPORARY_FATIGUE;

        // ---- Recommendation
        RecommendedAction action;
        Integer days = null;
        switch (status) {
            case NORMAL -> action = RecommendedAction.CONTINUE;
            case MONITORING -> { action = RecommendedAction.MONITOR_FIRST; days = 3; }
            case RECOVERY_CONCERN -> { action = RecommendedAction.MONITOR_FIRST; days = 5; }
            case CONSIDER_DELOAD -> { action = RecommendedAction.CREATE_DELOAD; days = 7; }
            default -> action = RecommendedAction.SEEK_ATTENTION;
        }
        if (status == RecoveryStatus.NORMAL && obs.stream().noneMatch(o -> !"INFO".equals(o.severity())))
            obs.add(new Observation("ALL_CLEAR", "Recent check-ins look consistent with normal recovery.", "INFO"));
        return new RuleResult(status, trend, confidence, fc, obs, n, action, days, flags);
    }

    private RuleResult insufficient(List<CheckinData> w, int n, List<Observation> obs, boolean mildPain) {
        obs.add(new Observation("INSUFFICIENT_DATA", n == 0
                ? "No recovery check-ins in the last 7 days, so there is nothing to assess yet."
                : "Only " + n + " check-in(s) in the last 7 days; at least 3 are needed for a reliable assessment.", "INFO"));
        OptionalDouble fat = trends.average(w, CheckinData::fatigue);
        boolean tired = (fat.isPresent() && fat.getAsDouble() >= 4.0) || mildPain;
        FatigueClass fc = tired ? FatigueClass.TEMPORARY_FATIGUE : FatigueClass.NONE;
        RecoveryStatus status = tired ? RecoveryStatus.MONITORING : RecoveryStatus.NORMAL;
        // never CONSIDER_DELOAD; never invent trend
        return new RuleResult(status, RecoveryTrend.INSUFFICIENT_DATA, Confidence.LOW, fc, obs, n,
                tired ? RecommendedAction.MONITOR_FIRST : RecommendedAction.CONTINUE, tired ? 3 : null, tired ? 1 : 0);
    }
}
