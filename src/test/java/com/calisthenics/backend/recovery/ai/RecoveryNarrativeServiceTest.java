package com.calisthenics.backend.recovery.ai;

import com.calisthenics.backend.recovery.dto.ObservationDto;
import com.calisthenics.backend.recovery.dto.RecommendationDto;
import com.calisthenics.backend.recovery.dto.RecoveryAssessmentDto;
import com.calisthenics.backend.recovery.type.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RecoveryNarrativeServiceTest {

    private final RecoveryNarrativeService narrative = new RecoveryNarrativeService();

    @Test
    void considerDeloadReply_isEmpatheticOffersActionsAndNeverClaimsBackgroundMonitoring() {
        RecoveryAssessmentDto dto = new RecoveryAssessmentDto(
                1L, RecoveryStatus.CONSIDER_DELOAD, RecoveryTrend.DECLINING, Confidence.MEDIUM,
                FatigueClass.ACCUMULATED_FATIGUE,
                List.of(new ObservationDto("HIGH_FATIGUE", "Average fatigue is 4.4/5 over the last 5 check-ins.", "WARNING")),
                5, new RecommendationDto(RecommendedAction.CREATE_DELOAD, 7, true), null, null);

        String reply = narrative.buildReply(dto, RecoverySignals.empty(), true, null, false);

        assertThat(reply).contains("Create Deload Plan");
        assertThat(reply).contains("Monitor First");
        assertThat(reply).contains("Average fatigue is 4.4/5");
        assertThat(reply).contains("keep your plan unchanged; please log a quick check-in each day");
        assertThat(reply.toLowerCase()).doesNotContain("background");
    }

    @Test
    void painReply_usesSafetyWordingAndOmitsDeloadAndMonitorCtas() {
        RecoveryAssessmentDto dto = new RecoveryAssessmentDto(
                2L, RecoveryStatus.PAIN_REQUIRES_ATTENTION, RecoveryTrend.STABLE, Confidence.LOW,
                FatigueClass.POTENTIAL_INJURY,
                List.of(new ObservationDto("PAIN_REPORTED", "Pain level 7/10 (shoulder) was reported.", "ALERT")),
                2, new RecommendationDto(RecommendedAction.SEEK_ATTENTION, null, true), null, null);

        RecoverySignals signals = new RecoverySignals(
                null, null, null, null, null, null, 7, "shoulder", true, false, false, "shoulder hurts");

        String en = narrative.buildReply(dto, signals, true, null, false);
        assertThat(en).contains("shoulder");
        assertThat(en.toLowerCase()).contains("healthcare professional");
        assertThat(en.toLowerCase()).contains("not a medical diagnosis");
        assertThat(en).doesNotContain("Create Deload Plan");
        assertThat(en).doesNotContain("Monitor First");

        String vi = narrative.buildReply(dto, signals, true, null, true);
        assertThat(vi).contains("shoulder");
        assertThat(vi.toLowerCase()).contains("không phải là chẩn đoán y khoa");
        assertThat(vi).doesNotContain("Create Deload Plan");
        assertThat(vi).doesNotContain("Monitor First");
    }

    @Test
    void monitoringReply_transparentAboutInsufficientDataAndVietnameseSupported() {
        RecoveryAssessmentDto dto = new RecoveryAssessmentDto(
                3L, RecoveryStatus.MONITORING, RecoveryTrend.INSUFFICIENT_DATA, Confidence.LOW,
                FatigueClass.TEMPORARY_FATIGUE, List.of(), 1,
                new RecommendationDto(RecommendedAction.MONITOR_FIRST, 4, true), null, null);

        String en = narrative.buildReply(dto, RecoverySignals.empty(), true, null, false);
        assertThat(en).contains("aren't enough");
        assertThat(en).contains("I'll keep your plan unchanged; please log a quick check-in each day");
        assertThat(en.toLowerCase()).doesNotContain("background");

        String vi = narrative.buildReply(dto, RecoverySignals.empty(), true, null, true);
        assertThat(vi).contains("Tôi sẽ giữ nguyên lịch tập của bạn; bạn chỉ cần ghi lại check-in nhanh mỗi ngày");
        assertThat(vi).contains("Monitor First");
    }
}
