package app.meedow.stt.engine;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public final class QnnWhisperTest {
    @Test public void acceptOnlySm8650AndItsVariants() {
        assertTrue(QnnWhisper.supportsChip("SM8650"));
        assertTrue(QnnWhisper.supportsChip(" sm8650-ac "));
        assertFalse(QnnWhisper.supportsChip("SM86500"));
        assertFalse(QnnWhisper.supportsChip("SM8550"));
        assertFalse(QnnWhisper.supportsChip("SM8750"));
        assertFalse(QnnWhisper.supportsChip("unknown"));
        assertFalse(QnnWhisper.supportsChip(null));
    }
}
