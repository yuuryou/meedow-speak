package app.meedow.stt.dictation;
import org.junit.Test;
import static org.junit.Assert.*;

public class FocusSessionTest {
    @Test public void dismissalLastsOneVisit() {
        FocusSession focus = new FocusSession();
        TargetKey a = TargetKey.of("pkg",1,"a","EditText");
        TargetKey b = TargetKey.of("pkg",1,"b","EditText");
        long dismissed = focus.observe(a,null,true);
        assertEquals(dismissed, focus.observe(a,null,false));
        long next = focus.observe(b,null,false);
        assertNotEquals(dismissed,next);
        assertNotEquals(next,focus.observe(b,null,true));
        focus.observe(null,null,false);
        assertNotEquals(next,focus.observe(b,null,false));
    }
}
