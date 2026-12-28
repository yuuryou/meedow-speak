package app.meedow.stt.dictation;


public enum DictationOutcome {

    /** Text went into the original field at its cursor through the accessibility input connection. */
    INSERTED,

    /** The input connection was unavailable; text went in by rewriting the field's text. */
    INSERTED_FALLBACK,

    /** Focus moved to another app, window or field while dictating. Nothing was inserted. */
    REFUSED_TARGET_CHANGED,

    /**
     * The focused editor or input connection could not be identified unambiguously at a
     * write. Nothing was inserted, and no clipboard fallback was attempted.
     */
    REFUSED_AMBIGUOUS,

    /** Android accepted the request to insert but provides no confirmation. */
    DISPATCHED,

    /** The platform call may have taken effect before failing. Check before retrying. */
    UNCONFIRMED,

    /** The target field or app is protected (password, numeric, phone, banking). Nothing was inserted. */
    REFUSED_PROTECTED,

    /** There was no eligible field when the dictation was submitted. Nothing was inserted. */
    REFUSED_NO_TARGET,

    /** Insertion failed for a reason the app cannot name. Nothing was inserted. */
    FAILED;

    /** True when the dictated text reached the field. */
    public boolean inserted() {
        return this == INSERTED || this == INSERTED_FALLBACK;
    }
}
