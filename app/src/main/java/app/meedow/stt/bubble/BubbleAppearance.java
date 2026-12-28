package app.meedow.stt.bubble;

/**
 * The allowed range for the floating bubble icon.
 *
 * These limits are kept outside Android so they can be unit tested on a plain JVM. A bubble
 * smaller than 44dp stops being a comfortable touch target; one larger than 96dp covers too
 * much of the app underneath. Opacity is stored as an integer percentage rather than a float
 * so the Settings slider and the persisted value cannot drift apart.
 */
public final class BubbleAppearance {

    public static final int MIN_SIZE_DP = 44;
    public static final int MAX_SIZE_DP = 96;
    public static final int DEFAULT_SIZE_DP = 60;

    public static final int MIN_ALPHA_PERCENT = 35;
    public static final int MAX_ALPHA_PERCENT = 100;
    public static final int DEFAULT_ALPHA_PERCENT = 100;

    private BubbleAppearance() {
    }

    public static int clampSizeDp(int dp) {
        return Math.max(MIN_SIZE_DP, Math.min(MAX_SIZE_DP, dp));
    }

    public static int clampAlphaPercent(int percent) {
        return Math.max(MIN_ALPHA_PERCENT, Math.min(MAX_ALPHA_PERCENT, percent));
    }

    public static float alphaFromPercent(int percent) {
        return clampAlphaPercent(percent) / 100f;
    }
}
