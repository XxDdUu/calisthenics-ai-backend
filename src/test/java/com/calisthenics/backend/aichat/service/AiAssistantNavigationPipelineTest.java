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
        assertNavigationResponse("I want to live analyze my planche.", "LIVE_ANALYSIS", "Planche");
        assertNavigationResponse("Take me to front lever live analysis.", "LIVE_ANALYSIS", "Front Lever");
        assertNavigationResponse("Can you open live analysis for pull-ups?", "LIVE_ANALYSIS", "Pull-ups");
        assertNavigationResponse("Open my workout history.", "WORKOUT_HISTORY", null);
        assertNavigationResponse("Show my recovery dashboard.", "RECOVERY_DASHBOARD", null);
        assertNavigationResponse("Tôi muốn phân tích Planche trực tiếp.", "LIVE_ANALYSIS", "Planche");
        assertNavigationResponse("Đưa tôi đến Live Analysis.", "LIVE_ANALYSIS", null);
        assertNavigationResponse("I want to analyze my training progress.", "PROGRESS_DASHBOARD", null);

        // Deterministic navigation should not depend on Gemini returning text-only responses
        verify(geminiApiClient, never()).callAssistant(anyString(), anyList());
    }

    @Test
    void plancheLiveAnalysis_serializesExactStructuredPayloadWithContentAndActions() throws Exception {
        SendAiMessageRequest req = SendAiMessageRequest.builder()
                .message("I want to live analyze my planche.")
                .build();

        AiMessageResponse response = aiAssistantService.sendMessage(7L, 42L, req);
        String jsonPayload = objectMapper.writeValueAsString(response);
        JsonNode root = objectMapper.readTree(jsonPayload);

        assertThat(root.get("intent").asText()).isEqualTo("APP_NAVIGATION");
        assertThat(root.get("content").asText()).isNotBlank();
        assertThat(root.get("actions").isArray()).isTrue();
        assertThat(root.get("actions").size()).isEqualTo(1);

        JsonNode action = root.get("actions").get(0);
        assertThat(action.get("type").asText()).isEqualTo("NAVIGATE");
        assertThat(action.get("destination").asText()).isEqualTo("LIVE_ANALYSIS");
        assertThat(action.get("parameters").get("exercise").asText()).isEqualTo("Planche");
        assertThat(action.get("label").asText()).isEqualTo("Open Planche Live Analysis");
        assertThat(action.get("description").asText()).isNotBlank();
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
                .intent("APP_NAVIGATION")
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
                .message("I'm ready to test my straddle planche form on camera right now")
                .build();

        AiMessageResponse response = aiAssistantService.sendMessage(7L, 42L, req);

        assertThat(response.getIntent()).isEqualTo("APP_NAVIGATION");
        assertThat(response.getActions()).hasSize(1);
        AiAgentActionDto action = response.getActions().get(0);
        assertThat(action.getType()).isEqualTo("NAVIGATE");
        assertThat(action.getDestination()).isEqualTo("LIVE_ANALYSIS");
        assertThat(action.getParameters()).containsEntry("exercise", "Straddle Planche");
    }

    private void assertNavigationResponse(String message, String expectedDestination, String expectedExercise) {
        AiMessageResponse response = aiAssistantService.sendMessage(
                7L, 42L, SendAiMessageRequest.builder().message(message).build());

        assertThat(response.getIntent()).as("Intent for '%s'", message).isEqualTo("APP_NAVIGATION");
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
