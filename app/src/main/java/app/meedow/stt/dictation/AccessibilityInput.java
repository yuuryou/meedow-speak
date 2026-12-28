package app.meedow.stt.dictation;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.InputMethod;
import android.view.inputmethod.EditorInfo;


final class AccessibilityInput {

    private AccessibilityInput() {
    }

    static boolean composing(AccessibilityService service) {
        InputMethod method = service.getInputMethod();
        return method instanceof SessionInputMethod && ((SessionInputMethod)method).composing;
    }

    static boolean connected(AccessibilityService service) {
        InputMethod method = service.getInputMethod();
        return method != null && method.getCurrentInputStarted()
                && method.getCurrentInputConnection() != null;
    }

    static InputMethod create(AccessibilityService service, Runnable editorChanged) {
        return new SessionInputMethod(service, editorChanged);
    }

    private static final class SessionInputMethod extends InputMethod {
        private final Runnable editorChanged;
        private InputSessionKey active;
        private boolean composing;

        SessionInputMethod(AccessibilityService service, Runnable editorChanged) {
            super(service);
            this.editorChanged = editorChanged;
        }

        @Override public void onStartInput(EditorInfo info, boolean restarting) {
            composing = false;
            active = info == null ? null : InputSessionKey.afterStart(active, restarting, info,
                    info.fieldId, info.packageName, info.fieldName, info.inputType,
                    info.initialSelStart, info.initialSelEnd);
            editorChanged.run();
        }

        @Override public void onFinishInput() {
            composing = false;
            active = null;
            editorChanged.run();
        }

        @Override public void onUpdateSelection(int oldStart, int oldEnd, int newStart, int newEnd,
                                                int candidatesStart, int candidatesEnd) {
            composing = candidatesStart >= 0 && candidatesEnd > candidatesStart;
            if (active != null) active = active.withCursor(newStart, newEnd);
            editorChanged.run();
        }
    }

    /** Snapshot the current input generation, or null when no input session is active. */
    static InputSessionKey snapshot(AccessibilityService service) {
        InputMethod method = service.getInputMethod();
        return method == null ? null : snapshot(method);
    }

    private static InputSessionKey snapshot(InputMethod method) {
        if (!method.getCurrentInputStarted()) return null;
        EditorInfo info = method.getCurrentInputEditorInfo();
        if (info == null) return null;
        if (method instanceof SessionInputMethod) {
            InputSessionKey active = ((SessionInputMethod) method).active;
            if (active != null && active.currentGeneration(info)) return active;
        }
        return InputSessionKey.of(info, info.packageName, info.fieldName, info.inputType);
    }

    /**
     * Commits {@code text} only if the current input session is still the captured one.
     *
     * @return DISPATCHED after a normal void call, UNKNOWN if the call threw, REFUSED when
     *         the input session changed before the call. No status here is a confirmation
     *         that the editor accepted text.
     */
    static CommitStatus commit(AccessibilityService service, InputSessionKey expected,
                               CharSequence text) {
        return replaceBeforeCursor(service, expected, 0, text);
    }

    /**
     * Atomically replaces {@code deleteBefore} UTF-16 chars immediately before the cursor with
     * {@code text} on the verified input connection. Both calls execute in FIFO order on the
     * editor's InputConnection thread, avoiding async AccessibilityNodeInfo selection races.
     */
    static CommitStatus replaceBeforeCursor(AccessibilityService service, InputSessionKey expected,
                                            int deleteBefore, CharSequence text) {
        InputMethod method = service.getInputMethod();
        if (method == null || !method.getCurrentInputStarted()) return CommitStatus.REFUSED;
        if (expected == null || !expected.matches(snapshot(method))) return CommitStatus.REFUSED;
        InputMethod.AccessibilityInputConnection connection = method.getCurrentInputConnection();
        if (connection == null) return CommitStatus.REFUSED;
        // New cursor position 1 means "after the inserted text", which is what a dictation
        // that ends a message should leave behind.
        try {
            if (deleteBefore > 0) {
                connection.deleteSurroundingText(deleteBefore, 0);
            }
            if (text != null && text.length() > 0) {
                connection.commitText(text, 1, null);
            }
            return CommitStatus.DISPATCHED;
        } catch (RuntimeException e) {
            // The call may have reached the editor before throwing. Never retry here.
            return CommitStatus.UNKNOWN;
        }
    }
}
