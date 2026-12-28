package app.meedow.stt.dictation;

/**
 * Immutable identity of the Android 13+ accessibility input session captured when dictation
 * starts.
 *
 * {@link android.accessibilityservice.InputMethod#getCurrentInputConnection()} creates a new
 * {@code AccessibilityInputConnection} wrapper on every call. Track both the current
 * EditorInfo generation and the logical editor across a platform-reported input restart.
 * Only editor identity and cursor offsets are stored.
 */
public final class InputSessionKey {

    private final Object generation;
    private final Object editor;
    private final int fieldId;
    public final String packageName;
    public final String fieldName;
    public final int inputType;
    final int selectionStart;
    final int selectionEnd;

    private InputSessionKey(Object generation, Object editor, int fieldId, String packageName,
                            String fieldName, int inputType, int selectionStart, int selectionEnd) {
        this.generation = generation;
        this.editor = editor;
        this.fieldId = fieldId;
        this.packageName = packageName;
        this.fieldName = fieldName;
        this.inputType = inputType;
        this.selectionStart = selectionStart;
        this.selectionEnd = selectionEnd;
    }

    public static InputSessionKey of(Object generation, String packageName, String fieldName,
                                     int inputType) {
        return new InputSessionKey(generation, generation, 0, packageName, fieldName,
                inputType, -1, -1);
    }

    static InputSessionKey afterStart(InputSessionKey previous, boolean restarting, Object generation,
                                      int fieldId, String packageName, String fieldName,
                                      int inputType, int start, int end) {
        InputSessionKey next = new InputSessionKey(generation, generation, fieldId,
                packageName, fieldName, inputType, start, end);
        if (!restarting || previous == null || !previous.isAvailable()
                || !previous.sameMetadata(next)) return next;
        return new InputSessionKey(generation, previous.editor, fieldId,
                packageName, fieldName, inputType, start, end);
    }

    InputSessionKey withCursor(int start, int end) {
        return new InputSessionKey(generation, editor, fieldId, packageName, fieldName,
                inputType, start, end);
    }

    boolean currentGeneration(Object info) {
        return generation != null && generation == info;
    }

    boolean hasSelection() {
        return selectionStart >= 0 && selectionEnd >= 0;
    }

    /** No accessibility input session exists (pre-API 33). */
    public static InputSessionKey unavailable() {
        return of(null, null, null, 0);
    }

    public boolean isAvailable() {
        return generation != null;
    }

    /** True only when this snapshot and {@code current} are the same input generation. */
    public boolean matches(InputSessionKey current) {
        return current != null && currentGeneration(current.generation) && sameMetadata(current);
    }

    boolean sameEditorAfterRestart(InputSessionKey current, boolean hasVerifiedNode) {
        return current != null && editor != null && editor == current.editor
                && (hasVerifiedNode || fieldId > 0) && sameMetadata(current);
    }

    private boolean sameMetadata(InputSessionKey current) {
        return fieldId == current.fieldId && inputType == current.inputType
                && equals(packageName, current.packageName) && equals(fieldName, current.fieldName);
    }

    private static boolean equals(String left, String right) {
        return left == null ? right == null : left.equals(right);
    }

    @Override
    public String toString() {
        // Identity only; never include field content or the generation token.
        return "InputSessionKey{" + packageName + ", inputType " + inputType + "}";
    }
}
