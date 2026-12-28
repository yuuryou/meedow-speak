package app.meedow.stt.dictation;

/** Mirrors soft-keyboard sessions. A cursor move alone never opens a new visit. */
final class BubbleTrigger {
    private final FocusSession focus = new FocusSession();

    static boolean visible(boolean keyboard, FieldGuard.Verdict verdict) {
        return keyboard && verdict == FieldGuard.Verdict.ELIGIBLE;
    }

    static boolean virtualEditor(boolean absent, boolean sameOwner, boolean active,
                                 FieldGuard.Verdict node, FieldGuard.Verdict input) {
        return input == FieldGuard.Verdict.ELIGIBLE && node == FieldGuard.Verdict.NOT_EDITABLE
                && (absent || sameOwner && active);
    }

    long visit(boolean keyboard, FieldGuard.Verdict verdict, TargetKey key,
               InputSessionKey input, boolean focusedAgain) {
        if (!visible(keyboard, verdict)) return focus.observe(null, null, false);
        return focus.observe(key, input, focusedAgain);
    }
}
