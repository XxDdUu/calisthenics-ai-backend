package com.calisthenics.backend.recovery.service;

import com.calisthenics.backend.exercise.Exercise;
import com.calisthenics.backend.exercise.ExerciseRepository;
import com.calisthenics.backend.recovery.dto.ApproveDeloadRequest;
import com.calisthenics.backend.recovery.dto.CompleteReturnRequest;
import com.calisthenics.backend.recovery.dto.DeloadPlanPreviewDto;
import com.calisthenics.backend.recovery.dto.DeloadRequest;
import com.calisthenics.backend.recovery.engine.DeloadPlanGenerator;
import com.calisthenics.backend.recovery.entity.RecoveryMonitoringSession;
import com.calisthenics.backend.recovery.entity.TrainingPlanAdjustment;
import com.calisthenics.backend.recovery.exception.RecoveryConflictException;
import com.calisthenics.backend.recovery.exception.RecoveryNotFoundException;
import com.calisthenics.backend.recovery.repository.RecoveryAssessmentRepository;
import com.calisthenics.backend.recovery.repository.RecoveryMonitoringSessionRepository;
import com.calisthenics.backend.recovery.repository.TrainingPlanAdjustmentRepository;
import com.calisthenics.backend.recovery.type.AdjustmentStatus;
import com.calisthenics.backend.user.User;
import com.calisthenics.backend.user.UserRepository;
import com.calisthenics.backend.workoutplan.entity.WorkoutPlan;
import com.calisthenics.backend.workoutplan.entity.WorkoutPlanDay;
import com.calisthenics.backend.workoutplan.entity.WorkoutPlanExercise;
import com.calisthenics.backend.workoutplan.exception.WorkoutPlanNotFoundException;
import com.calisthenics.backend.workoutplan.repository.WorkoutPlanRepository;
import com.calisthenics.backend.workoutplan.service.WorkoutPlanService;
import com.calisthenics.backend.workoutplan.type.WorkoutDayOfWeek;
import com.calisthenics.backend.workoutplan.type.WorkoutSessionType;
import com.calisthenics.backend.workoutplan.type.WorkoutSplitType;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.ZonedDateTime;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class DeloadPlanApprovalService {

    private static final int PREVIEW_TTL_DAYS = 7;
    private static final int MAX_PLAN_NAME_LENGTH = 100;
    private static final int DEFAULT_REST_SECONDS = 90;

    private final DeloadPlanGenerator deloadPlanGenerator;
    private final TrainingPlanAdjustmentRepository adjustmentRepository;
    private final RecoveryAssessmentRepository assessmentRepository;
    private final RecoveryMonitoringSessionRepository monitoringSessionRepository;
    private final WorkoutPlanRepository workoutPlanRepository;
    private final WorkoutPlanService workoutPlanService;
    private final ExerciseRepository exerciseRepository;
    private final UserRepository userRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Transactional
    public DeloadPlanPreviewDto createPreview(Long userId, DeloadRequest request) {
        DeloadRequest effectiveRequest = request != null ? request : new DeloadRequest(null, null, null);

        if (effectiveRequest.assessmentId() != null) {
            assessmentRepository.findByIdAndUserId(effectiveRequest.assessmentId(), userId)
                    .orElseThrow(() -> new RecoveryNotFoundException("Recovery assessment not found"));
        }

        Long sourcePlanId = null;
        if (effectiveRequest.sessionId() != null) {
            RecoveryMonitoringSession session = monitoringSessionRepository
                    .findByIdAndUserId(effectiveRequest.sessionId(), userId)
                    .orElseThrow(() -> new RecoveryNotFoundException("Recovery monitoring session not found"));
            sourcePlanId = session.getPlanId();
        }

        DeloadPlanPreviewDto generated = deloadPlanGenerator.generate(userId, sourcePlanId, effectiveRequest);
        ZonedDateTime now = ZonedDateTime.now(clock);
        ZonedDateTime expiresAt = generated.expiresAt() != null ? generated.expiresAt() : now.plusDays(PREVIEW_TTL_DAYS);

        TrainingPlanAdjustment adjustment = TrainingPlanAdjustment.builder()
                .userId(userId)
                .sourcePlanId(generated.sourcePlanId())
                .newPlanId(null)
                .sessionId(effectiveRequest.sessionId())
                .assessmentId(effectiveRequest.assessmentId())
                .planType(generated.planType() != null ? generated.planType() : "DELOAD")
                .status(AdjustmentStatus.PENDING_APPROVAL)
                .durationDays(generated.durationDays())
                .volumeTargetPercent(generated.volumeTargetPercent())
                .intensity(generated.intensity() != null ? generated.intensity() : "LOW")
                .payloadJson(serialize(generated))
                .requiresConfirmation(true)
                .createdAt(now)
                .expiresAt(expiresAt)
                .returnScheduleJson(serialize(generated.returnToNormal()))
                .build();

        adjustment = adjustmentRepository.save(adjustment);
        DeloadPlanPreviewDto persistedPreview = generated.withAdjustment(
                adjustment.getId(),
                adjustment.getStatus().name(),
                null,
                expiresAt
        );
        adjustment.setPayloadJson(serialize(persistedPreview));
        adjustmentRepository.save(adjustment);
        return persistedPreview;
    }

    @Transactional(readOnly = true)
    public DeloadPlanPreviewDto getPreview(Long userId, Long adjustmentId) {
        TrainingPlanAdjustment adjustment = adjustmentRepository.findByIdAndUserId(adjustmentId, userId)
                .orElseThrow(() -> new RecoveryNotFoundException("Deload adjustment not found"));
        return toPreviewDto(adjustment);
    }

    @Transactional(readOnly = true)
    public List<DeloadPlanPreviewDto> listAdjustments(Long userId, int limit) {
        int clamped = Math.max(1, Math.min(limit, 100));
        return adjustmentRepository.findByUserIdOrderByCreatedAtDescIdDesc(userId, PageRequest.of(0, clamped))
                .stream()
                .map(this::toPreviewDto)
                .toList();
    }

    @Transactional
    public DeloadPlanPreviewDto approve(Long userId, Long adjustmentId, ApproveDeloadRequest request) {
        TrainingPlanAdjustment adjustment = adjustmentRepository.findByIdAndUserIdForUpdate(adjustmentId, userId)
                .orElseThrow(() -> new RecoveryNotFoundException("Deload adjustment not found"));

        boolean activate = request != null && request.activateOrDefault();

        // Idempotent: approving an already-approved adjustment returns the same newPlanId without creating another plan.
        if (adjustment.getStatus() == AdjustmentStatus.APPROVED && adjustment.getNewPlanId() != null) {
            return toPreviewDto(adjustment);
        }

        if (adjustment.getStatus() == AdjustmentStatus.REJECTED
                || adjustment.getStatus() == AdjustmentStatus.EXPIRED
                || adjustment.getStatus() == AdjustmentStatus.COMPLETED) {
            throw new RecoveryConflictException("Adjustment cannot be approved in status " + adjustment.getStatus());
        }

        ZonedDateTime now = ZonedDateTime.now(clock);
        if (adjustment.getExpiresAt() != null && now.isAfter(adjustment.getExpiresAt())) {
            adjustment.setStatus(AdjustmentStatus.EXPIRED);
            adjustmentRepository.save(adjustment);
            throw new RecoveryConflictException("Deload adjustment preview has expired");
        }

        DeloadPlanPreviewDto preview = deserializePreview(adjustment.getPayloadJson());
        WorkoutPlan sourcePlan = adjustment.getSourcePlanId() != null
                ? workoutPlanRepository.findByIdAndUserId(adjustment.getSourcePlanId(), userId).orElse(null)
                : null;
        User user = sourcePlan != null
                ? sourcePlan.getUser()
                : userRepository.findById(userId).orElseThrow(WorkoutPlanNotFoundException::new);

        WorkoutPlan newPlan = buildDeloadWorkoutPlan(user, sourcePlan, preview, adjustment);
        newPlan = workoutPlanRepository.save(newPlan);

        if (activate) {
            // Uses existing WorkoutPlanService activation path so previous active plan is deactivated without editing its content.
            workoutPlanService.activate(userId, newPlan.getId());
        }

        adjustment.setNewPlanId(newPlan.getId());
        adjustment.setStatus(AdjustmentStatus.APPROVED);
        adjustment.setDecidedAt(now);
        adjustmentRepository.save(adjustment);

        return preview.withAdjustment(
                adjustment.getId(),
                adjustment.getStatus().name(),
                newPlan.getId(),
                adjustment.getExpiresAt()
        );
    }

    @Transactional
    public DeloadPlanPreviewDto reject(Long userId, Long adjustmentId) {
        TrainingPlanAdjustment adjustment = adjustmentRepository.findByIdAndUserIdForUpdate(adjustmentId, userId)
                .orElseThrow(() -> new RecoveryNotFoundException("Deload adjustment not found"));

        if (adjustment.getStatus() == AdjustmentStatus.REJECTED) {
            return toPreviewDto(adjustment);
        }
        if (adjustment.getStatus() != AdjustmentStatus.PENDING_APPROVAL) {
            throw new RecoveryConflictException("Adjustment cannot be rejected in status " + adjustment.getStatus());
        }

        adjustment.setStatus(AdjustmentStatus.REJECTED);
        adjustment.setDecidedAt(ZonedDateTime.now(clock));
        adjustmentRepository.save(adjustment);
        return toPreviewDto(adjustment);
    }

    @Transactional
    public DeloadPlanPreviewDto completeReturn(Long userId, Long adjustmentId, CompleteReturnRequest request) {
        TrainingPlanAdjustment adjustment = adjustmentRepository.findByIdAndUserIdForUpdate(adjustmentId, userId)
                .orElseThrow(() -> new RecoveryNotFoundException("Deload adjustment not found"));

        if (adjustment.getStatus() == AdjustmentStatus.COMPLETED) {
            return toPreviewDto(adjustment);
        }
        if (adjustment.getStatus() != AdjustmentStatus.APPROVED) {
            throw new RecoveryConflictException("Only an approved deload adjustment can complete return");
        }

        adjustment.setStatus(AdjustmentStatus.COMPLETED);
        adjustment.setDecidedAt(ZonedDateTime.now(clock));
        adjustmentRepository.save(adjustment);

        if (request != null && request.reactivate() && adjustment.getSourcePlanId() != null) {
            workoutPlanRepository.findByIdAndUserId(adjustment.getSourcePlanId(), userId)
                    .ifPresent(src -> workoutPlanService.activate(userId, src.getId()));
        }

        return toPreviewDto(adjustment);
    }

    private WorkoutPlan buildDeloadWorkoutPlan(User user,
                                               WorkoutPlan sourcePlan,
                                               DeloadPlanPreviewDto preview,
                                               TrainingPlanAdjustment adjustment) {
        String baseName = sourcePlan != null ? sourcePlan.getName()
                : (preview.sourcePlanName() != null ? preview.sourcePlanName() : "Workout Plan");
        String deloadName = buildDeloadName(baseName);
        WorkoutSplitType splitType = sourcePlan != null && sourcePlan.getSplitType() != null
                ? sourcePlan.getSplitType()
                : WorkoutSplitType.CUSTOM;

        String description = String.format(
                "Adaptive deload plan (%d days, %d%% volume, %s intensity, avoid failure).",
                adjustment.getDurationDays(),
                adjustment.getVolumeTargetPercent(),
                adjustment.getIntensity()
        );

        WorkoutPlan newPlan = WorkoutPlan.builder()
                .user(user)
                .name(deloadName)
                .description(description)
                .splitType(splitType)
                .active(false)
                .aiGenerated(true)
                .aiPrompt("Adaptive Recovery Deload from planId=" + adjustment.getSourcePlanId())
                .build();

        Map<WorkoutDayOfWeek, WorkoutPlanDay> sourceDays = new EnumMap<>(WorkoutDayOfWeek.class);
        Map<Long, Exercise> sourceExercisesById = new HashMap<>();
        Map<Long, Integer> sourceRestByExerciseId = new HashMap<>();
        if (sourcePlan != null && sourcePlan.getDays() != null) {
            for (WorkoutPlanDay sd : sourcePlan.getDays()) {
                sourceDays.put(sd.getDayOfWeek(), sd);
                if (sd.getExercises() != null) {
                    for (WorkoutPlanExercise se : sd.getExercises()) {
                        if (se.getExercise() != null) {
                            sourceExercisesById.put(se.getExercise().getId(), se.getExercise());
                            if (se.getRestSeconds() != null) {
                                sourceRestByExerciseId.putIfAbsent(se.getExercise().getId(), se.getRestSeconds());
                            }
                        }
                    }
                }
            }
        }

        Map<WorkoutDayOfWeek, DeloadPlanPreviewDto.ScheduleDay> scheduleByDay = new EnumMap<>(WorkoutDayOfWeek.class);
        if (preview.schedule() != null) {
            for (DeloadPlanPreviewDto.ScheduleDay sd : preview.schedule()) {
                WorkoutDayOfWeek dow = parseDayOfWeek(sd.dayOfWeek());
                if (dow != null) {
                    scheduleByDay.put(dow, sd);
                }
            }
        }

        for (WorkoutDayOfWeek dow : WorkoutDayOfWeek.values()) {
            DeloadPlanPreviewDto.ScheduleDay scheduled = scheduleByDay.get(dow);
            WorkoutPlanDay sourceDay = sourceDays.get(dow);

            boolean isRest = scheduled == null
                    || "REST".equalsIgnoreCase(scheduled.sessionType())
                    || scheduled.exercises() == null
                    || scheduled.exercises().isEmpty();

            WorkoutSessionType sessionType = isRest
                    ? WorkoutSessionType.REST
                    : parseSessionType(scheduled.sessionType(),
                    sourceDay != null ? sourceDay.getSessionType() : WorkoutSessionType.FULL_BODY);

            String dayName = isRest
                    ? "Rest"
                    : (sourceDay != null && sourceDay.getName() != null ? sourceDay.getName() : sessionType.name());

            WorkoutPlanDay day = WorkoutPlanDay.builder()
                    .workoutPlan(newPlan)
                    .dayOfWeek(dow)
                    .sessionType(sessionType)
                    .name(dayName)
                    .description(isRest ? "Recovery rest day" : "Deload session (avoid failure)")
                    .restDay(isRest)
                    .displayOrder(dow.getOrder())
                    .build();

            if (!isRest) {
                int order = 1;
                for (DeloadPlanPreviewDto.ExercisePrescription ex : scheduled.exercises()) {
                    Exercise exerciseEntity = resolveExercise(ex.exerciseId(), sourceExercisesById);
                    if (exerciseEntity == null) {
                        continue;
                    }
                    DeloadPlanPreviewDto.Dose after = ex.after() != null ? ex.after() : ex.before();
                    int sets = after != null && after.sets() != null && after.sets() > 0 ? after.sets() : 1;
                    Integer reps = after != null ? after.reps() : null;
                    Integer holdSec = after != null ? after.holdSec() : null;
                    int restSec = sourceRestByExerciseId.getOrDefault(exerciseEntity.getId(), DEFAULT_REST_SECONDS);

                    WorkoutPlanExercise wpe = WorkoutPlanExercise.builder()
                            .workoutPlanDay(day)
                            .exercise(exerciseEntity)
                            .sets(sets)
                            .reps(reps)
                            .durationSeconds(holdSec)
                            .restSeconds(restSec)
                            .displayOrder(order++)
                            .notes(ex.note())
                            .build();
                    day.getExercises().add(wpe);
                }
                if (day.getExercises().isEmpty()) {
                    day.setRestDay(true);
                    day.setSessionType(WorkoutSessionType.REST);
                }
            }
            newPlan.getDays().add(day);
        }

        return newPlan;
    }

    private Exercise resolveExercise(Long exerciseId, Map<Long, Exercise> sourceExercisesById) {
        if (exerciseId == null) {
            return null;
        }
        Exercise fromSource = sourceExercisesById.get(exerciseId);
        if (fromSource != null) {
            return fromSource;
        }
        return exerciseRepository.findById(exerciseId).orElse(null);
    }

    private String buildDeloadName(String origName) {
        String candidate = "Deload \u2013 " + origName;
        if (candidate.length() <= MAX_PLAN_NAME_LENGTH) {
            return candidate;
        }
        return candidate.substring(0, MAX_PLAN_NAME_LENGTH);
    }

    private WorkoutDayOfWeek parseDayOfWeek(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return WorkoutDayOfWeek.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private WorkoutSessionType parseSessionType(String raw, WorkoutSessionType fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback != null ? fallback : WorkoutSessionType.FULL_BODY;
        }
        try {
            return WorkoutSessionType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return fallback != null ? fallback : WorkoutSessionType.FULL_BODY;
        }
    }

    private DeloadPlanPreviewDto toPreviewDto(TrainingPlanAdjustment adjustment) {
        DeloadPlanPreviewDto preview = deserializePreview(adjustment.getPayloadJson());
        AdjustmentStatus effectiveStatus = adjustment.getStatus();
        if (effectiveStatus == AdjustmentStatus.PENDING_APPROVAL
                && adjustment.getExpiresAt() != null
                && ZonedDateTime.now(clock).isAfter(adjustment.getExpiresAt())) {
            effectiveStatus = AdjustmentStatus.EXPIRED;
        }
        return preview.withAdjustment(
                adjustment.getId(),
                effectiveStatus.name(),
                adjustment.getNewPlanId(),
                adjustment.getExpiresAt()
        );
    }

    private String serialize(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize deload preview payload", ex);
        }
    }

    private DeloadPlanPreviewDto deserializePreview(String json) {
        try {
            return objectMapper.readValue(json, DeloadPlanPreviewDto.class);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to deserialize deload preview payload", ex);
        }
    }
}
