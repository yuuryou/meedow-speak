package app.meedow.stt.engine;

import java.util.*;
import java.util.regex.*;

/** Explicit local replacements. A replacement is never reprocessed as another command. */
public final class DictationRules {
    private final List<String> values = new ArrayList<>();
    private final Pattern keys;

    public DictationRules(String entries) {
        Map<String,String> pairs = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (String line : (entries == null ? "" : entries).split("\n")) {
            if (line.trim().isEmpty()) continue;
            String[] pair = line.split("=>", 2);
            if (pair.length != 2 || pair[0].trim().isEmpty() || pair[1].trim().isEmpty()
                    || pair[0].length() > 80 || pair[1].length() > 500 || pairs.size() >= 100
                    || pairs.put(pair[0].trim(), pair[1].trim().replace("\\n","\n")) != null)
                throw new IllegalArgumentException();
        }
        List<String> patterns = new ArrayList<>();
        List<String> sorted = new ArrayList<>(pairs.keySet());
        sorted.sort(Comparator.comparingInt(String::length).reversed());
        for (String key : sorted) {
            patterns.add("(" + Pattern.quote(key) + ")");
            values.add(pairs.get(key));
        }
        keys = patterns.isEmpty() ? null : Pattern.compile(
                "(?iu)(?<![\\p{IsLatin}0-9_])(?:" + String.join("|", patterns) + ")(?![\\p{IsLatin}0-9_])");
    }

    /** Number of active custom replacement pairs. */
    public int count() {
        return values.size();
    }

    /** Returns the valid rule count, or -1 if the rule text fails syntax validation. */
    public static int countValid(String entries) {
        try {
            return new DictationRules(entries == null ? "" : entries).count();
        } catch (IllegalArgumentException invalid) {
            return -1;
        }
    }

    String apply(String text, boolean smart) {
        if (text == null || text.isEmpty()) return "";
        if (smart) {
            text = text.replaceAll("(?iu)\\s*\\bnew paragraph\\b[.,]?\\s*|另起一段[。，]?|換段[。，]?|换段[。，]?", "\n\n")
                    .replaceAll("(?iu)\\s*\\bnew line\\b[.,]?\\s*|換行[。，]?|换行[。，]?", "\n")
                    .replaceAll("(?iu)\\s*\\bbullet point\\b[.,:]?\\s*|項目符號[。，：:]?|项目符号[。，：:]?", "\n• ")
                    .replaceAll("(?i)\\b([\\w.+-]+) at ([\\w-]+) dot (com|org|net|edu|gov|io|co|ai|tw|hk|cn|jp)\\b", "$1@$2.$3")
                    .replaceAll("(?i)\\b([0-9]+(?:\\.[0-9]+)?) kilo(?:grams?|grammes?)\\b", "$1 kg")
                    .replaceAll("(?i)\\b([0-9]+(?:\\.[0-9]+)?) kilo(?:meters?|metres?)\\b", "$1 km")
                    .replaceAll("(?i)\\b([0-9]+(?:\\.[0-9]+)?) centi(?:meters?|metres?)\\b", "$1 cm")
                    .replaceAll("(?i)\\b([0-9]+(?:\\.[0-9]+)?) (?:meters?|metres?)\\b", "$1 m")
                    .replaceAll("(?i)\\b([0-9]+(?:\\.[0-9]+)?) degrees?\\b", "$1°")
                    .replaceAll("(?i)\\b([0-9]+) minutes?\\b", "$1 min")
                    .replaceAll("(?i)\\b([0-9]+) hours?\\b", "$1 hr")
                    .replaceAll("(?i)\\b([0-9]+) percent\\b|([0-9]+)百分比", "$1$2%")
                    .replaceAll("\\b([0-9]{4}) 年 ([0-9]{1,2}) 月 ([0-9]{1,2}) 日", "$1年$2月$3日")
                    .replaceAll("(?<=\\d) thousand\\b", ",000");
        }
        if (keys == null) return text;
        Matcher m = keys.matcher(text);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            int i = 1;
            while (m.group(i) == null) i++;
            m.appendReplacement(out, Matcher.quoteReplacement(values.get(i-1)));
            if (out.length() > 32768) return text;
        }
        return m.appendTail(out).toString();
    }

    private static final class Token {
        final String norm;
        final int end;

        Token(String norm, int end) {
            this.norm = norm;
            this.end = end;
        }
    }

    private static List<Token> tokenize(String text) {
        List<Token> tokens = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            int next = i + Character.charCount(cp);
            if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN) {
                tokens.add(new Token(new String(Character.toChars(cp)), next));
                i = next;
            } else if (Character.isLetterOrDigit(cp)) {
                int start = i;
                i = next;
                while (i < text.length()) {
                    int wcp = text.codePointAt(i);
                    if (Character.UnicodeScript.of(wcp) == Character.UnicodeScript.HAN) break;
                    if (Character.isLetterOrDigit(wcp) || wcp == '\'' || wcp == '’') {
                        i += Character.charCount(wcp);
                    } else {
                        break;
                    }
                }
                tokens.add(new Token(text.substring(start, i).toLowerCase(Locale.ROOT), i));
            } else {
                i = next;
            }
        }
        return tokens;
    }

    static String agreement(String before, String current) {
        if (before == null || before.isEmpty()) return current == null ? "" : current;
        if (current == null || current.isEmpty()) return "";
        if (current.startsWith(before)) return current;
        List<Token> left = tokenize(before);
        List<Token> right = tokenize(current);
        int matched = 0;
        int limit = Math.min(left.size(), right.size());
        while (matched < limit && left.get(matched).norm.equals(right.get(matched).norm)) {
            matched++;
        }
        return matched == 0 ? current : current.substring(0, right.get(matched - 1).end).trim();
    }
}
