package com.calisthenics.backend.recovery.service;

import com.calisthenics.backend.recovery.dto.*;
import com.calisthenics.backend.recovery.engine.TrainingLoadCalculator;
import com.calisthenics.backend.recovery.entity.RecoveryMonitoringSession;
import com.calisthenics.backend.recovery.entity.UserRecoveryCheckin;
import com.calisthenics.backend.recovery.exception.RecoveryValidationException;
import com.calisthenics.backend.recovery.repository.RecoveryMonitoringSessionRepository;
import com.calisthenics.backend.recovery.repository.UserRecoveryCheckinRepository;
import com.calisthenics.backend.recovery.type.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RecoveryCheckinServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-04-10T10:00:00Z"), ZoneOffset.UTC);
    private static final LocalDate TODAY = LocalDate.of(2026, 4, 10);

    @Mock
    private UserRecoveryCheckinRepository checkinRepository;
    @Mock
    private RecoveryMonitoringSessionRepository monitoringSessionRepository;
    @Mock
    private RecoveryAssessmentService assessmentService;
    @Mock
    private TrainingLoadCalculator trainingLoadCalculator;

    private RecoveryCheckinService service;

    @BeforeEach
    void setUp() {
        service = new RecoveryCheckinService(
                checkinRepository, monitoringSessionRepository, assessmentService, trainingLoadCalculator, FIXED_CLOCK);
    }

    @Test
    void upsertCheckin_createsNewAndLinksActiveSession() {
        RecoveryMonitoringSession active = RecoveryMonitoringSession.builder()
                .id(42L).userId(1L).status(MonitoringStatus.ACTIVE)
                .startDate(TODAY.minusDays(1)).endDate(TODAY.plusDays(2)).durationDays(4).build();
        when(monitoringSessionRepository.findFirstByUserIdAndStatus(1L, MonitoringStatus.ACTIVE))
                .thenReturn(Optional.of(active));
        when(checkinRepository.findByUserIdAndCheckinDate(1L, TODAY)).thenReturn(Optional.empty());
        when(checkinRepository.saveAndFlush(any())).thenAnswer(inv -> {
            UserRecoveryCheckin c = inv.getArgument(0);
            c.setId(99L);
            return c;
        });
        RecoveryAssessmentDto assessment = sampleAssessment(42L);
        when(assessmentService.assessAndPersist(1L, 42L)).thenReturn(assessment);

        CheckinRequest req = new CheckinRequest(null, 3, 4, new BigDecimal("6.5"), null, 3, null, null, null, "feeling heavy");
        CheckinUpsertResponse resp = service.upsertCheckin(1L, req, CheckinSource.MANUAL);

        assertThat(resp.checkin().id()).isEqualTo(99L);
        assertThat(resp.checkin().checkinDate()).isEqualTo(TODAY);
        assertThat(resp.checkin().sessionId()).isEqualTo(42L);
        assertThat(resp.checkin().sleepQuality()).isNull(); // never defaulted
        assertThat(resp.assessment()).isSameAs(assessment);
    }

    @Test
    void upsertCheckin_aiChatPartialUpdatePreservesExistingFields() {
        UserRecoveryCheckin existing = UserRecoveryCheckin.builder()
                .id(10L).userId(1L).checkinDate(TODAY)
                .energy(4).fatigue(2).sleepHours(new BigDecimal("8.0")).soreness(2)
                .source(CheckinSource.MANUAL).build();
        when(monitoringSessionRepository.findFirstByUserIdAndStatus(1L, MonitoringStatus.ACTIVE))
                .thenReturn(Optional.empty());
        when(checkinRepository.findByUserIdAndCheckinDate(1L, TODAY)).thenReturn(Optional.of(existing));
        when(checkinRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(assessmentService.assessAndPersist(1L, null)).thenReturn(sampleAssessment(null));

        // AI chat only extracted fatigue=4
        CheckinRequest chatReq = new CheckinRequest(null, null, 4, null, null, null, null, null, null, null);
        CheckinUpsertResponse resp = service.upsertCheckin(1L, chatReq, CheckinSource.AI_CHAT);

        assertThat(resp.checkin().fatigue()).isEqualTo(4);
        assertThat(resp.checkin().energy()).isEqualTo(4); // preserved
        assertThat(resp.checkin().sleepHours()).isEqualByComparingTo("8.0"); // preserved
        assertThat(resp.checkin().source()).isEqualTo(CheckinSource.MANUAL); // manual source kept
    }

    @Test
    void upsertCheckin_rejectsEmptyOrInvalidDates() {
        CheckinRequest empty = new CheckinRequest(null, null, null, null, null, null, null, null, null, "   ");
        assertThatThrownBy(() -> service.upsertCheckin(1L, empty, CheckinSource.MANUAL))
                .isInstanceOf(RecoveryValidationException.class);

        CheckinRequest future = new CheckinRequest(TODAY.plusDays(1), 3, null, null, null, null, null, null, null, null);
        assertThatThrownBy(() -> service.upsertCheckin(1L, future, CheckinSource.MANUAL))
                .isInstanceOf(RecoveryValidationException.class);

        CheckinRequest tooOld = new CheckinRequest(TODAY.minusDays(31), 3, null, null, null, null, null, null, null, null);
        assertThatThrownBy(() -> service.upsertCheckin(1L, tooOld, CheckinSource.MANUAL))
                .isInstanceOf(RecoveryValidationException.class);
    }

    @Test
    void getTrend_omitsMissingDaysAndClampsWindow() {
        LocalDate d1 = TODAY.minusDays(2);
        LocalDate d2 = TODAY;
        UserRecoveryCheckin c1 = UserRecoveryCheckin.builder()
                .userId(1L).checkinDate(d1).energy(3).fatigue(4).sleepHours(new BigDecimal("6.0")).soreness(3).build();
        when(checkinRepository.findByUserIdAndCheckinDateBetweenOrderByCheckinDateAsc(1L, TODAY.minusDays(6), TODAY))
                .thenReturn(List.of(c1));
        when(trainingLoadCalculator.dailySets(1L, TODAY.minusDays(6), TODAY))
                .thenReturn(Map.of(d2, 16));

        // days=3 gets clamped to 7
        List<TrendPointDto> points = service.getTrend(1L, 3);

        assertThat(points).hasSize(2);
        assertThat(points.get(0).date()).isEqualTo(d1);
        assertThat(points.get(0).energy()).isEqualTo(3);
        assertThat(points.get(0).trainingLoad()).isNull();
        assertThat(points.get(1).date()).isEqualTo(d2);
        assertThat(points.get(1).energy()).isNull();
        assertThat(points.get(1).trainingLoad()).isEqualTo(16.0);
    }

    @Test
    void getCheckins_clampsDaysTo90() {
        when(checkinRepository.findByUserIdAndCheckinDateBetweenOrderByCheckinDateAsc(
                eq(1L), eq(TODAY.minusDays(89)), eq(TODAY))).thenReturn(List.of());

        service.getCheckins(1L, 365);

        verify(checkinRepository).findByUserIdAndCheckinDateBetweenOrderByCheckinDateAsc(
                1L, TODAY.minusDays(89), TODAY);
    }

    private RecoveryAssessmentDto sampleAssessment(Long sessionId) {
        return new RecoveryAssessmentDto(1L, RecoveryStatus.NORMAL, RecoveryTrend.STABLE, Confidence.LOW,
                FatigueClass.NONE, List.of(), 1,
                new RecommendationDto(RecommendedAction.CONTINUE, null, false),
                ZonedDateTime.now(FIXED_CLOCK), sessionId);
    }
}
