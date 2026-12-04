package com.calisthenics.backend.recovery.integration;

import com.calisthenics.backend.aiworkout.gemini.GeminiApiClient;
import com.calisthenics.backend.exercise.DifficultyLevel;
import com.calisthenics.backend.exercise.Exercise;
import com.calisthenics.backend.exercise.ExerciseCategory;
import com.calisthenics.backend.exercise.ExerciseOrigin;
import com.calisthenics.backend.exercise.ExerciseRepository;
import com.calisthenics.backend.exercise.ExerciseStatus;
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

import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.recovery.scheduler.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(RecoverySecurityAndValidationIntegrationTest.TestClockConfig.class)
class RecoverySecurityAndValidationIntegrationTest {

    @TestConfiguration
    static class TestClockConfig {
        @Bean
        @Primary
        MutableTestClock mutableTestClock() {
            return new MutableTestClock(Instant.parse("2026-05-15T10:00:00Z"));
        }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JwtTokenProvider jwtTokenProvider;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private MutableTestClock testClock;
    @Autowired private UserRepository userRepository;
    @Autowired private ExerciseRepository exerciseRepository;
    @Autowired private WorkoutPlanRepository workoutPlanRepository;

    @MockBean private GeminiApiClient geminiApiClient;

    private User userA;
    private User userB;
    private String tokenA;
    private String tokenB;

    private void cleanDb() {
        jdbcTemplate.update("UPDATE recovery_monitoring_sessions SET baseline_assessment_id = NULL, final_assessment_id = NULL");
        jdbcTemplate.update("DELETE FROM training_plan_adjustments");
        jdbcTemplate.update("DELETE FROM user_recovery_checkins");
        jdbcTemplate.update("DELETE FROM recovery_assessments");
        jdbcTemplate.update("DELETE FROM recovery_monitoring_sessions");
        jdbcTemplate.update("DELETE FROM workout_plan_exercises");
        jdbcTemplate.update("DELETE FROM workout_plan_days");
        jdbcTemplate.update("DELETE FROM workout_plans");
        jdbcTemplate.update("DELETE FROM exercises");
        jdbcTemplate.update("DELETE FROM users");
    }

    @BeforeEach
    void setUp() {
        cleanDb();
        testClock.setDate(LocalDate.of(2026, 5, 15));

        userA = userRepository.save(User.builder()
                .email("sec_user_a@test.com").fullName("User A").role(Role.ROLE_USER).build());
        userB = userRepository.save(User.builder()
                .email("sec_user_b@test.com").fullName("User B").role(Role.ROLE_USER).build());
        tokenA = jwtTokenProvider.generateAccessTokenFromUserPrincipal(UserPrincipal.create(userA));
        tokenB = jwtTokenProvider.generateAccessTokenFromUserPrincipal(UserPrincipal.create(userB));

        Exercise pushUp = exerciseRepository.save(Exercise.builder()
                .name("Push-Up").code("PUSH_UP").category(ExerciseCategory.PUSH)
                .difficulty(DifficultyLevel.BEGINNER).status(ExerciseStatus.PUBLISHED)
                .origin(ExerciseOrigin.MANUAL).active(true).build());

        WorkoutPlan planA = WorkoutPlan.builder()
                .user(userA).name("User A Plan").splitType(WorkoutSplitType.FULL_BODY).active(true).build();
        WorkoutPlanDay mon = WorkoutPlanDay.builder()
                .workoutPlan(planA).dayOfWeek(WorkoutDayOfWeek.MONDAY).displayOrder(1)
                .sessionType(WorkoutSessionType.FULL_BODY).restDay(false).build();
        mon.getExercises().add(WorkoutPlanExercise.builder()
                .workoutPlanDay(mon).exercise(pushUp).sets(4).reps(10).restSeconds(90).displayOrder(1).build());
        planA.getDays().add(mon);
        workoutPlanRepository.save(planA);
    }

    @AfterEach
    void tearDown() {
        cleanDb();
    }

    @Test
    @DisplayName("Unauthenticated requests to all recovery endpoints return 401")
    void unauthenticatedRequestsReturn401() throws Exception {
        mockMvc.perform(get("/api/v1/recovery/checkins")).andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/v1/recovery/checkins")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"fatigue\":3}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/recovery/assessment/current")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/recovery/trend")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/recovery/monitoring")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"durationDays\":4}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/recovery/monitoring/current")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/recovery/deload/preview")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/recovery/adjustments")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("IDOR protection: User B gets 404 on User A's monitoring sessions and deload adjustments, and sees empty lists")
    void idorProtection_userBCannotAccessUserAResources() throws Exception {
        // User A creates check-in, monitoring session, and deload preview
        mockMvc.perform(put("/api/v1/recovery/checkins")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fatigue\":4,\"notes\":\"User A private note\"}"))
                .andExpect(status().isOk());

        MvcResult monRes = mockMvc.perform(post("/api/v1/recovery/monitoring")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"durationDays\":4}"))
                .andExpect(status().isCreated())
                .andReturn();
        long sessionIdA = objectMapper.readTree(monRes.getResponse().getContentAsString()).get("id").asLong();

        MvcResult deloadRes = mockMvc.perform(post("/api/v1/recovery/deload/preview")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"durationDays\":7}"))
                .andExpect(status().isCreated())
                .andReturn();
        long adjustmentIdA = objectMapper.readTree(deloadRes.getResponse().getContentAsString()).get("adjustmentId").asLong();

        // User B must receive 404 on all of User A's resource IDs
        mockMvc.perform(post("/api/v1/recovery/monitoring/" + sessionIdA + "/complete")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/recovery/monitoring/" + sessionIdA + "/cancel")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/recovery/deload/" + adjustmentIdA)
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/recovery/deload/" + adjustmentIdA + "/approve")
                        .header("Authorization", "Bearer " + tokenB)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"activate\":true}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/recovery/deload/" + adjustmentIdA + "/reject")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/recovery/deload/" + adjustmentIdA + "/complete-return")
                        .header("Authorization", "Bearer " + tokenB)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reactivateSourcePlan\":true}"))
                .andExpect(status().isNotFound());

        // User B sees zero of User A's checkins/adjustments/monitoring
        mockMvc.perform(get("/api/v1/recovery/checkins").header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(get("/api/v1/recovery/adjustments").header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(get("/api/v1/recovery/monitoring/current").header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("Validation: invalid bounds, empty check-in, future/>30d dates, oversized notes, invalid monitoring duration return 400")
    void validationRulesReturn400() throws Exception {
        // Empty check-in
        mockMvc.perform(put("/api/v1/recovery/checkins")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());

        // Out-of-range metrics
        mockMvc.perform(put("/api/v1/recovery/checkins")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"energy\":6}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/v1/recovery/checkins")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"fatigue\":0}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/v1/recovery/checkins")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"painLevel\":11}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/v1/recovery/checkins")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"sleepHours\":15.0}"))
                .andExpect(status().isBadRequest());

        // Future date & > 30 days ago
        mockMvc.perform(put("/api/v1/recovery/checkins")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"checkinDate\":\"2026-05-16\",\"fatigue\":3}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/v1/recovery/checkins")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"checkinDate\":\"2026-04-01\",\"fatigue\":3}"))
                .andExpect(status().isBadRequest());

        // Notes > 1000 chars
        String longNotes = "x".repeat(1001);
        mockMvc.perform(put("/api/v1/recovery/checkins")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fatigue\":3,\"notes\":\"" + longNotes + "\"}"))
                .andExpect(status().isBadRequest());

        // Monitoring duration outside [3, 5]
        mockMvc.perform(post("/api/v1/recovery/monitoring")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"durationDays\":2}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/recovery/monitoring")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"durationDays\":6}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Mass-assignment immunity: extra userId/id/status fields in request body are ignored")
    void massAssignmentFieldsIgnored() throws Exception {
        // User B tries to inject User A's userId into PUT /checkins
        mockMvc.perform(put("/api/v1/recovery/checkins")
                        .header("Authorization", "Bearer " + tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":" + userA.getId() + ",\"id\":9999,\"fatigue\":5}"))
                .andExpect(status().isOk());

        // User A still has 0 check-ins; User B owns the check-in
        mockMvc.perform(get("/api/v1/recovery/checkins").header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(get("/api/v1/recovery/checkins").header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    @DisplayName("Expired deload preview cannot be approved (returns 409 Conflict)")
    void expiredDeloadReturns409OnApprove() throws Exception {
        MvcResult previewRes = mockMvc.perform(post("/api/v1/recovery/deload/preview")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isCreated())
                .andReturn();
        long adjustmentId = objectMapper.readTree(previewRes.getResponse().getContentAsString()).get("adjustmentId").asLong();

        // Advance clock past expiration (8 days)
        testClock.plusDays(8);

        mockMvc.perform(post("/api/v1/recovery/deload/" + adjustmentId + "/approve")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"activate\":false}"))
                .andExpect(status().isConflict());
    }
}
