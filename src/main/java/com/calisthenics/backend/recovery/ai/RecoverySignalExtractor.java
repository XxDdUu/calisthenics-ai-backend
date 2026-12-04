package com.calisthenics.backend.recovery.ai;

import com.calisthenics.backend.aichat.dto.GeminiAssistantOutput;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic English/Vietnamese extractor of recovery signals from natural language.
 * Only fields the user actually stated are populated; everything else stays null.
 * (Deterministic on purpose: it must be testable, free, and never hallucinate values.)
 */
@Component
public class RecoverySignalExtractor {

    private static final Pattern EXPLICIT_SCALE = Pattern.compile(
            "\\b(energy|fatigue|soreness|motivation|nang luong|met moi|dau co|dong luc)\\b\\D{0,14}?([1-5])\\s*(?:/|out of|tren)\\s*5");
    private static final Pattern PAIN_SCALE = Pattern.compile(
            "\\b(\\d{1,2})\\s*(?:/|out of|tren)\\s*10\\b");
    private static final Pattern SLEEP_HOURS_A = Pattern.compile(
            "\\b(?:slept|sleeping|sleep|got)\\s+(?:only\\s+|about\\s+|around\\s+|just\\s+|like\\s+|roughly\\s+|for\\s+)*(\\d{1,2}(?:[.,]\\d)?)\\s*(?:hours?|hrs?|h)\\b");
    private static final Pattern SLEEP_HOURS_B = Pattern.compile(
            "\\b(\\d{1,2}(?:[.,]\\d)?)\\s*(?:hours?|hrs?|h)\\s*(?:of\\s+)?sleep\\b");
    private static final Pattern SLEEP_HOURS_VI = Pattern.compile(
            "\\bngu\\s+(?:chi\\s+|khoang\\s+|duoc\\s+|co\\s+|tam\\s+)*(\\d{1,2}(?:[.,]\\d)?)\\s*(?:tieng|gio|h)\\b");
    private static final Pattern SLEEP_HOURS_VI_B = Pattern.compile(
            "\\b(\\d{1,2}(?:[.,]\\d)?)\\s*(?:tieng|gio)\\s+ngu\\b");

    private static final String[] PAIN_AREAS_EN = {
            "shoulder", "elbow", "wrist", "knee", "ankle", "hip", "lower back", "back", "neck", "hamstring",
            "groin", "forearm", "bicep", "tricep", "chest", "shin", "foot", "hand", "finger", "rib", "spine"};
    private static final Map<String, String> PAIN_AREAS_VI = new LinkedHashMap<>();

    static {
        PAIN_AREAS_VI.put("vai", "shoulder");
        PAIN_AREAS_VI.put("khuyu tay", "elbow");
        PAIN_AREAS_VI.put("co tay", "wrist");
        PAIN_AREAS_VI.put("goi", "knee");
        PAIN_AREAS_VI.put("mat ca", "ankle");
        PAIN_AREAS_VI.put("lung", "back");
        PAIN_AREAS_VI.put("gan chan", "hamstring");
        PAIN_AREAS_VI.put("ban tay", "hand");
        PAIN_AREAS_VI.put("nguc", "chest");
    }

    /** Lower-cases and strips Vietnamese diacritics so one lexicon serves both languages. */
    public static String normalize(String text) {
        if (text == null) {
            return "";
        }
        String s = text.toLowerCase(Locale.ROOT).replace('đ', 'd');
        s = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return s.replaceAll("\\s+", " ").trim();
    }

    public RecoverySignals extract(String message) {
        if (message == null || message.isBlank()) {
            return RecoverySignals.empty();
        }
        String t = normalize(message);

        Integer fatigue = null;
        Integer energy = null;
        Integer soreness = null;
        Integer motivation = null;
        Integer sleepQuality = null;

        // ---- explicit numeric scales ("fatigue 4/5") ----
        Matcher em = EXPLICIT_SCALE.matcher(t);
        while (em.find()) {
            int v = Integer.parseInt(em.group(2));
            switch (em.group(1)) {
                case "energy", "nang luong" -> energy = v;
                case "fatigue", "met moi" -> fatigue = v;
                case "soreness", "dau co" -> soreness = v;
                case "motivation", "dong luc" -> motivation = v;
                default -> { }
            }
        }

        // ---- fatigue ----
        if (fatigue == null) {
            if (matches(t, "\\b(not|n't|never)\\s+(that\\s+|very\\s+|really\\s+|too\\s+)?(tired|exhausted|fatigued)\\b",
                    "\\bkhong\\s+(qua\\s+|bi\\s+)?(met|moi)\\b")) {
                fatigue = 2;
            } else if (matches(t, "\\b(exhaust\\w*|drained|wiped( out)?|burn(ed|t)? out|burnout|dead tired|shattered|knackered|worn out|run down|rundown|zombie)\\b",
                    "\\b(kiet suc|ra nguoi|met ra roi|met lu|met nhoai|met ngu|met ru|duoi suc|met la)\\b",
                    "\\b(met|moi)\\s+(qua|lam|vo cung|kinh khung|ra roi)\\b")) {
                fatigue = matches(t, "\\b(exhaust\\w*|drained|wiped|burn|dead tired|shattered|knackered|zombie)",
                        "kiet suc|ra nguoi|met lu|met nhoai|vo cung|kinh khung") ? 5 : 4;
            } else if (matches(t, "\\b(very|really|so|super|extremely|quite|pretty|too)\\s+(tired|fatigued|sleepy)\\b")) {
                fatigue = 4;
            } else if (matches(t, "\\b(tired|fatigue[d]?|sluggish|lethargic|weary|beat)\\b",
                    "\\b(met|moi|ue oai)\\b")) {
                fatigue = 3;
            }
        }

        // ---- energy ----
        if (energy == null) {
            if (matches(t, "\\b(no|zero|barely any|little|low|lack of|lacking)\\s+energy\\b", "\\benergy\\s+(is\\s+|was\\s+)?(very\\s+)?(low|gone|drained)\\b",
                    "\\bhet nang luong\\b", "\\b(it|thieu|khong co|ko co)\\s+nang luong\\b")) {
                energy = matches(t, "\\b(no|zero|barely any)\\s+energy\\b", "het nang luong") ? 1 : 2;
            } else if (matches(t, "\\b(full of energy|energetic|high energy|energized|energised)\\b", "\\bnhieu nang luong\\b", "\\btran nang luong\\b")) {
                energy = 5;
            } else if (matches(t, "\\b(good|great|decent)\\s+energy\\b", "\\bkhoe khoan\\b")) {
                energy = 4;
            }
        }

        // ---- soreness (muscle soreness, NOT pain) ----
        if (soreness == null) {
            if (matches(t, "\\b(extremely|very|really|so|super|incredibly)\\s+(sore|stiff)\\b", "\\bdoms\\b.*\\b(bad|severe|terrible)\\b",
                    "\\b(dau|nhuc|moi)\\s+co\\s+(qua|lam|vo cung|nhieu)\\b", "\\bco\\s+(rat\\s+)?(dau|nhuc|cung)\\s+(qua|lam|nhieu)\\b")) {
                soreness = matches(t, "extremely|incredibly|vo cung") ? 5 : 4;
            } else if (matches(t, "\\b(sore|soreness|doms|stiff muscles?|achy|aching muscles?)\\b", "\\b(dau|nhuc|moi)\\s+co\\b", "\\bco\\s+(bi\\s+)?(dau|nhuc|cung)\\b")) {
                soreness = 3;
            } else if (matches(t, "\\b(not sore|no soreness|khong dau co)\\b")) {
                soreness = 1;
            }
        }

        // ---- motivation ----
        if (motivation == null) {
            if (matches(t, "\\b(no|zero|low|lost|lacking)\\s+motivation\\b", "\\bunmotivated\\b", "\\b(don'?t|do not|dont)\\s+(feel like|want to)\\s+(training|train|working out|workout|lifting|exercis\\w*)\\b",
                    "\\bkhong\\s+(co\\s+)?(dong luc|hung|muon tap)\\b", "\\bluoi\\s+tap\\b", "\\bchan\\s+(nan\\s+)?(tap|qua)\\b", "\\bhet\\s+(dong luc|hung)\\b")) {
                motivation = matches(t, "\\b(no|zero|lost)\\s+motivation\\b", "het dong luc", "het hung") ? 1 : 2;
            } else if (matches(t, "\\b(very |super |highly )?motivated\\b", "\\bpumped\\b", "\\bhung khoi\\b", "\\bco dong luc\\b", "\\bhang hai\\b")) {
                motivation = 4;
            }
        }

        // ---- sleep ----
        BigDecimal sleepHours = firstHours(t);
        if (sleepQuality == null) {
            if (matches(t, "\\b(terrible|awful|horrible|no)\\s+sleep\\b", "\\bslept\\s+(terribly|horribly|awfully)\\b", "\\bnot\\s+sleeping\\s+at\\s+all\\b",
                    "\\bkhong\\s+ngu\\s+duoc\\b", "\\bmat ngu\\s+(ca|nhieu)\\b")) {
                sleepQuality = 1;
            } else if (matches(t, "\\b(poor|bad|restless|broken|little|lack of)\\s+sleep\\b", "\\bslept\\s+(badly|poorly|terribly)\\b",
                    "\\binsomnia\\b", "\\b(can'?t|cannot|couldn'?t|trouble|hard)\\s+(to\\s+)?sleep\\b", "\\btossing and turning\\b", "\\bsleep[- ]deprived\\b",
                    "\\bmat ngu\\b", "\\bngu\\s+(kem|te|khong ngon|khong sau|khong du|it)\\b", "\\bthieu ngu\\b", "\\bkho ngu\\b")) {
                sleepQuality = 2;
            } else if (matches(t, "\\b(slept|sleeping)\\s+(very\\s+)?(well|great|good|like a baby)\\b", "\\b(great|good|solid|deep)\\s+(night'?s?\\s+)?sleep\\b",
                    "\\bngu\\s+(rat\\s+)?(ngon|sau|du giac|tot)\\b")) {
                sleepQuality = 4;
            }
        }

        // ---- pain / injury ----
        boolean pain = matches(t,
                "\\b(pain|painful|hurts?|hurting|injur\\w*|sharp|stabbing|pinch\\w*|sprain\\w*|strain\\w*|torn|tear|swollen|swelling|tendon\\w*|tendinitis|numb\\w*|tingling|pulled)\\b",
                "\\bchan thuong\\b", "\\bdau\\s+(nhoi|nhoi|buot|khop|day chang|chan)\\b", "\\b(dau|nhuc|buot)\\s+(o\\s+)?(vai|khuyu|co tay|goi|mat ca|hong|lung|nguc|ban tay|gan)\\b",
                "\\b(vai|khuyu tay|co tay|goi|mat ca|lung|ban tay)\\s+(bi\\s+)?(dau|nhuc|buot|sung)\\b", "\\bbi\\s+(dau|sung|bong gan|cang co)\\b", "\\bbong gan\\b");
        // "sore"-only phrases are soreness, not pain; do not treat plain "painful soreness" lightly though.
        Integer painLevel = null;
        String painArea = null;
        if (pain) {
            Matcher pm = PAIN_SCALE.matcher(t);
            if (pm.find()) {
                int lvl = Integer.parseInt(pm.group(1));
                if (lvl >= 0 && lvl <= 10) {
                    painLevel = lvl;
                }
            }
            painArea = detectArea(t);
        }

        boolean persistent = matches(t,
                "\\b(past|last|few|several|couple( of)? )\\s*(few |couple of )?(days|weeks|nights)\\b", "\\bthese (past )?(few )?(days|weeks)\\b", "\\bfor (days|weeks|a week|ages)\\b",
                "\\ball week\\b", "\\bsince (monday|tuesday|wednesday|last week)\\b", "\\bover the (past|last) (few )?(days|week|weeks)\\b", "\\blately\\b", "\\brecently\\b",
                "\\bmay (ngay|hom|tuan)( nay| qua)?\\b", "\\bmay hom nay\\b", "\\b(nhieu|vai|nhung|may) ngay\\b", "\\bgan day\\b", "\\bdao nay\\b", "\\bca tuan\\b", "\\bsuot tuan\\b", "\\bmay dem\\b");
        boolean afterHard = matches(t,
                "\\b(after|following)\\s+(a\\s+|the\\s+|my\\s+|yesterday'?s\\s+|that\\s+)?(hard|heavy|brutal|intense|big|long|leg|pull|push|workout|session|training|run|race)\\b",
                "\\byesterday'?s\\s+(workout|session|training)\\b", "\\bsau (buoi|khi) tap\\b", "\\bhom qua tap\\b", "\\bsau (leg|buoi tap)\\b", "\\btap nang\\b");

        String notes = sanitizeNotes(message);
        RecoverySignals signals = new RecoverySignals(
                clampScale(energy, 1, 5),
                clampScale(fatigue, 1, 5),
                clampSleepHours(sleepHours),
                clampScale(sleepQuality, 1, 5),
                clampScale(soreness, 1, 5),
                clampScale(motivation, 1, 5),
                clampScale(painLevel, 0, 10),
                sanitizePainArea(painArea),
                pain, persistent, afterHard, notes);
        return signals.hasAnySignal() ? signals : new RecoverySignals(null, null, null, null, null, null, null, null,
                false, persistent, afterHard, null);
    }

    /**
     * Merges deterministic extraction from the user's message with optional structured Gemini output.
     * Per Amendment A8: Gemini extraction output is untrusted, so every numeric value is strictly clamped
     * to its valid domain (1-5 scales, 0-10 pain, 0.0-14.0 sleep hours), strings are sanitized/length-capped,
     * and deterministic explicit matches take precedence over LLM guesses.
     */
    public RecoverySignals extractAndMerge(String message, GeminiAssistantOutput.RecoveryAction geminiAction) {
        RecoverySignals base = extract(message);
        if (geminiAction == null) {
            return base;
        }
        Integer energy = base.energy() != null ? base.energy() : clampScale(geminiAction.getEnergy(), 1, 5);
        Integer fatigue = base.fatigue() != null ? base.fatigue() : clampScale(geminiAction.getFatigue(), 1, 5);
        BigDecimal sleepHours = base.sleepHours() != null ? base.sleepHours()
                : clampSleepHours(geminiAction.getSleepHours() == null ? null : BigDecimal.valueOf(geminiAction.getSleepHours()));
        Integer sleepQuality = base.sleepQuality() != null ? base.sleepQuality() : clampScale(geminiAction.getSleepQuality(), 1, 5);
        Integer soreness = base.soreness() != null ? base.soreness() : clampScale(geminiAction.getSoreness(), 1, 5);
        Integer motivation = base.motivation() != null ? base.motivation() : clampScale(geminiAction.getMotivation(), 1, 5);
        Integer painLevel = base.painLevel() != null ? base.painLevel() : clampScale(geminiAction.getPainLevel(), 0, 10);
        String painArea = base.painArea() != null ? base.painArea() : sanitizePainArea(geminiAction.getPainArea());
        boolean painMentioned = base.painMentioned()
                || Boolean.TRUE.equals(geminiAction.getPainMentioned())
                || (painLevel != null && painLevel > 0)
                || painArea != null;
        boolean persistent = base.persistent() || Boolean.TRUE.equals(geminiAction.getPersistent());
        String notes = base.notes() != null ? base.notes() : sanitizeNotes(message);

        RecoverySignals merged = new RecoverySignals(
                energy, fatigue, sleepHours, sleepQuality, soreness, motivation,
                painLevel, painArea, painMentioned, persistent, base.afterHardSession(), notes);
        return merged.hasAnySignal() ? merged : new RecoverySignals(null, null, null, null, null, null, null, null,
                false, persistent, base.afterHardSession(), null);
    }

    public static Integer clampScale(Integer value, int min, int max) {
        if (value == null) {
            return null;
        }
        return Math.max(min, Math.min(max, value));
    }

    public static BigDecimal clampSleepHours(BigDecimal value) {
        if (value == null) {
            return null;
        }
        BigDecimal clamped = value.max(BigDecimal.ZERO).min(BigDecimal.valueOf(14));
        return clamped.setScale(1, RoundingMode.HALF_UP);
    }

    public static String sanitizePainArea(String painArea) {
        if (painArea == null || painArea.isBlank()) {
            return null;
        }
        String cleaned = painArea.replaceAll("[\\p{Cntrl}]+", " ").replaceAll("\\s+", " ").trim();
        if (cleaned.isEmpty()) {
            return null;
        }
        return cleaned.length() > 100 ? cleaned.substring(0, 100) : cleaned;
    }

    public static String sanitizeNotes(String notes) {
        if (notes == null || notes.isBlank()) {
            return null;
        }
        String cleaned = notes.replaceAll("[\\p{Cntrl}&&[^\\n\\t]]+", " ").trim();
        if (cleaned.isEmpty()) {
            return null;
        }
        return cleaned.length() > 1000 ? cleaned.substring(0, 1000) : cleaned;
    }

    /** Cheap gate used by the chat hook: does this message look like a recovery check-in at all? */
    public boolean looksLikeRecoveryMessage(String message) {
        RecoverySignals s = extract(message);
        if (s.hasAnySignal()) {
            return true;
        }
        String t = normalize(message);
        return matches(t, "\\b(deload|de-load|overtrain\\w*|need (a )?rest|rest day|recover(y|ing)?|burn(ed|t)? out)\\b",
                "\\bnghi ngoi\\b", "\\bphuc hoi\\b", "\\bgiam tai\\b", "\\bqua tai\\b");
    }

    private BigDecimal firstHours(String t) {
        for (Pattern p : new Pattern[]{SLEEP_HOURS_A, SLEEP_HOURS_B, SLEEP_HOURS_VI, SLEEP_HOURS_VI_B}) {
            Matcher m = p.matcher(t);
            if (m.find()) {
                try {
                    BigDecimal h = new BigDecimal(m.group(1).replace(',', '.'));
                    if (h.compareTo(BigDecimal.ZERO) >= 0 && h.compareTo(BigDecimal.valueOf(14)) <= 0) {
                        return h;
                    }
                } catch (NumberFormatException ignored) {
                    // skip
                }
            }
        }
        return null;
    }

    private String detectArea(String t) {
        for (String area : PAIN_AREAS_EN) {
            if (Pattern.compile("\\b" + area + "s?\\b").matcher(t).find()) {
                return area;
            }
        }
        for (Map.Entry<String, String> e : PAIN_AREAS_VI.entrySet()) {
            if (Pattern.compile("\\b" + e.getKey() + "\\b").matcher(t).find()) {
                return e.getValue();
            }
        }
        return null;
    }

    private static boolean matches(String t, String... regexes) {
        for (String r : regexes) {
            if (Pattern.compile(r).matcher(t).find()) {
                return true;
            }
        }
        return false;
    }
}
