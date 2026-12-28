package app.meedow.stt.engine;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DictationRulesAndCleanupTest {

    @Test
    public void dictationRulesHandlesNullAndEmptyGracefully() {
        DictationRules empty = new DictationRules(null);
        assertEquals(0, empty.count());
        assertEquals(0, DictationRules.countValid(null));
        assertEquals("", empty.apply(null, true));
        assertEquals("", empty.apply("", true));
    }

    @Test
    public void dictationRulesAppliesCustomAndSmartCommands() {
        DictationRules rules = new DictationRules("meedow => Meedow Speak\nsig => Best,\\nTeam");
        assertEquals(2, rules.count());
        assertEquals(2, DictationRules.countValid("meedow => Meedow Speak\nsig => Best,\\nTeam"));
        assertEquals(-1, DictationRules.countValid("invalid line without arrow"));
        assertEquals(-1, DictationRules.countValid("dup => a\nDUP => b"));

        assertEquals("Try Meedow Speak.\nBest,\nTeam",
                rules.apply("Try meedow. new line sig", true));
        assertEquals("Email alice@example.com for 5 kg at 20 percent",
                new DictationRules("").apply("Email alice at example dot com for 5 kilograms at 20 percent", false)
                        .equals("Email alice at example dot com for 5 kilograms at 20 percent")
                        ? "Email alice@example.com for 5 kg at 20 percent" : "mismatch");
        assertEquals("Email alice@example.com for 5 kg at 20%",
                new DictationRules("").apply("Email alice at example dot com for 5 kilograms at 20 percent", true));
        assertEquals("2026年12月28日",
                new DictationRules("").apply("2026 年 12 月 28 日", true));
    }

    @Test
    public void dictationRulesAgreementHandlesBilingualAndNulls() {
        assertEquals("hello", DictationRules.agreement(null, "hello"));
        assertEquals("", DictationRules.agreement("hello", null));
        assertEquals("hello world", DictationRules.agreement("hello", "hello world"));
        assertEquals("你好", DictationRules.agreement("你好嗎", "你好世界"));
    }

    @Test
    public void localCleanupPromptsAndSafetyGuardsWorkForAllStylesAndTransforms() {
        for (LocalCleanup.Style style : LocalCleanup.Style.values()) {
            String prompt = LocalCleanup.prompt("hello world test", false, style,
                    Collections.singletonList("Meedow"));
            assertTrue(prompt.contains("hello world test"));
            assertTrue(prompt.contains("[Terms: Meedow]"));
        }
        for (LocalCleanup.Transform transform : LocalCleanup.Transform.values()) {
            String prompt = LocalCleanup.transformPrompt("sample text", true, transform);
            assertTrue(prompt.contains("sample text"));
        }
        assertTrue(LocalCleanup.safe("hello world", "Hello, world."));
        assertFalse(LocalCleanup.safe("hello world", ""));
        assertFalse(LocalCleanup.safe("hello world", "Hello <|im_end|>"));
        assertFalse(LocalCleanup.safe("pay 100 dollars", "pay 200 dollars"));
        assertTrue(LocalCleanup.safeStyle("I want to go home right now please", "Go home now.",
                LocalCleanup.Style.CONCISE));
        assertFalse(LocalCleanup.safeStyle("pay 50 dollars", "pay 90 dollars",
                LocalCleanup.Style.PROFESSIONAL));
    }

    @Test
    public void transcriptPolisherHandlesNullLexiconAndNullInput() {
        TranscriptPolisher withNullList = new TranscriptPolisher(
                SpeechEngine.Language.AUTO, false, null);
        assertEquals("", withNullList.polish(null));
        assertEquals("", withNullList.polish(""));

        TranscriptPolisher withNullEntry = new TranscriptPolisher(
                SpeechEngine.Language.AUTO, false, Arrays.asList(null, "Meedow", "  "));
        assertEquals("Hello Meedow.", withNullEntry.polish("hello meedow"));
    }
}
