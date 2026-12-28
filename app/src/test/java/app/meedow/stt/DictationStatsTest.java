package app.meedow.stt;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class DictationStatsTest {

    @Test
    public void countsLatinWordsHanCharsAndMixedText() {
        assertEquals(0, DictationStats.countUnits(null));
        assertEquals(0, DictationStats.countUnits(""));
        assertEquals(0, DictationStats.countUnits("   ... !!! "));
        assertEquals(4, DictationStats.countUnits("Don't stop believing today."));
        assertEquals(4, DictationStats.countUnits("你好世界！"));
        assertEquals(6, DictationStats.countUnits("今天用 Meedow 測試。"));
        assertEquals(4, DictationStats.countUnits("Meet at 3 pm"));
        assertEquals(5, DictationStats.countUnits("Meet at 3:45 pm"));
    }

    @Test
    public void estimatesMinutesSavedConservatively() {
        assertEquals(0, DictationStats.estimatedMinutesSaved(-10));
        assertEquals(0, DictationStats.estimatedMinutesSaved(0));
        // 100 * (1/38 - 1/130) ≈ 1.86 -> 2 minutes
        assertEquals(2, DictationStats.estimatedMinutesSaved(100));
        // 1000 * (1/38 - 1/130) ≈ 18.62 -> 19 minutes
        assertEquals(19, DictationStats.estimatedMinutesSaved(1000));
    }

    @Test
    public void clampsIdleSecondsToAllowedChoices() {
        assertEquals(0, DictationStats.clampIdleSeconds(0));
        assertEquals(3, DictationStats.clampIdleSeconds(3));
        assertEquals(5, DictationStats.clampIdleSeconds(5));
        assertEquals(10, DictationStats.clampIdleSeconds(10));
        assertEquals(DictationStats.DEFAULT_IDLE_SECONDS, DictationStats.clampIdleSeconds(-1));
        assertEquals(DictationStats.DEFAULT_IDLE_SECONDS, DictationStats.clampIdleSeconds(7));
        assertEquals(DictationStats.DEFAULT_IDLE_SECONDS, DictationStats.clampIdleSeconds(60));
    }

    @Test
    public void clampsRetentionDaysToAllowedChoices() {
        assertEquals(0, DictationStats.clampRetentionDays(0));
        assertEquals(7, DictationStats.clampRetentionDays(7));
        assertEquals(30, DictationStats.clampRetentionDays(30));
        assertEquals(90, DictationStats.clampRetentionDays(90));
        assertEquals(DictationStats.DEFAULT_RETENTION_DAYS, DictationStats.clampRetentionDays(-5));
        assertEquals(DictationStats.DEFAULT_RETENTION_DAYS, DictationStats.clampRetentionDays(14));
        assertEquals(DictationStats.DEFAULT_RETENTION_DAYS, DictationStats.clampRetentionDays(365));
    }
}
