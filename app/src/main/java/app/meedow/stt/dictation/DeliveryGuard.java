package app.meedow.stt.dictation;

/**
 * Pure, unit-testable rule for every write to a dictated target.
 *
 * A session target is immutable: app/window/node identity, Android 13+ input-session
 * generation, and what the selection meant when the user started dictating. Before each
 * write the service reacquires the focused editor and current input session and asks this
 * guard. A changed, protected or uncertain target is refused. Once {@code commitText} has
 * been dispatched, every later write is blocked because the void platform API cannot prove
 * whether the text landed; that prevents a second insertion or a blind clipboard paste.
 *
 * This class never reads or stores surrounding text and has no consent path.
 */
public final class DeliveryGuard {

    public enum Write {
        PRIMARY_COMMIT,
        SET_TEXT,
        SET_SELECTION,
        CLIPBOARD
    }

    public enum Decision {
        ALLOW,
        REFUSED_TARGET_CHANGED,
        REFUSED_PROTECTED,
        REFUSED_AMBIGUOUS,
        BLOCKED_UNCERTAIN
    }

    public enum SelectionPolicy {
        INSERT_AT_CURSOR,
        REPLACE_VERIFIED_SELECTION
    }

    /** The facts reacquired immediately before one write. No field content is carried. */
    public static final class Observation {
        public final TargetKey focusedKey;
        public final FieldGuard.Verdict focusedVerdict;
        /** True when the live focused node is the same node the session captured. */
        public final boolean sameNode;
        public final InputSessionKey currentInput;
        /** True on API 33+, where an input-session generation must be present. */
        public final boolean inputRequired;
        public final boolean textReadable;
        public final int selectionStart;
        public final int selectionEnd;

        public Observation(TargetKey focusedKey, FieldGuard.Verdict focusedVerdict,
                           boolean sameNode, InputSessionKey currentInput, boolean inputRequired,
                           boolean textReadable, int selectionStart, int selectionEnd) {
            this.focusedKey = focusedKey;
            this.focusedVerdict = focusedVerdict;
            this.sameNode = sameNode;
            this.currentInput = currentInput;
            this.inputRequired = inputRequired;
            this.textReadable = textReadable;
            this.selectionStart = selectionStart;
            this.selectionEnd = selectionEnd;
        }
    }

    private final TargetKey targetKey;
    private final InputSessionKey inputKey;
    private final SelectionPolicy selectionPolicy;
    private final int capturedStart;
    private final int capturedEnd;
    private CommitStatus commitStatus = CommitStatus.NONE;

    public DeliveryGuard(TargetKey targetKey, InputSessionKey inputKey,
                         SelectionPolicy selectionPolicy, int capturedStart, int capturedEnd) {
        this.targetKey = targetKey;
        this.inputKey = inputKey;
        this.selectionPolicy = selectionPolicy == null
                ? SelectionPolicy.INSERT_AT_CURSOR : selectionPolicy;
        int low = Math.min(capturedStart, capturedEnd);
        int high = Math.max(capturedStart, capturedEnd);
        this.capturedStart = low;
        this.capturedEnd = high;
    }

    public static boolean matchesOrigin(TargetKey key, InputSessionKey input, Observation live) {
        return live != null && key != null && live.sameNode && key.isSameField(live.focusedKey)
                && live.focusedVerdict == FieldGuard.Verdict.ELIGIBLE
                && (!live.inputRequired || input != null && (input.matches(live.currentInput)
                        || input.sameEditorAfterRestart(live.currentInput, key.windowId >= 0)));
    }

    public Decision authorize(Observation observation, Write write) {
        if (commitStatus != CommitStatus.NONE) return Decision.BLOCKED_UNCERTAIN;
        if (observation == null || write == null) return Decision.REFUSED_AMBIGUOUS;

        if (isProtected(observation.focusedVerdict)) return Decision.REFUSED_PROTECTED;
        if (observation.focusedVerdict != FieldGuard.Verdict.ELIGIBLE
                || !observation.sameNode
                || targetKey == null
                || !targetKey.isSameField(observation.focusedKey)) {
            return Decision.REFUSED_TARGET_CHANGED;
        }
        if (observation.inputRequired) {
            boolean sameGeneration = inputKey != null && inputKey.matches(observation.currentInput);
            boolean sameEditor = write == Write.PRIMARY_COMMIT && inputKey != null
                    && inputKey.sameEditorAfterRestart(observation.currentInput, targetKey.windowId >= 0);
            if (!sameGeneration && !sameEditor) return Decision.REFUSED_AMBIGUOUS;
        }

        if (write == Write.PRIMARY_COMMIT || write == Write.SET_TEXT) {
            Decision selection = checkSelection(observation, write == Write.SET_TEXT);
            if (selection != Decision.ALLOW) return selection;
        }
        return Decision.ALLOW;
    }

    /**
     * Records the only observable result of {@code commitText}. DISPATCHED, CONFIRMED and
     * UNKNOWN freeze this guard: DISPATCHED is not confirmation, and UNKNOWN may already
     * have inserted. REFUSED means no call was made and is handled by the caller.
     */
    public void markCommit(CommitStatus status) {
        if (status == CommitStatus.DISPATCHED
                || status == CommitStatus.CONFIRMED
                || status == CommitStatus.UNKNOWN) {
            commitStatus = status;
        }
    }

    public CommitStatus commitStatus() {
        return commitStatus;
    }

    private Decision checkSelection(Observation observation, boolean rewritingField) {
        if (observation.selectionStart < 0 || observation.selectionEnd < 0) {
            if (!rewritingField
                    && selectionPolicy == SelectionPolicy.INSERT_AT_CURSOR
                    && capturedStart < 0 && capturedEnd < 0
                    && observation.currentInput != null
                    && observation.currentInput.isAvailable()) {
                return Decision.ALLOW;
            }
            return Decision.REFUSED_AMBIGUOUS;
        }
        int start = Math.min(observation.selectionStart, observation.selectionEnd);
        int end = Math.max(observation.selectionStart, observation.selectionEnd);
        boolean verifiedRange = end > start;
        if (rewritingField && !observation.textReadable) return Decision.REFUSED_AMBIGUOUS;
        if (selectionPolicy == SelectionPolicy.REPLACE_VERIFIED_SELECTION) {
            if (!verifiedRange || start != capturedStart || end != capturedEnd) {
                return Decision.REFUSED_TARGET_CHANGED;
            }
            return Decision.ALLOW;
        }
        if (verifiedRange) {
            // The user made a selection after capture. commitText would replace it and a
            // field rewrite would need content we did not capture; fail closed instead.
            return Decision.REFUSED_AMBIGUOUS;
        }
        return Decision.ALLOW;
    }

    private static boolean isProtected(FieldGuard.Verdict verdict) {
        return verdict == FieldGuard.Verdict.PASSWORD
                || verdict == FieldGuard.Verdict.NUMERIC
                || verdict == FieldGuard.Verdict.PHONE
                || verdict == FieldGuard.Verdict.PROTECTED_APP;
    }
}
