package app.meedow.stt.bubble;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class BubbleAppearanceTest {

    @Test
    public void sizeIsClampedToAComfortableTouchTarget() {
        assertEquals(BubbleAppearance.MIN_SIZE_DP, BubbleAppearance.clampSizeDp(0));
        assertEquals(BubbleAppearance.MIN_SIZE_DP, BubbleAppearance.clampSizeDp(43));
        assertEquals(60, BubbleAppearance.clampSizeDp(60));
        assertEquals(BubbleAppearance.MAX_SIZE_DP, BubbleAppearance.clampSizeDp(96));
        assertEquals(BubbleAppearance.MAX_SIZE_DP, BubbleAppearance.clampSizeDp(500));
    }

    @Test
    public void opacityNeverMakesTheArtworkDisappear() {
        assertEquals(BubbleAppearance.MIN_ALPHA_PERCENT, BubbleAppearance.clampAlphaPercent(-10));
        assertEquals(BubbleAppearance.MIN_ALPHA_PERCENT, BubbleAppearance.clampAlphaPercent(34));
        assertEquals(72, BubbleAppearance.clampAlphaPercent(72));
        assertEquals(BubbleAppearance.MAX_ALPHA_PERCENT, BubbleAppearance.clampAlphaPercent(100));
        assertEquals(BubbleAppearance.MAX_ALPHA_PERCENT, BubbleAppearance.clampAlphaPercent(150));
    }

    @Test
    public void alphaIsTheClampedPercentageAsAFraction() {
        assertEquals(1f, BubbleAppearance.alphaFromPercent(100), 0.0001f);
        assertEquals(0.72f, BubbleAppearance.alphaFromPercent(72), 0.0001f);
        assertEquals(0.35f, BubbleAppearance.alphaFromPercent(1), 0.0001f);
    }
}
