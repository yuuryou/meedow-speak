package app.meedow.stt.dictation;

/** Ignore cursor movement and overlay window events within a single editor visit. */
final class FocusSession {
    private TargetKey field;
    private InputSessionKey input;
    private long visit;

    long observe(TargetKey next, InputSessionKey session, boolean focusedAgain) {
        if (next != null && (focusedAgain || field == null || !field.isSameField(next)
                || (input != null && session != null && !input.matches(session)
                && !input.sameEditorAfterRestart(session, next.windowId >= 0)))) {
            visit++;
        }
        field = next;
        input = session;
        return visit;
    }
}
