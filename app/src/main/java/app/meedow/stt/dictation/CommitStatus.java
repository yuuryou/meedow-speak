package app.meedow.stt.dictation;

/**
 * The only honest states an accessibility {@code commitText} call can report on API 33+.
 *
 * The platform method returns {@code void}. A normal return means DISPATCHED, not CONFIRMED.
 * An exception thrown after the call leaves UNKNOWN: the text may or may not be in the field.
 * CONFIRMED exists to make the distinction explicit; it is never produced without bounded
 * verification, which this app does not perform because surrounding-text consent is disabled.
 */
public enum CommitStatus {
    NONE,
    /** The input session changed before the call; the service must refuse, not retry. */
    REFUSED,
    DISPATCHED,
    CONFIRMED,
    UNKNOWN
}
