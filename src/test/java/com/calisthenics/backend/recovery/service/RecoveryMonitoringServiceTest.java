package com.calisthenics.backend.recovery.service;

import com.calisthenics.backend.recovery.dto.*;
import com.calisthenics.backend.recovery.engine.MonitoringOutcomeEvaluator;
import com.calisthenics.backend.recovery.entity.RecoveryMonitoringSession;
import com.calisthenics.backend.recovery.exception.RecoveryConflictException;
import com.calisthenics.backend.recovery.exception.RecoveryNotFoundException;
import com.calisthenics.backend.recovery.repository.RecoveryMonitoringSessionRepository;
import com.calisthenics.backend.recovery.repository.UserRecoveryCheckinRepository;
import com.calisthenics.backend.recovery.type.*;
import com.calisthenics.backend.workoutplan.entity.WorkoutPlan;
import com.calisthenics.backend.workoutplan.repository.WorkoutPlanRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.*;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RecoveryMonitoringServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-04-10T10:00:00Z"), ZoneOffset.UTC);
    private static final LocalDate TODAY = LocalDate.of(2026, 4, 10);

    @Mock
    private RecoveryMonitoringSessionRepository monitoringSessionRepository;
    @Mock
    private UserRecoveryCheckinRepository checkinRepository;
    @Mock
    private WorkoutPlanRepository workoutPlanRepository;
    @Mock
    private RecoveryAssessmentService assessmentService;
    @Mock
    private MonitoringOutcomeEvaluator outcomeEvaluator;

    private RecoveryMonitoringService service;

    @BeforeEach
    void setUp() {
        service = new RecoveryMonitoringService(
                monitoringSessionRepository, checkinRepository, workoutPlanRepository,
                assessmentService, outcomeEvaluator, FIXED_CLOCK);
    }

    @Test
    void startMonitoring_createsSessionAndSnapshotsPlanWithoutModifyingIt() {
        when(monitoringSessionRepository.findFirstByUserIdAndStatus(1L, MonitoringStatus.ACTIVE))
                .thenReturn(Optional.empty());
        WorkoutPlan activePlan = WorkoutPlan.builder().id(77L).name("PPL").active(true).build();
        when(workoutPlanRepository.findFirstByUserIdAndActiveTrueOrderByUpdatedAtDesc(1L))
                .thenReturn(Optional.of(activePlan));
        when(monitoringSessionRepository.save(any())).thenAnswer(inv -> {
            RecoveryMonitoringSession s = inv.getArgument(0);
            if (s.getId() == null) s.setId(5L);
            return s;
        });
        RecoveryAssessmentDto baseline = new RecoveryAssessmentDto(100L, RecoveryStatus.MONITORING,
                RecoveryTrend.INSUFFICIENT_DATA, Confidence.LOW, FatigueClass.TEMPORARY_FATIGUE, List.of(), 1,
                new RecommendationDto(RecommendedAction.MONITOR_FIRST, 4, true), ZonedDateTime.now(FIXED_CLOCK), 5L);
        when(assessmentService.assessAndPersist(1L, 5L)).thenReturn(baseline);
        when(checkinRepository.countByUserIdAndCheckinDateBetween(1L, TODAY, TODAY.plusDays(3))).thenReturn(1L);

        RecoveryMonitoringService.StartResult result = service.startMonitoring(1L, new MonitoringStartRequest(4, null));

        assertThat(result.created()).isTrue();
        assertThat(result.session().id()).isEqualTo(5L);
        assertThat(result.session().planId()).isEqualTo(77L);
        assertThat(result.session().planUnchanged()).isTrue();
        assertThat(result.session().startDate()).isEqualTo(TODAY);
        assertThat(result.session().endDate()).isEqualTo(TODAY.plusDays(3));
        verify(workoutPlanRepository, never()).save(any());
    }

    @Test
    void startMonitoring_idempotentWhenActiveExists() {
        RecoveryMonitoringSession existing = RecoveryMonitoringSession.builder()
                .id(5L).userId(1L).status(MonitoringStatus.ACTIVE).durationDays(4)
                .startDate(TODAY.minusDays(1)).endDate(TODAY.plusDays(2)).planId(77L).build();
        when(monitoringSessionRepository.findFirstByUserIdAndStatus(1L, MonitoringStatus.ACTIVE))
                .thenReturn(Optional.of(existing));
        when(checkinRepository.countByUserIdAndCheckinDateBetween(1L, existing.getStartDate(), existing.getEndDate()))
                .thenReturn(2L);

        RecoveryMonitoringService.StartResult result = service.startMonitoring(1L, new MonitoringStartRequest(3, null));

        assertThat(result.created()).isFalse();
        assertThat(result.session().id()).isEqualTo(5L);
        verify(monitoringSessionRepository, never()).save(any());
    }

    @Test
    void getCurrentMonitoring_throwsNotFoundWhenNoneActive() {
        when(monitoringSessionRepository.findFirstByUserIdAndStatus(1L, MonitoringStatus.ACTIVE))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getCurrentMonitoring(1L))
                .isInstanceOf(RecoveryNotFoundException.class);
    }

    @Test
    void completeMonitoring_evaluatesAndCompletesWithoutTouchingPlan() {
        RecoveryMonitoringSession active = RecoveryMonitoringSession.builder()
                .id(5L).userId(1L).status(MonitoringStatus.ACTIVE).durationDays(4)
                .startDate(TODAY.minusDays(3)).endDate(TODAY).planId(77L).build();
        when(monitoringSessionRepository.findByIdAndUserIdForUpdate(5L, 1L)).thenReturn(Optional.of(active));
        RecoveryAssessmentDto evaluated = new RecoveryAssessmentDto(null, RecoveryStatus.CONSIDER_DELOAD,
                RecoveryTrend.DECLINING, Confidence.MEDIUM, FatigueClass.ACCUMULATED_FATIGUE, List.of(), 4,
                new RecommendationDto(RecommendedAction.CREATE_DELOAD, 7, true), null, 5L);
        RecoveryAssessmentDto persisted = evaluated.withPersisted(200L, ZonedDateTime.now(FIXED_CLOCK), 5L);
        when(outcomeEvaluator.evaluateSession(1L, 5L, active.getStartDate(), active.getEndDate())).thenReturn(evaluated);
        when(assessmentService.persistAssessment(1L, evaluated, AssessmentSource.RULES)).thenReturn(persisted);
        when(monitoringSessionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(checkinRepository.countByUserIdAndCheckinDateBetween(1L, active.getStartDate(), active.getEndDate()))
                .thenReturn(4L);

        MonitoringSessionDto dto = service.completeMonitoring(1L, 5L);

        assertThat(dto.status()).isEqualTo("COMPLETED");
        assertThat(dto.finalRecommendation().action()).isEqualTo(RecommendedAction.CREATE_DELOAD);
        assertThat(dto.planUnchanged()).isTrue();
        verifyNoInteractions(workoutPlanRepository);
    }

    @Test
    void completeMonitoring_rejectsCancelledSession() {
        RecoveryMonitoringSession cancelled = RecoveryMonitoringSession.builder()
                .id(5L).userId(1L).status(MonitoringStatus.CANCELLED).build();
        when(monitoringSessionRepository.findByIdAndUserIdForUpdate(5L, 1L)).thenReturn(Optional.of(cancelled));

        assertThatThrownBy(() -> service.completeMonitoring(1L, 5L))
                .isInstanceOf(RecoveryConflictException.class);
    }

    @Test
    void autoCompleteExpiredSessions_respectsSchedulerFlag() {
        ReflectionTestUtils.setField(service, "schedulerEnabled", false);
        service.autoCompleteExpiredSessions();
        verifyNoInteractions(monitoringSessionRepository);
    }
}
