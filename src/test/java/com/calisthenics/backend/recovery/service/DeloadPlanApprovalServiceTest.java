package com.calisthenics.backend.recovery.service;

import com.calisthenics.backend.exercise.Exercise;
import com.calisthenics.backend.exercise.ExerciseRepository;
import com.calisthenics.backend.recovery.dto.*;
import com.calisthenics.backend.recovery.engine.DeloadPlanGenerator;
import com.calisthenics.backend.recovery.entity.TrainingPlanAdjustment;
import com.calisthenics.backend.recovery.exception.RecoveryConflictException;
import com.calisthenics.backend.recovery.repository.RecoveryAssessmentRepository;
import com.calisthenics.backend.recovery.repository.RecoveryMonitoringSessionRepository;
import com.calisthenics.backend.recovery.repository.TrainingPlanAdjustmentRepository;
import com.calisthenics.backend.recovery.type.AdjustmentStatus;
import com.calisthenics.backend.user.User;
import com.calisthenics.backend.user.UserRepository;
import com.calisthenics.backend.workoutplan.entity.WorkoutPlan;
import com.calisthenics.backend.workoutplan.entity.WorkoutPlanDay;
import com.calisthenics.backend.workoutplan.entity.WorkoutPlanExercise;
import com.calisthenics.backend.workoutplan.repository.WorkoutPlanRepository;
import com.calisthenics.backend.workoutplan.service.WorkoutPlanService;
import com.calisthenics.backend.workoutplan.type.WorkoutDayOfWeek;
import com.calisthenics.backend.workoutplan.type.WorkoutSessionType;
import com.calisthenics.backend.workoutplan.type.WorkoutSplitType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.*;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DeloadPlanApprovalServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-04-10T10:00:00Z"), ZoneOffset.UTC);

    @Mock
    private DeloadPlanGenerator deloadPlanGenerator;
    @Mock
    private TrainingPlanAdjustmentRepository adjustmentRepository;
    @Mock
    private RecoveryAssessmentRepository assessmentRepository;
    @Mock
    private RecoveryMonitoringSessionRepository monitoringSessionRepository;
    @Mock
    private WorkoutPlanRepository workoutPlanRepository;
    @Mock
    private WorkoutPlanService workoutPlanService;
    @Mock
    private ExerciseRepository exerciseRepository;
    @Mock
    private UserRepository userRepository;

    private ObjectMapper objectMapper;
    private DeloadPlanApprovalService service;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        service = new DeloadPlanApprovalService(
                deloadPlanGenerator, adjustmentRepository, assessmentRepository, monitoringSessionRepository,
                workoutPlanRepository, workoutPlanService, exerciseRepository, userRepository, objectMapper, FIXED_CLOCK);
    }

    @Test
    void createPreview_persistsPendingAdjustmentWithoutCreatingWorkoutPlan() {
        DeloadPlanPreviewDto generated = samplePreview(null, "PENDING_APPROVAL", null);
        when(deloadPlanGenerator.generate(eq(1L), isNull(), any())).thenReturn(generated);
        when(adjustmentRepository.save(any())).thenAnswer(inv -> {
            TrainingPlanAdjustment a = inv.getArgument(0);
            if (a.getId() == null) a.setId(55L);
            return a;
        });

        DeloadPlanPreviewDto result = service.createPreview(1L, new DeloadRequest(null, null, 7));

        assertThat(result.adjustmentId()).isEqualTo(55L);
        assertThat(result.status()).isEqualTo("PENDING_APPROVAL");
        assertThat(result.newPlanId()).isNull();
        verifyNoInteractions(workoutPlanRepository, workoutPlanService);
    }

    @Test
    void approve_createsNewInactiveDeloadPlanByDefaultAndIsIdempotent() throws Exception {
        DeloadPlanPreviewDto preview = samplePreview(55L, "PENDING_APPROVAL", null);
        TrainingPlanAdjustment adj = TrainingPlanAdjustment.builder()
                .id(55L).userId(1L).sourcePlanId(10L).status(AdjustmentStatus.PENDING_APPROVAL)
                .durationDays(7).volumeTargetPercent(60).intensity("LOW")
                .payloadJson(objectMapper.writeValueAsString(preview))
                .expiresAt(ZonedDateTime.now(FIXED_CLOCK).plusDays(7))
                .build();
        when(adjustmentRepository.findByIdAndUserIdForUpdate(55L, 1L)).thenReturn(Optional.of(adj));

        User user = User.builder().id(1L).email("u@test.com").build();
        Exercise pullUp = Exercise.builder().id(101L).name("Pull-Up").build();
        WorkoutPlan sourcePlan = WorkoutPlan.builder()
                .id(10L).user(user).name("Strength PPL").splitType(WorkoutSplitType.PPL).active(true).build();
        WorkoutPlanDay mon = WorkoutPlanDay.builder()
                .workoutPlan(sourcePlan).dayOfWeek(WorkoutDayOfWeek.MONDAY).sessionType(WorkoutSessionType.PULL)
                .name("Pull Day").displayOrder(1).build();
        mon.getExercises().add(WorkoutPlanExercise.builder()
                .workoutPlanDay(mon).exercise(pullUp).sets(4).reps(8).restSeconds(120).displayOrder(1).build());
        sourcePlan.getDays().add(mon);
        when(workoutPlanRepository.findByIdAndUserId(10L, 1L)).thenReturn(Optional.of(sourcePlan));

        when(workoutPlanRepository.save(any(WorkoutPlan.class))).thenAnswer(inv -> {
            WorkoutPlan p = inv.getArgument(0);
            p.setId(200L);
            return p;
        });

        DeloadPlanPreviewDto first = service.approve(1L, 55L, new ApproveDeloadRequest(false));
        assertThat(first.status()).isEqualTo("APPROVED");
        assertThat(first.newPlanId()).isEqualTo(200L);

        ArgumentCaptor<WorkoutPlan> captor = ArgumentCaptor.forClass(WorkoutPlan.class);
        verify(workoutPlanRepository, times(1)).save(captor.capture());
        WorkoutPlan savedPlan = captor.getValue();
        assertThat(savedPlan.getName()).isEqualTo("Deload \u2013 Strength PPL");
        assertThat(savedPlan.isAiGenerated()).isTrue();
        assertThat(savedPlan.isActive()).isFalse();
        assertThat(savedPlan.getDays()).hasSize(7);
        verify(workoutPlanService, never()).activate(any(), any());

        // Second approve is idempotent: no second WorkoutPlan created
        DeloadPlanPreviewDto second = service.approve(1L, 55L, new ApproveDeloadRequest(false));
        assertThat(second.newPlanId()).isEqualTo(200L);
        verify(workoutPlanRepository, times(1)).save(any());
    }

    @Test
    void approve_withActivateTrueCallsWorkoutPlanServiceActivate() throws Exception {
        DeloadPlanPreviewDto preview = samplePreview(55L, "PENDING_APPROVAL", null);
        TrainingPlanAdjustment adj = TrainingPlanAdjustment.builder()
                .id(55L).userId(1L).sourcePlanId(10L).status(AdjustmentStatus.PENDING_APPROVAL)
                .durationDays(7).volumeTargetPercent(60).intensity("LOW")
                .payloadJson(objectMapper.writeValueAsString(preview))
                .expiresAt(ZonedDateTime.now(FIXED_CLOCK).plusDays(7))
                .build();
        when(adjustmentRepository.findByIdAndUserIdForUpdate(55L, 1L)).thenReturn(Optional.of(adj));
        User user = User.builder().id(1L).email("u@test.com").build();
        WorkoutPlan sourcePlan = WorkoutPlan.builder()
                .id(10L).user(user).name("Base").splitType(WorkoutSplitType.FULL_BODY).active(true).build();
        when(workoutPlanRepository.findByIdAndUserId(10L, 1L)).thenReturn(Optional.of(sourcePlan));
        when(workoutPlanRepository.save(any(WorkoutPlan.class))).thenAnswer(inv -> {
            WorkoutPlan p = inv.getArgument(0);
            p.setId(201L);
            return p;
        });

        service.approve(1L, 55L, new ApproveDeloadRequest(true));

        verify(workoutPlanService).activate(1L, 201L);
    }

    @Test
    void approve_rejectsExpiredOrRejected() throws Exception {
        DeloadPlanPreviewDto preview = samplePreview(55L, "PENDING_APPROVAL", null);
        TrainingPlanAdjustment expired = TrainingPlanAdjustment.builder()
                .id(55L).userId(1L).status(AdjustmentStatus.PENDING_APPROVAL)
                .payloadJson(objectMapper.writeValueAsString(preview))
                .expiresAt(ZonedDateTime.now(FIXED_CLOCK).minusHours(1))
                .build();
        when(adjustmentRepository.findByIdAndUserIdForUpdate(55L, 1L)).thenReturn(Optional.of(expired));

        assertThatThrownBy(() -> service.approve(1L, 55L, new ApproveDeloadRequest(false)))
                .isInstanceOf(RecoveryConflictException.class);
        assertThat(expired.getStatus()).isEqualTo(AdjustmentStatus.EXPIRED);
    }

    @Test
    void reject_marksRejectedWithoutTouchingPlan() throws Exception {
        DeloadPlanPreviewDto preview = samplePreview(55L, "PENDING_APPROVAL", null);
        TrainingPlanAdjustment adj = TrainingPlanAdjustment.builder()
                .id(55L).userId(1L).status(AdjustmentStatus.PENDING_APPROVAL)
                .payloadJson(objectMapper.writeValueAsString(preview))
                .build();
        when(adjustmentRepository.findByIdAndUserIdForUpdate(55L, 1L)).thenReturn(Optional.of(adj));

        DeloadPlanPreviewDto result = service.reject(1L, 55L);
        assertThat(result.status()).isEqualTo("REJECTED");
        verifyNoInteractions(workoutPlanRepository, workoutPlanService);
    }

    private DeloadPlanPreviewDto samplePreview(Long adjId, String status, Long newPlanId) {
        return new DeloadPlanPreviewDto(
                adjId, "DELOAD", status, 10L, "Strength PPL", newPlanId,
                7, 60, "LOW", true, true,
                List.of("Accumulated fatigue detected"),
                new DeloadPlanPreviewDto.Workload(
                        new DeloadPlanPreviewDto.Snapshot(20, 4, null),
                        new DeloadPlanPreviewDto.Snapshot(12, 3, null)),
                List.of(new DeloadPlanPreviewDto.ScheduleDay("MONDAY", "PULL", List.of(
                        new DeloadPlanPreviewDto.ExercisePrescription(101L, "Pull-Up", "STRENGTH",
                                new DeloadPlanPreviewDto.Dose(4, 8, null),
                                new DeloadPlanPreviewDto.Dose(2, 6, null),
                                "Stop 3 reps shy of failure")))),
                List.of(new DeloadPlanPreviewDto.ReturnStep(1, 80, "Ease back in")),
                ZonedDateTime.now(FIXED_CLOCK).plusDays(7)
        );
    }
}
