package app.meedow.stt.dictation;

import static org.junit.Assert.assertEquals;

import org.junit.Test;


public class TextSpliceTest {
    @Test public void everyPositionInAnExistingDraftPreservesBothSides() {
        String draft = "早安👋 Alex，明天見。";
        for (int a=0; a<=draft.length(); a++) {
            for (int b=0; b<=draft.length(); b++) {
                assertEquals(a != 3 && b != 3, TextSplice.validRange(draft,a,b));
                if (a == 3 || b == 3) continue;
                TextSplice.Result r = TextSplice.splice(draft,a,b,"哈囉");
                assertEquals(draft.substring(0,Math.min(a,b))+"哈囉"+draft.substring(Math.max(a,b)),r.text);
                assertEquals(Math.min(a,b)+2,r.cursor);
            }
        }
    }


    @Test
    public void insertsAtTheCursorAndKeepsBothSides() {
        TextSplice.Result result = TextSplice.splice("hello world", 6, 6, "big ");
        assertEquals("hello big world", result.text);
        assertEquals(10, result.cursor);
    }

    @Test
    public void appendsWhenTheSelectionIsUnknown() {
        // Never overwrite a draft because the selection could not be read.
        TextSplice.Result result = TextSplice.splice("draft", -1, -1, " and more");
        assertEquals("draft and more", result.text);
        assertEquals(14, result.cursor);
    }

    @Test
    public void appendsWhenOnlyOneEndIsKnown() {
        assertEquals("draft!", TextSplice.splice("draft", 5, -1, "!").text);
        assertEquals("draft!", TextSplice.splice("draft", -1, 5, "!").text);
    }

    @Test
    public void replacesOnlyAnExplicitSelection() {
        TextSplice.Result result = TextSplice.splice("meet at 5 pm", 8, 12, "6 pm");
        assertEquals("meet at 6 pm", result.text);
        assertEquals(12, result.cursor);
    }

    @Test
    public void reversedSelectionIsHandled() {
        // Selection 3..2 is the same range as 2..3: it replaces the character at index 2.
        assertEquals("abXd", TextSplice.splice("abcd", 3, 2, "X").text);
    }

    @Test
    public void outOfRangeSelectionIsClamped() {
        // Past the end: clamped to the end of the field, never past it.
        assertEquals("abcX", TextSplice.splice("abc", 99, 120, "X").text);
        // Negative on both ends means unknown, so the text is appended, not prepended.
        assertEquals("abcX", TextSplice.splice("abc", -5, -1, "X").text);
        // Negative start with a valid end is still unknown, so it appends.
        assertEquals("abcX", TextSplice.splice("abc", -5, 3, "X").text);
    }

    @Test
    public void emptyOrUnreadableFieldBecomesTheDictation() {
        assertEquals("hello", TextSplice.splice("", 0, 0, "hello").text);
        assertEquals("hello", TextSplice.splice(null, -1, -1, "hello").text);
        assertEquals(5, TextSplice.splice(null, -1, -1, "hello").cursor);
    }

    @Test
    public void multiParagraphTextIsCarriedThroughUnchanged() {
        // Newlines are passed through as-is; how the target app renders them is UNVERIFIED

        String dictated = "First line.\n\nSecond line.";
        TextSplice.Result result = TextSplice.splice("note: ", 6, 6, dictated);
        assertEquals("note: First line.\n\nSecond line.", result.text);
        assertEquals(6 + dictated.length(), result.cursor);
    }

    @Test
    public void nullDictationAddsNothing() {
        assertEquals("abc", TextSplice.splice("abc", 3, 3, null).text);
    }
}
