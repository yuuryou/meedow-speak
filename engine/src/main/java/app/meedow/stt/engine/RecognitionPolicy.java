package app.meedow.stt.engine;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Enforces English and Mandarin-only decoding options and filters common Whisper silence
 * hallucinations, disallowed-script leaks, and runaway repetition loops.
 */
public final class RecognitionPolicy {
    /** sherpa-onnx stream option restricting Whisper auto-detection to candidate codes. */
    public static final String OPTION_LANGUAGE_CANDIDATES = "language_candidates";
    /** sherpa-onnx stream option locking Whisper directly to a single language code. */
    public static final String OPTION_LANGUAGE = "language";
    /** Restricted bilingual candidate set: English and Mandarin only. */
    public static final String BILINGUAL_CANDIDATES = "en,zh";

    private static final Pattern NON_SPEECH_TAGS = Pattern.compile(
            "\\[(?:blank_audio|music|applause|laughter|silence|noise|inaudible|sigh|cough|sound)[^\\]]*\\]"
            + "|\\((?:music|applause|laughter|silence|noise|inaudible|sigh|cough)[^)]*\\)"
            + "|[♪♫]+",
            Pattern.CASE_INSENSITIVE);

    /** Collapses runaway repetitions of the same Han or Latin word/phrase repeated 4+ times. */
    private static final Pattern REPEAT_LOOP = Pattern.compile(
            "(?:(?<=^)|(?<=[\\s,，。!！?？])|(?=[\\p{IsHan}]))"
            + "([\\p{IsHan}]{1,12}|[\\p{IsLatin}][\\p{IsLatin}0-9'’]{1,23})"
            + "(?:[\\s,，。!！?？]*\\1){3,}"
            + "(?=$|[\\s,，。!！?？.!?;:])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Set<String> KNOWN_HALLUCINATIONS = new HashSet<>(Arrays.asList(
            "thank you for watching",
            "thank you for watching.",
            "thank you for watching!",
            "thanks for watching",
            "thanks for watching.",
            "thanks for watching!",
            "please subscribe",
            "please subscribe.",
            "like and subscribe",
            "subscribe",
            "subtitle",
            "subtitles",
            "subtitles by",
            "字幕由",
            "字幕提供",
            "感謝觀看",
            "感谢观看",
            "謝謝觀看",
            "谢谢观看",
            "謝謝收看",
            "谢谢收看",
            "請訂閱",
            "请订阅",
            "請不吝點贊訂閱轉發打賞支持明鏡與點點欄目",
            "请不吝点赞订阅转发打赏支持明镜与点点栏目",
            "優優獨播劇場",
            "优优独播剧场",
            "明鏡與點點欄目",
            "明镜与点点栏目"
    ));

    private RecognitionPolicy() {
    }

    /** Returns the sherpa-onnx OfflineStream option key for the requested language mode. */
    public static String streamOptionKey(SpeechEngine.Language language) {
        return language == SpeechEngine.Language.AUTO ? OPTION_LANGUAGE_CANDIDATES : OPTION_LANGUAGE;
    }

    /**
     * Returns the sherpa-onnx OfflineStream option value restricting Whisper strictly to
     * English and/or Mandarin.
     */
    public static String streamOptionValue(SpeechEngine.Language language) {
        if (language == SpeechEngine.Language.EN) return "en";
        if (language == SpeechEngine.Language.ZH_TW) return "zh";
        return BILINGUAL_CANDIDATES;
    }

    /** True when the reported Whisper language code is allowed (English, Mandarin, or empty). */
    public static boolean isAllowedLanguageCode(String langCode) {
        if (langCode == null || langCode.trim().isEmpty()) return true;
        String normalized = langCode.trim().toLowerCase(Locale.ROOT);
        return "en".equals(normalized)
                || "zh".equals(normalized)
                || "zh-tw".equals(normalized)
                || "zh-cn".equals(normalized)
                || "cmn".equals(normalized);
    }

    /**
     * Cleans a raw Whisper segment and rejects hallucinations or non-English/non-Mandarin
     * script leaks.
     *
     * @return sanitized text, or an empty string if the segment should be discarded
     */
    public static String sanitizeDecodedSegment(
            String text, String detectedLang, SpeechEngine.Language mode) {
        if (text == null) return "";
        String cleaned = NON_SPEECH_TAGS.matcher(text).replaceAll(" ")
                .replaceAll("\\s+", " ")
                .trim();
        if (cleaned.isEmpty()) return "";

        if (isHallucination(cleaned)) {
            return "";
        }

        cleaned = collapseRepetitionLoops(cleaned);
        if (cleaned.isEmpty() || isHallucination(cleaned)) {
            return "";
        }

        ScriptStats stats = analyzeScripts(cleaned);
        // Reject segments whose scripts belong to unsupported languages (e.g. Kana, Hangul,
        // Cyrillic, Arabic, Thai, Devanagari) when there is no dominant EN/Mandarin signal.
        if (stats.disallowed > 0) {
            int allowed = stats.latin + stats.han;
            if (allowed == 0 || stats.disallowed * 2 >= allowed) {
                return "";
            }
        }
        // If Whisper reported a language outside English/Mandarin and produced no clear
        // Latin/Han speech tokens, drop the segment.
        if (!isAllowedLanguageCode(detectedLang) && (stats.latin + stats.han == 0 || stats.disallowed > 0)) {
            return "";
        }
        // In single-language Mandarin mode, drop pure non-Han gibberish of length <= 2.
        if (mode == SpeechEngine.Language.ZH_TW && stats.han == 0 && stats.latin <= 2 && stats.digits == 0) {
            return "";
        }
        // In single-language English mode, drop pure Han hallucinations.
        if (mode == SpeechEngine.Language.EN && stats.latin == 0 && stats.digits == 0 && stats.han > 0) {
            return "";
        }
        return cleaned;
    }

    static String reviewCandidate(String text, String lang, SpeechEngine.Language mode) {
        if (text == null || !isAllowedLanguageCode(lang)) return "";
        String phrase = text.trim().replaceAll("[.!?,。！？，、…]+$", "");
        if (!KNOWN_HALLUCINATIONS.contains(phrase.toLowerCase(Locale.ROOT))) return "";
        ScriptStats stats = analyzeScripts(phrase);
        if (mode == SpeechEngine.Language.EN && stats.han != 0
                || mode == SpeechEngine.Language.ZH_TW && stats.latin != 0) return "";
        return text.trim();
    }

    private static boolean isHallucination(String text) {
        String normalized = text.trim().toLowerCase(Locale.ROOT);
        if (KNOWN_HALLUCINATIONS.contains(normalized)) return true;
        String strippedPunct = normalized.replaceAll("[.!?,。！？，、…\\s]+$", "");
        if (KNOWN_HALLUCINATIONS.contains(strippedPunct)) return true;
        return normalized.startsWith("subtitles by ")
                || normalized.startsWith("amara.org")
                || normalized.contains("字幕由")
                || normalized.contains("字幕提供")
                || normalized.contains("點點欄目")
                || normalized.contains("点点栏目")
                || normalized.contains("mbc 뉴스");
    }

    private static String collapseRepetitionLoops(String text) {
        Matcher matcher = REPEAT_LOOP.matcher(text);
        if (!matcher.find()) return text;
        StringBuffer out = new StringBuffer();
        matcher.reset();
        while (matcher.find()) {
            String unit = matcher.group(1);
            matcher.appendReplacement(out, Matcher.quoteReplacement(unit));
        }
        matcher.appendTail(out);
        return out.toString().replaceAll("\\s+", " ").trim();
    }

    private static ScriptStats analyzeScripts(String text) {
        int latin = 0;
        int han = 0;
        int digits = 0;
        int disallowed = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isDigit(cp)) {
                digits++;
                continue;
            }
            Character.UnicodeScript script = Character.UnicodeScript.of(cp);
            if (script == Character.UnicodeScript.LATIN) {
                latin++;
            } else if (script == Character.UnicodeScript.HAN) {
                han++;
            } else if (script != Character.UnicodeScript.COMMON
                    && script != Character.UnicodeScript.INHERITED
                    && script != Character.UnicodeScript.UNKNOWN) {
                // Hiragana, Katakana, Hangul, Cyrillic, Arabic, Thai, Devanagari, Greek, etc.
                disallowed++;
            }
        }
        return new ScriptStats(latin, han, digits, disallowed);
    }

    private static final class ScriptStats {
        final int latin;
        final int han;
        final int digits;
        final int disallowed;

        ScriptStats(int latin, int han, int digits, int disallowed) {
            this.latin = latin;
            this.han = han;
            this.digits = digits;
            this.disallowed = disallowed;
        }
    }
}
