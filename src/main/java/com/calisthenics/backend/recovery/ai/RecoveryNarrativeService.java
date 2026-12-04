package com.calisthenics.backend.recovery.ai;

import com.calisthenics.backend.recovery.dto.ObservationDto;
import com.calisthenics.backend.recovery.dto.RecoveryAssessmentDto;
import com.calisthenics.backend.recovery.type.RecoveryStatus;
import com.calisthenics.backend.recovery.type.RecoveryTrend;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Generates empathetic, transparent conversational replies from a deterministic {@link RecoveryAssessmentDto}.
 *
 * Contract guarantees (§6 & §7):
 * - Never claims background monitoring ("I'll keep your plan unchanged; please log a quick check-in each day").
 * - Never modifies workout plans or claims a plan was changed.
 * - Pain mentions always get safety-first wording (rest, stop aggravating movements, consult a qualified professional;
 *   not a medical diagnosis) with NO deload CTA and NO monitor CTA.
 */
@Service
public class RecoveryNarrativeService {

    public String buildReply(
            RecoveryAssessmentDto assessment,
            RecoverySignals signals,
            boolean signalsSaved,
            Long activeSessionId,
            boolean isVietnamese) {

        boolean isPain = (assessment != null && assessment.status() == RecoveryStatus.PAIN_REQUIRES_ATTENTION)
                || (signals != null && signals.painMentioned());

        if (isPain) {
            return buildPainReply(assessment, signals, signalsSaved, isVietnamese);
        }

        RecoveryStatus status = assessment != null && assessment.status() != null
                ? assessment.status()
                : RecoveryStatus.MONITORING;
        RecoveryTrend trend = assessment != null ? assessment.trend() : RecoveryTrend.INSUFFICIENT_DATA;
        List<ObservationDto> observations = assessment != null && assessment.observations() != null
                ? assessment.observations()
                : List.of();

        return switch (status) {
            case CONSIDER_DELOAD -> buildDeloadCandidateReply(observations, signalsSaved, activeSessionId, isVietnamese);
            case RECOVERY_CONCERN -> buildConcernReply(observations, signalsSaved, activeSessionId, isVietnamese);
            case MONITORING -> buildMonitoringOrInsufficientReply(observations, trend, signalsSaved, activeSessionId, isVietnamese);
            case NORMAL -> buildNormalReply(observations, signals, signalsSaved, isVietnamese);
            case PAIN_REQUIRES_ATTENTION -> buildPainReply(assessment, signals, signalsSaved, isVietnamese);
        };
    }

    private String buildPainReply(
            RecoveryAssessmentDto assessment,
            RecoverySignals signals,
            boolean signalsSaved,
            boolean isVietnamese) {
        String area = signals != null ? signals.painArea() : null;
        if (isVietnamese) {
            StringBuilder sb = new StringBuilder();
            sb.append("Cảm ơn bạn đã chia sẻ. ");
            if (area != null) {
                sb.append("Đau ở vùng **").append(area).append("** cần được ưu tiên an toàn trước hết. ");
            } else {
                sb.append("Cảm giác đau hoặc dấu hiệu chấn thương cần được ưu tiên an toàn trước hết. ");
            }
            sb.append("Hãy nghỉ ngơi vùng bị đau, dừng các động tác làm cơn đau tăng lên và cân nhắc đi khám bác sĩ hoặc chuyên gia vật lý trị liệu — đây không phải là chẩn đoán y khoa.\n\n");
            if (signalsSaved) {
                sb.append("Tôi đã ghi lại thông tin check-in hôm nay cho bạn. ");
            }
            sb.append("Lịch tập hiện tại của bạn vẫn được giữ nguyên và tôi không đề xuất tạo lịch deload khi đang có cơn đau cần được kiểm tra chuyên môn.");
            return sb.toString();
        }

        StringBuilder sb = new StringBuilder();
        sb.append("Thank you for letting me know. ");
        if (area != null) {
            sb.append("Pain around your **").append(area).append("** should be treated with caution first. ");
        } else {
            sb.append("Pain or possible injury should always be treated with caution first. ");
        }
        sb.append("Please rest the affected area, avoid any movements that aggravate it, and consider seeking evaluation from a qualified healthcare professional — this is not a medical diagnosis.\n\n");
        if (signalsSaved) {
            sb.append("I've logged today's note in your recovery check-in. ");
        }
        sb.append("Your workout plan remains unchanged, and I won't suggest a deload plan while pain needs proper attention.");
        return sb.toString();
    }

    private String buildDeloadCandidateReply(
            List<ObservationDto> observations,
            boolean signalsSaved,
            Long activeSessionId,
            boolean isVietnamese) {
        if (isVietnamese) {
            StringBuilder sb = new StringBuilder();
            sb.append("Nghe có vẻ cơ thể bạn đang tích tụ khá nhiều mệt mỏi — lắng nghe tín hiệu này là rất tốt.\n\n");
            appendObservations(sb, observations, true);
            if (signalsSaved) {
                sb.append("Tôi đã lưu các tín hiệu hôm nay vào nhật ký phục hồi của bạn. ");
            }
            sb.append("Lịch tập hiện tại của bạn vẫn được giữ nguyên.\n\n");
            if (activeSessionId != null) {
                sb.append("Bạn đang trong phiên theo dõi phục hồi. Bạn có thể chọn **Create Deload Plan** để xem trước một tuần tập nhẹ hơn (chỉ áp dụng khi bạn xác nhận), hoặc tiếp tục ghi check-in nhanh mỗi ngày.");
            } else {
                sb.append("Bạn có thể chọn **Create Deload Plan** để xem trước một tuần giảm tải (lịch tập gốc không bị thay đổi cho tới khi bạn xác nhận), hoặc chọn **Monitor First** — tôi sẽ giữ nguyên lịch tập của bạn; bạn chỉ cần ghi lại check-in nhanh mỗi ngày trong vài ngày tới.");
            }
            return sb.toString();
        }

        StringBuilder sb = new StringBuilder();
        sb.append("It sounds like your body has been carrying a lot of fatigue lately — thank you for checking in and paying attention to how you feel.\n\n");
        appendObservations(sb, observations, false);
        if (signalsSaved) {
            sb.append("I've logged the signals you shared for today. ");
        }
        sb.append("Your current workout plan has not been changed.\n\n");
        if (activeSessionId != null) {
            sb.append("You're already in an active check-in monitoring window. You can choose **Create Deload Plan** to preview a lighter week (nothing changes unless you approve it), or keep logging a quick check-in each day.");
        } else {
            sb.append("From here, you can choose **Create Deload Plan** to preview a lighter recovery week before confirming anything, or choose **Monitor First** — I'll keep your plan unchanged; please log a quick check-in each day for the next few days so we can see how your recovery trends.");
        }
        return sb.toString();
    }

    private String buildConcernReply(
            List<ObservationDto> observations,
            boolean signalsSaved,
            Long activeSessionId,
            boolean isVietnamese) {
        if (isVietnamese) {
            StringBuilder sb = new StringBuilder();
            sb.append("Cảm ơn bạn đã chia sẻ — mình thấy có một vài dấu hiệu phục hồi cần chú ý.\n\n");
            appendObservations(sb, observations, true);
            if (signalsSaved) {
                sb.append("Tôi đã ghi lại check-in hôm nay cho bạn. ");
            }
            sb.append("Tôi sẽ giữ nguyên lịch tập của bạn; bạn chỉ cần ghi lại check-in nhanh mỗi ngày.\n\n");
            if (activeSessionId != null) {
                sb.append("Bạn có thể tiếp tục ghi check-in trong phiên theo dõi hiện tại hoặc chọn **Create Deload Plan** nếu muốn xem trước một tuần giảm tải.");
            } else {
                sb.append("Bạn muốn chọn **Monitor First** để theo dõi thêm vài ngày qua check-in hằng ngày, hay chọn **Create Deload Plan** để xem trước một tuần tập nhẹ hơn?");
            }
            return sb.toString();
        }

        StringBuilder sb = new StringBuilder();
        sb.append("Thanks for sharing how you're feeling — there are a few recovery signals worth keeping an eye on.\n\n");
        appendObservations(sb, observations, false);
        if (signalsSaved) {
            sb.append("I've saved today's recovery signals for you. ");
        }
        sb.append("I'll keep your plan unchanged; please log a quick check-in each day.\n\n");
        if (activeSessionId != null) {
            sb.append("You can keep logging daily check-ins for your current monitoring window, or choose **Create Deload Plan** if you'd like to preview a lighter week.");
        } else {
            sb.append("Would you like to **Monitor First** for a few days with quick daily check-ins, or **Create Deload Plan** to preview a lighter recovery week?");
        }
        return sb.toString();
    }

    private String buildMonitoringOrInsufficientReply(
            List<ObservationDto> observations,
            RecoveryTrend trend,
            boolean signalsSaved,
            Long activeSessionId,
            boolean isVietnamese) {
        boolean insufficient = trend == RecoveryTrend.INSUFFICIENT_DATA;
        if (isVietnamese) {
            StringBuilder sb = new StringBuilder();
            sb.append("Mình hiểu cảm giác mệt mỏi lúc này — cảm ơn bạn đã cập nhật tình trạng của mình.\n\n");
            appendObservations(sb, observations, true);
            if (signalsSaved) {
                sb.append("Tôi đã ghi lại các tín hiệu hôm nay vào check-in phục hồi của bạn. ");
            }
            if (insufficient) {
                sb.append("Hiện chưa có đủ dữ liệu check-in trong vài ngày gần đây để phân biệt chắc chắn giữa mệt tạm thời và mệt mỏi tích tụ. ");
            }
            sb.append("Tôi sẽ giữ nguyên lịch tập của bạn; bạn chỉ cần ghi lại check-in nhanh mỗi ngày.\n\n");
            if (activeSessionId == null) {
                sb.append("Bạn có thể chọn **Monitor First** để theo dõi trong 4 ngày tới, hoặc chọn **Create Deload Plan** nếu bạn muốn xem trước ngay một tuần tập nhẹ hơn.");
            } else {
                sb.append("Bạn đang trong phiên theo dõi phục hồi — hãy tiếp tục ghi check-in nhanh mỗi ngày, hoặc chọn **Create Deload Plan** nếu muốn xem trước một tuần giảm tải.");
            }
            return sb.toString();
        }

        StringBuilder sb = new StringBuilder();
        sb.append("I hear you — feeling worn down is a clear signal to check in with your body.\n\n");
        appendObservations(sb, observations, false);
        if (signalsSaved) {
            sb.append("I've logged the signals you shared for today. ");
        }
        if (insufficient) {
            sb.append("There aren't enough recent check-ins yet to tell for sure whether this is short-term fatigue or accumulated fatigue. ");
        }
        sb.append("I'll keep your plan unchanged; please log a quick check-in each day.\n\n");
        if (activeSessionId == null) {
            sb.append("You can choose **Monitor First** to check in over the next 4 days, or **Create Deload Plan** if you'd already like to preview a lighter week.");
        } else {
            sb.append("You're currently in a monitoring window — keep logging a quick check-in each day, or choose **Create Deload Plan** if you want to preview a lighter week.");
        }
        return sb.toString();
    }

    private String buildNormalReply(
            List<ObservationDto> observations,
            RecoverySignals signals,
            boolean signalsSaved,
            boolean isVietnamese) {
        boolean reportedFatigue = signals != null
                && ((signals.fatigue() != null && signals.fatigue() >= 3) || signals.persistent());
        if (isVietnamese) {
            StringBuilder sb = new StringBuilder();
            if (reportedFatigue) {
                sb.append("Cảm ơn bạn đã cập nhật — tổng thể xu hướng phục hồi của bạn hiện vẫn ổn, nhưng hãy lắng nghe cơ thể nếu sự mệt mỏi kéo dài.\n\n");
            } else {
                sb.append("Tình trạng phục hồi của bạn hiện đang ổn định!\n\n");
            }
            appendObservations(sb, observations, true);
            if (signalsSaved) {
                sb.append("Tôi đã lưu check-in hôm nay cho bạn. ");
            }
            sb.append("Tôi sẽ giữ nguyên lịch tập của bạn; bạn chỉ cần ghi lại check-in nhanh mỗi ngày nếu muốn theo dõi sát hơn.");
            return sb.toString();
        }

        StringBuilder sb = new StringBuilder();
        if (reportedFatigue) {
            sb.append("Thanks for checking in — your overall recovery trend still looks steady, though it's smart to keep an eye on that fatigue if it lingers.\n\n");
        } else {
            sb.append("Your recovery looks steady right now!\n\n");
        }
        appendObservations(sb, observations, false);
        if (signalsSaved) {
            sb.append("I've logged today's check-in for you. ");
        }
        sb.append("I'll keep your plan unchanged; please log a quick check-in each day if you'd like to keep tracking how you feel.");
        return sb.toString();
    }

    private void appendObservations(StringBuilder sb, List<ObservationDto> observations, boolean isVietnamese) {
        if (observations == null || observations.isEmpty()) {
            return;
        }
        sb.append(isVietnamese ? "**Những gì dữ liệu cho thấy:**\n" : "**What I'm seeing:**\n");
        for (ObservationDto obs : observations) {
            if (obs != null && obs.text() != null && !obs.text().isBlank()) {
                sb.append("- ").append(obs.text()).append("\n");
            }
        }
        sb.append("\n");
    }
}
