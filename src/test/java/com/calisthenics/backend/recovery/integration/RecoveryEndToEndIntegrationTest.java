package com.calisthenics.backend.recovery.integration;

import com.calisthenics.backend.aichat.dto.GeminiAssistantOutput;
import com.calisthenics.backend.aiworkout.gemini.GeminiApiClient;
import com.calisthenics.backend.exercise.DifficultyLevel;
import com.calisthenics.backend.exercise.Exercise;
import com.calisthenics.backend.exercise.ExerciseCategory;
import com.calisthenics.backend.exercise.ExerciseOrigin;
import com.calisthenics.backend.exercise.ExerciseRepository;
import com.calisthenics.backend.exercise.ExerciseStatus;
import com.calisthenics.backend.recovery.service.RecoveryMonitoringService;
import com.calisthenics.backend.security.JwtTokenProvider;
import com.calisthenics.backend.security.UserPrincipal;
import com.calisthenics.backend.user.Role;
import com.calisthenics.backend.user.User;
import com.calisthenics.backend.user.UserRepository;
import com.calisthenics.backend.workoutplan.entity.WorkoutPlan;
import com.calisthenics.backend.workoutplan.entity.WorkoutPlanDay;
import com.calisthenics.backend.workoutplan.entity.WorkoutPlanExercise;
import com.calisthenics.backend.workoutplan.repository.WorkoutPlanRepository;
import com.calisthenics.backend.workoutplan.type.WorkoutDayOfWeek;
import com.calisthenics.backend.workoutplan.type.WorkoutSessionType;
import com.calisthenics.backend.workoutplan.type.WorkoutSplitType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.recovery.scheduler.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(RecoveryEndToEndIntegrationTest.TestClockConfig.class)
class RecoveryEndToEndIntegrationTest {

    @TestConfiguration
    static class TestClockConfig {
        @Bean
        @Primary
        MutableTestClock mutableTestClock() {
            return new MutableTestClock(Instant.parse("2026-05-10T10:00:00Z"));
        }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JwtTokenProvider jwtTokenProvider;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private MutableTestClock testClock;
    @Autowired private UserRepository userRepository;
    @Autowired private ExerciseRepository exerciseRepository;
    @Autowired private WorkoutPlanRepository workoutPlanRepository;
    @Autowired private RecoveryMonitoringService monitoringService;

    @MockBean private GeminiApiClient geminiApiClient;

    private User athlete;
    private String athleteToken;
    private WorkoutPlan sourcePlan;

    private void cleanDb() {
        jdbcTemplate.update("UPDATE recovery_monitoring_sessions SET baseline_assessment_id = NULL, final_assessment_id = NULL");
        jdbcTemplate.update("DELETE FROM training_plan_adjustments");
        jdbcTemplate.update("DELETE FROM user_recovery_checkins");
        jdbcTemplate.update("DELETE FROM recovery_assessments");
        jdbcTemplate.update("DELETE FROM recovery_monitoring_sessions");
        jdbcTemplate.update("DELETE FROM ai_workout_plan_change_previews");
        jdbcTemplate.update("DELETE FROM ai_messages");
        jdbcTemplate.update("DELETE FROM ai_conversations");
        jdbcTemplate.update("DELETE FROM workout_plan_exercises");
        jdbcTemplate.update("DELETE FROM workout_plan_days");
        jdbcTemplate.update("DELETE FROM workout_plans");
        jdbcTemplate.update("DELETE FROM exercises");
        jdbcTemplate.update("DELETE FROM users");
    }

    @BeforeEach
    void setUp() {
        cleanDb();
        testClock.setDate(LocalDate.of(2026, 5, 10));

        athlete = userRepository.save(User.builder()
                .email("recovery_e2e@test.com")
                .fullName("Recovery Athlete")
                .role(Role.ROLE_USER)
                .build());
        athleteToken = jwtTokenProvider.generateAccessTokenFromUserPrincipal(UserPrincipal.create(athlete));

        Exercise pushUp = exerciseRepository.save(Exercise.builder()
                .name("Push-Up").code("PUSH_UP").category(ExerciseCategory.PUSH)
                .difficulty(DifficultyLevel.BEGINNER).status(ExerciseStatus.PUBLISHED)
                .origin(ExerciseOrigin.MANUAL).active(true).build());
        Exercise pullUp = exerciseRepository.save(Exercise.builder()
                .name("Pull-Up").code("PULL_UP").category(ExerciseCategory.PULL)
                .difficulty(DifficultyLevel.INTERMEDIATE).status(ExerciseStatus.PUBLISHED)
                .origin(ExerciseOrigin.MANUAL).active(true).build());
        Exercise frontLever = exerciseRepository.save(Exercise.builder()
                .name("Front Lever Hold").code("FRONT_LEVER").category(ExerciseCategory.SKILL)
                .difficulty(DifficultyLevel.ADVANCED).status(ExerciseStatus.PUBLISHED)
                .origin(ExerciseOrigin.MANUAL).active(true).build());
        Exercise squat = exerciseRepository.save(Exercise.builder()
                .name("Pistol Squat").code("PISTOL_SQUAT").category(ExerciseCategory.LEGS)
                .difficulty(DifficultyLevel.INTERMEDIATE).status(ExerciseStatus.PUBLISHED)
                .origin(ExerciseOrigin.MANUAL).active(true).build());

        sourcePlan = buildWorkoutPlan(athlete, "Strength & Skills PPL", pushUp, pullUp, frontLever, squat);
        when(geminiApiClient.callAssistant(anyString(), anyList())).thenReturn(Optional.empty());
    }

    @AfterEach
    void tearDown() {
        cleanDb();
    }

    private WorkoutPlan buildWorkoutPlan(User owner, String name, Exercise pushUp, Exercise pullUp,
                                         Exercise frontLever, Exercise squat) {
        WorkoutPlan plan = WorkoutPlan.builder()
                .user(owner)
                .name(name)
                .description("Original 6-day strength and skill plan")
                .splitType(WorkoutSplitType.PPL)
                .active(true)
                .build();

        for (WorkoutDayOfWeek dow : WorkoutDayOfWeek.values()) {
            WorkoutPlanDay day = WorkoutPlanDay.builder()
                    .workoutPlan(plan)
                    .dayOfWeek(dow)
                    .displayOrder(dow.getOrder())
                    .restDay(dow == WorkoutDayOfWeek.SUNDAY)
                    .sessionType(switch (dow) {
                        case MONDAY, THURSDAY -> WorkoutSessionType.PUSH;
                        case TUESDAY, FRIDAY -> WorkoutSessionType.PULL;
                        case WEDNESDAY, SATURDAY -> WorkoutSessionType.LEGS;
                        case SUNDAY -> WorkoutSessionType.REST;
                    })
                    .build();

            if (dow == WorkoutDayOfWeek.MONDAY || dow == WorkoutDayOfWeek.THURSDAY) {
                day.getExercises().add(WorkoutPlanExercise.builder()
                        .workoutPlanDay(day).exercise(pushUp)
                        .sets(5).reps(12).restSeconds(90).displayOrder(1).notes("Full ROM").build());
                day.getExercises().add(WorkoutPlanExercise.builder()
                        .workoutPlanDay(day).exercise(frontLever)
                        .sets(4).durationSeconds(15).restSeconds(120).displayOrder(2).notes("Skill work").build());
            } else if (dow == WorkoutDayOfWeek.TUESDAY || dow == WorkoutDayOfWeek.FRIDAY) {
                day.getExercises().add(WorkoutPlanExercise.builder()
                        .workoutPlanDay(day).exercise(pullUp)
                        .sets(5).reps(8).restSeconds(120).displayOrder(1).notes("Chest to bar").build());
            } else if (dow == WorkoutDayOfWeek.WEDNESDAY || dow == WorkoutDayOfWeek.SATURDAY) {
                day.getExercises().add(WorkoutPlanExercise.builder()
                        .workoutPlanDay(day).exercise(squat)
                        .sets(4).reps(6).restSeconds(90).displayOrder(1).notes("Controlled tempo").build());
            }
            plan.getDays().add(day);
        }
        return workoutPlanRepository.save(plan);
    }

    /**
     * Deep content snapshot of a WorkoutPlan (excluding only the active flag when ignoreActiveFlag=true)
     * to guarantee byte-identical plan immutability.
     */
    private String snapshotPlanContent(Long planId, boolean includeActiveFlag) {
        return transactionTemplate.execute(status -> {
            WorkoutPlan p = workoutPlanRepository.findById(planId).orElseThrow();
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("id", p.getId());
            root.put("name", p.getName());
            root.put("description", p.getDescription());
            root.put("splitType", p.getSplitType().name());
            root.put("aiGenerated", p.isAiGenerated());
            if (includeActiveFlag) {
                root.put("active", p.isActive());
            }
            List<Map<String, Object>> days = p.getDays().stream()
                    .sorted(Comparator.comparing(WorkoutPlanDay::getDisplayOrder))
                    .map(d -> {
                        Map<String, Object> dm = new LinkedHashMap<>();
                        dm.put("id", d.getId());
                        dm.put("dayOfWeek", d.getDayOfWeek().name());
                        dm.put("sessionType", d.getSessionType() != null ? d.getSessionType().name() : null);
                        dm.put("name", d.getName());
                        dm.put("restDay", d.isRestDay());
                        dm.put("displayOrder", d.getDisplayOrder());
                        List<Map<String, Object>> exs = d.getExercises().stream()
                                .sorted(Comparator.comparing(WorkoutPlanExercise::getDisplayOrder))
                                .map(e -> {
                                    Map<String, Object> em = new LinkedHashMap<>();
                                    em.put("id", e.getId());
                                    em.put("exerciseId", e.getExercise().getId());
                                    em.put("sets", e.getSets());
                                    em.put("reps", e.getReps());
                                    em.put("durationSeconds", e.getDurationSeconds());
                                    em.put("restSeconds", e.getRestSeconds());
                                    em.put("displayOrder", e.getDisplayOrder());
                                    em.put("notes", e.getNotes());
                                    return em;
                                }).toList();
                        dm.put("exercises", exs);
                        return dm;
                    }).toList();
            root.put("days", days);
            try {
                return objectMapper.writeValueAsString(root);
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
    }

    private Long createAiConversation() throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/ai/conversations")
                        .header("Authorization", "Bearer " + athleteToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8)).get("id").asLong();
    }

    // -----------------------------------------------------------------------
    // Scenario 1: User reports feeling tired once
    // -----------------------------------------------------------------------
    @Test
    @DisplayName("Scenario 1: User reports feeling tired once (REST + AI Chat) -> temporary fatigue, monitor first, plan untouched")
    void scenario1_userReportsFeelingTiredOnce() throws Exception {
        String beforePlan = snapshotPlanContent(sourcePlan.getId(), true);

        // Via AI Chat with Gemini classifying RECOVERY_CHECK and extracting fatigue only
        Long convId = createAiConversation();
        String geminiJson = """
                {
                  "intent": "RECOVERY_CHECK",
                  "reply": "Got it, let's check your recovery.",
                  "recovery_action": {
                    "fatigue": 4,
                    "persistent": false,
                    "pain_mentioned": false
                  }
                }
                """;
        GeminiAssistantOutput geminiOut = objectMapper.readValue(geminiJson, GeminiAssistantOutput.class);
        when(geminiApiClient.callAssistant(anyString(), anyList())).thenReturn(Optional.of(geminiOut));

        MvcResult chatRes = mockMvc.perform(post("/api/v1/ai/conversations/" + convId + "/messages")
                        .header("Authorization", "Bearer " + athleteToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"I feel very tired today after yesterday's session\"}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode msgNode = objectMapper.readTree(chatRes.getResponse().getContentAsString(StandardCharsets.UTF_8));
        JsonNode meta = objectMapper.readTree(msgNode.get("metadata").asText());
        assertThat(meta.get("type").asText()).isEqualTo("RECOVERY_CARD");
        assertThat(meta.get("signalsSaved").asBoolean()).isTrue();
        assertThat(meta.get("assessment").get("status").asText()).isEqualTo("MONITORING");
        assertThat(meta.get("assessment").get("trend").asText()).isEqualTo("INSUFFICIENT_DATA");
        assertThat(meta.get("assessment").get("confidence").asText()).isEqualTo("LOW");
        assertThat(meta.get("assessment").get("fatigueClass").asText()).isEqualTo("TEMPORARY_FATIGUE");
        assertThat(meta.get("assessment").get("recommendation").get("action").asText()).isEqualTo("MONITOR_FIRST");
        // Reply must never claim background monitoring
        assertThat(msgNode.get("content").asText().toLowerCase()).doesNotContain("monitoring in the background");

        // Verify only fatigue was saved; omitted fields stay null (never defaulted)
        mockMvc.perform(get("/api/v1/recovery/checkins?days=7")
                        .header("Authorization", "Bearer " + athleteToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].fatigue").value(4))
                .andExpect(jsonPath("$[0].energy").doesNotExist())
                .andExpect(jsonPath("$[0].sleepHours").doesNotExist())
                .andExpect(jsonPath("$[0].source").value("AI_CHAT"));

        assertThat(snapshotPlanContent(sourcePlan.getId(), true)).isEqualTo(beforePlan);
    }

    // -----------------------------------------------------------------------
    // Scenario 2: User reports fatigue repeatedly
    // -----------------------------------------------------------------------
    @Test
    @DisplayName("Scenario 2: User reports fatigue repeatedly (5 days) -> CONSIDER_DELOAD + CREATE_DELOAD recommendation")
    void scenario2_userReportsFatigueRepeatedly() throws Exception {
        String beforePlan = snapshotPlanContent(sourcePlan.getId(), true);

        // Log 5 consecutive days of poor recovery (high fatigue, low energy, high soreness, poor sleep)
        for (int i = 0; i < 5; i++) {
            String body = String.format(
                    "{\"fatigue\":%d,\"energy\":%d,\"soreness\":4,\"sleepHours\":5.5,\"sleepQuality\":2}",
                    i < 2 ? 4 : 5, i < 2 ? 2 : 1);
            mockMvc.perform(put("/api/v1/recovery/checkins")
                            .header("Authorization", "Bearer " + athleteToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk());
            if (i < 4) {
                testClock.plusDays(1);
            }
        }

        mockMvc.perform(get("/api/v1/recovery/assessment/current")
                        .header("Authorization", "Bearer " + athleteToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONSIDER_DELOAD"))
                .andExpect(jsonPath("$.dataPoints").value(5))
                .andExpect(jsonPath("$.confidence").value("MEDIUM"))
                .andExpect(jsonPath("$.recommendation.action").value("CREATE_DELOAD"))
                .andExpect(jsonPath("$.recommendation.requiresConfirmation").value(true));

        // Trend endpoint returns only logged days, never invented days
        mockMvc.perform(get("/api/v1/recovery/trend?days=7")
                        .header("Authorization", "Bearer " + athleteToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(5));

        assertThat(snapshotPlanContent(sourcePlan.getId(), true)).isEqualTo(beforePlan);
    }

    // -----------------------------------------------------------------------
    // Scenario 3: User chooses Monitor First
    // -----------------------------------------------------------------------
    @Test
    @DisplayName("Scenario 3: User chooses Monitor First -> ACTIVE session, idempotent POST, plan byte-identical")
    void scenario3_userChoosesMonitorFirst() throws Exception {
        String beforePlan = snapshotPlanContent(sourcePlan.getId(), true);

        MvcResult created = mockMvc.perform(post("/api/v1/recovery/monitoring")
                        .header("Authorization", "Bearer " + athleteToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"durationDays\":4}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.durationDays").value(4))
                .andExpect(jsonPath("$.planUnchanged").value(true))
                .andExpect(jsonPath("$.planId").value(sourcePlan.getId()))
                .andReturn();

        long sessionId = objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asLong();

        // A11: second POST while ACTIVE is idempotent (200 OK, same session)
        mockMvc.perform(post("/api/v1/recovery/monitoring")
                        .header("Authorization", "Bearer " + athleteToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"durationDays\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(sessionId))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        mockMvc.perform(get("/api/v1/recovery/monitoring/current")
                        .header("Authorization", "Bearer " + athleteToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(sessionId))
                .andExpect(jsonPath("$.expectedCheckins").value(4))
                .andExpect(jsonPath("$.planUnchanged").value(true));

        assertThat(snapshotPlanContent(sourcePlan.getId(), true)).isEqualTo(beforePlan);
    }

    // -----------------------------------------------------------------------
    // Scenario 4: Recovery improves during monitoring
    // -----------------------------------------------------------------------
    @Test
    @DisplayName("Scenario 4: Recovery improves during monitoring -> COMPLETED with IMPROVING trend and CONTINUE action")
    void scenario4_recoveryImprovesDuringMonitoring() throws Exception {
        String beforePlan = snapshotPlanContent(sourcePlan.getId(), true);

        MvcResult started = mockMvc.perform(post("/api/v1/recovery/monitoring")
                        .header("Authorization", "Bearer " + athleteToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"durationDays\":4}"))
                .andExpect(status().isCreated())
                .andReturn();
        long sessionId = objectMapper.readTree(started.getResponse().getContentAsString()).get("id").asLong();

        int[][] daily = {
                {4, 2, 4}, // day 1: fatigued
                {3, 3, 3}, // day 2: better
                {2, 4, 2}, // day 3: good
                {1, 5, 1}  // day 4: fresh
        };
        for (int i = 0; i < daily.length; i++) {
            String body = String.format("{\"fatigue\":%d,\"energy\":%d,\"soreness\":%d,\"sleepHours\":8.0}",
                    daily[i][0], daily[i][1], daily[i][2]);
            mockMvc.perform(put("/api/v1/recovery/checkins")
                            .header("Authorization", "Bearer " + athleteToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk());
            if (i < daily.length - 1) {
                testClock.plusDays(1);
            }
        }

        mockMvc.perform(post("/api/v1/recovery/monitoring/" + sessionId + "/complete")
                        .header("Authorization", "Bearer " + athleteToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.planUnchanged").value(true))
                .andExpect(jsonPath("$.finalAssessment.trend").value("IMPROVING"))
                .andExpect(jsonPath("$.finalRecommendation.action").value("CONTINUE"));

        assertThat(snapshotPlanContent(sourcePlan.getId(), true)).isEqualTo(beforePlan);
    }

    // -----------------------------------------------------------------------
    // Scenario 5: Recovery remains poor after monitoring
    // -----------------------------------------------------------------------
    @Test
    @DisplayName("Scenario 5: Recovery remains poor after monitoring (including scheduler auto-complete) -> CREATE_DELOAD, plan untouched")
    void scenario5_recoveryRemainsPoorAfterMonitoring() throws Exception {
        String beforePlan = snapshotPlanContent(sourcePlan.getId(), true);

        MvcResult started = mockMvc.perform(post("/api/v1/recovery/monitoring")
                        .header("Authorization", "Bearer " + athleteToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"durationDays\":4}"))
                .andExpect(status().isCreated())
                .andReturn();
        long sessionId = objectMapper.readTree(started.getResponse().getContentAsString()).get("id").asLong();

        int[][] daily = {
                {4, 2, 4},
                {4, 2, 4},
                {5, 1, 5},
                {5, 1, 5}
        };
        for (int i = 0; i < daily.length; i++) {
            String body = String.format("{\"fatigue\":%d,\"energy\":%d,\"soreness\":%d,\"sleepHours\":5.0,\"sleepQuality\":2}",
                    daily[i][0], daily[i][1], daily[i][2]);
            mockMvc.perform(put("/api/v1/recovery/checkins")
                            .header("Authorization", "Bearer " + athleteToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk());
            testClock.plusDays(1);
        }

        // Advance past end_date and invoke scheduler auto-complete
        monitoringService.autoCompleteExpiredSessions();

        // Completing again is idempotent and returns the completed session with CREATE_DELOAD
        mockMvc.perform(post("/api/v1/recovery/monitoring/" + sessionId + "/complete")
                        .header("Authorization", "Bearer " + athleteToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.planUnchanged").value(true))
                .andExpect(jsonPath("$.finalRecommendation.action").value("CREATE_DELOAD"))
                .andExpect(jsonPath("$.finalRecommendation.requiresConfirmation").value(true));

        assertThat(snapshotPlanContent(sourcePlan.getId(), true)).isEqualTo(beforePlan);
    }

    // -----------------------------------------------------------------------
    // Scenario 6: User accepts a deload recommendation
    // -----------------------------------------------------------------------
    @Test
    @DisplayName("Scenario 6: User accepts deload -> separate plan created, original plan byte-identical, idempotent approve")
    void scenario6_userAcceptsDeloadRecommendation() throws Exception {
        String beforePlanWithActive = snapshotPlanContent(sourcePlan.getId(), true);
        String beforePlanContentOnly = snapshotPlanContent(sourcePlan.getId(), false);
        long initialPlanCount = workoutPlanRepository.count();

        // Step 1: Preview creates PENDING_APPROVAL adjustment, NO new WorkoutPlan yet
        MvcResult previewRes = mockMvc.perform(post("/api/v1/recovery/deload/preview")
                        .header("Authorization", "Bearer " + athleteToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"durationDays\":7}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.requiresConfirmation").value(true))
                .andExpect(jsonPath("$.avoidFailure").value(true))
                .andExpect(jsonPath("$.sourcePlanId").value(sourcePlan.getId()))
                .andReturn();

        JsonNode previewJson = objectMapper.readTree(previewRes.getResponse().getContentAsString(StandardCharsets.UTF_8));
        long adjustmentId = previewJson.get("adjustmentId").asLong();
        assertThat(workoutPlanRepository.count()).isEqualTo(initialPlanCount);

        // Verify deload safety: never increases any prescription, skill preserved
        assertThat(previewJson.get("workload").get("after").get("weeklySets").asInt())
                .isLessThanOrEqualTo(previewJson.get("workload").get("before").get("weeklySets").asInt());
        boolean sawSkill = false;
        for (JsonNode day : previewJson.get("schedule")) {
            for (JsonNode ex : day.get("exercises")) {
                int beforeSets = ex.get("before").get("sets").asInt();
                int afterSets = ex.get("after").get("sets").asInt();
                assertThat(afterSets).isLessThanOrEqualTo(beforeSets);
                if ("SKILL".equals(ex.get("role").asText()) || "TECHNIQUE".equals(ex.get("role").asText())) {
                    sawSkill = true;
                    assertThat(afterSets).isGreaterThanOrEqualTo(1);
                }
            }
        }
        assertThat(sawSkill).isTrue();

        // Step 2: Approve with activate=false -> separate plan created, original still active & byte-identical
        MvcResult approvedRes = mockMvc.perform(post("/api/v1/recovery/deload/" + adjustmentId + "/approve")
                        .header("Authorization", "Bearer " + athleteToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"activate\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.newPlanId").isNumber())
                .andReturn();

        long newPlanId = objectMapper.readTree(approvedRes.getResponse().getContentAsString()).get("newPlanId").asLong();
        assertThat(newPlanId).isNotEqualTo(sourcePlan.getId());
        assertThat(workoutPlanRepository.count()).isEqualTo(initialPlanCount + 1);

        WorkoutPlan deloadPlan = workoutPlanRepository.findById(newPlanId).orElseThrow();
        assertThat(deloadPlan.getName()).startsWith("Deload");
        assertThat(deloadPlan.isAiGenerated()).isTrue();
        assertThat(deloadPlan.isActive()).isFalse();

        // Original plan is byte-identical (including active=true)
        assertThat(snapshotPlanContent(sourcePlan.getId(), true)).isEqualTo(beforePlanWithActive);

        // Step 3: Idempotent second approve returns same newPlanId and does NOT create another plan
        mockMvc.perform(post("/api/v1/recovery/deload/" + adjustmentId + "/approve")
                        .header("Authorization", "Bearer " + athleteToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"activate\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.newPlanId").value(newPlanId));
        assertThat(workoutPlanRepository.count()).isEqualTo(initialPlanCount + 1);

        // Original plan content remains byte-identical
        assertThat(snapshotPlanContent(sourcePlan.getId(), false)).isEqualTo(beforePlanContentOnly);
    }

    // -----------------------------------------------------------------------
    // Scenario 7: User rejects a deload recommendation
    // -----------------------------------------------------------------------
    @Test
    @DisplayName("Scenario 7: User rejects deload -> REJECTED, no new plan, approve afterward returns 409")
    void scenario7_userRejectsDeloadRecommendation() throws Exception {
        String beforePlan = snapshotPlanContent(sourcePlan.getId(), true);
        long initialPlanCount = workoutPlanRepository.count();

        MvcResult previewRes = mockMvc.perform(post("/api/v1/recovery/deload/preview")
                        .header("Authorization", "Bearer " + athleteToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isCreated())
                .andReturn();
        long adjustmentId = objectMapper.readTree(previewRes.getResponse().getContentAsString()).get("adjustmentId").asLong();

        mockMvc.perform(post("/api/v1/recovery/deload/" + adjustmentId + "/reject")
                        .header("Authorization", "Bearer " + athleteToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.newPlanId").doesNotExist());

        assertThat(workoutPlanRepository.count()).isEqualTo(initialPlanCount);
        assertThat(snapshotPlanContent(sourcePlan.getId(), true)).isEqualTo(beforePlan);

        // Approving a rejected adjustment must return 409 Conflict
        mockMvc.perform(post("/api/v1/recovery/deload/" + adjustmentId + "/approve")
                        .header("Authorization", "Bearer " + athleteToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"activate\":false}"))
                .andExpect(status().isConflict());
    }

    // -----------------------------------------------------------------------
    // Scenario 8: User reports concerning pain
    // -----------------------------------------------------------------------
    @Test
    @DisplayName("Scenario 8: User reports concerning pain (REST + AI Chat) -> PAIN_REQUIRES_ATTENTION, SEEK_ATTENTION, empty chat actions + safety=PAIN")
    void scenario8_userReportsConcerningPain() throws Exception {
        String beforePlan = snapshotPlanContent(sourcePlan.getId(), true);

        // REST check-in with pain >= 5 overrides even with 1 check-in
        mockMvc.perform(put("/api/v1/recovery/checkins")
                        .header("Authorization", "Bearer " + athleteToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"painLevel\":7,\"painArea\":\"right shoulder\",\"fatigue\":2,\"energy\":4}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assessment.status").value("PAIN_REQUIRES_ATTENTION"))
                .andExpect(jsonPath("$.assessment.fatigueClass").value("POTENTIAL_INJURY"))
                .andExpect(jsonPath("$.assessment.recommendation.action").value("SEEK_ATTENTION"));

        // AI chat pain report -> safety=PAIN, actions=[] (no deload CTA, no monitor CTA)
        Long convId = createAiConversation();
        String geminiJson = """
                {
                  "intent": "RECOVERY_CHECK",
                  "reply": "Please rest.",
                  "recovery_action": {
                    "pain_mentioned": true,
                    "pain_level": 7,
                    "pain_area": "right shoulder"
                  }
                }
                """;
        GeminiAssistantOutput geminiOut = objectMapper.readValue(geminiJson, GeminiAssistantOutput.class);
        when(geminiApiClient.callAssistant(anyString(), anyList())).thenReturn(Optional.of(geminiOut));

        MvcResult chatRes = mockMvc.perform(post("/api/v1/ai/conversations/" + convId + "/messages")
                        .header("Authorization", "Bearer " + athleteToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"My right shoulder has sharp pain 7/10 during dips\"}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode msgNode = objectMapper.readTree(chatRes.getResponse().getContentAsString(StandardCharsets.UTF_8));
        JsonNode meta = objectMapper.readTree(msgNode.get("metadata").asText());
        assertThat(meta.get("type").asText()).isEqualTo("RECOVERY_CARD");
        assertThat(meta.get("safety").asText()).isEqualTo("PAIN");
        assertThat(meta.get("actions").size()).isZero();
        assertThat(meta.get("assessment").get("status").asText()).isEqualTo("PAIN_REQUIRES_ATTENTION");

        assertThat(snapshotPlanContent(sourcePlan.getId(), true)).isEqualTo(beforePlan);
    }

    // -----------------------------------------------------------------------
    // Scenario 9: User has insufficient recovery data
    // -----------------------------------------------------------------------
    @Test
    @DisplayName("Scenario 9: User has insufficient recovery data (0, 1, 2 check-ins) -> INSUFFICIENT_DATA, LOW confidence, never CONSIDER_DELOAD")
    void scenario9_userHasInsufficientRecoveryData() throws Exception {
        // 0 check-ins
        mockMvc.perform(get("/api/v1/recovery/assessment/current")
                        .header("Authorization", "Bearer " + athleteToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trend").value("INSUFFICIENT_DATA"))
                .andExpect(jsonPath("$.confidence").value("LOW"))
                .andExpect(jsonPath("$.dataPoints").value(0))
                .andExpect(jsonPath("$.status").value("NORMAL"));

        // 2 check-ins (still < 3)
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(put("/api/v1/recovery/checkins")
                            .header("Authorization", "Bearer " + athleteToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"fatigue\":5,\"energy\":1,\"soreness\":5,\"sleepHours\":4.5}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.assessment.trend").value("INSUFFICIENT_DATA"))
                    .andExpect(jsonPath("$.assessment.confidence").value("LOW"))
                    .andExpect(jsonPath("$.assessment.status").value("MONITORING"));
            testClock.plusDays(1);
        }
    }

    // -----------------------------------------------------------------------
    // Scenario 10: User returns to normal training after deload
    // -----------------------------------------------------------------------
    @Test
    @DisplayName("Scenario 10: User activates deload then completes return -> COMPLETED, source plan reactivated & content byte-identical")
    void scenario10_userReturnsToNormalTrainingAfterDeload() throws Exception {
        String beforePlanContentOnly = snapshotPlanContent(sourcePlan.getId(), false);

        MvcResult previewRes = mockMvc.perform(post("/api/v1/recovery/deload/preview")
                        .header("Authorization", "Bearer " + athleteToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"durationDays\":7}"))
                .andExpect(status().isCreated())
                .andReturn();
        long adjustmentId = objectMapper.readTree(previewRes.getResponse().getContentAsString()).get("adjustmentId").asLong();

        // Approve with activate=true
        MvcResult approveRes = mockMvc.perform(post("/api/v1/recovery/deload/" + adjustmentId + "/approve")
                        .header("Authorization", "Bearer " + athleteToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"activate\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andReturn();
        long deloadPlanId = objectMapper.readTree(approveRes.getResponse().getContentAsString()).get("newPlanId").asLong();

        assertThat(workoutPlanRepository.findById(deloadPlanId).orElseThrow().isActive()).isTrue();
        assertThat(workoutPlanRepository.findById(sourcePlan.getId()).orElseThrow().isActive()).isFalse();
        assertThat(snapshotPlanContent(sourcePlan.getId(), false)).isEqualTo(beforePlanContentOnly);

        // Advance 7 days and return to normal training
        testClock.plusDays(7);
        mockMvc.perform(post("/api/v1/recovery/deload/" + adjustmentId + "/complete-return")
                        .header("Authorization", "Bearer " + athleteToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reactivateSourcePlan\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));

        assertThat(workoutPlanRepository.findById(sourcePlan.getId()).orElseThrow().isActive()).isTrue();
        assertThat(workoutPlanRepository.findById(deloadPlanId).orElseThrow().isActive()).isFalse();
        assertThat(snapshotPlanContent(sourcePlan.getId(), false)).isEqualTo(beforePlanContentOnly);
    }
}
