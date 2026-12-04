package com.calisthenics.backend.recovery.ai;

import com.calisthenics.backend.aichat.dto.GeminiAssistantOutput;
import com.calisthenics.backend.recovery.dto.CheckinRequest;
import com.calisthenics.backend.recovery.dto.CheckinUpsertResponse;
import com.calisthenics.backend.recovery.dto.RecoveryAssessmentDto;
import com.calisthenics.backend.recovery.engine.RecoveryAnalysisEngine;
import com.calisthenics.backend.recovery.entity.RecoveryMonitoringSession;
import com.calisthenics.backend.recovery.repository.RecoveryMonitoringSessionRepository;
import com.calisthenics.backend.recovery.service.RecoveryCheckinService;
import com.calisthenics.backend.recovery.type.CheckinSource;
import com.calisthenics.backend.recovery.type.MonitoringStatus;
import com.calisthenics.backend.recovery.type.RecommendedAction;
import com.calisthenics.backend.recovery.type.RecoveryStatus;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Orchestrates the {@code RECOVERY_CHECK} chat intent:
 * 1. Extracts & clamps only user-stated recovery signals (Amendment A8).
 * 2. Persists stated signals as today's check-in with source {@link CheckinSource#AI_CHAT}.
 * 3. Evaluates recovery status deterministically via {@link RecoveryAnalysisEngine} (LLM never decides status or plan changes).
 * 4. Builds the empathetic reply via {@link RecoveryNarrativeService} and {@code RECOVERY_CARD} metadata JSON (§6).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RecoveryChatHandler {

    public static final String INTENT_RECOVERY_CHECK = "RECOVERY_CHECK";
    public static final String METADATA_TYPE_RECOVERY_CARD = "RECOVERY_CARD";
    public static final String ACTION_CREATE_DELOAD_PLAN = "CREATE_DELOAD_PLAN";
    public static final String ACTION_MONITOR_FIRST = "MONITOR_FIRST";
    public static final String SAFETY_PAIN = "PAIN";
    private static final int DEFAULT_MONITOR_DAYS = 4;

    private final RecoverySignalExtractor signalExtractor;
    private final RecoveryCheckinService checkinService;
    private final RecoveryAnalysisEngine analysisEngine;
    private final RecoveryMonitoringSessionRepository monitoringSessionRepository;
    private final RecoveryNarrativeService narrativeService;
    private final Clock clock;
    private final ObjectMapper objectMapper;

    public record RecoveryChatResult(String reply, String metadataJson, String intent) {
    }

    public RecoveryChatResult handle(
            Long userId,
            String userMessage,
            GeminiAssistantOutput.RecoveryAction geminiAction,
            boolean isVietnamese) {

        LocalDate today = LocalDate.now(clock);
        RecoverySignals signals = signalExtractor.extractAndMerge(userMessage, geminiAction);

        Long activeSessionId = monitoringSessionRepository
                .findFirstByUserIdAndStatus(userId, MonitoringStatus.ACTIVE)
                .map(RecoveryMonitoringSession::getId)
                .orElse(null);

        boolean signalsSaved = false;
        RecoveryAssessmentDto assessment = null;

        if (signals.hasPersistableSignal()) {
            CheckinRequest request = new CheckinRequest(
                    today,
                    signals.energy(),
                    signals.fatigue(),
                    signals.sleepHours(),
                    signals.sleepQuality(),
                    signals.soreness(),
                    signals.motivation(),
                    signals.painLevel(),
                    signals.painArea(),
                    signals.notes());
            CheckinUpsertResponse saved = checkinService.upsertCheckin(userId, request, CheckinSource.AI_CHAT);
            signalsSaved = true;
            if (saved != null) {
                assessment = saved.assessment();
            }
        }

        if (assessment == null) {
            assessment = analysisEngine.assess(userId, today, activeSessionId);
        }

        String reply = narrativeService.buildReply(assessment, signals, signalsSaved, activeSessionId, isVietnamese);
        String metadataJson = buildMetadataJson(assessment, signals, signalsSaved, activeSessionId);

        // Per A3/A8: never log raw health notes or pain details
        log.info("Handled RECOVERY_CHECK for userId={}, status={}, signalsSaved={}, activeSessionId={}",
                userId, assessment != null ? assessment.status() : null, signalsSaved, activeSessionId);

        return new RecoveryChatResult(reply, metadataJson, INTENT_RECOVERY_CHECK);
    }

    private String buildMetadataJson(
            RecoveryAssessmentDto assessment,
            RecoverySignals signals,
            boolean signalsSaved,
            Long activeSessionId) {

        boolean isPain = (assessment != null && assessment.status() == RecoveryStatus.PAIN_REQUIRES_ATTENTION)
                || (signals != null && signals.painMentioned());

        List<Map<String, Object>> actions = new ArrayList<>();
        if (!isPain && shouldOfferActions(assessment, signals)) {
            Map<String, Object> deloadAction = new LinkedHashMap<>();
            deloadAction.put("id", ACTION_CREATE_DELOAD_PLAN);
            deloadAction.put("label", "Create Deload Plan");
            actions.add(deloadAction);

            if (activeSessionId == null) {
                Map<String, Object> monitorAction = new LinkedHashMap<>();
                monitorAction.put("id", ACTION_MONITOR_FIRST);
                monitorAction.put("label", "Monitor First");
                monitorAction.put("durationDays", resolveMonitorDurationDays(assessment));
                actions.add(monitorAction);
            }
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", METADATA_TYPE_RECOVERY_CARD);
        payload.put("assessment", assessment);
        payload.put("actions", actions);
        payload.put("signalsSaved", signalsSaved);
        payload.put("activeSessionId", activeSessionId);
        if (isPain) {
            payload.put("safety", SAFETY_PAIN);
        }

        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            log.warn("Failed to serialize RECOVERY_CARD metadata for status={}",
                    assessment != null ? assessment.status() : null);
            return null;
        }
    }

    private boolean shouldOfferActions(RecoveryAssessmentDto assessment, RecoverySignals signals) {
        if (assessment == null || assessment.status() == null) {
            return true;
        }
        if (assessment.status() != RecoveryStatus.NORMAL) {
            return true;
        }
        if (signals == null) {
            return false;
        }
        return signals.persistent()
                || (signals.fatigue() != null && signals.fatigue() >= 3)
                || (signals.energy() != null && signals.energy() <= 2)
                || (signals.soreness() != null && signals.soreness() >= 4);
    }

    private int resolveMonitorDurationDays(RecoveryAssessmentDto assessment) {
        if (assessment != null && assessment.recommendation() != null
                && assessment.recommendation().action() == RecommendedAction.MONITOR_FIRST
                && assessment.recommendation().durationDays() != null) {
            int d = assessment.recommendation().durationDays();
            if (d >= 3 && d <= 5) {
                return d;
            }
        }
        return DEFAULT_MONITOR_DAYS;
    }
}
