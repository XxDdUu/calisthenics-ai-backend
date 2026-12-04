package com.calisthenics.backend.recovery.dto;

public record CheckinUpsertResponse(CheckinResponse checkin, RecoveryAssessmentDto assessment) {
}
