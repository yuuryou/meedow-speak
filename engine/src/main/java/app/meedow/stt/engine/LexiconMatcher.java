package app.meedow.stt.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure-Java two-stage contextual biasing retriever.
 * Finds a compact top-k subset of user lexicon entries that acoustically or orthographically
 * resemble tokens in a draft transcript so local Qwen2.5 can fix misheard proper nouns
 * without bloating the prompt or altering the cached system KV prefix.
 */
public final class LexiconMatcher {

    private LexiconMatcher() {
    }

    private static final class ScoredTerm {
        final String term;
        final int score; // lower is better

        ScoredTerm(String term, int score) {
            this.term = term;
            this.score = score;
        }
    }

    public static List<String> retrieveCandidates(String transcript, List<String> lexicon, int maxCandidates) {
        if (transcript == null || transcript.trim().isEmpty()
                || lexicon == null || lexicon.isEmpty() || maxCandidates <= 0) {
            return Collections.emptyList();
        }
        String lowerTranscript = transcript.toLowerCase(Locale.ROOT);
        List<String> words = extractLatinWords(transcript);
        List<String> bigrams = new ArrayList<>();
        for (int i = 0; i + 1 < words.size(); i++) {
            bigrams.add(words.get(i) + " " + words.get(i + 1));
        }
        List<String> hanRuns = extractHanRuns(transcript);

        List<ScoredTerm> matches = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String rawTerm : lexicon) {
            if (rawTerm == null) continue;
            String term = rawTerm.trim();
            if (term.length() < 2 || term.length() > 64 || term.contains("<|") || term.contains("\n")) continue;
            if (!seen.add(term.toLowerCase(Locale.ROOT))) continue;

            int score = scoreTerm(term, lowerTranscript, words, bigrams, hanRuns);
            if (score >= 0) {
                matches.add(new ScoredTerm(term, score));
            }
        }
        if (matches.isEmpty()) return Collections.emptyList();
        matches.sort(Comparator.comparingInt((ScoredTerm t) -> t.score)
                .thenComparingInt(t -> -t.term.length()));
        int limit = Math.min(maxCandidates, matches.size());
        List<String> out = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            out.add(matches.get(i).term);
        }
        return out;
    }

    private static int scoreTerm(String term, String lowerTranscript,
                                 List<String> words, List<String> bigrams, List<String> hanRuns) {
        String lowerTerm = term.toLowerCase(Locale.ROOT);
        if (containsHan(term)) {
            if (lowerTranscript.contains(lowerTerm)) return 0;
            int termLen = term.length();
            if (termLen > 6) return -1;
            int best = -1;
            for (String run : hanRuns) {
                if (run.length() < 2) continue;
                int minW = Math.max(2, termLen - 1);
                int maxW = Math.min(run.length(), termLen + 1);
                for (int w = minW; w <= maxW; w++) {
                    for (int s = 0; s + w <= run.length(); s++) {
                        String slice = run.substring(s, s + w);
                        int dist = damerauLevenshtein(term, slice);
                        int overlap = sharedChars(term, slice);
                        boolean match = dist <= 1 || (termLen >= 4 && dist <= 2 && overlap * 2 >= termLen);
                        if (match) {
                            int candScore = 10 + dist * 5 - overlap;
                            if (best < 0 || candScore < best) best = candScore;
                        }
                    }
                }
            }
            return best;
        }

        // Latin / alphanumeric / multi-word terms.
        if (lowerTranscript.contains(lowerTerm) && (term.contains(" ") || hasMixedCase(term))) {
            return 0;
        }
        boolean multiWord = lowerTerm.contains(" ");
        List<String> pool = multiWord ? bigrams : words;
        String termKey = phoneticKey(lowerTerm.replace(" ", ""));
        String compactTerm = lowerTerm.replace(" ", "");
        int best = -1;
        for (String candidate : pool) {
            String compactCand = candidate.replace(" ", "");
            int dist = damerauLevenshtein(compactTerm, compactCand);
            if (dist == 0) {
                return 0;
            }
            int len = Math.max(compactTerm.length(), compactCand.length());
            String candKey = phoneticKey(compactCand);
            boolean phoneticHit = !termKey.isEmpty() && termKey.equals(candKey)
                    && dist <= Math.max(2, len / 2);
            boolean fuzzyHit = (len >= 4 && dist == 1) || (len >= 7 && dist <= 2);
            if (phoneticHit || fuzzyHit) {
                int candScore = (phoneticHit ? 4 : 12) + dist * 3;
                if (best < 0 || candScore < best) best = candScore;
            }
        }
        return best;
    }

    /** Lightweight deterministic English consonant-skeleton phonetic encoder. */
    static String phoneticKey(String input) {
        if (input == null || input.isEmpty()) return "";
        String s = input.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        if (s.isEmpty()) return "";
        if (s.startsWith("kn") || s.startsWith("gn") || s.startsWith("pn") || s.startsWith("wr")) {
            s = s.substring(1);
        } else if (s.startsWith("wh")) {
            s = "w" + s.substring(2);
        }
        s = s.replace("ph", "f")
                .replace("gh", "")
                .replace("ck", "k")
                .replace("sh", "x")
                .replace("ch", "x")
                .replace("th", "0")
                .replace("qu", "kw")
                .replace("q", "k")
                .replace("z", "s")
                .replace("w", "v");

        StringBuilder out = new StringBuilder(s.length());
        char prev = '\0';
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            char next = i + 1 < s.length() ? s.charAt(i + 1) : '\0';
            if (c == 'c') {
                c = (next == 'e' || next == 'i' || next == 'y') ? 's' : 'k';
            } else if (c == 'd' && next == 'g') {
                continue;
            } else if (c == 'g' && (next == 'e' || next == 'i' || next == 'y')) {
                c = 'j';
            } else if (c == 'y') {
                c = 'i';
            }
            boolean vowel = c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u';
            if (vowel) {
                if (i == 0) {
                    out.append('a');
                    prev = 'a';
                }
                continue;
            }
            if (c != prev) {
                out.append(c);
                prev = c;
            }
        }
        return out.toString();
    }

    static int damerauLevenshtein(String a, String b) {
        int n = a.length();
        int m = b.length();
        if (n == 0) return m;
        if (m == 0) return n;
        int[][] dp = new int[n + 1][m + 1];
        for (int i = 0; i <= n; i++) dp[i][0] = i;
        for (int j = 0; j <= m; j++) dp[0][j] = j;
        for (int i = 1; i <= n; i++) {
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= m; j++) {
                char cb = b.charAt(j - 1);
                int cost = ca == cb ? 0 : 1;
                int v = Math.min(Math.min(dp[i - 1][j] + 1, dp[i][j - 1] + 1), dp[i - 1][j - 1] + cost);
                if (i > 1 && j > 1 && ca == b.charAt(j - 2) && a.charAt(i - 2) == cb) {
                    v = Math.min(v, dp[i - 2][j - 2] + 1);
                }
                dp[i][j] = v;
            }
        }
        return dp[n][m];
    }

    private static List<String> extractLatinWords(String text) {
        List<String> out = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                int start = i++;
                while (i < text.length()) {
                    char w = text.charAt(i);
                    if ((w >= 'A' && w <= 'Z') || (w >= 'a' && w <= 'z') || (w >= '0' && w <= '9')) i++;
                    else break;
                }
                out.add(text.substring(start, i).toLowerCase(Locale.ROOT));
            } else {
                i++;
            }
        }
        return out;
    }

    private static List<String> extractHanRuns(String text) {
        List<String> out = new ArrayList<>();
        StringBuilder run = new StringBuilder();
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN) {
                run.appendCodePoint(cp);
            } else if (run.length() > 0) {
                out.add(run.toString());
                run.setLength(0);
            }
        }
        if (run.length() > 0) out.add(run.toString());
        return out;
    }

    private static boolean containsHan(String text) {
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN) return true;
            i += Character.charCount(cp);
        }
        return false;
    }

    private static boolean hasMixedCase(String text) {
        boolean upper = false, lower = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isUpperCase(c)) upper = true;
            if (Character.isLowerCase(c)) lower = true;
            if (upper && lower) return true;
        }
        return upper; // ALL-CAPS acronyms like AI/NPU/QNN also qualify.
    }

    private static int sharedChars(String a, String b) {
        Set<Character> setA = new HashSet<>();
        for (int i = 0; i < a.length(); i++) setA.add(a.charAt(i));
        Set<Character> matched = new HashSet<>();
        for (int i = 0; i < b.length(); i++) {
            char c = b.charAt(i);
            if (setA.contains(c)) matched.add(c);
        }
        return matched.size();
    }
}
