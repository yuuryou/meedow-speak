package app.meedow.stt.dictation;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Finalized text may only land in the field the dictation started in. Moving to another
 * app, another window, or another field must refuse rather than insert somewhere else.
 */
public class TargetKeyTest {

    private static final TargetKey START = TargetKey.of("com.whatsapp", 7, "entry", "EditText");

    @Test
    public void identicalFieldMatches() {
        assertTrue(START.isSameField(TargetKey.of("com.whatsapp", 7, "entry", "EditText")));
    }

    @Test
    public void anotherFieldInTheSameWindowIsRefused() {
        assertFalse(START.isSameField(TargetKey.of("com.whatsapp", 7, "search", "EditText")));
    }

    @Test
    public void anotherWindowIsRefused() {
        assertFalse(START.isSameField(TargetKey.of("com.whatsapp", 9, "entry", "EditText")));
    }

    @Test
    public void anotherAppIsRefused() {
        TargetKey other = TargetKey.of("com.google.android.gm", 7, "entry", "EditText");
        assertFalse(START.isSameField(other));
        assertFalse(START.isSameApp(other));
    }

    @Test
    public void sameAppIsRecognisedSeparatelyFromSameField() {
        assertTrue(START.isSameApp(TargetKey.of("com.whatsapp", 9, "other", "EditText")));
    }

    @Test
    public void missingFieldIdIsWeakerButStillComparable() {
        TargetKey weak = TargetKey.of("com.whatsapp", 7, null, "EditText");
        assertTrue(weak.isWeak());
        assertFalse(START.isWeak());
        // Same package, window and class with no reported id: treated as the same field, and
        // the service then requires the node itself to still be the focused editable field.
        assertTrue(weak.isSameField(TargetKey.of("com.whatsapp", 7, null, "EditText")));
        assertFalse(weak.isSameField(TargetKey.of("com.whatsapp", 7, "entry", "EditText")));
    }

    @Test
    public void nodeIdDistinguishesRepeatedViewsWithTheSameResourceId() {
        TargetKey first = TargetKey.of("com.whatsapp", 7, "node-1", "entry", "EditText");
        TargetKey second = TargetKey.of("com.whatsapp", 7, "node-2", "entry", "EditText");
        assertFalse(first.isWeak());
        assertFalse(first.isSameField(second));
        assertTrue(first.isSameField(TargetKey.of("com.whatsapp", 7, "node-1", "entry",
                "EditText")));
    }

    @Test
    public void nullIsNeverTheSameTarget() {
        assertFalse(START.isSameField(null));
        assertFalse(START.isSameApp(null));
    }

    @Test
    public void diagnosticStringCarriesNoFieldContent() {
        assertFalse(START.toString().contains("entry"));
    }
}
