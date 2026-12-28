package app.meedow.stt.dictation;

/** Main-thread, transient lease on just the dictated range. Never saved or logged. */
final class InlineDraft {
    final int start;
    private final String before, after, original;
    private String expected;
    private boolean changed;

    InlineDraft(String field, int a, int b) {
        if (!TextSplice.validRange(field,a,b)) throw new IllegalArgumentException();
        start = Math.min(a,b);
        before = field.substring(0,start);
        after = field.substring(Math.max(a,b));
        original = field.substring(start,Math.max(a,b));
        expected = original;
    }

    boolean matches(String field, int a, int b) {
        if (field == null || !field.equals(before + expected + after)) return false;
        return changed ? a == end() && b == end()
                : Math.min(a,b) == start && Math.max(a,b) == end();
    }

    int end() { return start + expected.length(); }
    String original() { return original; }
    String current() { return expected; }
    String contents(String next) { return before + next + after; }
    void sent(String next) { expected = next; changed = true; }
}
