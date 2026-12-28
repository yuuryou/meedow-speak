package app.meedow.stt.dictation;

import org.junit.Test;
import static org.junit.Assert.*;

public class BubbleTriggerTest {
    private static final FieldGuard.Verdict OK = FieldGuard.Verdict.ELIGIBLE;
    private final TargetKey field = TargetKey.of("org.editor", 5, "field", "EditText");
    @Test public void virtualContainerRequiresMatchingActiveSession() {
        FieldGuard.Verdict plain=FieldGuard.Verdict.NOT_EDITABLE;
        assertTrue(BubbleTrigger.virtualEditor(false,true,true,plain,OK));
        assertFalse(BubbleTrigger.virtualEditor(false,false,true,plain,OK));
        assertFalse(BubbleTrigger.virtualEditor(false,true,false,plain,OK));
        for (FieldGuard.Verdict v : FieldGuard.Verdict.values()) {
            assertEquals(v==OK,BubbleTrigger.virtualEditor(false,true,true,plain,v));
            assertEquals(v==plain,BubbleTrigger.virtualEditor(false,true,true,v,OK));
        }
    }

    @Test public void requiresKeyboardAndEligibleInputTogether() {
        for (FieldGuard.Verdict verdict : FieldGuard.Verdict.values()) {
            assertFalse(BubbleTrigger.visible(false, verdict));
            assertEquals(verdict == OK, BubbleTrigger.visible(true, verdict));
        }
    }

    @Test public void dismissalLastsThroughCursorMovesButNotClosingAndReopeningIme() {
        BubbleTrigger trigger = new BubbleTrigger();
        long first = trigger.visit(true, OK, field, null, true);
        assertEquals(first, trigger.visit(true, OK, field, null, false));
        trigger.visit(false, OK, field, null, false);
        long second = trigger.visit(true, OK, field, null, false);
        assertTrue(second > first);
        trigger.visit(true, FieldGuard.Verdict.PASSWORD, null, null, false);
        assertTrue(trigger.visit(true, OK, field, null, false) > second);
    }
}
