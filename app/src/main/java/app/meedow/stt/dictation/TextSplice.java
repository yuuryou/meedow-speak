package app.meedow.stt.dictation;


public final class TextSplice {

    /** The rewritten field text and where the cursor belongs afterwards. */
    public static final class Result {
        public final String text;
        public final int cursor;

        Result(String text, int cursor) {
            this.text = text;
            this.cursor = cursor;
        }
    }

    private TextSplice() {
    }

    /**
     * Splices {@code insert} into {@code existing} at the selection.
     *
     * @param existing the field's current text, or null when it could not be read
     * @param selStart selection start, or a negative value when unknown
     * @param selEnd   selection end, or a negative value when unknown
     * @param insert   the finalized dictated text
     */
    public static Result splice(String existing, int selStart, int selEnd, String insert) {
        String addition = insert == null ? "" : insert;
        if (existing == null || existing.isEmpty()) {
            return new Result(addition, addition.length());
        }
        int length = existing.length();
        int start;
        int end;
        if (selStart < 0 || selEnd < 0) {

            start = length;
            end = length;
        } else {
            start = clamp(Math.min(selStart, selEnd), length);
            end = clamp(Math.max(selStart, selEnd), length);
        }
        String text = existing.substring(0, start) + addition + existing.substring(end);
        return new Result(text, start + addition.length());
    }

    static boolean validRange(CharSequence text, int start, int end) {
        return text != null && boundary(text, start) && boundary(text, end);
    }

    private static boolean boundary(CharSequence text, int offset) {
        return offset >= 0 && offset <= text.length() && (offset == 0 || offset == text.length()
                || !Character.isSurrogatePair(text.charAt(offset - 1), text.charAt(offset)));
    }

    private static int clamp(int value, int length) {
        if (value < 0) return 0;
        return Math.min(value, length);
    }
}
