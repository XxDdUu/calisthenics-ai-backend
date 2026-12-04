package com.calisthenics.backend.recovery.engine;

import com.calisthenics.backend.exercise.Exercise;
import com.calisthenics.backend.exercise.ExerciseCategory;
import com.calisthenics.backend.profile.entity.ClientProfile;
import com.calisthenics.backend.profile.repository.ClientProfileRepository;
import com.calisthenics.backend.recovery.dto.DeloadPlanPreviewDto;
import com.calisthenics.backend.recovery.dto.DeloadPlanPreviewDto.ExercisePrescription;
import com.calisthenics.backend.recovery.dto.DeloadPlanPreviewDto.ScheduleDay;
import com.calisthenics.backend.recovery.dto.DeloadRequest;
import com.calisthenics.backend.recovery.entity.RecoveryAssessment;
import com.calisthenics.backend.recovery.repository.RecoveryAssessmentRepository;
import com.calisthenics.backend.recovery.type.FatigueClass;
import com.calisthenics.backend.recovery.type.RecoveryStatus;
import com.calisthenics.backend.workoutplan.entity.WorkoutPlan;
import com.calisthenics.backend.workoutplan.entity.WorkoutPlanDay;
import com.calisthenics.backend.workoutplan.entity.WorkoutPlanExercise;
import com.calisthenics.backend.workoutplan.exception.WorkoutPlanNotFoundException;
import com.calisthenics.backend.workoutplan.repository.WorkoutPlanRepository;
import com.calisthenics.backend.workoutplan.type.WorkoutDayOfWeek;
import com.calisthenics.backend.workoutplan.type.WorkoutSessionType;
import com.calisthenics.backend.workoutplan.type.WorkoutSplitType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DefaultDeloadPlanGeneratorTest {

    @Mock
    private WorkoutPlanRepository workoutPlanRepository;

    @Mock
    private ClientProfileRepository clientProfileRepository;

    @Mock
    private RecoveryAssessmentRepository recoveryAssessmentRepository;

    private final Clock fixedClock = Clock.fixed(Instant.parse("2026-04-10T12:00:00Z"), ZoneOffset.UTC);
    private DefaultDeloadPlanGenerator generator;

    @BeforeEach
    void setUp() {
        generator = new DefaultDeloadPlanGenerator(
                workoutPlanRepository, clientProfileRepository, recoveryAssessmentRepository, fixedClock);
    }

    @Test
    void throwsWorkoutPlanNotFoundWhenNoActivePlanExists() {
        when(workoutPlanRepository.findFirstByUserIdAndActiveTrueOrderByUpdatedAtDesc(10L))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> generator.generate(10L, null, new DeloadRequest(null, null, 7)))
                .isInstanceOf(WorkoutPlanNotFoundException.class);
    }

    @Test
    void plancheFocusedAthleteKeepsLightTechniqueHoldsAndReducesVolume40To60Percent() {
        WorkoutPlan plan = buildPlanchePlan();
        ClientProfile profile = ClientProfile.builder()
                .primaryGoals("Straddle Planche and Handstand Push-up")
                .build();
        RecoveryAssessment assessment = RecoveryAssessment.builder()
                .id(55L)
                .userId(10L)
                .status(RecoveryStatus.CONSIDER_DELOAD)
                .fatigueClass(FatigueClass.ACCUMULATED_FATIGUE)
                .build();

        when(workoutPlanRepository.findByIdAndUserId(100L, 10L)).thenReturn(Optional.of(plan));
        when(clientProfileRepository.findByUserId(10L)).thenReturn(Optional.of(profile));
        when(recoveryAssessmentRepository.findByIdAndUserId(55L, 10L)).thenReturn(Optional.of(assessment));

        DeloadPlanPreviewDto preview = generator.generate(10L, 100L, new DeloadRequest(55L, null, 7));

        // Basic contract fields
        assertThat(preview.planType()).isEqualTo("DELOAD");
        assertThat(preview.status()).isEqualTo("PENDING_APPROVAL");
        assertThat(preview.sourcePlanId()).isEqualTo(100L);
        assertThat(preview.sourcePlanName()).isEqualTo("Planche & Push Strength");
        assertThat(preview.durationDays()).isEqualTo(7);
        assertThat(preview.avoidFailure()).isTrue();
        assertThat(preview.requiresConfirmation()).isTrue();
        assertThat(preview.intensity()).isEqualTo("LOW");
        assertThat(preview.volumeTargetPercent()).isBetween(40, 60);
        assertThat(preview.expiresAt()).isEqualTo(ZonedDateTime.now(fixedClock).plusDays(7));

        // Volume reduction ~40-60%
        int beforeSets = preview.workload().before().weeklySets();
        int afterSets = preview.workload().after().weeklySets();
        assertThat(beforeSets).isEqualTo(36);
        assertThat(afterSets).isLessThan(beforeSets);
        double ratio = (double) afterSets / beforeSets;
        assertThat(ratio).isBetween(0.35, 0.60);

        // Skill technique work preserved (NOT generic bodybuilding)
        List<ExercisePrescription> allPrescriptions = preview.schedule().stream()
                .flatMap(d -> d.exercises().stream()).toList();
        assertThat(allPrescriptions).anyMatch(ex ->
                ex.name().equals("Planche Lean") && "TECHNIQUE".equals(ex.role()) && ex.after().sets() >= 1);
        assertThat(allPrescriptions).anyMatch(ex ->
                ex.name().equals("Tuck Planche Hold") && "TECHNIQUE".equals(ex.role()) && ex.after().sets() >= 1);

        // NEVER increases any prescription
        for (ExercisePrescription ex : allPrescriptions) {
            assertThat(ex.after().sets()).isLessThanOrEqualTo(ex.before().sets());
            if (ex.before().reps() != null) {
                assertThat(ex.after().reps()).isLessThanOrEqualTo(ex.before().reps());
            }
            if (ex.before().holdSec() != null) {
                assertThat(ex.after().holdSec()).isLessThanOrEqualTo(ex.before().holdSec());
            }
        }

        // Return-to-normal schedule: 70% -> 85% -> 100%
        assertThat(preview.returnToNormal()).hasSize(3);
        assertThat(preview.returnToNormal()).extracting(DeloadPlanPreviewDto.ReturnStep::volumePercent)
                .containsExactly(70, 85, 100);

        // Personalized rationale references skill, goals, and fatigue class
        assertThat(String.join(" ", preview.rationale()))
                .contains("Planche Lean")
                .contains("Straddle Planche")
                .contains("ACCUMULATED_FATIGUE");

        // Read-only guarantee: NEVER saves source plan
        verify(workoutPlanRepository, never()).save(any());
        verify(workoutPlanRepository, never()).saveAndFlush(any());
        // Source entity untouched
        assertThat(plan.getName()).isEqualTo("Planche & Push Strength");
        assertThat(plan.getDays().get(0).getExercises().iterator().next().getSets()).isEqualTo(5);
    }

    @Test
    void highFrequencySixDayPlanReducesSessionsWhilePreservingSkillDays() {
        WorkoutPlan sixDayPlan = buildSixDayPlan();
        when(workoutPlanRepository.findFirstByUserIdAndActiveTrueOrderByUpdatedAtDesc(10L))
                .thenReturn(Optional.of(sixDayPlan));
        when(clientProfileRepository.findByUserId(10L)).thenReturn(Optional.empty());

        DeloadPlanPreviewDto preview = generator.generate(10L, null, new DeloadRequest(null, null, null));

        assertThat(preview.durationDays()).isEqualTo(7);
        assertThat(preview.workload().before().sessions()).isEqualTo(6);
        assertThat(preview.workload().after().sessions()).isLessThan(6);

        // Skill day (MONDAY) is preserved with its skill exercise
        ScheduleDay monday = preview.schedule().stream()
                .filter(d -> "MONDAY".equals(d.dayOfWeek())).findFirst().orElseThrow();
        assertThat(monday.sessionType()).isEqualTo("PLANCHE");
        assertThat(monday.exercises()).isNotEmpty();
    }

    private WorkoutPlan buildPlanchePlan() {
        Exercise plancheLean = Exercise.builder().id(1L).name("Planche Lean").code("planche_lean")
                .category(ExerciseCategory.SKILL).build();
        Exercise tuckPlanche = Exercise.builder().id(2L).name("Tuck Planche Hold").code("tuck_planche")
                .category(ExerciseCategory.ISOMETRIC).build();
        Exercise weightedDips = Exercise.builder().id(3L).name("Weighted Dips").code("weighted_dips")
                .category(ExerciseCategory.PUSH).build();
        Exercise pullUps = Exercise.builder().id(4L).name("Weighted Pull-ups").code("weighted_pullups")
                .category(ExerciseCategory.PULL).build();
        Exercise bicepCurls = Exercise.builder().id(5L).name("Ring Bicep Curl").code("ring_curl")
                .category(ExerciseCategory.BICEPS).build();

        WorkoutPlanDay mon = WorkoutPlanDay.builder()
                .id(11L).dayOfWeek(WorkoutDayOfWeek.MONDAY).displayOrder(1)
                .sessionType(WorkoutSessionType.PLANCHE).restDay(false)
                .exercises(new LinkedHashSet<>(List.of(
                        wpe(1L, plancheLean, 5, null, 20, 1),
                        wpe(2L, tuckPlanche, 5, null, 15, 2),
                        wpe(3L, weightedDips, 4, 8, null, 3)
                ))).build();

        WorkoutPlanDay wed = WorkoutPlanDay.builder()
                .id(12L).dayOfWeek(WorkoutDayOfWeek.WEDNESDAY).displayOrder(3)
                .sessionType(WorkoutSessionType.PULL).restDay(false)
                .exercises(new LinkedHashSet<>(List.of(
                        wpe(4L, pullUps, 4, 8, null, 1),
                        wpe(5L, bicepCurls, 4, 12, null, 2)
                ))).build();

        WorkoutPlanDay fri = WorkoutPlanDay.builder()
                .id(13L).dayOfWeek(WorkoutDayOfWeek.FRIDAY).displayOrder(5)
                .sessionType(WorkoutSessionType.PLANCHE).restDay(false)
                .exercises(new LinkedHashSet<>(List.of(
                        wpe(6L, plancheLean, 5, null, 20, 1),
                        wpe(7L, tuckPlanche, 5, null, 15, 2),
                        wpe(8L, weightedDips, 4, 8, null, 3)
                ))).build();

        WorkoutPlanDay sun = WorkoutPlanDay.builder()
                .id(14L).dayOfWeek(WorkoutDayOfWeek.SUNDAY).displayOrder(7)
                .sessionType(WorkoutSessionType.REST).restDay(true).exercises(Set.of()).build();

        return WorkoutPlan.builder()
                .id(100L)
                .name("Planche & Push Strength")
                .splitType(WorkoutSplitType.CUSTOM)
                .active(true)
                .days(List.of(mon, wed, fri, sun))
                .build();
    }

    private WorkoutPlan buildSixDayPlan() {
        Exercise planche = Exercise.builder().id(1L).name("Tuck Planche Hold").code("tuck_planche")
                .category(ExerciseCategory.SKILL).build();
        Exercise pushups = Exercise.builder().id(2L).name("Push-ups").code("pushups")
                .category(ExerciseCategory.PUSH).build();

        List<WorkoutPlanDay> days = List.of(
                WorkoutPlanDay.builder().id(1L).dayOfWeek(WorkoutDayOfWeek.MONDAY).displayOrder(1)
                        .sessionType(WorkoutSessionType.PLANCHE).restDay(false)
                        .exercises(new LinkedHashSet<>(List.of(wpe(1L, planche, 4, null, 15, 1)))).build(),
                WorkoutPlanDay.builder().id(2L).dayOfWeek(WorkoutDayOfWeek.TUESDAY).displayOrder(2)
                        .sessionType(WorkoutSessionType.PUSH).restDay(false)
                        .exercises(new LinkedHashSet<>(List.of(wpe(2L, pushups, 4, 12, null, 1)))).build(),
                WorkoutPlanDay.builder().id(3L).dayOfWeek(WorkoutDayOfWeek.WEDNESDAY).displayOrder(3)
                        .sessionType(WorkoutSessionType.PUSH).restDay(false)
                        .exercises(new LinkedHashSet<>(List.of(wpe(3L, pushups, 4, 12, null, 1)))).build(),
                WorkoutPlanDay.builder().id(4L).dayOfWeek(WorkoutDayOfWeek.THURSDAY).displayOrder(4)
                        .sessionType(WorkoutSessionType.PUSH).restDay(false)
                        .exercises(new LinkedHashSet<>(List.of(wpe(4L, pushups, 4, 12, null, 1)))).build(),
                WorkoutPlanDay.builder().id(5L).dayOfWeek(WorkoutDayOfWeek.FRIDAY).displayOrder(5)
                        .sessionType(WorkoutSessionType.PUSH).restDay(false)
                        .exercises(new LinkedHashSet<>(List.of(wpe(5L, pushups, 4, 12, null, 1)))).build(),
                WorkoutPlanDay.builder().id(6L).dayOfWeek(WorkoutDayOfWeek.SATURDAY).displayOrder(6)
                        .sessionType(WorkoutSessionType.PUSH).restDay(false)
                        .exercises(new LinkedHashSet<>(List.of(wpe(6L, pushups, 4, 12, null, 1)))).build()
        );
        return WorkoutPlan.builder().id(200L).name("6-Day Push & Skill").splitType(WorkoutSplitType.CUSTOM)
                .active(true).days(days).build();
    }

    private WorkoutPlanExercise wpe(Long id, Exercise ex, int sets, Integer reps, Integer holdSec, int order) {
        return WorkoutPlanExercise.builder()
                .id(id).exercise(ex).sets(sets).reps(reps).durationSeconds(holdSec)
                .restSeconds(120).displayOrder(order).build();
    }
}
