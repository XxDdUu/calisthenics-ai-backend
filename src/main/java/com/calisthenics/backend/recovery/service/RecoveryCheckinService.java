package com.calisthenics.backend.recovery.service;

import com.calisthenics.backend.recovery.dto.*;
import com.calisthenics.backend.recovery.engine.TrainingLoadCalculator;
import com.calisthenics.backend.recovery.entity.RecoveryMonitoringSession;
import com.calisthenics.backend.recovery.entity.UserRecoveryCheckin;
import com.calisthenics.backend.recovery.exception.RecoveryValidationException;
import com.calisthenics.backend.recovery.repository.RecoveryMonitoringSessionRepository;
import com.calisthenics.backend.recovery.repository.UserRecoveryCheckinRepository;
import com.calisthenics.backend.recovery.type.CheckinSource;
import com.calisthenics.backend.recovery.type.MonitoringStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class RecoveryCheckinService {

    private static final int MAX_BACKDATE_DAYS = 30;
    private static final int MAX_CHECKIN_HISTORY_DAYS = 90;
    private static final int MIN_TREND_DAYS = 7;
    private static final int MAX_TREND_DAYS = 30;

    private final UserRecoveryCheckinRepository checkinRepository;
    private final RecoveryMonitoringSessionRepository monitoringSessionRepository;
    private final RecoveryAssessmentService assessmentService;
    private final TrainingLoadCalculator trainingLoadCalculator;
    private final Clock clock;

    @Transactional
    public CheckinUpsertResponse upsertCheckin(Long userId, CheckinRequest request, CheckinSource source) {
        if (request == null || !request.hasAnySignal()) {
            throw new RecoveryValidationException("At least one recovery signal is required");
        }

        LocalDate today = LocalDate.now(clock);
        LocalDate checkinDate = request.checkinDate() != null ? request.checkinDate() : today;
        if (checkinDate.isAfter(today)) {
            throw new RecoveryValidationException("checkinDate cannot be in the future");
        }
        if (checkinDate.isBefore(today.minusDays(MAX_BACKDATE_DAYS))) {
            throw new RecoveryValidationException("checkinDate cannot be older than 30 days");
        }

        CheckinSource effectiveSource = source != null ? source : CheckinSource.MANUAL;
        Optional<RecoveryMonitoringSession> activeSession = monitoringSessionRepository
                .findFirstByUserIdAndStatus(userId, MonitoringStatus.ACTIVE);
        Long linkedSessionId = activeSession
                .filter(s -> !checkinDate.isBefore(s.getStartDate()) && !checkinDate.isAfter(s.getEndDate()))
                .map(RecoveryMonitoringSession::getId)
                .orElse(null);

        ZonedDateTime now = ZonedDateTime.now(clock);
        UserRecoveryCheckin entity = checkinRepository.findByUserIdAndCheckinDate(userId, checkinDate)
                .map(existing -> mergeExisting(existing, request, effectiveSource, linkedSessionId, now))
                .orElseGet(() -> createNew(userId, checkinDate, request, effectiveSource, linkedSessionId, now));

        UserRecoveryCheckin saved = checkinRepository.saveAndFlush(entity);

        Long assessmentSessionId = activeSession.map(RecoveryMonitoringSession::getId).orElse(null);
        RecoveryAssessmentDto assessment = assessmentService.assessAndPersist(userId, assessmentSessionId);
        return new CheckinUpsertResponse(toResponse(saved), assessment);
    }

    @Transactional(readOnly = true)
    public List<CheckinResponse> getCheckins(Long userId, int days) {
        int clamped = Math.max(1, Math.min(days, MAX_CHECKIN_HISTORY_DAYS));
        LocalDate today = LocalDate.now(clock);
        LocalDate from = today.minusDays(clamped - 1L);
        return checkinRepository.findByUserIdAndCheckinDateBetweenOrderByCheckinDateAsc(userId, from, today)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<TrendPointDto> getTrend(Long userId, int days) {
        int clamped = Math.max(MIN_TREND_DAYS, Math.min(days, MAX_TREND_DAYS));
        LocalDate today = LocalDate.now(clock);
        LocalDate from = today.minusDays(clamped - 1L);

        Map<LocalDate, UserRecoveryCheckin> checkinsByDate = checkinRepository
                .findByUserIdAndCheckinDateBetweenOrderByCheckinDateAsc(userId, from, today)
                .stream()
                .collect(Collectors.toMap(UserRecoveryCheckin::getCheckinDate, Function.identity(), (a, b) -> b));

        Map<LocalDate, Integer> dailySets = trainingLoadCalculator.dailySets(userId, from, today);

        Set<LocalDate> dates = new TreeSet<>();
        dates.addAll(checkinsByDate.keySet());
        dates.addAll(dailySets.keySet());

        List<TrendPointDto> points = new ArrayList<>(dates.size());
        for (LocalDate date : dates) {
            UserRecoveryCheckin c = checkinsByDate.get(date);
            Integer sets = dailySets.get(date);
            points.add(new TrendPointDto(
                    date,
                    c != null ? c.getEnergy() : null,
                    c != null ? c.getFatigue() : null,
                    c != null ? c.getSleepHours() : null,
                    c != null ? c.getSoreness() : null,
                    sets != null ? sets.doubleValue() : null
            ));
        }
        return points;
    }

    private UserRecoveryCheckin mergeExisting(UserRecoveryCheckin existing,
                                              CheckinRequest request,
                                              CheckinSource source,
                                              Long linkedSessionId,
                                              ZonedDateTime now) {
        if (request.energy() != null) existing.setEnergy(request.energy());
        if (request.fatigue() != null) existing.setFatigue(request.fatigue());
        if (request.sleepHours() != null) existing.setSleepHours(request.sleepHours());
        if (request.sleepQuality() != null) existing.setSleepQuality(request.sleepQuality());
        if (request.soreness() != null) existing.setSoreness(request.soreness());
        if (request.motivation() != null) existing.setMotivation(request.motivation());
        if (request.painLevel() != null) existing.setPainLevel(request.painLevel());
        if (request.painArea() != null && !request.painArea().isBlank()) {
            existing.setPainArea(request.painArea().trim());
        }
        if (request.notes() != null && !request.notes().isBlank()) {
            existing.setNotes(request.notes().trim());
        }
        if (source == CheckinSource.MANUAL) {
            existing.setSource(CheckinSource.MANUAL);
        }
        if (existing.getSessionId() == null && linkedSessionId != null) {
            existing.setSessionId(linkedSessionId);
        }
        existing.setUpdatedAt(now);
        return existing;
    }

    private UserRecoveryCheckin createNew(Long userId,
                                          LocalDate checkinDate,
                                          CheckinRequest request,
                                          CheckinSource source,
                                          Long linkedSessionId,
                                          ZonedDateTime now) {
        return UserRecoveryCheckin.builder()
                .userId(userId)
                .checkinDate(checkinDate)
                .energy(request.energy())
                .fatigue(request.fatigue())
                .sleepHours(request.sleepHours())
                .sleepQuality(request.sleepQuality())
                .soreness(request.soreness())
                .motivation(request.motivation())
                .painLevel(request.painLevel())
                .painArea(trimToNull(request.painArea()))
                .notes(trimToNull(request.notes()))
                .source(source)
                .sessionId(linkedSessionId)
                .createdAt(now)
                .updatedAt(now)
                .build();
    }

    private String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private CheckinResponse toResponse(UserRecoveryCheckin entity) {
        return new CheckinResponse(
                entity.getId(),
                entity.getCheckinDate(),
                entity.getEnergy(),
                entity.getFatigue(),
                entity.getSleepHours(),
                entity.getSleepQuality(),
                entity.getSoreness(),
                entity.getMotivation(),
                entity.getPainLevel(),
                entity.getPainArea(),
                entity.getNotes(),
                entity.getSource(),
                entity.getSessionId(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }
}
