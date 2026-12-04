package com.calisthenics.backend.recovery.service;

import com.calisthenics.backend.recovery.dto.*;
import com.calisthenics.backend.recovery.engine.MonitoringOutcomeEvaluator;
import com.calisthenics.backend.recovery.entity.RecoveryMonitoringSession;
import com.calisthenics.backend.recovery.exception.RecoveryConflictException;
import com.calisthenics.backend.recovery.exception.RecoveryNotFoundException;
import com.calisthenics.backend.recovery.exception.RecoveryValidationException;
import com.calisthenics.backend.recovery.repository.RecoveryMonitoringSessionRepository;
import com.calisthenics.backend.recovery.repository.UserRecoveryCheckinRepository;
import com.calisthenics.backend.recovery.type.AssessmentSource;
import com.calisthenics.backend.recovery.type.MonitoringStatus;
import com.calisthenics.backend.recovery.type.RecommendedAction;
import com.calisthenics.backend.workoutplan.entity.WorkoutPlan;
import com.calisthenics.backend.workoutplan.repository.WorkoutPlanRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class RecoveryMonitoringService {

    private final RecoveryMonitoringSessionRepository monitoringSessionRepository;
    private final UserRecoveryCheckinRepository checkinRepository;
    private final WorkoutPlanRepository workoutPlanRepository;
    private final RecoveryAssessmentService assessmentService;
    private final MonitoringOutcomeEvaluator outcomeEvaluator;
    private final Clock clock;

    @Value("${app.recovery.scheduler.enabled:true}")
    private boolean schedulerEnabled = true;

    public record StartResult(MonitoringSessionDto session, boolean created) {
    }

    @Transactional
    public StartResult startMonitoring(Long userId, MonitoringStartRequest request) {
        if (request == null || request.durationDays() == null
                || request.durationDays() < 3 || request.durationDays() > 5) {
            throw new RecoveryValidationException("durationDays must be between 3 and 5");
        }

        Optional<RecoveryMonitoringSession> existing = monitoringSessionRepository
                .findFirstByUserIdAndStatus(userId, MonitoringStatus.ACTIVE);
        if (existing.isPresent()) {
            return new StartResult(toDto(existing.get()), false);
        }

        int durationDays = request.durationDays();
        LocalDate startDate = LocalDate.now(clock);
        LocalDate endDate = startDate.plusDays(durationDays - 1L);
        ZonedDateTime now = ZonedDateTime.now(clock);

        // Snapshot reference only — the plan is never modified.
        Long activePlanId = workoutPlanRepository.findFirstByUserIdAndActiveTrueOrderByUpdatedAtDesc(userId)
                .map(WorkoutPlan::getId)
                .orElse(null);

        RecoveryMonitoringSession session = RecoveryMonitoringSession.builder()
                .userId(userId)
                .status(MonitoringStatus.ACTIVE)
                .durationDays(durationDays)
                .startDate(startDate)
                .endDate(endDate)
                .planId(activePlanId)
                .createdAt(now)
                .build();
        session = monitoringSessionRepository.save(session);

        RecoveryAssessmentDto baseline = assessmentService.assessAndPersist(userId, session.getId());
        session.setBaselineAssessmentId(baseline.id());
        session = monitoringSessionRepository.save(session);

        return new StartResult(toDto(session, baseline, null), true);
    }

    @Transactional(readOnly = true)
    public MonitoringSessionDto getCurrentMonitoring(Long userId) {
        RecoveryMonitoringSession session = monitoringSessionRepository
                .findFirstByUserIdAndStatus(userId, MonitoringStatus.ACTIVE)
                .orElseThrow(() -> new RecoveryNotFoundException("No active recovery monitoring session"));
        return toDto(session);
    }

    @Transactional
    public MonitoringSessionDto completeMonitoring(Long userId, Long sessionId) {
        RecoveryMonitoringSession session = monitoringSessionRepository
                .findByIdAndUserIdForUpdate(sessionId, userId)
                .orElseThrow(() -> new RecoveryNotFoundException("Recovery monitoring session not found"));

        if (session.getStatus() == MonitoringStatus.COMPLETED) {
            return toDto(session);
        }
        if (session.getStatus() == MonitoringStatus.CANCELLED) {
            throw new RecoveryConflictException("Cannot complete a cancelled monitoring session");
        }

        RecoveryAssessmentDto evaluated = outcomeEvaluator.evaluateSession(
                userId, session.getId(), session.getStartDate(), session.getEndDate());
        RecoveryAssessmentDto finalSaved = assessmentService.persistAssessment(
                userId, evaluated, AssessmentSource.RULES);

        session.setStatus(MonitoringStatus.COMPLETED);
        session.setFinalAssessmentId(finalSaved.id());
        session.setFinalAction(finalSaved.recommendation().action());
        session.setCompletedAt(ZonedDateTime.now(clock));
        session = monitoringSessionRepository.save(session);

        return toDto(session, null, finalSaved);
    }

    @Transactional
    public MonitoringSessionDto cancelMonitoring(Long userId, Long sessionId) {
        RecoveryMonitoringSession session = monitoringSessionRepository
                .findByIdAndUserIdForUpdate(sessionId, userId)
                .orElseThrow(() -> new RecoveryNotFoundException("Recovery monitoring session not found"));

        if (session.getStatus() == MonitoringStatus.CANCELLED) {
            return toDto(session);
        }
        if (session.getStatus() == MonitoringStatus.COMPLETED) {
            throw new RecoveryConflictException("Cannot cancel a completed monitoring session");
        }

        session.setStatus(MonitoringStatus.CANCELLED);
        session.setCancelledAt(ZonedDateTime.now(clock));
        session = monitoringSessionRepository.save(session);

        return toDto(session);
    }

    @Scheduled(fixedDelayString = "${app.recovery.scheduler.fixed-delay-ms:300000}")
    @Transactional
    public void autoCompleteExpiredSessions() {
        if (!schedulerEnabled) {
            return;
        }
        LocalDate today = LocalDate.now(clock);
        List<RecoveryMonitoringSession> expired = monitoringSessionRepository
                .findByStatusAndEndDateLessThan(MonitoringStatus.ACTIVE, today);
        for (RecoveryMonitoringSession session : expired) {
            try {
                completeMonitoring(session.getUserId(), session.getId());
            } catch (Exception ex) {
                log.warn("Failed to auto-complete expired recovery monitoring session id={}", session.getId(), ex);
            }
        }
    }

    private MonitoringSessionDto toDto(RecoveryMonitoringSession session) {
        RecoveryAssessmentDto latest = assessmentService.findLatestForSession(session.getUserId(), session.getId());
        RecoveryAssessmentDto finalAssessment = session.getFinalAssessmentId() != null
                ? assessmentService.getById(session.getUserId(), session.getFinalAssessmentId())
                : null;
        return toDto(session, latest, finalAssessment);
    }

    private MonitoringSessionDto toDto(RecoveryMonitoringSession session,
                                       RecoveryAssessmentDto latestAssessment,
                                       RecoveryAssessmentDto finalAssessment) {
        LocalDate today = LocalDate.now(clock);
        int daysElapsed;
        if (today.isBefore(session.getStartDate())) {
            daysElapsed = 0;
        } else {
            long diff = ChronoUnit.DAYS.between(session.getStartDate(), today) + 1;
            daysElapsed = (int) Math.max(0, Math.min(session.getDurationDays(), diff));
        }

        int checkinsSubmitted = (int) checkinRepository.countByUserIdAndCheckinDateBetween(
                session.getUserId(), session.getStartDate(), session.getEndDate());

        RecoveryAssessmentDto resolvedLatest = latestAssessment != null
                ? latestAssessment
                : (finalAssessment != null ? finalAssessment
                : assessmentService.findLatestForSession(session.getUserId(), session.getId()));

        RecommendationDto finalRec = null;
        if (finalAssessment != null) {
            finalRec = finalAssessment.recommendation();
        } else if (session.getFinalAction() != null) {
            RecommendedAction action = session.getFinalAction();
            Integer recDays = action == RecommendedAction.CREATE_DELOAD ? 7
                    : action == RecommendedAction.REDUCE_WORKLOAD ? 5 : null;
            finalRec = new RecommendationDto(action, recDays, action != RecommendedAction.CONTINUE);
        }

        return new MonitoringSessionDto(
                session.getId(),
                session.getStatus().name(),
                session.getDurationDays(),
                session.getStartDate(),
                session.getEndDate(),
                daysElapsed,
                checkinsSubmitted,
                session.getDurationDays(),
                true,
                session.getPlanId(),
                resolvedLatest,
                finalAssessment,
                finalRec,
                session.getCreatedAt(),
                session.getCompletedAt()
        );
    }
}
