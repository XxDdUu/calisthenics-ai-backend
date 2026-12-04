package com.calisthenics.backend.recovery.ai;

import com.calisthenics.backend.aichat.dto.GeminiAssistantOutput;
import com.calisthenics.backend.recovery.dto.*;
import com.calisthenics.backend.recovery.engine.RecoveryAnalysisEngine;
import com.calisthenics.backend.recovery.entity.RecoveryMonitoringSession;
import com.calisthenics.backend.recovery.repository.RecoveryMonitoringSessionRepository;
import com.calisthenics.backend.recovery.service.RecoveryCheckinService;
import com.calisthenics.backend.recovery.type.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RecoveryChatHandlerTest {

    @Mock
    private RecoveryCheckinService checkinService;

    @Mock
    private RecoveryAnalysisEngine analysisEngine;

    @Mock
    private RecoveryMonitoringSessionRepository monitoringSessionRepository;

    private RecoveryChatHandler handler;
    private ObjectMapper objectMapper;
    private Clock clock;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        clock = Clock.fixed(Instant.parse("2026-06-15T10:00:00Z"), ZoneOffset.UTC);
        handler = new RecoveryChatHandler(
                new RecoverySignalExtractor(),
                checkinService,
                analysisEngine,
                monitoringSessionRepository,
                new RecoveryNarrativeService(),
                clock,
                objectMapper);
    }

    @Test
    void exhaustedMessage_persistsOnlyStatedFatigueAndReturnsRecoveryCardWithActions() throws Exception {
        RecoveryAssessmentDto assessment = new RecoveryAssessmentDto(
                10L, RecoveryStatus.MONITORING, RecoveryTrend.INSUFFICIENT_DATA, Confidence.LOW,
                FatigueClass.TEMPORARY_FATIGUE, List.of(), 1,
                new RecommendationDto(RecommendedAction.MONITOR_FIRST, 4, true), null, null);

        when(monitoringSessionRepository.findFirstByUserIdAndStatus(1L, MonitoringStatus.ACTIVE))
                .thenReturn(Optional.empty());
        when(checkinService.upsertCheckin(eq(1L), any(CheckinRequest.class), eq(CheckinSource.AI_CHAT)))
                .thenReturn(new CheckinUpsertResponse(null, assessment));

        RecoveryChatHandler.RecoveryChatResult result = handler.handle(
                1L, "I've been feeling quite exhausted these past few days", null, false);

        ArgumentCaptor<CheckinRequest> reqCaptor = ArgumentCaptor.forClass(CheckinRequest.class);
        verify(checkinService).upsertCheckin(eq(1L), reqCaptor.capture(), eq(CheckinSource.AI_CHAT));
        CheckinRequest saved = reqCaptor.getValue();
        assertThat(saved.checkinDate()).isEqualTo(LocalDate.of(2026, 6, 15));
        assertThat(saved.fatigue()).isEqualTo(5);
        assertThat(saved.energy()).isNull();
        assertThat(saved.sleepHours()).isNull();
        assertThat(saved.soreness()).isNull();
        assertThat(saved.motivation()).isNull();
        assertThat(saved.painLevel()).isNull();

        assertThat(result.intent()).isEqualTo("RECOVERY_CHECK");
        assertThat(result.reply()).contains("keep your plan unchanged; please log a quick check-in each day");

        JsonNode meta = objectMapper.readTree(result.metadataJson());
        assertThat(meta.path("type").asText()).isEqualTo("RECOVERY_CARD");
        assertThat(meta.path("signalsSaved").asBoolean()).isTrue();
        assertThat(meta.path("activeSessionId").isNull()).isTrue();
        assertThat(meta.path("assessment").path("status").asText()).isEqualTo("MONITORING");
        assertThat(meta.path("actions")).hasSize(2);
        assertThat(meta.path("actions").get(0).path("id").asText()).isEqualTo("CREATE_DELOAD_PLAN");
        assertThat(meta.path("actions").get(1).path("id").asText()).isEqualTo("MONITOR_FIRST");
        assertThat(meta.path("actions").get(1).path("durationDays").asInt()).isEqualTo(4);
        assertThat(meta.has("safety")).isFalse();
    }

    @Test
    void noPersistableSignals_skipsCheckinAndCallsAnalysisEngineDirectly() throws Exception {
        RecoveryAssessmentDto assessment = new RecoveryAssessmentDto(
                null, RecoveryStatus.CONSIDER_DELOAD, RecoveryTrend.DECLINING, Confidence.MEDIUM,
                FatigueClass.ACCUMULATED_FATIGUE, List.of(), 5,
                new RecommendationDto(RecommendedAction.CREATE_DELOAD, 7, true), null, 99L);

        RecoveryMonitoringSession active = RecoveryMonitoringSession.builder().id(99L).build();
        when(monitoringSessionRepository.findFirstByUserIdAndStatus(1L, MonitoringStatus.ACTIVE))
                .thenReturn(Optional.of(active));
        when(analysisEngine.assess(1L, LocalDate.of(2026, 6, 15), 99L)).thenReturn(assessment);

        RecoveryChatHandler.RecoveryChatResult result = handler.handle(
                1L, "Should I deload next week?", null, false);

        verify(checkinService, never()).upsertCheckin(any(), any(), any());
        verify(analysisEngine).assess(1L, LocalDate.of(2026, 6, 15), 99L);

        JsonNode meta = objectMapper.readTree(result.metadataJson());
        assertThat(meta.path("signalsSaved").asBoolean()).isFalse();
        assertThat(meta.path("activeSessionId").asLong()).isEqualTo(99L);
        // Active session already running -> MONITOR_FIRST omitted, CREATE_DELOAD_PLAN offered
        assertThat(meta.path("actions")).hasSize(1);
        assertThat(meta.path("actions").get(0).path("id").asText()).isEqualTo("CREATE_DELOAD_PLAN");
    }

    @Test
    void painMention_returnsEmptyActionsAndSafetyPainFlag() throws Exception {
        RecoveryAssessmentDto assessment = new RecoveryAssessmentDto(
                11L, RecoveryStatus.PAIN_REQUIRES_ATTENTION, RecoveryTrend.STABLE, Confidence.LOW,
                FatigueClass.POTENTIAL_INJURY, List.of(), 2,
                new RecommendationDto(RecommendedAction.SEEK_ATTENTION, null, true), null, null);

        when(monitoringSessionRepository.findFirstByUserIdAndStatus(1L, MonitoringStatus.ACTIVE))
                .thenReturn(Optional.empty());
        when(checkinService.upsertCheckin(eq(1L), any(CheckinRequest.class), eq(CheckinSource.AI_CHAT)))
                .thenReturn(new CheckinUpsertResponse(null, assessment));

        RecoveryChatHandler.RecoveryChatResult result = handler.handle(
                1L, "I have sharp pain in my shoulder 7/10", null, false);

        JsonNode meta = objectMapper.readTree(result.metadataJson());
        assertThat(meta.path("type").asText()).isEqualTo("RECOVERY_CARD");
        assertThat(meta.path("actions")).isEmpty();
        assertThat(meta.path("safety").asText()).isEqualTo("PAIN");
        assertThat(result.reply().toLowerCase()).contains("healthcare professional");
        assertThat(result.reply()).doesNotContain("Create Deload Plan");
    }

    @Test
    void painMentionWithoutLevel_stillActivatesSafetyGateWithoutInventingPainLevel() throws Exception {
        RecoveryAssessmentDto assessment = new RecoveryAssessmentDto(
                12L, RecoveryStatus.MONITORING, RecoveryTrend.INSUFFICIENT_DATA, Confidence.LOW,
                FatigueClass.NONE, List.of(), 1,
                new RecommendationDto(RecommendedAction.MONITOR_FIRST, 4, true), null, null);

        when(monitoringSessionRepository.findFirstByUserIdAndStatus(1L, MonitoringStatus.ACTIVE))
                .thenReturn(Optional.empty());
        when(checkinService.upsertCheckin(eq(1L), any(CheckinRequest.class), eq(CheckinSource.AI_CHAT)))
                .thenReturn(new CheckinUpsertResponse(null, assessment));

        RecoveryChatHandler.RecoveryChatResult result = handler.handle(
                1L, "My wrist hurts during pushups", null, false);

        ArgumentCaptor<CheckinRequest> reqCaptor = ArgumentCaptor.forClass(CheckinRequest.class);
        verify(checkinService).upsertCheckin(eq(1L), reqCaptor.capture(), eq(CheckinSource.AI_CHAT));
        assertThat(reqCaptor.getValue().painArea()).isEqualTo("wrist");
        assertThat(reqCaptor.getValue().painLevel()).isNull();

        JsonNode meta = objectMapper.readTree(result.metadataJson());
        assertThat(meta.path("actions")).isEmpty();
        assertThat(meta.path("safety").asText()).isEqualTo("PAIN");
    }

    @Test
    void geminiOutOfRangeAction_isClampedBeforePersisting() {
        RecoveryAssessmentDto assessment = new RecoveryAssessmentDto(
                13L, RecoveryStatus.MONITORING, RecoveryTrend.INSUFFICIENT_DATA, Confidence.LOW,
                FatigueClass.TEMPORARY_FATIGUE, List.of(), 1,
                new RecommendationDto(RecommendedAction.MONITOR_FIRST, 4, true), null, null);

        when(monitoringSessionRepository.findFirstByUserIdAndStatus(1L, MonitoringStatus.ACTIVE))
                .thenReturn(Optional.empty());
        when(checkinService.upsertCheckin(eq(1L), any(CheckinRequest.class), eq(CheckinSource.AI_CHAT)))
                .thenReturn(new CheckinUpsertResponse(null, assessment));

        GeminiAssistantOutput.RecoveryAction badGemini = GeminiAssistantOutput.RecoveryAction.builder()
                .fatigue(99)
                .energy(-2)
                .sleepHours(20.0)
                .build();

        handler.handle(1L, "feeling off lately", badGemini, false);

        ArgumentCaptor<CheckinRequest> reqCaptor = ArgumentCaptor.forClass(CheckinRequest.class);
        verify(checkinService).upsertCheckin(eq(1L), reqCaptor.capture(), eq(CheckinSource.AI_CHAT));
        assertThat(reqCaptor.getValue().fatigue()).isEqualTo(5);
        assertThat(reqCaptor.getValue().energy()).isEqualTo(1);
        assertThat(reqCaptor.getValue().sleepHours()).isEqualByComparingTo("14.0");
    }
}
