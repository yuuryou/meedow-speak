package app.meedow.stt.engine;

import com.github.houbb.opencc4j.util.ZhConverterUtil;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class TranscriptPolisher {
    private static final int FIRST_MARKER = 0xE000;
    private static final int MAX_LEXICON = 512;
    private static final Pattern EN_FILLER = Pattern.compile(
            "(?i)\\b(?:uh+|um+|er+|erm+|hmm+)\\b[, ]*");
    private static final Pattern EN_DAY_TIME_REPAIR = Pattern.compile(
            "(?i)\\b(?:Monday|Tuesday|Wednesday|Thursday|Friday|Saturday|Sunday|"
            + "today|tomorrow|tonight|\\d{1,2}(?::\\d{2})?\\s*(?:am|pm|a\\.m\\.|p\\.m\\.))"
            + "[,\\s]+(?:actually|wait(?:\\s+no)?|sorry(?:\\s+no)?|no|I mean|make that)"
            + "[,\\s]+(?:make that\\s+|it['’]?s\\s+|let['’]?s say\\s+)?"
            + "(?=(?:Monday|Tuesday|Wednesday|Thursday|Friday|Saturday|Sunday|"
            + "today|tomorrow|tonight|\\d{1,2}(?::\\d{2})?\\s*(?:am|pm|a\\.m\\.|p\\.m\\.))\\b)");
    private static final Pattern EN_SCRATCH_BACK = Pattern.compile(
            "(?i)\\b[A-Za-z0-9][A-Za-z0-9'’-]*\\b(?:[,\\s]+(?:scratch that|wait,?\\s+no)|,\\s*never mind)[,\\s]+(?=[A-Za-z0-9])");
    private static final Pattern HESITATION = Pattern.compile(
            "(^|[\\s，,。！？、])(?:嗯+|呃+|額+|额+|唔+|那個|那个|就是說|就是说|怎麼說呢|怎么说呢)[，,、\\s]+");
    private static final Pattern STUTTER = Pattern.compile(
            "([我你他她這这那])(?:[，, ]*\\1){1,3}(?=[\\p{IsHan}])");
    private static final Pattern PLACE_REPAIR = Pattern.compile(
            "(去|到|住在|前往|飛往|飞往|寄到)([\\p{IsHan}]{2,5})[，,。\\s]+"
            + "(?:不對|不对|說錯了|说错了|更正一下|我說錯了|我说错了)[，,。\\s]*(?:是|改成)?"
            + "(?=[\\p{IsHan}]{2})");
    private static final Pattern TIME_REPAIR = Pattern.compile(
            "(?:今天|明天|後天|后天|星期[一二三四五六日天]|週[一二三四五六日天]|周[一二三四五六日天]|"
            + "(?:上午|下午|晚上)?[零一二三四五六七八九十兩两0-9]{1,3}[點点])"
            + "[\\s。,.，]*?(?:不對|不对|說錯了|说错了|更正一下|我說錯了|我说错了)[\\s，,]*(?:是|改成)?"
            + "(?=今天|明天|後天|后天|星期|週|周|上午|下午|晚上|[零一二三四五六七八九十兩两0-9]{1,3}[點点])");
    private static final Pattern ZH_FILLER = Pattern.compile(
            "(^|[\\s，、。！？])(?:[嗯呃]+|啊+|這個|那個|这个|那个)(?=$|[\\s，、。！？])[,，、 ]*");
    private static final Pattern DUPLICATE = Pattern.compile(
            "(?iu)\\b(?!(?:had|that|very|so|really|no|can|do|is|was|to|it)\\b)(\\p{IsLatin}+[’']?\\p{IsLatin}*)\\b(?:[, ]+\\1\\b)+");
    private static final Pattern LIST = Pattern.compile(
            "(?i)\\b(?:first|second|third|fourth|fifth|finally)(?:ly)?(?=,|:|\\s)"
            + "|首先|其次|最後|最后|第[一二三四五六七八九十]+[、，:： ]?");
    private static final Pattern EN_QUESTION = Pattern.compile(
            "(?i)^(?:who|what|when|where|why|how|can|could|would|do|did|does|is|are|should|will)\\b");
    private static final Pattern SENTENCE = Pattern.compile("(?<!\\d)[.!?]+(?=\\s|$)|[。！？]+");
    private static final Pattern EN_CLAUSE = Pattern.compile(
            "(?i)(?<![,;:])\\s+(but|however|therefore|although|nevertheless)\\s+");
    private static final Pattern ZH_CLAUSE = Pattern.compile(
            "(?<=[\\p{IsHan}])(?=(?:但是|然而|所以|因此|不過))");

    private final SpeechEngine.Language language;
    private final boolean autoEmoji;
    private final boolean direct;
    boolean keepCase, keepPunctuation;
    private final List<String> lexicon;
    private final Pattern lexiconPattern;

    TranscriptPolisher(SpeechEngine.Language language, boolean autoEmoji, List<String> entries) {
        this(language, autoEmoji, entries, false);
    }

    TranscriptPolisher(SpeechEngine.Language language, boolean autoEmoji, List<String> entries, boolean direct) {
        this.direct = direct;
        this.language = language;
        this.autoEmoji = autoEmoji;
        lexicon = new ArrayList<>();
        if (entries != null) {
            entries.stream().filter(entry -> entry != null && !entry.trim().isEmpty()).distinct()
                    .sorted(Comparator.comparingInt(String::length).reversed())
                    .limit(MAX_LEXICON).forEach(lexicon::add);
        }
        List<String> alternatives = new ArrayList<>();
        for (String entry : lexicon) {
            String exact = Pattern.quote(entry);
            String simplified = direct ? exact : Pattern.quote(ZhConverterUtil.toSimple(entry));
            // Match names across ASR casing changes without rewriting "ai" inside "paid".
            String word = "[\\p{IsLatin}0-9_]";
            String left = isWordEdge(entry.codePointAt(0)) ? "(?<!" + word + ")" : "";
            String right = isWordEdge(entry.codePointBefore(entry.length())) ? "(?!" + word + ")" : "";
            alternatives.add(left + "(" + exact + "|" + simplified + ")" + right);
        }
        lexiconPattern = alternatives.isEmpty() ? null : Pattern.compile(
                String.join("|", alternatives), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    private static boolean isWordEdge(int cp) {
        return cp == '_' || Character.isDigit(cp)
                || Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN;
    }

    String polish(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String text = protect(raw).replaceAll("[\\t ]+", " ").trim();
        text = TIME_REPAIR.matcher(text).replaceAll("");
        List<String> paragraphs = new ArrayList<>();
        for (String paragraph : text.split("\n+")) {
            String clean = paragraph.trim();
            if (clean.isEmpty()) continue;
            if (!direct && language != SpeechEngine.Language.EN && clean.codePoints().anyMatch(
                    cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN)) {
                clean = ZhConverterUtil.toTraditional(clean);
            }
            for (int pass=0; pass<4; pass++) clean = HESITATION.matcher(clean).replaceAll("$1");
            clean = clean.replaceAll("(?<=[\\p{IsHan}])(?:呃+|嗯+)[，,、 ]*(?=[\\p{IsHan}])", "");
            clean = PLACE_REPAIR.matcher(clean).replaceAll("$1");
            clean = STUTTER.matcher(clean).replaceAll("$1");
            clean = ZH_FILLER.matcher(clean).replaceAll("$1");
            clean = EN_FILLER.matcher(clean).replaceAll("");
            clean = EN_DAY_TIME_REPAIR.matcher(clean).replaceAll("");
            clean = EN_SCRATCH_BACK.matcher(clean).replaceAll("");
            clean = DUPLICATE.matcher(clean).replaceAll("$1").trim();
            if (!clean.isEmpty()) paragraphs.add(clean);
        }
        String joined = String.join("\n", paragraphs);
        String list = formatList(joined);
        return restore(list == null ? formatProse(joined) : list);
    }

    private String protect(String text) {
        if (lexiconPattern == null) return text;
        Matcher matcher = lexiconPattern.matcher(text);
        StringBuffer result = new StringBuffer();
        while (matcher.find()) {
            int entry = 1;
            while (matcher.group(entry) == null) entry++;
            matcher.appendReplacement(result, Character.toString((char) (FIRST_MARKER + entry - 1)));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private String restore(String text) {
        StringBuilder result = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            int index = character - FIRST_MARKER;
            if (index >= 0 && index < lexicon.size()) result.append(lexicon.get(index));
            else result.append(character);
        }
        return result.toString();
    }

    private String formatList(String text) {
        Matcher markers = LIST.matcher(text);
        List<Integer> starts = new ArrayList<>();
        List<Integer> ends = new ArrayList<>();
        while (markers.find()) {
            int start = markers.start();
            if (start > 0 && " \n，。；、！？,.!?;:：".indexOf(text.charAt(start - 1)) < 0
                    && !dominantChinese(markers.group())) continue;
            starts.add(start);
            ends.add(markers.end());
        }
        if (starts.size() < 2) return null;
        // Ordinals inside prose ("my first job and second job") are not list markers.
        int first = starts.get(0);
        if (first > 0 && !dominantChinese(text.substring(first, ends.get(0)))) {
            String lead = text.substring(0, first).trim();
            if (!lead.isEmpty() && ".,:;!?".indexOf(lead.charAt(lead.length() - 1)) < 0) {
                return null;
            }
        }
        StringBuilder result = new StringBuilder(formatProse(text.substring(0, starts.get(0))));
        for (int i = 0; i < starts.size(); i++) {
            int end = i + 1 < starts.size() ? starts.get(i + 1) : text.length();
            String item = text.substring(ends.get(i), end).replaceAll("^[\\s,，:：、]+", "").trim();
            if (item.isEmpty()) return null;
            if (result.length() != 0) result.append('\n');
            result.append(i + 1).append(". ").append(formatProse(item.replace('\n', ' ')));
        }
        return result.toString();
    }

    private String formatProse(String text) {
        List<String> paragraphs = new ArrayList<>();
        for (String paragraph : text.split("\n+")) {
            List<String> sentences = new ArrayList<>();
            Matcher ends = SENTENCE.matcher(paragraph);
            int start = 0;
            while (ends.find()) {
                sentences.add(formatSentence(paragraph.substring(start, ends.end())));
                start = ends.end();
            }
            if (start < paragraph.length()) sentences.add(formatSentence(paragraph.substring(start)));
            if (!sentences.isEmpty()) {
                paragraphs.add(String.join(dominantChinese(restore(paragraph)) ? "" : " ", sentences));
            }
        }
        return String.join("\n\n", paragraphs).trim();
    }

    private String formatSentence(String input) {
        String text = input.trim();
        if (text.isEmpty()) return "";
        boolean chinese = dominantChinese(restore(text));
        if (keepPunctuation) {
            return keepCase || chinese ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
        }
        if (chinese) {
            text = ZH_CLAUSE.matcher(text).replaceAll("，");
        } else {
            text = EN_CLAUSE.matcher(text).replaceAll(", $1 ");
            if (!keepCase) text = Character.toUpperCase(text.charAt(0)) + text.substring(1);
        }
        text = text.replaceAll("[,，;；、:：]+$", "").trim();
        if (text.isEmpty()) return "";
        String lower = restore(text).toLowerCase(Locale.ROOT);
        boolean question = EN_QUESTION.matcher(lower).find() || lower.matches(".*(?:嗎|吗|呢)[。.]?");
        boolean celebration = lower.matches(".*(?:恭喜|太棒了|congratulations|happy birthday|hooray|great news).*");
        boolean sad = lower.matches(".*(?:難過|很傷心|好傷心|heartbroken|so sad).*");
        if (".!?。！？".indexOf(text.charAt(text.length() - 1)) < 0) {
            text += question ? (chinese ? "？" : "?")
                    : celebration ? (chinese ? "！" : "!")
                    : chinese ? "。" : ".";
        }
        if (autoEmoji && celebration) return text + " 🎉";
        if (autoEmoji && sad) return text + " 😔";
        return text;
    }

    private static boolean dominantChinese(String text) {
        int han = 0;
        int latin = 0;
        for (int offset = 0; offset < text.length();) {
            int codePoint = text.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN) han++;
            if (Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.LATIN) latin++;
        }
        return han > 0 && han * 3 >= latin;
    }
}
