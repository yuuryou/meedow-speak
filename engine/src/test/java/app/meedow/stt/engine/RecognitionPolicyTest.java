package app.meedow.stt.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class RecognitionPolicyTest {

    @Test
    public void streamOptionsRestrictModelStrictlyToEnglishAndMandarin() {
        assertEquals("language_candidates",
                RecognitionPolicy.streamOptionKey(SpeechEngine.Language.AUTO));
        assertEquals("en,zh",
                RecognitionPolicy.streamOptionValue(SpeechEngine.Language.AUTO));

        assertEquals("language",
                RecognitionPolicy.streamOptionKey(SpeechEngine.Language.EN));
        assertEquals("en",
                RecognitionPolicy.streamOptionValue(SpeechEngine.Language.EN));

        assertEquals("language",
                RecognitionPolicy.streamOptionKey(SpeechEngine.Language.ZH_TW));
        assertEquals("zh",
                RecognitionPolicy.streamOptionValue(SpeechEngine.Language.ZH_TW));
    }

    @Test
    public void allowedLanguageCodesAcceptOnlyEnglishAndMandarin() {
        assertTrue(RecognitionPolicy.isAllowedLanguageCode("en"));
        assertTrue(RecognitionPolicy.isAllowedLanguageCode("zh"));
        assertTrue(RecognitionPolicy.isAllowedLanguageCode("zh-TW"));
        assertTrue(RecognitionPolicy.isAllowedLanguageCode(""));
        assertFalse(RecognitionPolicy.isAllowedLanguageCode("ja"));
        assertFalse(RecognitionPolicy.isAllowedLanguageCode("ko"));
        assertFalse(RecognitionPolicy.isAllowedLanguageCode("ru"));
        assertFalse(RecognitionPolicy.isAllowedLanguageCode("es"));
    }

    @Test
    public void sanitizeDropsCommonWhisperHallucinationsAndNonSpeechTags() {
        assertEquals("", RecognitionPolicy.sanitizeDecodedSegment(
                "[BLANK_AUDIO]", "en", SpeechEngine.Language.AUTO));
        assertEquals("", RecognitionPolicy.sanitizeDecodedSegment(
                "Thank you for watching!", "en", SpeechEngine.Language.AUTO));
        assertEquals("", RecognitionPolicy.sanitizeDecodedSegment(
                "字幕由社群提供", "zh", SpeechEngine.Language.AUTO));
        assertEquals("Hello team", RecognitionPolicy.sanitizeDecodedSegment(
                "[MUSIC] Hello team (applause)", "en", SpeechEngine.Language.AUTO));
    }

    @Test
    public void sanitizeRejectsDisallowedScriptsWhilePreservingEnglishAndMandarin() {
        assertEquals("", RecognitionPolicy.sanitizeDecodedSegment(
                "こんにちは世界", "ja", SpeechEngine.Language.AUTO));
        assertEquals("", RecognitionPolicy.sanitizeDecodedSegment(
                "안녕하세요 감사합니다", "ko", SpeechEngine.Language.AUTO));
        assertEquals("", RecognitionPolicy.sanitizeDecodedSegment(
                "Привет мир", "ru", SpeechEngine.Language.AUTO));

        assertEquals("Let's meet tomorrow at 3 PM.", RecognitionPolicy.sanitizeDecodedSegment(
                "Let's meet tomorrow at 3 PM.", "en", SpeechEngine.Language.AUTO));
        assertEquals("明天下午三點開會", RecognitionPolicy.sanitizeDecodedSegment(
                "明天下午三點開會", "zh", SpeechEngine.Language.AUTO));
        assertEquals("我們用 API 來測試一下", RecognitionPolicy.sanitizeDecodedSegment(
                "我們用 API 來測試一下", "zh", SpeechEngine.Language.AUTO));
    }

    @Test
    public void sanitizeEnforcesSingleLanguageModes() {
        assertEquals("", RecognitionPolicy.sanitizeDecodedSegment(
                "你好世界", "zh", SpeechEngine.Language.EN));
        assertEquals("Ship it today", RecognitionPolicy.sanitizeDecodedSegment(
                "Ship it today", "en", SpeechEngine.Language.EN));
        assertEquals("今天天氣很好", RecognitionPolicy.sanitizeDecodedSegment(
                "今天天氣很好", "zh", SpeechEngine.Language.ZH_TW));
    }

    @Test
    public void sanitizeCollapsesRunawayRepetitionLoops() {
        assertEquals("okay", RecognitionPolicy.sanitizeDecodedSegment(
                "okay okay okay okay okay", "en", SpeechEngine.Language.AUTO));
        assertEquals("謝謝", RecognitionPolicy.sanitizeDecodedSegment(
                "謝謝謝謝謝謝謝謝", "zh", SpeechEngine.Language.AUTO));
        assertEquals("Pay 10000 dollars", RecognitionPolicy.sanitizeDecodedSegment(
                "Pay 10000 dollars", "en", SpeechEngine.Language.EN));
    }
}
