package app.meedow.stt.dictation;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The input-connection generation must be immutable and must not be inferred from a wrapper. */
public class InputSessionKeyTest {

    private static final Object TOKEN = new Object();

    @Test
    public void sameGenerationAndMetadataMatch() {
        InputSessionKey captured = InputSessionKey.of(TOKEN, "com.whatsapp", "entry", 1);
        assertTrue(captured.matches(InputSessionKey.of(TOKEN, "com.whatsapp", "entry", 1)));
    }

    @Test
    public void newGenerationIsRefusedEvenWithSameMetadata() {
        InputSessionKey captured = InputSessionKey.of(TOKEN, "com.whatsapp", "entry", 1);
        assertFalse(captured.matches(
                InputSessionKey.of(new Object(), "com.whatsapp", "entry", 1)));
    }

    @Test
    public void sameGenerationWithChangedEditorMetadataIsRefused() {
        InputSessionKey captured = InputSessionKey.of(TOKEN, "com.whatsapp", "entry", 1);
        assertFalse(captured.matches(InputSessionKey.of(TOKEN, "com.whatsapp", "search", 1)));
        assertFalse(captured.matches(InputSessionKey.of(TOKEN, "com.other", "entry", 1)));
        assertFalse(captured.matches(InputSessionKey.of(TOKEN, "com.whatsapp", "entry", 2)));
    }

    @Test
    public void unavailableGenerationNeverMatches() {
        InputSessionKey captured = InputSessionKey.of(TOKEN, "com.whatsapp", "entry", 1);
        assertFalse(captured.matches(null));
        assertFalse(captured.matches(InputSessionKey.unavailable()));
        assertFalse(InputSessionKey.unavailable().matches(InputSessionKey.unavailable()));
    }

    @Test
    public void availabilityIsExplicit() {
        assertTrue(InputSessionKey.of(TOKEN, "com.whatsapp", "entry", 1).isAvailable());
        assertFalse(InputSessionKey.unavailable().isAvailable());
    }
    @Test
    public void reconnectPreservesOnlyLogicalEditorWithMatchingDescriptor() {
        InputSessionKey original = InputSessionKey.afterStart(null, false, TOKEN,
                56, "com.whatsapp", null, 1, 3, 3);
        InputSessionKey same = InputSessionKey.afterStart(original, true, new Object(),
                56, "com.whatsapp", null, 1, 5, 5);
        assertTrue(original.sameEditorAfterRestart(same, false));
        assertFalse(original.matches(same));
        assertTrue(same.matches(same.withCursor(8, 8)));
        assertFalse(original.sameEditorAfterRestart(InputSessionKey.afterStart(original,
                true, new Object(), 57, "com.whatsapp", null, 1, 5, 5), true));
        assertFalse(original.sameEditorAfterRestart(InputSessionKey.afterStart(original,
                false, new Object(), 56, "com.whatsapp", null, 1, 5, 5), true));
        assertFalse(original.sameEditorAfterRestart(InputSessionKey.afterStart(null,
                true, new Object(), 56, "com.whatsapp", null, 1, 5, 5), true));
    }
}
