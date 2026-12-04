package com.calisthenics.backend.recovery.engine;

import com.calisthenics.backend.recovery.dto.RecoveryAssessmentDto;

import java.time.LocalDate;

/** Deterministic rules-based recovery assessment. Does not persist anything. */
public interface RecoveryAnalysisEngine {
    /** @param sessionId optional monitoring session the assessment belongs to (echoed into the DTO). */
    RecoveryAssessmentDto assess(Long userId, LocalDate asOf, Long sessionId);
}
