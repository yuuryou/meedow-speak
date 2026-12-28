package app.meedow.stt;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class TranscriptScoreTest {
    @Test public void countsWordAndCharacterEdits() {
        assertEquals(0, score("Hello team!", "hello, team.", false));
        assertEquals(2, score("for ever", "forever", false));
        assertEquals(1, score("你好世界", "你好，世界啊。", true));
        assertEquals(1, score("你說", "他說", true));
        assertEquals(1, score("𠮷", "", true));
        assertEquals(3, score("a b c", "", false));
    }

    private int score(String expected, String actual, boolean chinese) {
        return TranscriptScore.errors(TranscriptScore.units(expected, chinese),
                TranscriptScore.units(actual, chinese));
    }
}
