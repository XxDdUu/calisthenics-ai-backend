package com.calisthenics.backend.recovery.service;

import com.calisthenics.backend.recovery.dto.ObservationDto;
import com.calisthenics.backend.recovery.dto.RecommendationDto;
import com.calisthenics.backend.recovery.dto.RecoveryAssessmentDto;
import com.calisthenics.backend.recovery.engine.RecoveryAnalysisEngine;
import com.calisthenics.backend.recovery.entity.RecoveryAssessment;
import com.calisthenics.backend.recovery.exception.RecoveryNotFoundException;
import com.calisthenics.backend.recovery.repository.RecoveryAssessmentRepository;
import com.calisthenics.backend.recovery.type.AssessmentSource;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class RecoveryAssessmentService {

    private static final TypeReference<List<ObservationDto>> OBSERVATION_LIST_TYPE = new TypeReference<>() {};

    private final RecoveryAnalysisEngine analysisEngine;
    private final RecoveryAssessmentRepository assessmentRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Transactional
    public RecoveryAssessmentDto assessAndPersist(Long userId, Long sessionId) {
        LocalDate today = LocalDate.now(clock);
        RecoveryAssessmentDto computed = analysisEngine.assess(userId, today, sessionId);
        return persistAssessment(userId, computed, AssessmentSource.RULES);
    }

    @Transactional
    public RecoveryAssessmentDto persistAssessment(Long userId, RecoveryAssessmentDto dto, AssessmentSource source) {
        ZonedDateTime now = ZonedDateTime.now(clock);
        String observationsJson = serializeObservations(dto.observations());
        RecommendationDto rec = dto.recommendation();

        RecoveryAssessment entity = RecoveryAssessment.builder()
                .userId(userId)
                .sessionId(dto.sessionId())
                .status(dto.status())
                .trend(dto.trend())
                .confidence(dto.confidence())
                .fatigueClass(dto.fatigueClass())
                .observationsJson(observationsJson)
                .recommendationAction(rec.action())
                .recommendationDurationDays(rec.durationDays())
                .requiresConfirmation(rec.requiresConfirmation())
                .dataPoints(dto.dataPoints())
                .source(source != null ? source : AssessmentSource.RULES)
                .createdAt(now)
                .build();

        RecoveryAssessment saved = assessmentRepository.save(entity);
        return dto.withPersisted(saved.getId(), saved.getCreatedAt(), saved.getSessionId());
    }

    @Transactional(readOnly = true)
    public List<RecoveryAssessmentDto> getHistory(Long userId, int limit) {
        int clamped = Math.max(1, Math.min(limit, 100));
        return assessmentRepository.findByUserIdOrderByCreatedAtDescIdDesc(userId, PageRequest.of(0, clamped))
                .stream()
                .map(this::toDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public RecoveryAssessmentDto getById(Long userId, Long assessmentId) {
        RecoveryAssessment entity = assessmentRepository.findByIdAndUserId(assessmentId, userId)
                .orElseThrow(() -> new RecoveryNotFoundException("Recovery assessment not found"));
        return toDto(entity);
    }

    @Transactional(readOnly = true)
    public RecoveryAssessmentDto findLatestForSession(Long userId, Long sessionId) {
        return assessmentRepository.findFirstByUserIdAndSessionIdOrderByCreatedAtDescIdDesc(userId, sessionId)
                .map(this::toDto)
                .orElse(null);
    }

    public RecoveryAssessmentDto toDto(RecoveryAssessment entity) {
        return new RecoveryAssessmentDto(
                entity.getId(),
                entity.getStatus(),
                entity.getTrend(),
                entity.getConfidence(),
                entity.getFatigueClass(),
                deserializeObservations(entity.getObservationsJson()),
                entity.getDataPoints(),
                new RecommendationDto(
                        entity.getRecommendationAction(),
                        entity.getRecommendationDurationDays(),
                        entity.isRequiresConfirmation()
                ),
                entity.getCreatedAt(),
                entity.getSessionId()
        );
    }

    private String serializeObservations(List<ObservationDto> observations) {
        try {
            return objectMapper.writeValueAsString(observations != null ? observations : List.of());
        } catch (Exception e) {
            log.warn("Failed to serialize recovery observations", e);
            return "[]";
        }
    }

    private List<ObservationDto> deserializeObservations(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, OBSERVATION_LIST_TYPE);
        } catch (Exception e) {
            log.warn("Failed to deserialize recovery observations", e);
            return List.of();
        }
    }
}
