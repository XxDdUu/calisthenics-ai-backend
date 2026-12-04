package com.calisthenics.backend.recovery.engine;

import com.calisthenics.backend.recovery.dto.RecoveryAssessmentDto;
import com.calisthenics.backend.recovery.engine.model.TrainingSummary;
import com.calisthenics.backend.recovery.entity.UserRecoveryCheckin;
import com.calisthenics.backend.recovery.repository.UserRecoveryCheckinRepository;
import com.calisthenics.backend.recovery.type.Confidence;
import com.calisthenics.backend.recovery.type.RecoveryStatus;
import com.calisthenics.backend.recovery.type.RecoveryTrend;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DefaultRecoveryAnalysisEngineTest {

    @Mock
    private UserRecoveryCheckinRepository checkins;

    @Mock
    private TrainingLoadCalculator trainingLoad;

    private DefaultRecoveryAnalysisEngine engine;
    private final Clock fixedClock = Clock.fixed(Instant.parse("2026-04-10T08:00:00Z"), ZoneOffset.UTC);
    private final LocalDate today = LocalDate.of(2026, 4, 10);

    @BeforeEach
    void setUp() {
        RecoveryRuleEvaluator rules = new RecoveryRuleEvaluator(new RecoveryTrendCalculator());
        engine = new DefaultRecoveryAnalysisEngine(checkins, trainingLoad, rules, fixedClock);
    }

    @Test
    void assessUsesClockWhenAsOfIsNullAndRespectsInsufficientData() {
        LocalDate winStart = today.minusDays(6);
        UserRecoveryCheckin c1 = UserRecoveryCheckin.builder()
                .userId(7L).checkinDate(today).energy(3).fatigue(3).soreness(2).build();

        when(checkins.findByUserIdAndCheckinDateBetweenOrderByCheckinDateAsc(7L, winStart, today))
                .thenReturn(List.of(c1));
        when(checkins.findByUserIdAndCheckinDateBetweenOrderByCheckinDateAsc(7L, winStart.minusDays(28), winStart.minusDays(1)))
                .thenReturn(List.of());
        when(trainingLoad.load(7L, today)).thenReturn(TrainingSummary.empty());

        RecoveryAssessmentDto dto = engine.assess(7L, null, 42L);

        assertThat(dto.sessionId()).isEqualTo(42L);
        assertThat(dto.status()).isEqualTo(RecoveryStatus.NORMAL);
        assertThat(dto.trend()).isEqualTo(RecoveryTrend.INSUFFICIENT_DATA);
        assertThat(dto.confidence()).isEqualTo(Confidence.LOW);
        assertThat(dto.dataPoints()).isEqualTo(1);
        verify(trainingLoad).load(7L, today);
    }
}
