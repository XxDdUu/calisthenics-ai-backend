package com.calisthenics.backend.recovery.ai;

import com.calisthenics.backend.aichat.dto.GeminiAssistantOutput;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class RecoverySignalExtractorTest {

    private RecoverySignalExtractor extractor;

    @BeforeEach
    void setUp() {
        extractor = new RecoverySignalExtractor();
    }

    @Test
    void extractsExhaustedPastFewDays_onlyFatigueAndPersistent() {
        RecoverySignals s = extractor.extract("I've been feeling quite exhausted these past few days");

        assertThat(s.fatigue()).isEqualTo(5);
        assertThat(s.persistent()).isTrue();
        assertThat(s.energy()).isNull();
        assertThat(s.sleepHours()).isNull();
        assertThat(s.sleepQuality()).isNull();
        assertThat(s.soreness()).isNull();
        assertThat(s.motivation()).isNull();
        assertThat(s.painLevel()).isNull();
        assertThat(s.painMentioned()).isFalse();
        assertThat(s.hasPersistableSignal()).isTrue();
    }

    @Test
    void extractsVagueTired_onlyFatigueOthersNull() {
        RecoverySignals s = extractor.extract("I feel tired today");

        assertThat(s.fatigue()).isEqualTo(3);
        assertThat(s.energy()).isNull();
        assertThat(s.sleepHours()).isNull();
        assertThat(s.soreness()).isNull();
        assertThat(s.motivation()).isNull();
        assertThat(s.painLevel()).isNull();
    }

    @Test
    void extractsExplicitScalesAndSleepEn() {
        RecoverySignals s = extractor.extract("Energy 2/5, fatigue 4/5, soreness 3/5, motivation 2/5 and slept only 5.5 hours");

        assertThat(s.energy()).isEqualTo(2);
        assertThat(s.fatigue()).isEqualTo(4);
        assertThat(s.soreness()).isEqualTo(3);
        assertThat(s.motivation()).isEqualTo(2);
        assertThat(s.sleepHours()).isEqualByComparingTo(new BigDecimal("5.5"));
    }

    @Test
    void extractsVietnameseFatigueSorenessAndSleep() {
        RecoverySignals s = extractor.extract("Mấy hôm nay tôi bị kiệt sức, đau cơ quá và chỉ ngủ chỉ 4.5 tiếng");

        assertThat(s.fatigue()).isEqualTo(5);
        assertThat(s.soreness()).isEqualTo(4);
        assertThat(s.sleepHours()).isEqualByComparingTo(new BigDecimal("4.5"));
        assertThat(s.persistent()).isTrue();
        assertThat(s.painMentioned()).isFalse();
    }

    @Test
    void extractsPainInEnglishAndVietnamese() {
        RecoverySignals en = extractor.extract("I have sharp pain in my shoulder, about 7/10");
        assertThat(en.painMentioned()).isTrue();
        assertThat(en.painLevel()).isEqualTo(7);
        assertThat(en.painArea()).isEqualTo("shoulder");

        RecoverySignals vi = extractor.extract("Tôi bị đau nhói ở vai khoảng 6/10");
        assertThat(vi.painMentioned()).isTrue();
        assertThat(vi.painLevel()).isEqualTo(6);
        assertThat(vi.painArea()).isEqualTo("shoulder");
    }

    @Test
    void distinguishesMuscleSorenessFromPain() {
        RecoverySignals s = extractor.extract("My legs are very sore after yesterday's workout");

        assertThat(s.soreness()).isEqualTo(4);
        assertThat(s.afterHardSession()).isTrue();
        assertThat(s.painMentioned()).isFalse();
        assertThat(s.painLevel()).isNull();
    }

    @Test
    void extractAndMergeClampsOutOfRangeGeminiValuesPerA8() {
        GeminiAssistantOutput.RecoveryAction malicious = GeminiAssistantOutput.RecoveryAction.builder()
                .energy(99)
                .fatigue(-5)
                .sleepHours(30.0)
                .sleepQuality(0)
                .soreness(12)
                .motivation(-1)
                .painLevel(15)
                .painArea("shoulder\n\r\t" + "x".repeat(120))
                .painMentioned(true)
                .persistent(true)
                .build();

        String longMessage = "a".repeat(1200);
        RecoverySignals merged = extractor.extractAndMerge(longMessage, malicious);

        assertThat(merged.energy()).isEqualTo(5);
        assertThat(merged.fatigue()).isEqualTo(1);
        assertThat(merged.sleepHours()).isEqualByComparingTo(new BigDecimal("14.0"));
        assertThat(merged.sleepQuality()).isEqualTo(1);
        assertThat(merged.soreness()).isEqualTo(5);
        assertThat(merged.motivation()).isEqualTo(1);
        assertThat(merged.painLevel()).isEqualTo(10);
        assertThat(merged.painArea()).hasSize(100);
        assertThat(merged.painArea()).doesNotContain("\n").doesNotContain("\r");
        assertThat(merged.notes()).hasSize(1000);
    }

    @Test
    void extractAndMergePrefersDeterministicExplicitValuesOverGemini() {
        GeminiAssistantOutput.RecoveryAction gemini = GeminiAssistantOutput.RecoveryAction.builder()
                .fatigue(1)
                .energy(2)
                .build();

        RecoverySignals merged = extractor.extractAndMerge("fatigue 4/5", gemini);

        assertThat(merged.fatigue()).isEqualTo(4);
        assertThat(merged.energy()).isEqualTo(2);
    }

    @Test
    void noSignalMessageReturnsEmptyFields() {
        RecoverySignals s = extractor.extract("Should I take a deload week?");
        assertThat(s.hasAnySignal()).isFalse();
        assertThat(s.hasPersistableSignal()).isFalse();
        assertThat(extractor.looksLikeRecoveryMessage("Should I take a deload week?")).isTrue();
    }
}
