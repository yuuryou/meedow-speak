package app.meedow.stt.bubble;

/**
 * Pure state machine and utterance-joining helper for continuous listening mode.
 *
 * When continuous listening is enabled, speech recognition starts automatically whenever
 * an eligible text field is focused (with the keyboard visible) and the engine is ready,
 * and stops automatically when leaving the field or entering a protected field (password,
 * numeric, phone, or banking app). Tapping the bubble pauses or resumes without leaving
 * continuous mode.
 *
 * Pure Java, no Android types, so every transition and edge case is unit-testable.
 */
public final class ContinuousSession {

    public enum Action { NONE, START_CONTINUOUS, STOP_CONTINUOUS }

    private static final String CJK_NO_SPACE_PUNCT = "。！？，、；：（）「」『』《》【】…—～·";

    private boolean enabled;
    private boolean pausedByUser;
    private boolean startInFlight;

    public ContinuousSession(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean isPausedByUser() {
        return pausedByUser;
    }

    /**
     * Evaluates whether continuous listening should start or stop given current environment,
     * engine readiness, and recording state.
     */
    public Action evaluate(boolean environmentReady,
                           boolean protectedField,
                           boolean engineReady,
                           boolean currentlyRecording) {
        if (!enabled) {
            return Action.NONE;
        }
        if (protectedField || !environmentReady) {
            startInFlight = false;
            return currentlyRecording ? Action.STOP_CONTINUOUS : Action.NONE;
        }
        if (pausedByUser) {
            startInFlight = false;
            return currentlyRecording ? Action.STOP_CONTINUOUS : Action.NONE;
        }
        if (engineReady && !currentlyRecording && !startInFlight) {
            startInFlight = true;
            return Action.START_CONTINUOUS;
        }
        return Action.NONE;
    }

    /** Called when the user taps the bubble while continuous listening is enabled. */
    public Action onBubbleTap(boolean currentlyRecording,
                              boolean environmentReady,
                              boolean protectedField,
                              boolean engineReady) {
        if (!enabled) {
            return Action.NONE;
        }
        if (currentlyRecording || startInFlight) {
            pausedByUser = true;
            startInFlight = false;
            return currentlyRecording ? Action.STOP_CONTINUOUS : Action.NONE;
        }
        pausedByUser = false;
        return evaluate(environmentReady, protectedField, engineReady, false);
    }

    /** Called when the user presses Cancel while continuous listening is active. */
    public Action onCancel(boolean currentlyRecording) {
        if (!enabled) {
            return Action.NONE;
        }
        pausedByUser = true;
        startInFlight = false;
        return currentlyRecording ? Action.STOP_CONTINUOUS : Action.NONE;
    }

    /** Called when the global continuous listening toggle changes in Settings or MainActivity. */
    public Action onEnabledChanged(boolean nextEnabled,
                                   boolean currentlyRecording,
                                   boolean environmentReady,
                                   boolean protectedField,
                                   boolean engineReady) {
        boolean wasEnabled = this.enabled;
        this.enabled = nextEnabled;
        this.pausedByUser = false;
        this.startInFlight = false;
        if (!nextEnabled) {
            return (wasEnabled && currentlyRecording) ? Action.STOP_CONTINUOUS : Action.NONE;
        }
        return evaluate(environmentReady, protectedField, engineReady, currentlyRecording);
    }

    /** Synchronizes in-flight state when RecordingController reports a state transition. */
    public void onRecordingState(boolean currentlyRecording) {
        if (currentlyRecording) {
            startInFlight = false;
        }
    }

    /** Clears an in-flight start when no target field was ready yet, without pausing. */
    public void onStartAborted() {
        startInFlight = false;
    }

    /**
     * Pauses automatic restarts after a controller failure (e.g., mic unavailable or missing
     * voiceprint) so the bubble never enters an infinite retry loop.
     */
    public void onFailure() {
        startInFlight = false;
        if (enabled) {
            pausedByUser = true;
        }
    }

    /**
     * Formats a newly completed utterance for insertion right after {@code previousCommitted}
     * in the same text field, adding a single space between consecutive English/Latin phrases
     * while leaving Mandarin/CJK phrases unspaced.
     */
    public static String formatForCommit(String previousCommitted, String nextClean) {
        if (nextClean == null) return "";
        String trimmed = nextClean.trim();
        if (trimmed.isEmpty()) return "";
        if (previousCommitted == null || previousCommitted.isEmpty()) {
            return trimmed;
        }
        int lastCp = previousCommitted.codePointBefore(previousCommitted.length());
        int firstCp = trimmed.codePointAt(0);
        if (Character.isWhitespace(lastCp) || Character.isWhitespace(firstCp)) {
            return trimmed;
        }
        if (isCjkOrCjkPunct(lastCp) || isCjkOrCjkPunct(firstCp)) {
            return trimmed;
        }
        return " " + trimmed;
    }

    private static boolean isCjkOrCjkPunct(int codePoint) {
        if (Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN) {
            return true;
        }
        return codePoint <= Character.MAX_VALUE && CJK_NO_SPACE_PUNCT.indexOf((char) codePoint) >= 0;
    }
}
