package app.meedow.stt.dictation;

/** Main-thread, transient lease on just the dictated range. Never saved or logged. */
final class InlineDraft {

    static final class Patch {
        final int deleteBefore;
        final String insert;

        Patch(int deleteBefore, String insert) {
            this.deleteBefore = deleteBefore;
            this.insert = insert;
        }
    }

    static final long PENDING_CACHE_GRACE_MS = 400L;

    final int start;
    private final boolean tracksField;
    private final String before, after, original;
    private String previousExpected;
    private String expected;
    private boolean changed;
    private int previousEnd;
    private long lastSentAtMs = -1L;

    InlineDraft(String field, int a, int b) {
        if (!TextSplice.validRange(field, a, b)) throw new IllegalArgumentException();
        this.tracksField = true;
        this.start = Math.min(a, b);
        this.before = field.substring(0, start);
        this.after = field.substring(Math.max(a, b));
        this.original = field.substring(start, Math.max(a, b));
        this.expected = original;
        this.previousExpected = original;
        this.previousEnd = Math.max(a, b);
    }

    private InlineDraft(int cursorStart) {
        this.tracksField = false;
        this.start = cursorStart;
        this.before = "";
        this.after = "";
        this.original = "";
        this.expected = "";
        this.previousExpected = "";
        this.previousEnd = cursorStart;
    }

    /** Draft for virtual/input-connection-only editors where AccessibilityNodeInfo text is unavailable. */
    static InlineDraft forInputConnection(int cursorStart) {
        return new InlineDraft(cursorStart);
    }

    boolean tracksField() { return tracksField; }

    boolean matches(String field, int a, int b) {
        if (!tracksField) {
            if (!changed) return true;
            if (start < 0 || a < 0 || b < 0) return true;
            return a == end() && b == end();
        }
        if (field == null || !field.equals(before + expected + after)) return false;
        return changed ? a == end() && b == end()
                : Math.min(a, b) == start && Math.max(a, b) == end();
    }

    /**
     * Also accepts the immediately preceding snapshot briefly after a dispatched InputConnection
     * write, before Android's accessibility cache reflects the update.
     */
    boolean matchesOrPending(String field, int a, int b, long nowMs) {
        if (matches(field, a, b)) return true;
        if (!changed || lastSentAtMs < 0 || nowMs - lastSentAtMs > PENDING_CACHE_GRACE_MS) {
            return false;
        }
        if (!tracksField) {
            return start < 0 || a < 0 || b < 0 || (a == previousEnd && b == previousEnd);
        }
        if (field == null || !field.equals(before + previousExpected + after)) return false;
        return a == previousEnd && b == previousEnd;
    }

    /** Computes a minimal, surrogate-pair-safe tail replacement from current draft to {@code next}. */
    Patch patch(String next) {
        String target = next == null ? "" : next;
        // On first write over an existing selection, commitText replaces the active selection.
        if (!changed) {
            return new Patch(0, target);
        }
        int prefix = commonPrefixLength(expected, target);
        return new Patch(expected.length() - prefix, target.substring(prefix));
    }

    private static int commonPrefixLength(String left, String right) {
        int limit = Math.min(left.length(), right.length());
        int i = 0;
        while (i < limit && left.charAt(i) == right.charAt(i)) {
            i++;
        }
        if (i > 0 && i < left.length()
                && Character.isSurrogatePair(left.charAt(i - 1), left.charAt(i))) {
            i--;
        } else if (i > 0 && i < right.length()
                && Character.isSurrogatePair(right.charAt(i - 1), right.charAt(i))) {
            i--;
        }
        return i;
    }

    int end() { return start < 0 ? -1 : start + expected.length(); }
    String original() { return original; }
    String current() { return expected; }
    String contents(String next) { return before + next + after; }

    void sent(String next) {
        sent(next, -1L);
    }

    void sent(String next, long nowMs) {
        previousExpected = expected;
        previousEnd = end();
        expected = next == null ? "" : next;
        changed = true;
        lastSentAtMs = nowMs;
    }
}
