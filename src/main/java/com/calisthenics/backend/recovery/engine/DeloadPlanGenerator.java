package com.calisthenics.backend.recovery.engine;

import com.calisthenics.backend.recovery.dto.DeloadPlanPreviewDto;
import com.calisthenics.backend.recovery.dto.DeloadRequest;

/**
 * Generates a read-only personalized deload plan preview from a user's existing workout plan.
 * Implementations must NEVER save or mutate the source WorkoutPlan or its days/exercises.
 */
public interface DeloadPlanGenerator {

    /**
     * @param userId       owner of the workout plan
     * @param sourcePlanId optional source plan id; when null, resolves the user's active workout plan
     * @param request      optional deload parameters (assessmentId, sessionId, durationDays)
     * @return deload plan preview ready for user review (adjustmentId/newPlanId populated upon persistence)
     */
    DeloadPlanPreviewDto generate(Long userId, Long sourcePlanId, DeloadRequest request);
}
