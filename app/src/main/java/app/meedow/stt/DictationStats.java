package app.meedow.stt;

/**
 * Pure-Java helpers for local privacy-preserving dictation statistics and setting bounds.
 */
public final class DictationStats {

    public static final int DEFAULT_IDLE_SECONDS = 5;
    public static final int DEFAULT_RETENTION_DAYS = 0;

    private static final double SPEAKING_WPM = 130.0;
    private static final double TYPING_WPM = 38.0;

    private DictationStats() {
    }

    /**
     * Counts spoken units in bilingual EN+ZH text: each contiguous Latin/digit word counts
     * as 1 unit and each Han character counts as 1 unit.
     */
    public static int countUnits(String text) {
        if (text == null || text.isEmpty()) return 0;
        int units = 0;
        boolean inWord = false;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            Character.UnicodeScript script = Character.UnicodeScript.of(cp);
            if (script == Character.UnicodeScript.HAN) {
                if (inWord) {
                    units++;
                    inWord = false;
                }
                units++;
            } else if (Character.isLetterOrDigit(cp) || (inWord && (cp == '\'' || cp == '’'))) {
                inWord = true;
            } else {
                if (inWord) {
                    units++;
                    inWord = false;
                }
            }
        }
        if (inWord) units++;
        return units;
    }

    /** Estimates whole minutes saved dictating (~130 WPM) instead of mobile typing (~38 WPM). */
    public static int estimatedMinutesSaved(long words) {
        if (words <= 0) return 0;
        double saved = words * ((1.0 / TYPING_WPM) - (1.0 / SPEAKING_WPM));
        return (int) Math.max(0L, Math.round(saved));
    }

    /** Allowed bubble auto-shrink idle delays (0 = never shrink). */
    public static int clampIdleSeconds(int seconds) {
        if (seconds == 0 || seconds == 3 || seconds == 5 || seconds == 10) return seconds;
        return DEFAULT_IDLE_SECONDS;
    }

    /** Allowed automatic history retention windows in days (0 = keep forever). */
    public static int clampRetentionDays(int days) {
        if (days == 0 || days == 7 || days == 30 || days == 90) return days;
        return DEFAULT_RETENTION_DAYS;
    }
}
