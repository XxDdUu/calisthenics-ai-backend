package com.calisthenics.backend.recovery.engine;

import com.calisthenics.backend.recovery.engine.model.ExercisePerformancePoint;
import com.calisthenics.backend.recovery.engine.model.TrainingSummary;
import com.calisthenics.backend.workout.WorkoutSession;
import com.calisthenics.backend.workout.WorkoutSessionExercise;
import com.calisthenics.backend.workout.WorkoutSessionRepository;
import com.calisthenics.backend.workout.WorkoutSessionSet;
import com.calisthenics.backend.workout.WorkoutSessionStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/**
 * Derives training frequency/volume and exercise-specific performance drops from completed workout sessions.
 * Read-only on workout repositories. {@link #summarize} is pure and unit-tested.
 */
@Component
@RequiredArgsConstructor
public class TrainingLoadCalculator {

    public static final int RECENT_DAYS = 7;
    public static final int BASELINE_DAYS = 28;
    static final double MIN_DROP = 0.15;

    private final WorkoutSessionRepository sessions;

    /** One completed session reduced to plain data. */
    public record SessionData(LocalDate date, int completedSets, List<ExercisePerformancePoint> performances) {}

    @Transactional(readOnly = true)
    public TrainingSummary load(Long userId, LocalDate asOf) {
        LocalDate from = asOf.minusDays(RECENT_DAYS + BASELINE_DAYS - 1L);
        List<SessionData> data = sessions
                .findCompletedSessionsBetweenDates(userId, WorkoutSessionStatus.COMPLETED, from, asOf)
                .stream().map(this::toData).toList();
        return summarize(data, asOf);
    }

    /** Weekly sets per ISO day for charting; only days with sessions are present. */
    @Transactional(readOnly = true)
    public Map<LocalDate, Integer> dailySets(Long userId, LocalDate from, LocalDate to) {
        Map<LocalDate, Integer> m = new TreeMap<>();
        for (WorkoutSession s : sessions.findCompletedSessionsBetweenDates(userId, WorkoutSessionStatus.COMPLETED, from, to)) {
            m.merge(s.getWorkoutDate(), toData(s).completedSets(), Integer::sum);
        }
        return m;
    }

    SessionData toData(WorkoutSession s) {
        int sets = 0;
        List<ExercisePerformancePoint> pts = new ArrayList<>();
        for (WorkoutSessionExercise e : s.getExercises()) {
            double best = 0;
            for (WorkoutSessionSet st : e.getSets()) {
                if (!st.isCompleted()) continue;
                sets++;
                best = Math.max(best, score(st.getReps(), st.getHoldDurationSeconds(), st.getWeightKg(), st.getAssistanceWeightKg()));
            }
            if (best > 0) {
                String key = e.getExercise() != null ? "id:" + e.getExercise().getId() : "n:" + e.getExerciseNameSnapshot().toLowerCase(Locale.ROOT);
                pts.add(new ExercisePerformancePoint(key, e.getExerciseNameSnapshot(), s.getWorkoutDate(), best));
            }
        }
        return new SessionData(s.getWorkoutDate(), sets, pts);
    }

    static double score(Integer reps, Integer hold, BigDecimal weight, BigDecimal assist) {
        if (hold != null && hold > 0) return hold;
        if (reps == null || reps <= 0) return 0;
        double w = weight == null ? 0 : weight.doubleValue();
        double a = assist == null ? 0 : assist.doubleValue();
        return reps * Math.max(0.5, 1 + (w - a) / 30.0);
    }

    /** Pure aggregation. Recent = 7 days ending asOf; baseline = the 28 days before that. */
    public TrainingSummary summarize(List<SessionData> data, LocalDate asOf) {
        LocalDate recentStart = asOf.minusDays(RECENT_DAYS - 1L);
        LocalDate baseStart = recentStart.minusDays(BASELINE_DAYS);
        List<SessionData> recent = data.stream().filter(s -> s.date() != null && !s.date().isBefore(recentStart) && !s.date().isAfter(asOf)).toList();
        List<SessionData> base = data.stream().filter(s -> s.date() != null && !s.date().isBefore(baseStart) && s.date().isBefore(recentStart)).toList();

        int recentSets = recent.stream().mapToInt(SessionData::completedSets).sum();
        Set<LocalDate> recentDays = new HashSet<>();
        recent.forEach(s -> recentDays.add(s.date()));
        double perSession = recent.isEmpty() ? 0 : (double) recentSets / recent.size();

        Double baseSessions = null, baseSets = null;
        if (base.size() >= 2) {
            double weeks = BASELINE_DAYS / 7.0;
            baseSessions = base.size() / weeks;
            baseSets = base.stream().mapToInt(SessionData::completedSets).sum() / weeks;
        }

        Map<String, List<Double>> baseScores = new HashMap<>();
        Map<String, List<Double>> recentScores = new HashMap<>();
        Map<String, String> names = new HashMap<>();
        base.forEach(s -> s.performances().forEach(p -> {
            baseScores.computeIfAbsent(p.exerciseKey(), k -> new ArrayList<>()).add(p.score());
            names.put(p.exerciseKey(), p.exerciseName());
        }));
        recent.forEach(s -> s.performances().forEach(p ->
                recentScores.computeIfAbsent(p.exerciseKey(), k -> new ArrayList<>()).add(p.score())));
        List<TrainingSummary.ExerciseDrop> drops = new ArrayList<>();
        for (var e : recentScores.entrySet()) {
            List<Double> b = baseScores.get(e.getKey());
            if (b == null || b.size() < 2) continue; // not enough personal history: never invent a baseline
            double baseline = median(b);
            double now = e.getValue().stream().mapToDouble(d -> d).average().orElse(0);
            if (baseline <= 0) continue;
            double drop = 1 - now / baseline;
            if (drop >= MIN_DROP) drops.add(new TrainingSummary.ExerciseDrop(names.get(e.getKey()), drop));
        }
        drops.sort(Comparator.comparingDouble(TrainingSummary.ExerciseDrop::dropFraction).reversed()
                .thenComparing(TrainingSummary.ExerciseDrop::exerciseName));
        return new TrainingSummary(recentDays.size(), recentSets, perSession, baseSessions, baseSets, drops);
    }

    static double median(List<Double> v) {
        List<Double> s = new ArrayList<>(v);
        Collections.sort(s);
        int n = s.size();
        return n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2.0;
    }
}
