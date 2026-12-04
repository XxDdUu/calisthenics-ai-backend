package com.calisthenics.backend.aichat.service;

import com.calisthenics.backend.aichat.dto.AiAgentActionDto;
import com.calisthenics.backend.aichat.dto.AiMessageResponse;
import com.calisthenics.backend.aichat.dto.GeminiAssistantOutput;
import com.calisthenics.backend.aichat.dto.SendAiMessageRequest;
import com.calisthenics.backend.aichat.entity.AiConversation;
import com.calisthenics.backend.aichat.entity.AiMessage;
import com.calisthenics.backend.aichat.repository.AiConversationRepository;
import com.calisthenics.backend.aichat.repository.AiMessageRepository;
import com.calisthenics.backend.aichat.service.impl.AiAssistantServiceImpl;
import com.calisthenics.backend.aiworkout.gemini.GeminiApiClient;
import com.calisthenics.backend.aiworkout.service.AiWorkoutPlanService;
import com.calisthenics.backend.analytics.repository.PersonalRecordRepository;
import com.calisthenics.backend.analytics.service.PersonalRecordService;
import com.calisthenics.backend.bodymetrics.repository.ClientBodyMeasurementRepository;
import com.calisthenics.backend.exercise.ExerciseRepository;
import com.calisthenics.backend.profile.repository.ClientProfileRepository;
import com.calisthenics.backend.profile.repository.CoachProfileRepository;
import com.calisthenics.backend.recovery.ai.RecoveryChatHandler;
import com.calisthenics.backend.user.Role;
import com.calisthenics.backend.user.User;
import com.calisthenics.backend.user.UserRepository;
import com.calisthenics.backend.workout.WorkoutSessionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * End-to-end service pipeline test verifying that AiAssistantServiceImpl emits structured
 * executable navigation actions for explicit navigation requests while keeping ordinary
 * conversational questions on the Gemini text path.
 */
@ExtendWith(MockitoExtension.class)
class AiAssistantNavigationPipelineTest {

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
    @Mock private RecoveryChatHandler recoveryChatHandler;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @InjectMocks
    private AiAssistantServiceImpl aiAssistantService;

    private User athlete;
    private AiConversation conversation;
    private AtomicLong msgIdSeq;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(
                aiAssistantService,
                "appNavigationActionService",
                new AppNavigationActionService(objectMapper)
        );
        ReflectionTestUtils.setField(
                aiAssistantService,
                "recoveryChatHandler",
                recoveryChatHandler
        );

        athlete = User.builder()
                .id(7L)
                .email("athlete@sky.app")
                .fullName("SKY Athlete")
                .role(Role.ROLE_USER)
                .build();

        conversation = AiConversation.builder()
                .id(42L)
                .user(athlete)
                .title("New Conversation")
                .createdAt(ZonedDateTime.now())
                .updatedAt(ZonedDateTime.now())
                .build();

        msgIdSeq = new AtomicLong(100L);

        lenient().when(aiConversationRepository.findByIdAndUserId(42L, 7L)).thenReturn(Optional.of(conversation));
        lenient().when(userRepository.findById(7L)).thenReturn(Optional.of(athlete));
        lenient().when(clientProfileRepository.findByUserId(7L)).thenReturn(Optional.empty());
        lenient().when(personalRecordRepository.findByUserIdOrderByAchievedAtDesc(7L)).thenReturn(List.of());
        lenient().when(aiMessageRepository.findByConversationIdOrderByCreatedAtAsc(42L)).thenReturn(List.of());
        lenient().when(aiConversationRepository.save(any(AiConversation.class))).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(aiMessageRepository.save(any(AiMessage.class))).thenAnswer(inv -> {
            AiMessage m = inv.getArgument(0);
            if (m.getId() == null) {
                m.setId(msgIdSeq.incrementAndGet());
            }
            if (m.getCreatedAt() == null) {
                m.setCreatedAt(ZonedDateTime.now());
            }
            return m;
        });
    }

    @Test
    void allEightRegressionPrompts_produceStructuredNavigationActionsInAiMessageResponse() throws Exception {
        assertNavigationResponse("I want to live analyze my planche.", "LIVE_ANALYSIS", "LIVE_ANALYSIS", "Planche");
        assertNavigationResponse("Take me to front lever live analysis.", "LIVE_ANALYSIS", "LIVE_ANALYSIS", "Front Lever");
        assertNavigationResponse("Can you open live analysis for pull-ups?", "LIVE_ANALYSIS", "LIVE_ANALYSIS", "Pull-ups");
        assertNavigationResponse("Open my workout history.", "APP_NAVIGATION", "WORKOUT_HISTORY", null);
        assertNavigationResponse("Show my recovery dashboard.", "APP_NAVIGATION", "RECOVERY_DASHBOARD", null);
        assertNavigationResponse("Tôi muốn phân tích Planche trực tiếp.", "LIVE_ANALYSIS", "LIVE_ANALYSIS", "Planche");
        assertNavigationResponse("Đưa tôi đến Live Analysis.", "LIVE_ANALYSIS", "LIVE_ANALYSIS", null);
        assertNavigationResponse("I want to analyze my training progress.", "APP_NAVIGATION", "PROGRESS_DASHBOARD", null);

        // Deterministic navigation should not depend on Gemini or invoke Workout Plan Audit
        verify(geminiApiClient, never()).callAssistant(anyString(), anyList());
        verify(aiWorkoutRecommendationService, never()).consultWorkoutPlan(anyLong(), anyString(), any(), any(Boolean.class));
    }

    @Test
    void plancheLiveAnalysis_serializesExactStructuredPayloadWithContentAndActions() throws Exception {
        SendAiMessageRequest req = SendAiMessageRequest.builder()
                .message("I want to live analyze my planche.")
                .build();

        AiMessageResponse response = aiAssistantService.sendMessage(7L, 42L, req);
        String jsonPayload = objectMapper.writeValueAsString(response);
        JsonNode root = objectMapper.readTree(jsonPayload);

        assertThat(root.get("intent").asText()).isEqualTo("LIVE_ANALYSIS");
        assertThat(root.get("content").asText()).isNotBlank();
        assertThat(root.get("actions").isArray()).isTrue();
        assertThat(root.get("actions").size()).isEqualTo(1);

        JsonNode action = root.get("actions").get(0);
        assertThat(action.get("type").asText()).isEqualTo("NAVIGATE");
        assertThat(action.get("destination").asText()).isEqualTo("LIVE_ANALYSIS");
        assertThat(action.get("parameters").get("exercise").asText()).isEqualTo("Planche");
        assertThat(action.get("label").asText()).isEqualTo("Open Planche Live Analysis");
        assertThat(action.get("description").asText()).isNotBlank();

        verify(aiWorkoutRecommendationService, never()).consultWorkoutPlan(anyLong(), anyString(), any(), any(Boolean.class));
    }

    @Test
    void negativeRegression_liveAnalysisAndFormCameraPromptsNeverExecuteWorkoutPlanAudit() {
        assertNavigationResponse("Open front lever live analysis", "LIVE_ANALYSIS", "LIVE_ANALYSIS", "Front Lever");
        assertNavigationResponse("Analyze my front lever using the camera.", "LIVE_ANALYSIS", "LIVE_ANALYSIS", "Front Lever");
        assertNavigationResponse("I want to check my planche form.", "LIVE_ANALYSIS", "LIVE_ANALYSIS", "Planche");
        assertNavigationResponse("Open real-time movement analysis.", "LIVE_ANALYSIS", "LIVE_ANALYSIS", null);
        assertNavigationResponse("Mở Live Analysis cho Front Lever.", "LIVE_ANALYSIS", "LIVE_ANALYSIS", "Front Lever");

        verify(aiWorkoutRecommendationService, never()).consultWorkoutPlan(anyLong(), anyString(), any(), any(Boolean.class));
    }

    @Test
    void negativeRegression_workoutPlanAuditPromptsExecuteAuditAndNeverEmitLiveAnalysis() {
        when(aiWorkoutRecommendationService.consultWorkoutPlan(anyLong(), anyString(), any(), any(Boolean.class)))
                .thenReturn(new AiWorkoutRecommendationService.ConsultationOutcome(
                        "WORKOUT_CONSULTATION", "Audit report", "{\"type\":\"WORKOUT_CONSULTATION\"}", null));

        for (String auditPrompt : List.of(
                "Audit my workout plan",
                "Check my weekly training volume",
                "Audit my planche training program.",
                "Kiểm tra volume giáo án của tôi."
        )) {
            AiMessageResponse response = aiAssistantService.sendMessage(
                    7L, 42L, SendAiMessageRequest.builder().message(auditPrompt).build());
            assertThat(response.getIntent()).as("Intent for '%s'", auditPrompt).isEqualTo("WORKOUT_PLAN_AUDIT");
            assertThat(response.getActions()).as("No navigation action for '%s'", auditPrompt).isEmpty();
        }
    }

    @Test
    void negativeRegression_progressAndRecoveryPromptsNeverExecuteWorkoutPlanAudit() {
        when(geminiApiClient.callAssistant(anyString(), anyList())).thenReturn(Optional.of(
                GeminiAssistantOutput.builder()
                        .intent("PROGRESS_ANALYSIS")
                        .reply("Your Planche hold has improved steadily.")
                        .build()
        ));

        AiMessageResponse enProgress = aiAssistantService.sendMessage(
                7L, 42L, SendAiMessageRequest.builder().message("How is my planche progressing?").build());
        assertThat(enProgress.getIntent()).isEqualTo("PROGRESS_ANALYSIS");
        assertThat(enProgress.getActions()).isEmpty();

        AiMessageResponse viProgress = aiAssistantService.sendMessage(
                7L, 42L, SendAiMessageRequest.builder().message("Đánh giá tiến độ tập Planche.").build());
        assertThat(viProgress.getIntent()).isEqualTo("PROGRESS_ANALYSIS");
        assertThat(viProgress.getActions()).isEmpty();

        when(recoveryChatHandler.handle(anyLong(), anyString(), any(), any(Boolean.class)))
                .thenReturn(new RecoveryChatHandler.RecoveryChatResult(
                        "Recovery looks solid.", "{\"type\":\"RECOVERY_CARD\"}", "RECOVERY_CHECK"));
        when(geminiApiClient.callAssistant(anyString(), anyList())).thenReturn(Optional.of(
                GeminiAssistantOutput.builder()
                        .intent("RECOVERY_ANALYSIS")
                        .reply("Checking your recovery status.")
                        .build()
        ));

        AiMessageResponse recovery = aiAssistantService.sendMessage(
                7L, 42L, SendAiMessageRequest.builder().message("Check my recovery").build());
        assertThat(recovery.getIntent()).isEqualTo("RECOVERY_ANALYSIS");
        assertThat(recovery.getActions()).isEmpty();

        verify(aiWorkoutRecommendationService, never()).consultWorkoutPlan(anyLong(), anyString(), any(), any(Boolean.class));
    }

    @Test
    void guardrailRejectsIncompatibleGeminiWorkoutConsultationToolCallForProgressQuestion() {
        when(geminiApiClient.callAssistant(anyString(), anyList())).thenReturn(Optional.of(
                GeminiAssistantOutput.builder()
                        .intent("WORKOUT_CONSULTATION")
                        .reply("Your Planche hold has improved from 8s to 12s.")
                        .build()
        ));

        AiMessageResponse response = aiAssistantService.sendMessage(
                7L, 42L, SendAiMessageRequest.builder().message("How has my planche improved?").build());

        assertThat(response.getIntent()).isEqualTo("PROGRESS_ANALYSIS");
        assertThat(response.getActions()).isEmpty();
        verify(aiWorkoutRecommendationService, never()).consultWorkoutPlan(anyLong(), anyString(), any(), any(Boolean.class));
    }

    @Test
    void conversationalProgressQuestion_usesGeminiAndDoesNotEmitNavigationActions() {
        GeminiAssistantOutput geminiProgressReply = GeminiAssistantOutput.builder()
                .intent("PROGRESS_ANALYSIS")
                .reply("Your Full Planche hold is trending up steadily—great isometric progression!")
                .build();
        when(geminiApiClient.callAssistant(anyString(), anyList())).thenReturn(Optional.of(geminiProgressReply));

        SendAiMessageRequest req = SendAiMessageRequest.builder()
                .message("How is my Planche progressing?")
                .build();

        AiMessageResponse response = aiAssistantService.sendMessage(7L, 42L, req);

        verify(geminiApiClient).callAssistant(anyString(), anyList());
        assertThat(response.getIntent()).isEqualTo("PROGRESS_ANALYSIS");
        assertThat(response.getContent()).contains("Planche");
        assertThat(response.getActions()).isEmpty();
    }

    @Test
    void geminiClassifiedNavigationIntent_alsoProducesStructuredNavigationAction() {
        GeminiAssistantOutput geminiNavReply = GeminiAssistantOutput.builder()
                .intent("LIVE_ANALYSIS")
                .reply("Let's get your camera ready for Straddle Planche form analysis.")
                .navigationAction(GeminiAssistantOutput.NavigationAction.builder()
                        .destination("LIVE_ANALYSIS")
                        .exercise("Straddle Planche")
                        .isAmbiguous(false)
                        .build())
                .build();
        when(geminiApiClient.callAssistant(anyString(), anyList())).thenReturn(Optional.of(geminiNavReply));

        // Indirect phrasing not caught deterministically, classified by Gemini
        SendAiMessageRequest req = SendAiMessageRequest.builder()
                .message("I'm ready to test my straddle planche form right now")
                .build();

        AiMessageResponse response = aiAssistantService.sendMessage(7L, 42L, req);

        assertThat(response.getIntent()).isEqualTo("LIVE_ANALYSIS");
        assertThat(response.getActions()).hasSize(1);
        AiAgentActionDto action = response.getActions().get(0);
        assertThat(action.getType()).isEqualTo("NAVIGATE");
        assertThat(action.getDestination()).isEqualTo("LIVE_ANALYSIS");
        assertThat(action.getParameters()).containsEntry("exercise", "Straddle Planche");
    }

    private void assertNavigationResponse(
            String message,
            String expectedIntent,
            String expectedDestination,
            String expectedExercise
    ) {
        AiMessageResponse response = aiAssistantService.sendMessage(
                7L, 42L, SendAiMessageRequest.builder().message(message).build());

        assertThat(response.getIntent()).as("Intent for '%s'", message).isEqualTo(expectedIntent);
        assertThat(response.getContent()).isNotBlank();
        assertThat(response.getActions()).as("Actions for '%s'", message).hasSize(1);

        AiAgentActionDto action = response.getActions().get(0);
        assertThat(action.getType()).isEqualTo("NAVIGATE");
        assertThat(action.getDestination()).isEqualTo(expectedDestination);
        assertThat(action.getLabel()).isNotBlank();
        if (expectedExercise != null) {
            assertThat(action.getParameters()).containsEntry("exercise", expectedExercise);
        } else {
            assertThat(action.getParameters()).doesNotContainKey("exercise");
        }
    }
}
