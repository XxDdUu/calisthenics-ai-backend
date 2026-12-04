package com.calisthenics.backend.recovery.engine;

import com.calisthenics.backend.exercise.Exercise;
import com.calisthenics.backend.exercise.ExerciseCategory;
import com.calisthenics.backend.profile.entity.ClientProfile;
import com.calisthenics.backend.profile.repository.ClientProfileRepository;
import com.calisthenics.backend.recovery.dto.DeloadPlanPreviewDto;
import com.calisthenics.backend.recovery.dto.DeloadPlanPreviewDto.*;
import com.calisthenics.backend.recovery.dto.DeloadRequest;
import com.calisthenics.backend.recovery.entity.RecoveryAssessment;
import com.calisthenics.backend.recovery.repository.RecoveryAssessmentRepository;
import com.calisthenics.backend.recovery.type.AdjustmentStatus;
import com.calisthenics.backend.recovery.type.FatigueClass;
import com.calisthenics.backend.recovery.type.RecoveryStatus;
import com.calisthenics.backend.workoutplan.entity.WorkoutPlan;
import com.calisthenics.backend.workoutplan.entity.WorkoutPlanDay;
import com.calisthenics.backend.workoutplan.entity.WorkoutPlanExercise;
import com.calisthenics.backend.workoutplan.exception.WorkoutPlanNotFoundException;
import com.calisthenics.backend.workoutplan.repository.WorkoutPlanRepository;
import com.calisthenics.backend.workoutplan.type.WorkoutSessionType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.ZonedDateTime;
import java.util.*;

/**
 * Deterministic, read-only personalized deload plan generator.
 * Reduces volume (~40-60% sets), lowers intensity (avoidFailure=true, RPE <= 7),
 * preserves light technique work for skill goals, and generates a 3-week return-to-normal ramp.
 */
@Service
@RequiredArgsConstructor
public class DefaultDeloadPlanGenerator implements DeloadPlanGenerator {

    public static final String PLAN_TYPE_DELOAD = "DELOAD";
    public static final String ROLE_SKILL = "SKILL";
    public static final String ROLE_TECHNIQUE = "TECHNIQUE";
    public static final String ROLE_STRENGTH = "STRENGTH";
    public static final String ROLE_ACCESSORY = "ACCESSORY";
    private static final int PREVIEW_EXPIRY_DAYS = 7;

    private static final List<String> SKILL_KEYWORDS = List.of(
            "planche", "front lever", "back lever", "handstand", "hspu", "muscle-up", "muscle up",
            "human flag", "l-sit", "v-sit", "manna", "iron cross", "dragon flag", "one arm", "oap",
            "maltese", "hefesto", "elbow lever", "frog stand", "crow", "tuck hold", "straddle hold"
    );

    private static final List<String> TECHNIQUE_HOLD_KEYWORDS = List.of(
            "lean", "tuck", "straddle", "hold", "balance", "isometric", "kick-up", "kickup",
            "wall handstand", "freestanding", "adv tuck", "advanced tuck", "half lay", "negatives"
    );

    private static final List<String> ACCESSORY_KEYWORDS = List.of(
            "curl", "extension", "raise", "fly", "calf", "shrug", "wrist", "stretch",
            "mobility", "band", "face pull", "plank", "hollow", "arch", "scapula", "prehab", "warmup"
    );

    private static final Set<WorkoutSessionType> SKILL_SESSION_TYPES = EnumSet.of(
            WorkoutSessionType.PLANCHE,
            WorkoutSessionType.FRONT_LEVER,
            WorkoutSessionType.HANDSTAND,
            WorkoutSessionType.SKILL_TRAINING,
            WorkoutSessionType.STRAIGHT_ARM
    );

    private static final Set<ExerciseCategory> ACCESSORY_CATEGORIES = EnumSet.of(
            ExerciseCategory.BICEPS,
            ExerciseCategory.TRICEPS,
            ExerciseCategory.SHOULDERS,
            ExerciseCategory.GLUTES,
            ExerciseCategory.CORE,
            ExerciseCategory.FLEXIBILITY,
            ExerciseCategory.MOBILITY
    );

    private final WorkoutPlanRepository workoutPlanRepository;
    private final ClientProfileRepository clientProfileRepository;
    private final RecoveryAssessmentRepository recoveryAssessmentRepository;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public DeloadPlanPreviewDto generate(Long userId, Long sourcePlanId, DeloadRequest request) {
        WorkoutPlan sourcePlan = resolveSourcePlan(userId, sourcePlanId);
        ClientProfile profile = clientProfileRepository.findByUserId(userId).orElse(null);
        RecoveryAssessment assessment = resolveAssessment(userId, request);
        return generateFromPlan(sourcePlan, profile, assessment, request);
    }

    private WorkoutPlan resolveSourcePlan(Long userId, Long sourcePlanId) {
        if (sourcePlanId != null) {
            return workoutPlanRepository.findByIdAndUserId(sourcePlanId, userId)
                    .orElseThrow(WorkoutPlanNotFoundException::new);
        }
        return workoutPlanRepository.findFirstByUserIdAndActiveTrueOrderByUpdatedAtDesc(userId)
                .orElseThrow(WorkoutPlanNotFoundException::new);
    }

    private RecoveryAssessment resolveAssessment(Long userId, DeloadRequest request) {
        if (request == null) {
            return null;
        }
        if (request.assessmentId() != null) {
            return recoveryAssessmentRepository.findByIdAndUserId(request.assessmentId(), userId).orElse(null);
        }
        if (request.sessionId() != null) {
            return recoveryAssessmentRepository
                    .findFirstByUserIdAndSessionIdOrderByCreatedAtDescIdDesc(userId, request.sessionId())
                    .orElse(null);
        }
        return null;
    }

    /**
     * Pure deterministic generation from loaded entities (no repository writes or mutations).
     */
    public DeloadPlanPreviewDto generateFromPlan(WorkoutPlan sourcePlan,
                                                 ClientProfile profile,
                                                 RecoveryAssessment assessment,
                                                 DeloadRequest request) {
        int durationDays = clampDuration(request != null ? request.durationDaysOrDefault() : 7);

        List<WorkoutPlanDay> orderedDays = new ArrayList<>(
                sourcePlan.getDays() == null ? List.of() : sourcePlan.getDays());
        orderedDays.sort(Comparator.comparing(
                d -> d.getDisplayOrder() != null ? d.getDisplayOrder()
                        : (d.getDayOfWeek() != null ? d.getDayOfWeek().getOrder() : Integer.MAX_VALUE)));

        int beforeWeeklySets = 0;
        int beforeSessions = 0;
        for (WorkoutPlanDay day : orderedDays) {
            List<WorkoutPlanExercise> dayExercises = orderedExercises(day);
            if (!day.isRestDay() && !dayExercises.isEmpty()) {
                beforeSessions++;
                for (WorkoutPlanExercise ex : dayExercises) {
                    beforeWeeklySets += safeNonNegative(ex.getSets());
                }
            }
        }

        int volumeTargetPercent = chooseVolumeTargetPercent(assessment, beforeWeeklySets);
        String intensity = chooseIntensity(assessment, beforeWeeklySets);
        boolean planHasSkillGoal = hasSkillGoal(sourcePlan, profile, orderedDays);

        // If training frequency is very high (>= 6 days/week), convert up to 1-2 lowest-priority non-skill days to REST
        Set<Long> convertedRestDayKeys = selectDaysToConvertToRest(orderedDays, beforeSessions);

        List<ScheduleDay> schedule = new ArrayList<>();
        int afterWeeklySets = 0;
        int afterSessions = 0;
        List<String> preservedSkillNames = new ArrayList<>();

        for (int i = 0; i < orderedDays.size(); i++) {
            WorkoutPlanDay day = orderedDays.get(i);
            String dayOfWeek = day.getDayOfWeek() != null ? day.getDayOfWeek().name() : "DAY_" + (i + 1);
            List<WorkoutPlanExercise> dayExercises = orderedExercises(day);

            if (day.isRestDay() || dayExercises.isEmpty() || convertedRestDayKeys.contains(dayKey(day, i))) {
                schedule.add(new ScheduleDay(dayOfWeek, WorkoutSessionType.REST.name(), List.of()));
                continue;
            }

            List<ExercisePrescription> prescriptions = new ArrayList<>();
            for (WorkoutPlanExercise wpe : dayExercises) {
                Exercise ex = wpe.getExercise();
                String exName = ex != null && ex.getName() != null ? ex.getName() : "Exercise";
                Long exId = ex != null ? ex.getId() : null;
                String role = classifyRole(wpe, day, planHasSkillGoal);

                Dose before = new Dose(wpe.getSets(), wpe.getReps(), wpe.getDurationSeconds());
                Dose after = reduceDose(before, role, volumeTargetPercent);
                String note = buildExerciseNote(role, before, after);

                if (ROLE_TECHNIQUE.equals(role) || ROLE_SKILL.equals(role)) {
                    if (!preservedSkillNames.contains(exName)) {
                        preservedSkillNames.add(exName);
                    }
                }

                afterWeeklySets += safeNonNegative(after.sets());
                prescriptions.add(new ExercisePrescription(exId, exName, role, before, after, note));
            }

            if (!prescriptions.isEmpty()) {
                afterSessions++;
            }
            String sessionType = resolveSessionTypeLabel(day);
            schedule.add(new ScheduleDay(dayOfWeek, sessionType, List.copyOf(prescriptions)));
        }

        // Compute effective volume target percent if actual achieved differs slightly due to integer rounding
        int actualVolumePercent = beforeWeeklySets > 0
                ? (int) Math.round(afterWeeklySets * 100.0 / beforeWeeklySets)
                : volumeTargetPercent;

        Workload workload = new Workload(
                new Snapshot(beforeWeeklySets, beforeSessions, null),
                new Snapshot(afterWeeklySets, afterSessions, BigDecimal.valueOf(6.5))
        );

        List<String> rationale = buildRationale(
                sourcePlan, profile, assessment,
                beforeWeeklySets, afterWeeklySets, beforeSessions, afterSessions,
                actualVolumePercent, preservedSkillNames
        );

        List<ReturnStep> returnToNormal = buildReturnSchedule();
        ZonedDateTime expiresAt = ZonedDateTime.now(clock).plusDays(PREVIEW_EXPIRY_DAYS);

        return new DeloadPlanPreviewDto(
                null,
                PLAN_TYPE_DELOAD,
                AdjustmentStatus.PENDING_APPROVAL.name(),
                sourcePlan.getId(),
                sourcePlan.getName(),
                null,
                durationDays,
                volumeTargetPercent,
                intensity,
                true,
                true,
                List.copyOf(rationale),
                workload,
                List.copyOf(schedule),
                returnToNormal,
                expiresAt
        );
    }

    private int clampDuration(int days) {
        return Math.max(3, Math.min(14, days));
    }

    private int chooseVolumeTargetPercent(RecoveryAssessment assessment, int beforeWeeklySets) {
        if (assessment != null) {
            if (assessment.getFatigueClass() == FatigueClass.ACCUMULATED_FATIGUE) {
                return 45;
            }
            if (assessment.getStatus() == RecoveryStatus.CONSIDER_DELOAD) {
                return 50;
            }
        }
        return beforeWeeklySets >= 60 ? 45 : 50;
    }

    private String chooseIntensity(RecoveryAssessment assessment, int beforeWeeklySets) {
        if (assessment != null && (assessment.getFatigueClass() == FatigueClass.ACCUMULATED_FATIGUE
                || assessment.getStatus() == RecoveryStatus.CONSIDER_DELOAD)) {
            return "LOW";
        }
        return beforeWeeklySets >= 60 ? "LOW" : "MODERATE";
    }

    private boolean hasSkillGoal(WorkoutPlan plan, ClientProfile profile, List<WorkoutPlanDay> days) {
        if (containsAnyKeyword(plan.getName(), SKILL_KEYWORDS)
                || containsAnyKeyword(plan.getDescription(), SKILL_KEYWORDS)
                || containsAnyKeyword(plan.getAiPrompt(), SKILL_KEYWORDS)) {
            return true;
        }
        if (profile != null && (containsAnyKeyword(profile.getPrimaryGoals(), SKILL_KEYWORDS)
                || containsAnyKeyword(profile.getTrainingInterests(), SKILL_KEYWORDS))) {
            return true;
        }
        for (WorkoutPlanDay day : days) {
            if (day.getSessionType() != null && SKILL_SESSION_TYPES.contains(day.getSessionType())) {
                return true;
            }
            for (WorkoutPlanExercise wpe : orderedExercises(day)) {
                Exercise ex = wpe.getExercise();
                if (ex != null && (ex.getCategory() == ExerciseCategory.SKILL
                        || ex.getCategory() == ExerciseCategory.ISOMETRIC
                        || containsAnyKeyword(ex.getName(), SKILL_KEYWORDS))) {
                    return true;
                }
            }
        }
        return false;
    }

    private String classifyRole(WorkoutPlanExercise wpe, WorkoutPlanDay day, boolean planHasSkillGoal) {
        Exercise ex = wpe.getExercise();
        String name = ex != null ? ex.getName() : "";
        ExerciseCategory category = ex != null ? ex.getCategory() : null;
        boolean isHold = wpe.getDurationSeconds() != null && wpe.getDurationSeconds() > 0;
        boolean isSkillSession = day.getSessionType() != null && SKILL_SESSION_TYPES.contains(day.getSessionType());

        boolean isSkillExercise = category == ExerciseCategory.SKILL
                || category == ExerciseCategory.ISOMETRIC
                || containsAnyKeyword(name, SKILL_KEYWORDS);

        if (isSkillExercise || (isSkillSession && isHold && !containsAnyKeyword(name, ACCESSORY_KEYWORDS))) {
            if (isHold || containsAnyKeyword(name, TECHNIQUE_HOLD_KEYWORDS) || planHasSkillGoal) {
                return ROLE_TECHNIQUE;
            }
            return ROLE_SKILL;
        }

        if ((category != null && ACCESSORY_CATEGORIES.contains(category))
                || containsAnyKeyword(name, ACCESSORY_KEYWORDS)) {
            return ROLE_ACCESSORY;
        }

        return ROLE_STRENGTH;
    }

    private Dose reduceDose(Dose before, String role, int volumeTargetPercent) {
        double factor = volumeTargetPercent / 100.0;
        Integer origSets = before.sets();
        Integer newSets = null;
        if (origSets != null) {
            if (origSets <= 0) {
                newSets = 0;
            } else {
                double effectiveFactor = ROLE_ACCESSORY.equals(role) ? Math.max(0.35, factor - 0.10) : factor;
                int reduced = (int) Math.round(origSets * effectiveFactor);
                // Preserve >= 1 light set so technique/strength patterns stay intact and sets remain valid
                newSets = Math.min(origSets, Math.max(1, reduced));
                if (origSets >= 2 && newSets >= origSets) {
                    newSets = origSets - 1;
                }
            }
        }

        Integer origReps = before.reps();
        Integer newReps = null;
        if (origReps != null) {
            if (origReps <= 0) {
                newReps = 0;
            } else {
                double repFactor = ROLE_TECHNIQUE.equals(role) || ROLE_SKILL.equals(role) ? 0.70 : 0.75;
                int reduced = (int) Math.floor(origReps * repFactor);
                newReps = Math.min(origReps, Math.max(1, reduced));
                if (origReps >= 2 && newReps >= origReps) {
                    newReps = origReps - 1;
                }
            }
        }

        Integer origHold = before.holdSec();
        Integer newHold = null;
        if (origHold != null) {
            if (origHold <= 0) {
                newHold = 0;
            } else {
                int reduced = (int) Math.floor(origHold * 0.70);
                newHold = Math.min(origHold, Math.max(1, reduced));
                if (origHold >= 2 && newHold >= origHold) {
                    newHold = origHold - 1;
                }
            }
        }

        return new Dose(newSets, newReps, newHold);
    }

    private Set<Long> selectDaysToConvertToRest(List<WorkoutPlanDay> orderedDays, int beforeSessions) {
        if (beforeSessions < 6) {
            return Set.of();
        }
        // Convert up to (beforeSessions - 4) non-skill days to rest so deload frequency <= 4-5 sessions
        int maxToConvert = Math.min(2, beforeSessions - 4);
        Set<Long> convert = new HashSet<>();
        for (int i = orderedDays.size() - 1; i >= 0 && convert.size() < maxToConvert; i--) {
            WorkoutPlanDay day = orderedDays.get(i);
            List<WorkoutPlanExercise> exercises = orderedExercises(day);
            if (day.isRestDay() || exercises.isEmpty()) {
                continue;
            }
            if (!dayContainsSkill(day, exercises)) {
                convert.add(dayKey(day, i));
            }
        }
        return convert;
    }

    private boolean dayContainsSkill(WorkoutPlanDay day, List<WorkoutPlanExercise> exercises) {
        if (day.getSessionType() != null && SKILL_SESSION_TYPES.contains(day.getSessionType())) {
            return true;
        }
        for (WorkoutPlanExercise wpe : exercises) {
            Exercise ex = wpe.getExercise();
            if (ex != null && (ex.getCategory() == ExerciseCategory.SKILL
                    || ex.getCategory() == ExerciseCategory.ISOMETRIC
                    || containsAnyKeyword(ex.getName(), SKILL_KEYWORDS))) {
                return true;
            }
        }
        return false;
    }

    private long dayKey(WorkoutPlanDay day, int index) {
        return day.getId() != null ? day.getId() : -(index + 1L);
    }

    private List<WorkoutPlanExercise> orderedExercises(WorkoutPlanDay day) {
        if (day.getExercises() == null || day.getExercises().isEmpty()) {
            return List.of();
        }
        List<WorkoutPlanExercise> list = new ArrayList<>(day.getExercises());
        list.sort(Comparator.comparing(
                e -> e.getDisplayOrder() != null ? e.getDisplayOrder() : Integer.MAX_VALUE));
        return list;
    }

    private String resolveSessionTypeLabel(WorkoutPlanDay day) {
        if (day.getSessionType() != null) {
            return day.getSessionType().name();
        }
        if (day.getName() != null && !day.getName().isBlank()) {
            return day.getName().trim();
        }
        return WorkoutSessionType.CUSTOM.name();
    }

    private String buildExerciseNote(String role, Dose before, Dose after) {
        return switch (role) {
            case ROLE_TECHNIQUE -> "Light technique practice: crisp form, stop well before fatigue (RPE <= 6-7).";
            case ROLE_SKILL -> "Reduced skill volume: focus on clean mechanics, avoid failure (RPE <= 7).";
            case ROLE_ACCESSORY -> "Reduced accessory volume: light controlled reps, stop well short of failure (RPE <= 6).";
            default -> "Reduced strength volume: submaximal effort, leave 3+ reps in reserve (RPE <= 7).";
        };
    }

    private List<String> buildRationale(WorkoutPlan sourcePlan,
                                        ClientProfile profile,
                                        RecoveryAssessment assessment,
                                        int beforeWeeklySets,
                                        int afterWeeklySets,
                                        int beforeSessions,
                                        int afterSessions,
                                        int actualVolumePercent,
                                        List<String> preservedSkillNames) {
        List<String> lines = new ArrayList<>();
        if (beforeWeeklySets > 0) {
            int reductionPct = Math.max(0, 100 - actualVolumePercent);
            lines.add(String.format(Locale.ROOT,
                    "Reduced weekly volume from %d to %d sets (~%d%% reduction) to support recovery while keeping movement patterns active.",
                    beforeWeeklySets, afterWeeklySets, reductionPct));
        } else {
            lines.add("Structured a low-fatigue deload week to support recovery.");
        }

        lines.add("All exercises are capped at submaximal effort (RPE <= 7, avoid failure) to dissipate neuromuscular fatigue.");

        if (afterSessions < beforeSessions) {
            lines.add(String.format(Locale.ROOT,
                    "Reduced training frequency from %d to %d sessions this week to add extra recovery days.",
                    beforeSessions, afterSessions));
        }

        if (!preservedSkillNames.isEmpty()) {
            String sample = String.join(", ", preservedSkillNames.subList(0, Math.min(3, preservedSkillNames.size())));
            lines.add("Preserved light technique practice for your skill work (" + sample
                    + ") at reduced volume so skill feel stays sharp without adding fatigue.");
        }

        if (assessment != null && assessment.getFatigueClass() != null
                && assessment.getFatigueClass() != FatigueClass.NONE) {
            lines.add("Tailored for detected recovery pattern: " + assessment.getFatigueClass().name() + ".");
        }

        if (profile != null && profile.getPrimaryGoals() != null && !profile.getPrimaryGoals().isBlank()) {
            lines.add("Aligned with your stated training goals: " + profile.getPrimaryGoals().trim() + ".");
        }

        lines.add("Your original plan '" + sourcePlan.getName()
                + "' is not modified; this deload requires your explicit approval before activation.");
        return lines;
    }

    private List<ReturnStep> buildReturnSchedule() {
        return List.of(
                new ReturnStep(1, 70, "Week 1 post-deload: rebuild to ~70% of normal volume at RPE 7-8."),
                new ReturnStep(2, 85, "Week 2 post-deload: step up to ~85% of normal volume if fatigue and soreness stay low."),
                new ReturnStep(3, 100, "Week 3 post-deload: return to 100% of your original plan volume and progression.")
        );
    }

    private boolean containsAnyKeyword(String text, List<String> keywords) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        for (String kw : keywords) {
            if (lower.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    private int safeNonNegative(Integer value) {
        return value == null ? 0 : Math.max(0, value);
    }
}
