package com.calisthenics.backend.aichat.service;

import com.calisthenics.backend.aichat.dto.AiAgentActionDto;
import com.calisthenics.backend.aichat.dto.GeminiAssistantOutput;
import com.calisthenics.backend.user.Role;
import com.calisthenics.backend.user.User;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Resolves natural-language app navigation requests into validated, registry-backed
 * structured agent actions (NAVIGATE) with typed parameters.
 * Never emits raw route strings or arbitrary URLs from LLM output.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AppNavigationActionService {

    public static final String INTENT_APP_NAVIGATION = "APP_NAVIGATION";
    public static final String INTENT_LIVE_ANALYSIS = "LIVE_ANALYSIS";
    public static final String ACTION_TYPE_NAVIGATE = "NAVIGATE";

    public static final String DEST_LIVE_ANALYSIS = "LIVE_ANALYSIS";
    public static final String DEST_WORKOUT_HISTORY = "WORKOUT_HISTORY";
    public static final String DEST_WORKOUT_PLANNER = "WORKOUT_PLANNER";
    public static final String DEST_RECOVERY_DASHBOARD = "RECOVERY_DASHBOARD";
    public static final String DEST_PROGRESS_DASHBOARD = "PROGRESS_DASHBOARD";
    public static final String DEST_DISCOVER_COACHES = "DISCOVER_COACHES";
    public static final String DEST_PROFILE = "PROFILE";
    public static final String DEST_AI_COACH = "AI_COACH";

    private static final Pattern EXPLICIT_WORKOUT_PLAN_PATTERN =
            Pattern.compile("\\b(?:workout|training)\\s+plan\\b");

    public static final Set<String> REGISTERED_DESTINATIONS = Set.of(
            DEST_LIVE_ANALYSIS,
            DEST_WORKOUT_HISTORY,
            DEST_WORKOUT_PLANNER,
            DEST_RECOVERY_DASHBOARD,
            DEST_PROGRESS_DASHBOARD,
            DEST_DISCOVER_COACHES,
            DEST_PROFILE,
            DEST_AI_COACH
    );

    private record ExerciseAlias(String displayName, List<String> keywords) {}

    /**
     * Ordered most-specific first so "Full Planche" and "Straddle Planche"
     * preserve their exact variation names instead of collapsing to generic "Planche".
     */
    private static final List<ExerciseAlias> SUPPORTED_EXERCISES = List.of(
            new ExerciseAlias("Advanced Tuck Planche", List.of("advanced tuck planche", "adv tuck planche")),
            new ExerciseAlias("Straddle Planche", List.of("straddle planche")),
            new ExerciseAlias("Full Planche", List.of("full planche")),
            new ExerciseAlias("Tuck Planche", List.of("tuck planche")),
            new ExerciseAlias("Planche", List.of("planche")),
            new ExerciseAlias("Straddle Front Lever", List.of("straddle front lever")),
            new ExerciseAlias("Full Front Lever", List.of("full front lever")),
            new ExerciseAlias("Tuck Front Lever", List.of("tuck front lever")),
            new ExerciseAlias("Front Lever", List.of("front lever", "front-lever", "front_lever")),
            new ExerciseAlias("Pike Push-up", List.of("pike push-ups", "pike push-up", "pike pushups", "pike pushup", "pike push ups", "pike push up", "pike_push_up")),
            new ExerciseAlias("Muscle-up", List.of("muscle-ups", "muscle-up", "muscle ups", "muscle up", "muscleups", "muscleup", "muscle_up")),
            new ExerciseAlias("L-sit", List.of("l-sit", "l sit", "lsit", "l_sit")),
            new ExerciseAlias("Handstand", List.of("handstand", "hspu", "trồng chuối")),
            new ExerciseAlias("Pull-ups", List.of("pull-ups", "pull ups", "pullups", "pull-up", "pull up", "pullup", "pull_up", "kéo xà", "hít xà")),
            new ExerciseAlias("Push-ups", List.of("push-ups", "push ups", "pushups", "push-up", "push up", "pushup", "push_up", "hít đất", "chống đẩy")),
            new ExerciseAlias("Dips", List.of("dips", "dip", "xà kép")),
            new ExerciseAlias("Squats", List.of("squats", "squat", "gánh đùi"))
    );

    private final ObjectMapper objectMapper;

    public record NavigationResult(String reply, String metadataJson, List<AiAgentActionDto> actions) {}

    public Optional<GeminiAssistantOutput> tryDeterministicNavigation(String userMessage, boolean isVn) {
        if (userMessage == null || userMessage.isBlank()) {
            return Optional.empty();
        }
        String lower = userMessage.toLowerCase(Locale.ROOT).trim();

        // 0. Guard ordinary conversational questions (e.g. "How is my Planche progressing?")
        // and explicit workout plan audit/volume queries so they never trigger navigation.
        if (isConversationalProgressQuestion(lower) || isWorkoutProgramAuditOrVolumeQuery(lower)) {
            return Optional.empty();
        }

        // 1. Restricted / unavailable destinations (e.g. admin-only screens)
        if (containsAny(lower, "admin dashboard", "admin panel", "trang quản trị", "quản trị viên")) {
            return Optional.of(GeminiAssistantOutput.builder()
                    .intent(INTENT_APP_NAVIGATION)
                    .navigationAction(GeminiAssistantOutput.NavigationAction.builder()
                            .unavailableReason("ADMIN_RESTRICTED")
                            .build())
                    .build());
        }

        String exercise = extractExercise(lower);
        String difficulty = extractDifficulty(lower);

        // 2. Explicit Progress Dashboard / Training Progress Analytics navigation
        // Check BEFORE generic "analyze my" so "I want to analyze my training progress." routes here.
        if (containsAny(lower,
                "show my progress", "open progress", "progress dashboard", "training analytics",
                "analytics dashboard", "analyze my training progress", "analyse my training progress",
                "analyze my progress", "analyse my progress", "view my progress",
                "tiến độ tập", "xem tiến độ", "mở bảng tiến độ", "tiến trình tập luyện",
                "phân tích tiến độ")) {
            return Optional.of(buildOutput(DEST_PROGRESS_DASHBOARD, null, null, false));
        }

        // 3. Explicit Live Analysis feature requests (EN + VI, including split VI words like "phân tích Planche trực tiếp")
        boolean explicitLiveAnalysis = containsAny(lower,
                "live analysis", "live analyze", "live analyse", "live-analysis",
                "real-time movement analysis", "realtime movement analysis", "real time movement analysis",
                "phân tích trực tiếp")
                || (lower.contains("phân tích") && lower.contains("trực tiếp"));
        if (explicitLiveAnalysis) {
            // If user explicitly asked for Live Analysis without specifying an exercise
            // (e.g. "Đưa tôi đến Live Analysis."), open Live Analysis & allow exercise selection.
            return Optional.of(buildOutput(DEST_LIVE_ANALYSIS, exercise, null, false));
        }

        // 4. Exercise-specific movement / form / camera analysis requests (EN + VI)
        boolean mentionsFormCheck = containsAny(lower,
                "form check", "pose analysis", "check my form",
                "using the camera", "with the camera", "on camera",
                "phân tích động tác", "phân tích tư thế", "kiểm tra động tác", "phân tích bài tập")
                || (lower.contains("check") && lower.contains("form") && exercise != null);
        boolean mentionsAnalyzeExercise = containsAny(lower, "analyze my", "analyse my")
                && (exercise != null || containsAny(lower, "exercise", "movement", "form", "bài tập"));
        if (mentionsFormCheck || mentionsAnalyzeExercise) {
            if (exercise == null && !containsAny(lower, "real-time", "realtime", "camera")) {
                return Optional.of(buildOutput(DEST_LIVE_ANALYSIS, null, null, true));
            }
            return Optional.of(buildOutput(DEST_LIVE_ANALYSIS, exercise, null, false));
        }

        // 5. Workout History
        if (containsAny(lower,
                "workout history", "training history", "past workouts", "my workout history",
                "lịch sử tập", "lịch sử luyện tập", "các buổi tập trước")) {
            return Optional.of(buildOutput(DEST_WORKOUT_HISTORY, null, null, false));
        }

        // 6. Recovery Dashboard (explicit dashboard/screen opening only; "Check my recovery" routes to RECOVERY_ANALYSIS)
        if (containsAny(lower,
                "recovery dashboard", "open recovery", "show my recovery",
                "deload dashboard", "bảng phục hồi", "mở phục hồi", "xem phục hồi")) {
            return Optional.of(buildOutput(DEST_RECOVERY_DASHBOARD, null, null, false));
        }

        // 7. Discover Coaches
        if (containsAny(lower,
                "discover coaches", "find a coach", "find coaches", "browse coaches",
                "tìm huấn luyện viên", "khám phá huấn luyện viên", "tìm coach")) {
            return Optional.of(buildOutput(DEST_DISCOVER_COACHES, null, null, false));
        }

        // 8. Profile
        if (containsAny(lower,
                "open my profile", "my profile", "go to profile", "view profile",
                "mở hồ sơ", "hồ sơ của tôi", "trang cá nhân")
                && !containsAny(lower, "coach profile", "update", "change", "cập nhật", "đổi")) {
            return Optional.of(buildOutput(DEST_PROFILE, null, null, false));
        }

        // 9. Talk to AI Coach
        if (containsAny(lower,
                "talk to my coach", "talk to ai coach", "open ai coach", "chat with ai coach",
                "nói chuyện với huấn luyện viên", "trò chuyện với ai coach")) {
            return Optional.of(buildOutput(DEST_AI_COACH, null, null, false));
        }

        // 10. Workout Planner (explicit new workout / planner navigation requests)
        if (!EXPLICIT_WORKOUT_PLAN_PATTERN.matcher(lower).find()
                && (containsAny(lower,
                "create a new workout", "open workout planner", "workout planner",
                "tạo buổi tập mới", "tạo lịch tập mới", "mở trình tạo lịch tập")
                || (containsAny(lower, "create a ", "tạo ")
                && containsAny(lower, "workout", "buổi tập")
                && (difficulty != null || exercise != null)
                && !containsAny(lower, "split", "days", "week", "tuần")))) {
            return Optional.of(buildOutput(DEST_WORKOUT_PLANNER, exercise, difficulty, false));
        }

        return Optional.empty();
    }

    public NavigationResult resolveAction(
            String userMessage,
            GeminiAssistantOutput.NavigationAction action,
            String geminiReply,
            User user,
            boolean isVn
    ) {
        String lower = userMessage != null ? userMessage.toLowerCase(Locale.ROOT) : "";

        // Handle explicit unavailable/restricted reason
        if (action != null && action.getUnavailableReason() != null && !action.getUnavailableReason().isBlank()) {
            boolean isAdmin = user != null && user.getRole() == Role.ROLE_ADMIN;
            if ("ADMIN_RESTRICTED".equalsIgnoreCase(action.getUnavailableReason()) && !isAdmin) {
                String reply = isVn
                        ? "Khu vực quản trị chỉ dành cho tài khoản Quản trị viên. Bạn có thể xem **Hồ sơ** hoặc **Bảng Tiến độ** thay thế."
                        : "The Admin Dashboard is restricted to administrator accounts. You can open your **Profile** or **Progress Dashboard** instead.";
                return new NavigationResult(reply, null, List.of());
            }
            String reply = (geminiReply != null && !geminiReply.isBlank())
                    ? geminiReply
                    : (isVn
                    ? "Tính năng này hiện chưa khả dụng. Bạn có thể thử các tính năng khác trong SKY."
                    : "This feature is currently unavailable. Try another feature in SKY.");
            return new NavigationResult(reply, null, List.of());
        }

        String rawDest = action != null && action.getDestination() != null
                ? action.getDestination().trim().toUpperCase(Locale.US)
                : "";
        if (!REGISTERED_DESTINATIONS.contains(rawDest)) {
            log.warn("Rejected unregistered AI navigation destination: {}", rawDest);
            String reply = isVn
                    ? "Mình chưa tìm thấy màn hình phù hợp với yêu cầu này. Bạn có thể nói rõ hơn tính năng muốn mở (ví dụ: Live Analysis, Lịch sử tập, Phục hồi, Tạo lịch tập, Tiến độ) nhé."
                    : "I couldn't match that to a supported screen. Try asking for Live Analysis, Workout History, Recovery, Workout Planner, Progress, Coaches, or Profile.";
            return new NavigationResult(reply, null, List.of());
        }

        String exercise = normalizeExercise(
                action != null && action.getExercise() != null ? action.getExercise() : extractExercise(lower)
        );
        String difficulty = normalizeDifficulty(
                action != null && action.getDifficulty() != null ? action.getDifficulty() : extractDifficulty(lower)
        );

        boolean ambiguous = action != null && Boolean.TRUE.equals(action.getIsAmbiguous());
        if (DEST_LIVE_ANALYSIS.equals(rawDest) && ambiguous && exercise == null) {
            String clarification = (action != null && action.getClarificationQuestion() != null && !action.getClarificationQuestion().isBlank())
                    ? action.getClarificationQuestion()
                    : (isVn
                    ? "Bạn muốn phân tích bài tập nào? SKY hỗ trợ phân tích trực tiếp: **Planche, Front Lever, Handstand, Muscle-up, L-sit, Pull-ups, Push-ups, Dips, Pike Push-up, Squats**."
                    : "Which exercise would you like to analyze? Supported exercises include **Planche, Front Lever, Handstand, Muscle-up, L-sit, Pull-ups, Push-ups, Dips, Pike Push-up, and Squats**.");
            return new NavigationResult(clarification, null, List.of());
        }

        Map<String, String> parameters = new LinkedHashMap<>();
        if (exercise != null) {
            parameters.put("exercise", exercise);
        }
        if (difficulty != null) {
            parameters.put("difficulty", difficulty);
        }

        DestinationCopy copy = buildDestinationCopy(rawDest, exercise, difficulty, isVn);
        String reply = (geminiReply != null && !geminiReply.isBlank()) ? geminiReply : copy.reply();

        AiAgentActionDto navigateAction = AiAgentActionDto.builder()
                .type(ACTION_TYPE_NAVIGATE)
                .destination(rawDest)
                .parameters(parameters)
                .label(copy.actionLabel())
                .description(copy.description())
                .build();
        List<AiAgentActionDto> actions = List.of(navigateAction);

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("type", INTENT_APP_NAVIGATION);
        metadata.put("destination", rawDest);
        metadata.put("parameters", parameters);
        metadata.put("title", copy.title());
        metadata.put("description", copy.description());
        metadata.put("actionLabel", copy.actionLabel());
        metadata.put("actions", actions);

        try {
            return new NavigationResult(reply, objectMapper.writeValueAsString(metadata), actions);
        } catch (Exception ex) {
            log.warn("Failed to serialize navigation metadata: {}", ex.getMessage());
            return new NavigationResult(reply, null, actions);
        }
    }

    /**
     * Hydrates structured {@link AiAgentActionDto} entries from persisted message metadata JSON.
     */
    public List<AiAgentActionDto> extractActionsFromMetadata(String metadataJson) {
        if (metadataJson == null || metadataJson.isBlank()) {
            return List.of();
        }
        try {
            JsonNode root = objectMapper.readTree(metadataJson);
            if (!root.isObject()) {
                return List.of();
            }
            List<AiAgentActionDto> results = new ArrayList<>();
            JsonNode actionsNode = root.get("actions");
            if (actionsNode != null && actionsNode.isArray()) {
                for (JsonNode item : actionsNode) {
                    if (!item.isObject()) continue;
                    String type = textOrNull(item, "type");
                    String destination = textOrNull(item, "destination");
                    if (type == null || destination == null) continue;
                    if (ACTION_TYPE_NAVIGATE.equalsIgnoreCase(type)
                            && !REGISTERED_DESTINATIONS.contains(destination.toUpperCase(Locale.US))) {
                        continue;
                    }
                    results.add(AiAgentActionDto.builder()
                            .type(type.toUpperCase(Locale.US))
                            .destination(destination.toUpperCase(Locale.US))
                            .parameters(extractStringMap(item.get("parameters")))
                            .label(textOrNull(item, "label"))
                            .description(textOrNull(item, "description"))
                            .build());
                }
            }
            if (!results.isEmpty()) {
                return results;
            }
            // Backward compatibility with earlier APP_NAVIGATION metadata without "actions" array
            if (INTENT_APP_NAVIGATION.equalsIgnoreCase(textOrNull(root, "type"))) {
                String destination = textOrNull(root, "destination");
                if (destination != null && REGISTERED_DESTINATIONS.contains(destination.toUpperCase(Locale.US))) {
                    results.add(AiAgentActionDto.builder()
                            .type(ACTION_TYPE_NAVIGATE)
                            .destination(destination.toUpperCase(Locale.US))
                            .parameters(extractStringMap(root.get("parameters")))
                            .label(textOrNull(root, "actionLabel"))
                            .description(textOrNull(root, "description"))
                            .build());
                }
            }
            return results;
        } catch (Exception ex) {
            log.debug("Could not extract actions from metadata: {}", ex.getMessage());
            return List.of();
        }
    }

    private static boolean isWorkoutProgramAuditOrVolumeQuery(String lower) {
        return containsAny(lower,
                "audit my", "workout plan audit", "training plan audit",
                "weekly training volume", "training volume", "exercise distribution",
                "muscle groups are overloaded", "kiểm tra volume", "volume giáo án",
                "đánh giá lịch")
                || (containsAny(lower, "analyze my", "analyse my", "evaluate my", "review my")
                && containsAny(lower, "workout plan", "training plan", "training program", "workout program", "routine", "schedule", "giáo án", "lịch tập"));
    }

    private static boolean isConversationalProgressQuestion(String lower) {
        boolean asksQuestion = lower.startsWith("how ")
                || lower.startsWith("how's")
                || lower.startsWith("am i ")
                || lower.contains("how is my")
                || lower.contains("how's my")
                || lower.contains("how has my")
                || lower.contains("plateau")
                || lower.contains("tiến bộ thế nào")
                || lower.contains("có tiến bộ không")
                || lower.contains("đánh giá tiến độ");
        boolean explicitlyAsksToOpen = containsAny(lower,
                "open ", "take me", "go to", "show my progress", "dashboard",
                "mở ", "đưa tôi", "vào trang");
        return asksQuestion && !explicitlyAsksToOpen;
    }

    private GeminiAssistantOutput buildOutput(
            String destination,
            String exercise,
            String difficulty,
            boolean isAmbiguous
    ) {
        String resolvedIntent = DEST_LIVE_ANALYSIS.equals(destination) ? INTENT_LIVE_ANALYSIS : INTENT_APP_NAVIGATION;
        return GeminiAssistantOutput.builder()
                .intent(resolvedIntent)
                .navigationAction(GeminiAssistantOutput.NavigationAction.builder()
                        .destination(destination)
                        .exercise(exercise)
                        .difficulty(difficulty)
                        .isAmbiguous(isAmbiguous)
                        .build())
                .build();
    }

    private record DestinationCopy(String reply, String title, String description, String actionLabel) {}

    private DestinationCopy buildDestinationCopy(
            String destination,
            String exercise,
            String difficulty,
            boolean isVn
    ) {
        return switch (destination) {
            case DEST_LIVE_ANALYSIS -> {
                if (exercise != null) {
                    yield isVn
                            ? new DestinationCopy(
                            "Chắc chắn rồi! Bạn có thể mở Live Analysis để phân tích động tác **" + exercise + "** theo thời gian thực.",
                            "Live Analysis",
                            exercise + " · Phân tích tư thế và kỹ thuật theo thời gian thực",
                            "Mở phân tích " + exercise
                    )
                            : new DestinationCopy(
                            "Sure! Let's analyze your **" + exercise + "** performance in real time.",
                            "Live Analysis",
                            exercise + " · Real-time movement analysis",
                            "Open " + exercise + " Live Analysis"
                    );
                } else {
                    yield isVn
                            ? new DestinationCopy(
                            "Đây là lối tắt đến **Live Analysis** để bạn chọn bài tập và bắt đầu phân tích trực tiếp.",
                            "Live Analysis",
                            "Chọn bài tập để bắt đầu phân tích tư thế trực tiếp",
                            "Mở Live Analysis"
                    )
                            : new DestinationCopy(
                            "Here's a direct link to **Live Analysis** where you can choose an exercise to analyze in real time.",
                            "Live Analysis",
                            "Select an exercise to start real-time movement analysis",
                            "Open Live Analysis"
                    );
                }
            }
            case DEST_WORKOUT_HISTORY -> isVn
                    ? new DestinationCopy(
                    "Đây là lối tắt nhanh để bạn xem lại toàn bộ lịch sử buổi tập.",
                    "Lịch sử tập luyện",
                    "Xem lại các buổi tập đã hoàn thành và đang thực hiện",
                    "Mở Lịch sử tập luyện"
            )
                    : new DestinationCopy(
                    "Here is a quick link to review your completed and past workouts.",
                    "Workout History",
                    "Review your past sessions and workout logs",
                    "Open Workout History"
            );
            case DEST_WORKOUT_PLANNER -> {
                String detail = buildPlannerDetail(exercise, difficulty);
                yield isVn
                        ? new DestinationCopy(
                        "Mình đã chuẩn bị sẵn AI Workout Planner" + (detail != null ? " cho **" + detail + "**." : " để bạn tạo lịch tập mới."),
                        "Tạo lịch tập AI",
                        detail != null ? detail + " · Thiết kế lộ trình cá nhân hóa" : "Tạo lịch tập cá nhân hóa theo mục tiêu của bạn",
                        "Mở Workout Planner"
                )
                        : new DestinationCopy(
                        "I've prepared the AI Workout Planner" + (detail != null ? " for **" + detail + "**." : " so you can create a new workout."),
                        "Workout Planner",
                        detail != null ? detail + " · Personalized AI routine" : "Generate a personalized calisthenics workout plan",
                        "Open Workout Planner"
                );
            }
            case DEST_RECOVERY_DASHBOARD -> isVn
                    ? new DestinationCopy(
                    "Hãy kiểm tra mức độ phục hồi cơ thể và xu hướng mệt mỏi của bạn.",
                    "Bảng Phục Hồi",
                    "Theo dõi check-in, xu hướng mệt mỏi và gợi ý deload",
                    "Mở Bảng Phục Hồi"
            )
                    : new DestinationCopy(
                    "Let's check how your body is recovering.",
                    "Recovery Dashboard",
                    "Daily check-ins, fatigue trends, and deload insights",
                    "Open Recovery Dashboard"
            );
            case DEST_PROGRESS_DASHBOARD -> isVn
                    ? new DestinationCopy(
                    "Bạn có thể mở Bảng Tiến Độ để phân tích khối lượng tập luyện, xu hướng và kỷ lục cá nhân.",
                    "Bảng Tiến Độ",
                    "Phân tích khối lượng tập, tiến độ và kỷ lục cá nhân",
                    "Mở Bảng Tiến Độ"
            )
                    : new DestinationCopy(
                    "Open your Progress Dashboard to analyze training volume, trends, and personal records.",
                    "Progress Dashboard",
                    "Analyze training progress, overload trends, and PRs",
                    "Open Progress Dashboard"
            );
            case DEST_DISCOVER_COACHES -> isVn
                    ? new DestinationCopy(
                    "Khám phá và kết nối với các huấn luyện viên Calisthenics trên SKY.",
                    "Khám phá Huấn luyện viên",
                    "Tìm kiếm và kết nối với huấn luyện viên phù hợp",
                    "Mở Khám phá Coach"
            )
                    : new DestinationCopy(
                    "Browse and connect with calisthenics coaches on SKY.",
                    "Discover Coaches",
                    "Find coaches and manage coaching connections",
                    "Open Discover Coaches"
            );
            case DEST_PROFILE -> isVn
                    ? new DestinationCopy(
                    "Mở trang hồ sơ cá nhân để xem hoặc chỉnh sửa thông tin của bạn.",
                    "Hồ sơ cá nhân",
                    "Quản lý thông tin cá nhân, mục tiêu và tài khoản",
                    "Mở Hồ sơ"
            )
                    : new DestinationCopy(
                    "Here is a direct link to your athlete profile.",
                    "Profile",
                    "View your athlete profile, stats, and preferences",
                    "Open Profile"
            );
            case DEST_AI_COACH -> isVn
                    ? new DestinationCopy(
                    "Bạn đang trò chuyện trực tiếp với AI Coach rồi — hãy hỏi mình bất cứ điều gì về lịch tập, kỹ thuật hay phục hồi!",
                    "AI Training Coach",
                    "Trò chuyện với trợ lý huấn luyện AI",
                    "Mở AI Coach"
            )
                    : new DestinationCopy(
                    "You're connected with your AI Training Coach — ask me anything about workouts, form, or recovery!",
                    "AI Training Coach",
                    "Chat directly with your AI Training Coach",
                    "Open AI Coach"
            );
            default -> new DestinationCopy("", destination, "", "Open");
        };
    }

    private String buildPlannerDetail(String exercise, String difficulty) {
        if (exercise == null && difficulty == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        if (difficulty != null) {
            sb.append(difficulty);
        }
        if (exercise != null) {
            if (!sb.isEmpty()) sb.append(" ");
            sb.append(exercise);
        }
        return sb.toString();
    }

    private static String extractExercise(String lower) {
        for (ExerciseAlias alias : SUPPORTED_EXERCISES) {
            for (String kw : alias.keywords()) {
                if (lower.contains(kw)) {
                    return alias.displayName();
                }
            }
        }
        return null;
    }

    private static String normalizeExercise(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String lower = raw.toLowerCase(Locale.ROOT).trim();
        String matched = extractExercise(lower);
        return matched != null ? matched : raw.trim();
    }

    private static String extractDifficulty(String lower) {
        if (containsAny(lower, "beginner", "người mới", "cơ bản", "mới bắt đầu")) return "Beginner";
        if (containsAny(lower, "intermediate", "trung cấp")) return "Intermediate";
        if (containsAny(lower, "advanced", "nâng cao")) return "Advanced";
        return null;
    }

    private static String normalizeDifficulty(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return extractDifficulty(raw.toLowerCase(Locale.ROOT).trim());
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) return true;
        }
        return false;
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode child = node.get(field);
        if (child == null || child.isNull() || !child.isTextual()) return null;
        String val = child.asText().trim();
        return val.isBlank() ? null : val;
    }

    private static Map<String, String> extractStringMap(JsonNode node) {
        Map<String, String> map = new LinkedHashMap<>();
        if (node != null && node.isObject()) {
            node.fields().forEachRemaining(entry -> {
                if (entry.getValue() != null && entry.getValue().isValueNode() && !entry.getValue().isNull()) {
                    String val = entry.getValue().asText().trim();
                    if (!val.isBlank()) {
                        map.put(entry.getKey(), val);
                    }
                }
            });
        }
        return map;
    }
}
