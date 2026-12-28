package app.meedow.stt.dictation;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DeliveryAndDraftNullSafetyTest {

    @Test
    public void deliveryGuardRefusesNullTargetKeyWithoutCrashing() {
        TargetKey focused = TargetKey.of("com.example.notes", 1, "n1", "edit", "EditText");
        DeliveryGuard guard = new DeliveryGuard(
                null, null, DeliveryGuard.SelectionPolicy.INSERT_AT_CURSOR, 0, 0);
        DeliveryGuard.Observation obs = new DeliveryGuard.Observation(
                focused, FieldGuard.Verdict.ELIGIBLE, true, null, false, true, 0, 0);

        assertEquals(DeliveryGuard.Decision.REFUSED_TARGET_CHANGED,
                guard.authorize(obs, DeliveryGuard.Write.PRIMARY_COMMIT));
        assertEquals(DeliveryGuard.Decision.REFUSED_AMBIGUOUS,
                guard.authorize(null, DeliveryGuard.Write.PRIMARY_COMMIT));
        assertEquals(DeliveryGuard.Decision.REFUSED_AMBIGUOUS,
                guard.authorize(obs, null));
    }

    @Test
    public void inlineDraftMatchesReturnsFalseOnNullField() {
        InlineDraft draft = new InlineDraft("hello world", 5, 5);
        assertFalse(draft.matches(null, 5, 5));
        assertTrue(draft.matches("hello world", 5, 5));
    }

    @Test
    public void textSpliceValidRangeHandlesNullAndSurrogatePairs() {
        assertFalse(TextSplice.validRange(null, 0, 0));
        String emoji = "a\uD83D\uDE00b"; // surrogate pair at indices 1..2
        assertTrue(TextSplice.validRange(emoji, 0, 1));
        assertTrue(TextSplice.validRange(emoji, 3, 4));
        assertFalse(TextSplice.validRange(emoji, 2, 2)); // middle of surrogate pair
    }
}
