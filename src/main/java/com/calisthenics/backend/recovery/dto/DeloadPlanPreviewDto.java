package com.calisthenics.backend.recovery.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.ZonedDateTime;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record DeloadPlanPreviewDto(
        Long adjustmentId,
        String planType,
        String status,
        Long sourcePlanId,
        String sourcePlanName,
        Long newPlanId,
        int durationDays,
        int volumeTargetPercent,
        String intensity,
        boolean avoidFailure,
        boolean requiresConfirmation,
        List<String> rationale,
        Workload workload,
        List<ScheduleDay> schedule,
        List<ReturnStep> returnToNormal,
        ZonedDateTime expiresAt) {

    public record Workload(Snapshot before, Snapshot after) {
    }

    public record Snapshot(Integer weeklySets, Integer sessions, BigDecimal avgRpe) {
    }

    public record ScheduleDay(String dayOfWeek, String sessionType, List<ExercisePrescription> exercises) {
    }

    public record ExercisePrescription(Long exerciseId, String name, String role, Dose before, Dose after, String note) {
    }

    public record Dose(Integer sets, Integer reps, Integer holdSec) {
    }

    public record ReturnStep(int weekOffset, int volumePercent, String note) {
    }

    public DeloadPlanPreviewDto withAdjustment(Long newAdjustmentId, String newStatus, Long newPlanIdValue,
                                               ZonedDateTime newExpiresAt) {
        return new DeloadPlanPreviewDto(newAdjustmentId, planType, newStatus, sourcePlanId, sourcePlanName,
                newPlanIdValue, durationDays, volumeTargetPercent, intensity, avoidFailure, requiresConfirmation,
                rationale, workload, schedule, returnToNormal, newExpiresAt);
    }
}
