package com.calisthenics.backend.recovery.engine;

import com.calisthenics.backend.recovery.dto.ObservationDto;
import com.calisthenics.backend.recovery.dto.RecommendationDto;
import com.calisthenics.backend.recovery.dto.RecoveryAssessmentDto;
import com.calisthenics.backend.recovery.engine.model.CheckinData;
import com.calisthenics.backend.recovery.engine.model.RuleResult;
import com.calisthenics.backend.recovery.entity.UserRecoveryCheckin;
import com.calisthenics.backend.recovery.repository.UserRecoveryCheckinRepository;
import com.calisthenics.backend.recovery.type.RecommendedAction;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

@Service
@RequiredArgsConstructor
public class DefaultRecoveryAnalysisEngine implements RecoveryAnalysisEngine {

    public static final int WINDOW_DAYS = 7;
    public static final int BASELINE_DAYS = 28;

    private final UserRecoveryCheckinRepository checkins;
    private final TrainingLoadCalculator trainingLoad;
    private final RecoveryRuleEvaluator rules;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public RecoveryAssessmentDto assess(Long userId, LocalDate asOf, Long sessionId) {
        LocalDate effectiveAsOf = asOf != null ? asOf : LocalDate.now(clock);
        LocalDate winStart = effectiveAsOf.minusDays(WINDOW_DAYS - 1L);
        List<CheckinData> window = load(userId, winStart, effectiveAsOf);
        List<CheckinData> baseline = load(userId, winStart.minusDays(BASELINE_DAYS), winStart.minusDays(1));
        RuleResult r = rules.evaluate(window, baseline, trainingLoad.load(userId, effectiveAsOf));
        return toDto(r, sessionId);
    }

    List<CheckinData> load(Long userId, LocalDate from, LocalDate to) {
        return toData(checkins.findByUserIdAndCheckinDateBetweenOrderByCheckinDateAsc(userId, from, to));
    }

    static List<CheckinData> toData(List<UserRecoveryCheckin> list) {
        return list.stream().map(c -> new CheckinData(c.getCheckinDate(), c.getEnergy(), c.getFatigue(),
                c.getSleepHours() == null ? null : c.getSleepHours().doubleValue(), c.getSleepQuality(),
                c.getSoreness(), c.getMotivation(), c.getPainLevel(), c.getPainArea())).toList();
    }

    static RecoveryAssessmentDto toDto(RuleResult r, Long sessionId) {
        return new RecoveryAssessmentDto(null, r.status(), r.trend(), r.confidence(), r.fatigueClass(),
                r.observations().stream().map(o -> new ObservationDto(o.code(), o.text(), o.severity())).toList(),
                r.dataPoints(),
                new RecommendationDto(r.action(), r.durationDays(), r.action() != RecommendedAction.CONTINUE),
                null, sessionId);
    }
}
