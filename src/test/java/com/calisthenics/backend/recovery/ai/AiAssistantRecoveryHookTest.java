package com.calisthenics.backend.recovery.ai;

import com.calisthenics.backend.aichat.dto.AiMessageResponse;
import com.calisthenics.backend.aichat.dto.GeminiAssistantOutput;
import com.calisthenics.backend.aichat.dto.SendAiMessageRequest;
import com.calisthenics.backend.aichat.entity.AiConversation;
import com.calisthenics.backend.aichat.entity.AiMessage;
import com.calisthenics.backend.aichat.repository.AiConversationRepository;
import com.calisthenics.backend.aichat.repository.AiMessageRepository;
import com.calisthenics.backend.aichat.service.AiWorkoutRecommendationService;
import com.calisthenics.backend.aichat.service.UserAiWorkoutToolService;
import com.calisthenics.backend.aichat.service.WorkoutPlanChangePreviewService;
import com.calisthenics.backend.aichat.service.impl.AiAssistantServiceImpl;
import com.calisthenics.backend.aiworkout.gemini.GeminiApiClient;
import com.calisthenics.backend.aiworkout.service.AiWorkoutPlanService;
import com.calisthenics.backend.analytics.repository.PersonalRecordRepository;
import com.calisthenics.backend.analytics.service.PersonalRecordService;
import com.calisthenics.backend.bodymetrics.repository.ClientBodyMeasurementRepository;
import com.calisthenics.backend.exercise.ExerciseRepository;
import com.calisthenics.backend.profile.repository.ClientProfileRepository;
import com.calisthenics.backend.profile.repository.CoachProfileRepository;
import com.calisthenics.backend.user.Role;
import com.calisthenics.backend.user.User;
import com.calisthenics.backend.user.UserRepository;
import com.calisthenics.backend.workout.WorkoutSessionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AiAssistantRecoveryHookTest {

    @Mock private AiConversationRepository aiConversationRepository;
    @Mock private AiMessageRepository aiMessageRepository;
    @Mock private UserRepository userRepository;
    @Mock private ClientProfileRepository clientProfileRepository;
    @Mock private PersonalRecordRepository personalRecordRepository;
    @Mock private PersonalRecordService personalRecordService;
    @Mock private WorkoutSessionRepository workoutSessionRepository;
    @Mock private AiWorkoutPlanService aiWorkoutPlanService;
    @Mock private GeminiApiClient geminiApiClient;
    @Mock private ExerciseRepository exerciseRepository;
    @Mock private ClientBodyMeasurementRepository measurementRepository;
    @Mock private CoachProfileRepository coachProfileRepository;
    @Mock private UserAiWorkoutToolService userAiWorkoutToolService;
    @Mock private WorkoutPlanChangePreviewService workoutPlanChangePreviewService;
    @Mock private AiWorkoutRecommendationService aiWorkoutRecommendationService;
    @Mock private RecoveryContextService recoveryContextService;
    @Mock private RecoveryChatHandler recoveryChatHandler;

    private AiAssistantServiceImpl service;
    private User user;
    private AiConversation conversation;

    @BeforeEach
    void setUp() {
        service = new AiAssistantServiceImpl(
                aiConversationRepository, aiMessageRepository, userRepository,
                clientProfileRepository, personalRecordRepository, personalRecordService,
                workoutSessionRepository, aiWorkoutPlanService, geminiApiClient,
                exerciseRepository, new ObjectMapper(), measurementRepository,
                coachProfileRepository, userAiWorkoutToolService,
                workoutPlanChangePreviewService, aiWorkoutRecommendationService);
        ReflectionTestUtils.setField(service, "recoveryContextService", recoveryContextService);
        ReflectionTestUtils.setField(service, "recoveryChatHandler", recoveryChatHandler);

        user = User.builder().id(1L).email("u@test.com").fullName("Alex").role(Role.ROLE_USER).build();
        conversation = AiConversation.builder()
                .id(10L).user(user).title("New Conversation")
                .createdAt(ZonedDateTime.now()).updatedAt(ZonedDateTime.now()).build();

        when(aiConversationRepository.findByIdAndUserId(10L, 1L)).thenReturn(Optional.of(conversation));
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(clientProfileRepository.findByUserId(1L)).thenReturn(Optional.empty());
        when(measurementRepository.findFirstByClientIdOrderByMeasuredAtDesc(1L)).thenReturn(Optional.empty());
        when(personalRecordRepository.findByUserIdOrderByAchievedAtDesc(1L)).thenReturn(Collections.emptyList());
        when(workoutSessionRepository.findByUserIdAndStatusOrderByWorkoutDateDesc(eq(1L), any()))
                .thenReturn(Collections.emptyList());
        when(aiMessageRepository.findTop15ByConversationIdOrderByCreatedAtDesc(10L)).thenReturn(new ArrayList<>());
        when(aiMessageRepository.findByConversationIdOrderByCreatedAtAsc(10L)).thenReturn(new ArrayList<>());
        when(workoutPlanChangePreviewService.findActivePendingPreview(1L, 10L)).thenReturn(Optional.empty());
        when(aiMessageRepository.save(any(AiMessage.class))).thenAnswer(inv -> {
            AiMessage m = inv.getArgument(0);
            if (m.getId() == null) m.setId(101L);
            if (m.getCreatedAt() == null) m.setCreatedAt(ZonedDateTime.now());
            return m;
        });
    }

    @Test
    void whenGeminiReturnsEmpty_recoveryHookIsStrictNoOpPerA8() {
        when(recoveryContextService.formatContextForPrompt(1L)).thenReturn("");
        when(geminiApiClient.callAssistant(anyString(), anyList())).thenReturn(Optional.empty());

        AiMessageResponse resp = service.sendMessage(1L, 10L,
                new SendAiMessageRequest("I've been feeling quite exhausted these past few days", null, null, null));

        verify(recoveryChatHandler, never()).handle(any(), any(), any(), anyBoolean());
        assertThat(resp.getIntent()).isNotEqualTo("RECOVERY_CHECK");
    }

    @Test
    void whenGeminiReturnsRecoveryCheck_delegatesToHandlerAndIncludesRecoveryContextInPrompt() {
        when(recoveryContextService.formatContextForPrompt(1L))
                .thenReturn("\nUser Recovery Memory: recent 7-day fatigue=4.5/5\n");

        GeminiAssistantOutput.RecoveryAction action = GeminiAssistantOutput.RecoveryAction.builder()
                .fatigue(5).persistent(true).build();
        when(geminiApiClient.callAssistant(anyString(), anyList())).thenReturn(Optional.of(
                GeminiAssistantOutput.builder()
                        .intent("RECOVERY_CHECK")
                        .reply("raw llm reply")
                        .recoveryAction(action)
                        .build()));

        String cardJson = "{\"type\":\"RECOVERY_CARD\",\"signalsSaved\":true,\"actions\":[]}";
        when(recoveryChatHandler.handle(eq(1L), anyString(), eq(action), eq(false)))
                .thenReturn(new RecoveryChatHandler.RecoveryChatResult("Empathetic recovery reply", cardJson, "RECOVERY_CHECK"));

        AiMessageResponse resp = service.sendMessage(1L, 10L,
                new SendAiMessageRequest("I've been feeling quite exhausted these past few days", null, null, null));

        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);
        verify(geminiApiClient).callAssistant(promptCaptor.capture(), anyList());
        assertThat(promptCaptor.getValue()).contains("User Recovery Memory: recent 7-day fatigue=4.5/5");
        assertThat(promptCaptor.getValue()).contains("'RECOVERY_CHECK'");

        assertThat(resp.getIntent()).isEqualTo("RECOVERY_CHECK");
        assertThat(resp.getContent()).isEqualTo("Empathetic recovery reply");
        assertThat(resp.getMetadata()).isEqualTo(cardJson);
    }
}
