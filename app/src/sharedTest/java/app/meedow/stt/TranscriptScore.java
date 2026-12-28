package app.meedow.stt;

import java.util.Locale;

/** English word errors or Mandarin character errors. Ignore punctuation and casing. */
final class TranscriptScore {
    static String[] units(String text, boolean chinese) {
        String plain = text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        if (plain.isEmpty()) return new String[0];
        if (!chinese) return plain.split(" ");
        return plain.replace(" ", "").codePoints()
                .mapToObj(cp -> new String(Character.toChars(cp))).toArray(String[]::new);
    }

    static int errors(String[] truth, String[] actual) {
        int[] row = new int[actual.length + 1];
        for (int j = 0; j < row.length; j++) row[j] = j;
        for (int i = 0; i < truth.length; i++) {
            int diagonal = row[0]++;
            for (int j = 1; j < row.length; j++) {
                int prior = row[j];
                int substitution = diagonal + (truth[i].equals(actual[j-1]) ? 0 : 1);
                row[j] = Math.min(substitution, 1 + Math.min(row[j-1], prior));
                diagonal = prior;
            }
        }
        return row[actual.length];
    }
}
