package com.calisthenics.backend.aichat.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GeminiAssistantOutput {

    /**
     * Detected intent: "WORKOUT_PLAN", "PR_RECORD", "PROGRESS_ANALYSIS", "RECOVERY_CHECK", "APP_NAVIGATION", or "GENERAL_CHAT"
     */
    private String intent;

    /**
     * Helpful Markdown response to the user
     */
    private String reply;

    /**
     * Details when user is reporting or recording a Personal Record
     */
    @JsonProperty("pr_action")
    private PrAction prAction;

    /**
     * Details when user is requesting a workout plan or routine change
     */
    @JsonProperty("workout_plan_action")
    private WorkoutPlanAction workoutPlanAction;

    /**
     * Details when user is asking for training progress analysis or plateau detection
     */
    @JsonProperty("progress_analysis_action")
    private ProgressAnalysisAction progressAnalysisAction;

    /**
     * Details when user is requesting to update their profile or body metrics
     */
    @JsonProperty("profile_update_action")
    private ProfileUpdateAction profileUpdateAction;

    /**
     * Recovery signals the user actually stated (intent RECOVERY_CHECK). Untrusted: validated and clamped server-side.
     */
    @JsonProperty("recovery_action")
    private RecoveryAction recoveryAction;

    /**
     * Navigation destination & parameters when user requests opening or navigating to an app feature (intent APP_NAVIGATION).
     */
    @JsonProperty("navigation_action")
    private NavigationAction navigationAction;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class NavigationAction {
        @JsonProperty("destination")
        private String destination;

        @JsonProperty("exercise")
        private String exercise;

        @JsonProperty("difficulty")
        private String difficulty;

        @JsonProperty("is_ambiguous")
        private Boolean isAmbiguous;

        @JsonProperty("clarification_question")
        private String clarificationQuestion;

        @JsonProperty("unavailable_reason")
        private String unavailableReason;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RecoveryAction {
        @JsonProperty("energy")
        private Integer energy;

        @JsonProperty("fatigue")
        private Integer fatigue;

        @JsonProperty("sleep_hours")
        private Double sleepHours;

        @JsonProperty("sleep_quality")
        private Integer sleepQuality;

        @JsonProperty("soreness")
        private Integer soreness;

        @JsonProperty("motivation")
        private Integer motivation;

        @JsonProperty("pain_level")
        private Integer painLevel;

        @JsonProperty("pain_area")
        private String painArea;

        @JsonProperty("pain_mentioned")
        private Boolean painMentioned;

        @JsonProperty("persistent")
        private Boolean persistent;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ProfileUpdateAction {
        @JsonProperty("display_name")
        private String displayName;

        @JsonProperty("full_name")
        private String fullName;

        @JsonProperty("bio")
        private String bio;

        @JsonProperty("height_cm")
        private Double heightCm;

        @JsonProperty("weight_kg")
        private Double weightKg;

        @JsonProperty("experience_level")
        private String experienceLevel;

        @JsonProperty("training_experience")
        private String trainingExperience;

        @JsonProperty("primary_goals")
        private String primaryGoals;

        @JsonProperty("training_interests")
        private String trainingInterests;

        @JsonProperty("preferred_frequency")
        private String preferredFrequency;

        @JsonProperty("coaching_language")
        private String coachingLanguage;

        @JsonProperty("gender")
        private String gender;

        @JsonProperty("is_ambiguous")
        private Boolean isAmbiguous;

        @JsonProperty("clarification_question")
        private String clarificationQuestion;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PrAction {
        @JsonProperty("exercise_name")
        private String exerciseName;

        @JsonProperty("value")
        private BigDecimal value;

        @JsonProperty("unit")
        private String unit;

        @JsonProperty("pr_type")
        private String prType;

        @JsonProperty("is_ambiguous")
        private Boolean isAmbiguous;

        @JsonProperty("notes")
        private String notes;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class WorkoutPlanAction {
        @JsonProperty("prompt")
        private String prompt;

        @JsonProperty("fitness_level")
        private String fitnessLevel;

        @JsonProperty("duration_weeks")
        private Integer durationWeeks;

        @JsonProperty("tool_name")
        private String toolName;

        @JsonProperty("day_of_week")
        private String dayOfWeek;

        @JsonProperty("source_day_of_week")
        private String sourceDayOfWeek;

        @JsonProperty("exercise_name")
        private String exerciseName;

        @JsonProperty("detailed")
        private Boolean detailed;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ProgressAnalysisAction {
        @JsonProperty("exercise_name")
        private String exerciseName;

        @JsonProperty("focus_area")
        private String focusArea;
    }
}
