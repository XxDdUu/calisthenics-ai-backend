package com.calisthenics.backend.recovery.engine;

import com.calisthenics.backend.recovery.dto.RecoveryAssessmentDto;
import com.calisthenics.backend.recovery.engine.model.CheckinData;
import com.calisthenics.backend.recovery.engine.model.TrainingSummary;
import com.calisthenics.backend.recovery.entity.UserRecoveryCheckin;
import com.calisthenics.backend.recovery.repository.UserRecoveryCheckinRepository;
import com.calisthenics.backend.recovery.type.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MonitoringOutcomeEvaluatorTest {

    @Mock
    private UserRecoveryCheckinRepository checkinRepo;

    @Mock
    private TrainingLoadCalculator trainingLoad;

    private MonitoringOutcomeEvaluator evaluator;
    private final Clock fixedClock = Clock.fixed(Instant.parse("2026-04-10T10:00:00Z"), ZoneOffset.UTC);
    private final LocalDate d = LocalDate.of(2026, 4, 10);

    @BeforeEach
    void setUp() {
        RecoveryTrendCalculator trends = new RecoveryTrendCalculator();
        RecoveryRuleEvaluator rules = new RecoveryRuleEvaluator(trends);
        evaluator = new MonitoringOutcomeEvaluator(rules, trends, checkinRepo, trainingLoad, fixedClock);
    }

    @Test
    void decliningWindowWithMultipleFlagsRecommendsCreateDeload() {
        List<CheckinData> window = List.of(
                new CheckinData(d.minusDays(3), 3, 3, 7.0, 3, 3, 3, null, null),
                new CheckinData(d.minusDays(2), 2, 4, 6.5, 3, 4, 2, null, null),
                new CheckinData(d.minusDays(1), 2, 5, 6.0, 2, 4, 2, null, null),
                new CheckinData(d, 1, 5, 5.5, 2, 5, 1, null, null)
        );
        var outcome = evaluator.evaluate(window, List.of(), TrainingSummary.empty());

        assertThat(outcome.action()).isEqualTo(RecommendedAction.CREATE_DELOAD);
        assertThat(outcome.trend()).isEqualTo(RecoveryTrend.DECLINING);
        assertThat(outcome.confidence()).isEqualTo(Confidence.MEDIUM);
    }

    @Test
    void improvingWindowRecommendsContinue() {
        List<CheckinData> window = List.of(
                new CheckinData(d.minusDays(3), 2, 4, 6.5, 3, 3, 3, null, null),
                new CheckinData(d.minusDays(2), 3, 3, 7.5, 4, 3, 3, null, null),
                new CheckinData(d.minusDays(1), 4, 2, 8.0, 4, 2, 4, null, null),
                new CheckinData(d, 5, 1, 8.5, 5, 1, 5, null, null)
        );
        var outcome = evaluator.evaluate(window, List.of(), TrainingSummary.empty());

        assertThat(outcome.action()).isEqualTo(RecommendedAction.CONTINUE);
        assertThat(outcome.trend()).isEqualTo(RecoveryTrend.IMPROVING);
    }

    @Test
    void painDuringMonitoringOverridesToSeekAttention() {
        List<CheckinData> window = List.of(
                new CheckinData(d.minusDays(1), 4, 2, 8.0, 4, 2, 4, 7, "elbow"),
                new CheckinData(d, 4, 2, 8.0, 4, 2, 4, 2, "elbow")
        );
        var outcome = evaluator.evaluate(window, List.of(), TrainingSummary.empty());

        assertThat(outcome.action()).isEqualTo(RecommendedAction.SEEK_ATTENTION);
        assertThat(outcome.windowResult().status()).isEqualTo(RecoveryStatus.PAIN_REQUIRES_ATTENTION);
    }

    @Test
    void evaluateSessionUsesInjectedClockWhenEndDateNull() {
        UserRecoveryCheckin c1 = UserRecoveryCheckin.builder()
                .userId(1L).checkinDate(d.minusDays(2)).energy(4).fatigue(2).soreness(2).build();
        UserRecoveryCheckin c2 = UserRecoveryCheckin.builder()
                .userId(1L).checkinDate(d).energy(5).fatigue(1).soreness(1).build();

        when(checkinRepo.findByUserIdAndCheckinDateBetweenOrderByCheckinDateAsc(1L, d.minusDays(4), d))
                .thenReturn(List.of(c1, c2));
        when(checkinRepo.findByUserIdAndCheckinDateBetweenOrderByCheckinDateAsc(eq(1L), eq(d.minusDays(32)), eq(d.minusDays(5))))
                .thenReturn(List.of());
        when(trainingLoad.load(1L, d)).thenReturn(TrainingSummary.empty());

        RecoveryAssessmentDto dto = evaluator.evaluateSession(1L, 99L, null, null);

        assertThat(dto.sessionId()).isEqualTo(99L);
        assertThat(dto.recommendation().action()).isEqualTo(RecommendedAction.CONTINUE);
        assertThat(dto.recommendation().requiresConfirmation()).isFalse();
    }
}
