package com.calisthenics.backend.aichat.service;

import com.calisthenics.backend.aichat.dto.AiAgentActionDto;
import com.calisthenics.backend.aichat.dto.GeminiAssistantOutput;
import com.calisthenics.backend.user.Role;
import com.calisthenics.backend.user.User;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class AppNavigationActionServiceTest {

    private ObjectMapper objectMapper;
    private AppNavigationActionService service;
    private User regularUser;
    private User adminUser;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        service = new AppNavigationActionService(objectMapper);
        regularUser = User.builder().id(1L).email("athlete@sky.app").role(Role.ROLE_USER).build();
        adminUser = User.builder().id(2L).email("admin@sky.app").role(Role.ROLE_ADMIN).build();
    }

    @Test
    void regression1_liveAnalyzePlanche_resolvesPlancheActionAndMetadata() throws Exception {
        AppNavigationActionService.NavigationResult res = resolveDeterministic("I want to live analyze my planche.", false);
        assertSingleNavigateAction(res, "LIVE_ANALYSIS", "Planche");
        assertThat(res.actions().get(0).getLabel()).isEqualTo("Open Planche Live Analysis");
        assertThat(res.reply()).doesNotContainIgnoringCase("Which exercise");
        assertThat(res.reply()).doesNotContainIgnoringCase("has started");
    }

    @Test
    void regression2_frontLeverLiveAnalysis_resolvesFrontLeverAction() throws Exception {
        AppNavigationActionService.NavigationResult res = resolveDeterministic("Take me to front lever live analysis.", false);
        assertSingleNavigateAction(res, "LIVE_ANALYSIS", "Front Lever");
        assertThat(res.actions().get(0).getLabel()).isEqualTo("Open Front Lever Live Analysis");
    }

    @Test
    void regression3_openLiveAnalysisForPullUps_preservesPullUpsExercise() throws Exception {
        AppNavigationActionService.NavigationResult res = resolveDeterministic("Can you open live analysis for pull-ups?", false);
        assertSingleNavigateAction(res, "LIVE_ANALYSIS", "Pull-ups");
        assertThat(res.actions().get(0).getLabel()).isEqualTo("Open Pull-ups Live Analysis");
    }

    @Test
    void regression4_openWorkoutHistory_resolvesWorkoutHistoryAction() throws Exception {
        AppNavigationActionService.NavigationResult res = resolveDeterministic("Open my workout history.", false);
        assertSingleNavigateAction(res, "WORKOUT_HISTORY", null);
    }

    @Test
    void regression5_showRecoveryDashboard_resolvesRecoveryDashboardAction() throws Exception {
        AppNavigationActionService.NavigationResult res = resolveDeterministic("Show my recovery dashboard.", false);
        assertSingleNavigateAction(res, "RECOVERY_DASHBOARD", null);
    }

    @Test
    void regression6_vietnameseSplitPlancheLiveAnalysis_resolvesPlancheAction() throws Exception {
        AppNavigationActionService.NavigationResult res = resolveDeterministic("Tôi muốn phân tích Planche trực tiếp.", true);
        assertSingleNavigateAction(res, "LIVE_ANALYSIS", "Planche");
        assertThat(res.actions().get(0).getLabel()).contains("Planche");
    }

    @Test
    void regression7_vietnameseLiveAnalysisWithoutExercise_opensLiveAnalysisSelectionWithoutRandomExercise() throws Exception {
        AppNavigationActionService.NavigationResult res = resolveDeterministic("Đưa tôi đến Live Analysis.", true);
        assertThat(res.actions()).hasSize(1);
        AiAgentActionDto action = res.actions().get(0);
        assertThat(action.getType()).isEqualTo("NAVIGATE");
        assertThat(action.getDestination()).isEqualTo("LIVE_ANALYSIS");
        assertThat(action.getParameters()).isEmpty();
        assertThat(res.metadataJson()).isNotNull();
    }

    @Test
    void regression8_analyzeTrainingProgress_resolvesProgressDashboardNotLiveAnalysis() throws Exception {
        AppNavigationActionService.NavigationResult res = resolveDeterministic("I want to analyze my training progress.", false);
        assertSingleNavigateAction(res, "PROGRESS_DASHBOARD", null);
    }

    @Test
    void specificPlancheVariationsAndDips_arePreservedWithoutCollapsingOrSubstituting() throws Exception {
        AppNavigationActionService.NavigationResult fullPlanche =
                resolveDeterministic("I want to live analyze my full planche.", false);
        assertSingleNavigateAction(fullPlanche, "LIVE_ANALYSIS", "Full Planche");

        AppNavigationActionService.NavigationResult straddlePlanche =
                resolveDeterministic("Open live analysis for straddle planche.", false);
        assertSingleNavigateAction(straddlePlanche, "LIVE_ANALYSIS", "Straddle Planche");

        AppNavigationActionService.NavigationResult dips =
                resolveDeterministic("Can you open live analysis for dips?", false);
        assertSingleNavigateAction(dips, "LIVE_ANALYSIS", "Dips");
    }

    @Test
    void conversationalProgressQuestions_doNotTriggerUnwantedNavigation() {
        assertThat(service.tryDeterministicNavigation("How is my Planche progressing?", false)).isEmpty();
        assertThat(service.tryDeterministicNavigation("How am I doing on my front lever?", false)).isEmpty();
        assertThat(service.tryDeterministicNavigation("Am I plateauing on pull-ups?", false)).isEmpty();
        assertThat(service.tryDeterministicNavigation("Tiến bộ Planche của tôi thế nào rồi?", true)).isEmpty();
    }

    @Test
    void workoutHistory_recovery_planner_progress_coaches_profile_aiCoach_resolveCorrectly() throws Exception {
        assertDestination("Show my workout history.", false, "WORKOUT_HISTORY");
        assertDestination("Open my recovery dashboard.", false, "RECOVERY_DASHBOARD");
        assertDestination("I want to create a new workout.", false, "WORKOUT_PLANNER");
        assertDestination("Open workout planner.", false, "WORKOUT_PLANNER");
        assertThat(service.tryDeterministicNavigation("Create a new workout plan.", false)).isEmpty();
        assertDestination("Show my progress.", false, "PROGRESS_DASHBOARD");
        assertDestination("I want to discover coaches.", false, "DISCOVER_COACHES");
        assertDestination("Open my profile.", false, "PROFILE");
        assertDestination("I want to talk to my coach.", false, "AI_COACH");
    }

    @Test
    void beginnerFrontLeverWorkout_extractsBothExerciseAndDifficulty() throws Exception {
        AppNavigationActionService.NavigationResult res =
                resolveDeterministic("Create a beginner front lever workout.", false);
        assertThat(res.actions()).hasSize(1);
        AiAgentActionDto action = res.actions().get(0);
        assertThat(action.getDestination()).isEqualTo("WORKOUT_PLANNER");
        assertThat(action.getParameters()).containsEntry("exercise", "Front Lever");
        assertThat(action.getParameters()).containsEntry("difficulty", "Beginner");
    }

    @Test
    void vietnameseRequests_resolveWithVietnameseLabels() throws Exception {
        AppNavigationActionService.NavigationResult plancheRes =
                resolveDeterministic("Mở phân tích động tác Planche.", true);
        assertSingleNavigateAction(plancheRes, "LIVE_ANALYSIS", "Planche");

        AppNavigationActionService.NavigationResult historyRes =
                resolveDeterministic("Tôi muốn xem lịch sử tập luyện.", true);
        assertSingleNavigateAction(historyRes, "WORKOUT_HISTORY", null);
    }

    @Test
    void ambiguousGenericExerciseAnalysis_returnsClarificationWithoutAction() {
        Optional<GeminiAssistantOutput> det = service.tryDeterministicNavigation("I want to analyze my exercise.", false);
        assertThat(det).isPresent();

        AppNavigationActionService.NavigationResult res = service.resolveAction(
                "I want to analyze my exercise.", det.get().getNavigationAction(), null, regularUser, false);

        assertThat(res.metadataJson()).isNull();
        assertThat(res.actions()).isEmpty();
        assertThat(res.reply()).containsIgnoringCase("Which exercise");
    }

    @Test
    void unregisteredOrRestrictedDestination_isRejectedSafely() {
        GeminiAssistantOutput.NavigationAction arbitraryRoute = GeminiAssistantOutput.NavigationAction.builder()
                .destination("admin/secret/delete_all")
                .build();
        AppNavigationActionService.NavigationResult arbitraryRes = service.resolveAction(
                "open admin secret", arbitraryRoute, null, regularUser, false);
        assertThat(arbitraryRes.metadataJson()).isNull();
        assertThat(arbitraryRes.actions()).isEmpty();

        Optional<GeminiAssistantOutput> adminReq = service.tryDeterministicNavigation("Open admin dashboard", false);
        assertThat(adminReq).isPresent();
        AppNavigationActionService.NavigationResult adminRes = service.resolveAction(
                "Open admin dashboard", adminReq.get().getNavigationAction(), null, regularUser, false);
        assertThat(adminRes.metadataJson()).isNull();
        assertThat(adminRes.actions()).isEmpty();
        assertThat(adminRes.reply()).containsIgnoringCase("restricted");
    }

    @Test
    void extractActionsFromMetadata_roundTripsStructuredActionsAndLegacyCards() throws Exception {
        AppNavigationActionService.NavigationResult res = resolveDeterministic("I want to live analyze my planche.", false);
        List<AiAgentActionDto> extracted = service.extractActionsFromMetadata(res.metadataJson());
        assertThat(extracted).hasSize(1);
        assertThat(extracted.get(0).getType()).isEqualTo("NAVIGATE");
        assertThat(extracted.get(0).getDestination()).isEqualTo("LIVE_ANALYSIS");
        assertThat(extracted.get(0).getParameters()).containsEntry("exercise", "Planche");

        String legacyMetadata = """
                {
                  "type": "APP_NAVIGATION",
                  "destination": "WORKOUT_HISTORY",
                  "parameters": {},
                  "title": "Workout History",
                  "description": "Review past workout sessions and logs.",
                  "actionLabel": "Open Workout History"
                }
                """;
        List<AiAgentActionDto> legacyExtracted = service.extractActionsFromMetadata(legacyMetadata);
        assertThat(legacyExtracted).hasSize(1);
        assertThat(legacyExtracted.get(0).getDestination()).isEqualTo("WORKOUT_HISTORY");
        assertThat(legacyExtracted.get(0).getLabel()).isEqualTo("Open Workout History");
    }

    private AppNavigationActionService.NavigationResult resolveDeterministic(String prompt, boolean isVn) {
        Optional<GeminiAssistantOutput> det = service.tryDeterministicNavigation(prompt, isVn);
        assertThat(det).as("Expected deterministic navigation for prompt: %s", prompt).isPresent();
        return service.resolveAction(prompt, det.get().getNavigationAction(), null, regularUser, isVn);
    }

    private void assertSingleNavigateAction(
            AppNavigationActionService.NavigationResult res,
            String expectedDestination,
            String expectedExercise
    ) throws Exception {
        assertThat(res.metadataJson()).isNotNull();
        assertThat(res.actions()).hasSize(1);
        AiAgentActionDto action = res.actions().get(0);
        assertThat(action.getType()).isEqualTo("NAVIGATE");
        assertThat(action.getDestination()).isEqualTo(expectedDestination);
        assertThat(action.getLabel()).isNotBlank();
        if (expectedExercise != null) {
            assertThat(action.getParameters()).containsEntry("exercise", expectedExercise);
        }

        JsonNode json = objectMapper.readTree(res.metadataJson());
        assertThat(json.get("type").asText()).isEqualTo("APP_NAVIGATION");
        assertThat(json.get("destination").asText()).isEqualTo(expectedDestination);
        assertThat(json.get("actions").isArray()).isTrue();
        assertThat(json.get("actions").size()).isEqualTo(1);
        if (expectedExercise != null) {
            assertThat(json.get("parameters").get("exercise").asText()).isEqualTo(expectedExercise);
        }
    }

    private void assertDestination(String prompt, boolean isVn, String expectedDestination) throws Exception {
        Optional<GeminiAssistantOutput> det = service.tryDeterministicNavigation(prompt, isVn);
        assertThat(det).isPresent();
        AppNavigationActionService.NavigationResult res = service.resolveAction(
                prompt, det.get().getNavigationAction(), null, adminUser, isVn);
        JsonNode json = objectMapper.readTree(res.metadataJson());
        assertThat(json.get("destination").asText()).isEqualTo(expectedDestination);
        assertThat(res.actions()).hasSize(1);
        assertThat(res.actions().get(0).getDestination()).isEqualTo(expectedDestination);
    }
}
