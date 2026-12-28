package app.meedow.stt.dictation;

import org.junit.Test;
import static org.junit.Assert.*;

public class InlineDraftTest {
    @Test public void replacesOnlyTheLastOwnedRange() {
        InlineDraft draft = new InlineDraft("開頭結尾",2,2);
        assertTrue(draft.matches("開頭結尾",2,2));
        draft.sent("草稿");
        assertTrue(draft.matches("開頭草稿結尾",4,4));
        assertFalse(draft.matches("開頭草稿結尾",3,3));
        assertFalse(draft.matches("開頭改稿結尾",4,4));
        assertFalse(draft.matches("開頭草稿結尾!",4,4));
        assertEquals("開頭訂正結尾",draft.contents("訂正"));
        assertEquals("開頭結尾",draft.contents(draft.original()));
    }

    @Test public void cancellingAReplacementRestoresSelectionText() {
        InlineDraft draft = new InlineDraft("one two three",7,4);
        draft.sent("2");
        assertTrue(draft.matches("one 2 three",5,5));
        assertEquals("one two three",draft.contents(draft.original()));
    }
}
