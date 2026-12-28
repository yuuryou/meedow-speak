package app.meedow.stt.engine;
import org.junit.Test;
import static org.junit.Assert.*;

public class LiveWindowTest {
    @Test public void previewIsBoundedAndSkipsBacklog() {
        LiveWindow window = new LiveWindow();
        for (int i=1; i<=7; i++) {
            float[] frame = new float[16000];
            java.util.Arrays.fill(frame, i);
            window.add(frame);
            assertNull(window.take(true, false));
        }
        float[] recent = window.take(true, true);
        assertEquals(96000, recent.length);
        assertEquals(2f, recent[0], 0f);
        assertEquals(7f, recent[95999], 0f);
        window.decoded(1000);
        window.add(new float[16000]);
        assertNull(window.take(true, true));
        window.reset();
        window.add(new float[16000]);
        assertEquals(16000, window.take(true,true).length);
    }
    @Test public void silenceCannotTriggerDraft() {
        LiveWindow window = new LiveWindow();
        window.add(new float[32000]);
        assertNull(window.take(false,true));
        window.add(new float[8000]);
        assertNull(window.take(true,true));
    }
    @Test public void fastPreviewFloorLowersToHalfSecond() {
        LiveWindow window = new LiveWindow();
        window.decoded(150);
        window.add(new float[8000]);
        float[] fast = window.take(true, true);
        assertNotNull(fast);
        assertEquals(8000, fast.length);

        LiveWindow slow = new LiveWindow();
        slow.decoded(400);
        slow.add(new float[8000]);
        assertNull(slow.take(true, true));
    }
}
