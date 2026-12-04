package com.calisthenics.backend.recovery.engine;

import com.calisthenics.backend.recovery.dto.*;
import com.calisthenics.backend.recovery.engine.model.CheckinData;
import com.calisthenics.backend.recovery.engine.model.Observation;
import com.calisthenics.backend.recovery.engine.model.RuleResult;
import com.calisthenics.backend.recovery.engine.model.TrainingSummary;
import com.calisthenics.backend.recovery.repository.UserRecoveryCheckinRepository;
import com.calisthenics.backend.recovery.type.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Workflow A: at the end of a 3-5 day monitoring window decide CONTINUE / REDUCE_WORKLOAD / CREATE_DELOAD
 * (SEEK_ATTENTION when pain was reported). Never touches any plan; the result is only a recommendation.
 */
@Component
@RequiredArgsConstructor
public class MonitoringOutcomeEvaluator {

    static final int MIN_CHECKINS = 2;

    private final RecoveryRuleEvaluator rules;
    private final RecoveryTrendCalculator trends;
    private final UserRecoveryCheckinRepository checkinRepo;
    private final TrainingLoadCalculator trainingLoad;
    private final Clock clock;

    public record Outcome(RecommendedAction action, RecoveryTrend trend, Confidence confidence,
                          RuleResult windowResult, List<Observation> observations) {}

    /** Pure decision. window = check-ins from the monitoring period. */
    public Outcome evaluate(List<CheckinData> window, List<CheckinData> baseline, TrainingSummary training) {
        RuleResult r = rules.evaluate(window, baseline, training, MIN_CHECKINS);
        List<Observation> obs = new ArrayList<>(r.observations());
        if (r.status() == RecoveryStatus.PAIN_REQUIRES_ATTENTION) {
            return new Outcome(RecommendedAction.SEEK_ATTENTION, r.trend(), r.confidence(), r, obs);
        }
        int n = r.dataPoints();
        if (n < MIN_CHECKINS || r.trend() == RecoveryTrend.INSUFFICIENT_DATA) {
            obs.add(new Observation("MONITORING_INSUFFICIENT", "Too few check-ins during monitoring to judge the outcome; plan stays unchanged.", "INFO"));
            return new Outcome(RecommendedAction.CONTINUE, RecoveryTrend.INSUFFICIENT_DATA, Confidence.LOW, r, obs);
        }
        int f = r.flagCount();
        RecommendedAction a;
        switch (r.trend()) {
            case DECLINING -> a = (f >= 2 && n >= 3) ? RecommendedAction.CREATE_DELOAD : RecommendedAction.REDUCE_WORKLOAD;
            case STABLE -> a = (f >= 3 && n >= 3) ? RecommendedAction.CREATE_DELOAD
                    : f >= 1 ? RecommendedAction.REDUCE_WORKLOAD : RecommendedAction.CONTINUE;
            default -> a = f >= 3 ? RecommendedAction.REDUCE_WORKLOAD : RecommendedAction.CONTINUE;
        }
        String text = switch (r.trend()) {
            case IMPROVING -> "Recovery improved during monitoring.";
            case DECLINING -> "Recovery got worse during monitoring.";
            default -> "Recovery stayed about the same during monitoring.";
        };
        obs.add(new Observation("MONITORING_OUTCOME_" + r.trend(), text, a == RecommendedAction.CONTINUE ? "INFO" : "WARNING"));
        // Confidence: capped by how many check-ins we really have.
        Confidence c = n >= 5 ? Confidence.HIGH : n >= 3 ? Confidence.MEDIUM : Confidence.LOW;
        return new Outcome(a, r.trend(), c, r, obs);
    }

    /** Final assessment for a monitoring session spanning [startDate, endDate]. Not persisted here. */
    @Transactional(readOnly = true)
    public RecoveryAssessmentDto evaluateSession(Long userId, Long sessionId, LocalDate startDate, LocalDate endDate) {
        LocalDate effectiveEnd = endDate != null ? endDate : LocalDate.now(clock);
        LocalDate effectiveStart = startDate != null ? startDate : effectiveEnd.minusDays(4);
        List<CheckinData> window = DefaultRecoveryAnalysisEngine.toData(
                checkinRepo.findByUserIdAndCheckinDateBetweenOrderByCheckinDateAsc(userId, effectiveStart, effectiveEnd));
        List<CheckinData> base = DefaultRecoveryAnalysisEngine.toData(
                checkinRepo.findByUserIdAndCheckinDateBetweenOrderByCheckinDateAsc(userId, effectiveStart.minusDays(28), effectiveStart.minusDays(1)));
        Outcome o = evaluate(window, base, trainingLoad.load(userId, effectiveEnd));
        RuleResult r = o.windowResult();
        Integer recDays = switch (o.action()) {
            case CREATE_DELOAD -> 7;
            case REDUCE_WORKLOAD -> 5;
            default -> null;
        };
        RecommendationDto rec = new RecommendationDto(o.action(), recDays, o.action() != RecommendedAction.CONTINUE);
        return new RecoveryAssessmentDto(null, r.status(), o.trend(), o.confidence(), r.fatigueClass(),
                o.observations().stream().map(x -> new ObservationDto(x.code(), x.text(), x.severity())).toList(),
                r.dataPoints(), rec, null, sessionId);
    }
}
