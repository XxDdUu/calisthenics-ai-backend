package com.calisthenics.backend.recovery.controller;

import com.calisthenics.backend.recovery.dto.*;
import com.calisthenics.backend.recovery.entity.RecoveryMonitoringSession;
import com.calisthenics.backend.recovery.repository.RecoveryMonitoringSessionRepository;
import com.calisthenics.backend.recovery.service.DeloadPlanApprovalService;
import com.calisthenics.backend.recovery.service.RecoveryAssessmentService;
import com.calisthenics.backend.recovery.service.RecoveryCheckinService;
import com.calisthenics.backend.recovery.service.RecoveryMonitoringService;
import com.calisthenics.backend.recovery.type.CheckinSource;
import com.calisthenics.backend.recovery.type.MonitoringStatus;
import com.calisthenics.backend.security.UserPrincipal;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/recovery")
@RequiredArgsConstructor
@Tag(name = "Adaptive Recovery", description = "Recovery check-ins, trend assessments, monitoring sessions, and deload plans")
@SecurityRequirement(name = "Bearer Authentication")
public class RecoveryController {

    private final RecoveryCheckinService checkinService;
    private final RecoveryAssessmentService assessmentService;
    private final RecoveryMonitoringService monitoringService;
    private final DeloadPlanApprovalService deloadPlanApprovalService;
    private final RecoveryMonitoringSessionRepository monitoringSessionRepository;

    @PutMapping("/checkins")
    public ResponseEntity<CheckinUpsertResponse> upsertCheckin(
            @AuthenticationPrincipal UserPrincipal currentUser,
            @Valid @RequestBody CheckinRequest request) {
        return ResponseEntity.ok(checkinService.upsertCheckin(currentUser.getId(), request, CheckinSource.MANUAL));
    }

    @GetMapping("/checkins")
    public ResponseEntity<List<CheckinResponse>> getCheckins(
            @AuthenticationPrincipal UserPrincipal currentUser,
            @RequestParam(defaultValue = "30") int days) {
        return ResponseEntity.ok(checkinService.getCheckins(currentUser.getId(), days));
    }

    @GetMapping("/assessment/current")
    public ResponseEntity<RecoveryAssessmentDto> getCurrentAssessment(
            @AuthenticationPrincipal UserPrincipal currentUser) {
        Long activeSessionId = monitoringSessionRepository
                .findFirstByUserIdAndStatus(currentUser.getId(), MonitoringStatus.ACTIVE)
                .map(RecoveryMonitoringSession::getId)
                .orElse(null);
        return ResponseEntity.ok(assessmentService.assessAndPersist(currentUser.getId(), activeSessionId));
    }

    @GetMapping("/assessments")
    public ResponseEntity<List<RecoveryAssessmentDto>> getAssessments(
            @AuthenticationPrincipal UserPrincipal currentUser,
            @RequestParam(defaultValue = "20") int limit) {
        return ResponseEntity.ok(assessmentService.getHistory(currentUser.getId(), limit));
    }

    @GetMapping("/trend")
    public ResponseEntity<List<TrendPointDto>> getTrend(
            @AuthenticationPrincipal UserPrincipal currentUser,
            @RequestParam(defaultValue = "14") int days) {
        return ResponseEntity.ok(checkinService.getTrend(currentUser.getId(), days));
    }

    @PostMapping("/monitoring")
    public ResponseEntity<MonitoringSessionDto> startMonitoring(
            @AuthenticationPrincipal UserPrincipal currentUser,
            @Valid @RequestBody MonitoringStartRequest request) {
        RecoveryMonitoringService.StartResult result = monitoringService.startMonitoring(currentUser.getId(), request);
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(result.session());
    }

    @GetMapping("/monitoring/current")
    public ResponseEntity<MonitoringSessionDto> getCurrentMonitoring(
            @AuthenticationPrincipal UserPrincipal currentUser) {
        return ResponseEntity.ok(monitoringService.getCurrentMonitoring(currentUser.getId()));
    }

    @PostMapping("/monitoring/{id}/complete")
    public ResponseEntity<MonitoringSessionDto> completeMonitoring(
            @AuthenticationPrincipal UserPrincipal currentUser,
            @PathVariable Long id) {
        return ResponseEntity.ok(monitoringService.completeMonitoring(currentUser.getId(), id));
    }

    @PostMapping("/monitoring/{id}/cancel")
    public ResponseEntity<MonitoringSessionDto> cancelMonitoring(
            @AuthenticationPrincipal UserPrincipal currentUser,
            @PathVariable Long id) {
        return ResponseEntity.ok(monitoringService.cancelMonitoring(currentUser.getId(), id));
    }

    @PostMapping("/deload/preview")
    public ResponseEntity<DeloadPlanPreviewDto> createDeloadPreview(
            @AuthenticationPrincipal UserPrincipal currentUser,
            @Valid @RequestBody(required = false) DeloadRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(deloadPlanApprovalService.createPreview(currentUser.getId(), request));
    }

    @GetMapping("/deload/{adjustmentId}")
    public ResponseEntity<DeloadPlanPreviewDto> getDeloadPreview(
            @AuthenticationPrincipal UserPrincipal currentUser,
            @PathVariable Long adjustmentId) {
        return ResponseEntity.ok(deloadPlanApprovalService.getPreview(currentUser.getId(), adjustmentId));
    }

    @PostMapping("/deload/{adjustmentId}/approve")
    public ResponseEntity<DeloadPlanPreviewDto> approveDeload(
            @AuthenticationPrincipal UserPrincipal currentUser,
            @PathVariable Long adjustmentId,
            @RequestBody(required = false) ApproveDeloadRequest request) {
        return ResponseEntity.ok(deloadPlanApprovalService.approve(currentUser.getId(), adjustmentId, request));
    }

    @PostMapping("/deload/{adjustmentId}/reject")
    public ResponseEntity<DeloadPlanPreviewDto> rejectDeload(
            @AuthenticationPrincipal UserPrincipal currentUser,
            @PathVariable Long adjustmentId) {
        return ResponseEntity.ok(deloadPlanApprovalService.reject(currentUser.getId(), adjustmentId));
    }

    @GetMapping("/adjustments")
    public ResponseEntity<List<DeloadPlanPreviewDto>> listAdjustments(
            @AuthenticationPrincipal UserPrincipal currentUser,
            @RequestParam(defaultValue = "50") int limit) {
        return ResponseEntity.ok(deloadPlanApprovalService.listAdjustments(currentUser.getId(), limit));
    }

    @PostMapping("/deload/{adjustmentId}/complete-return")
    public ResponseEntity<DeloadPlanPreviewDto> completeReturn(
            @AuthenticationPrincipal UserPrincipal currentUser,
            @PathVariable Long adjustmentId,
            @RequestBody(required = false) CompleteReturnRequest request) {
        return ResponseEntity.ok(deloadPlanApprovalService.completeReturn(currentUser.getId(), adjustmentId, request));
    }
}
