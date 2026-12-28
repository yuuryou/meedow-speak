package app.meedow.stt.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import app.meedow.stt.R;
import app.meedow.stt.audio.AudioLevelMeter;

/**
 * Zero-dependency real-time scrolling audio waveform and level meter.
 *
 * Draws vertically centered rounded bars representing recent 32 ms microphone frames,
 * styled with the app's deep teal / crimson recording palette. All drawing objects are
 * pre-allocated so 30 fps updates create zero GC pressure during inference.
 */
public final class WaveformView extends View {

    private static final int DEFAULT_BAR_COUNT = 24;
    private static final float MIN_BAR_FRACTION = 0.14f;
    private static final float BAR_WIDTH_RATIO = 0.56f;

    private final AudioLevelMeter meter = new AudioLevelMeter(DEFAULT_BAR_COUNT);
    private final float[] bars = new float[DEFAULT_BAR_COUNT];
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF barRect = new RectF();

    private int idleColor;
    private int activeColor;
    private int peakColor;

    public WaveformView(Context context) {
        super(context);
        init(context);
    }

    public WaveformView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public WaveformView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        idleColor = withAlpha(context.getColor(R.color.meedow_text_muted), 80);
        activeColor = context.getColor(R.color.meedow_accent);
        peakColor = context.getColor(R.color.meedow_recording);
        barPaint.setStyle(Paint.Style.FILL);
        setContentDescription(context.getString(R.string.waveform_description));
    }

    /** Switches accent styling between standard dictation and continuous listening. */
    public void setContinuousAccent(boolean continuous) {
        Context context = getContext();
        activeColor = context.getColor(continuous ? R.color.meedow_accent : R.color.meedow_primary);
        peakColor = context.getColor(continuous ? R.color.meedow_primary : R.color.meedow_recording);
        invalidate();
    }

    /** Feeds a new normalized level in [0, 1] and schedules a redraw. */
    public void pushLevel(float rawLevel) {
        meter.push(rawLevel);
        invalidate();
    }

    /** Clears all bars back to the quiet baseline. */
    public void reset() {
        meter.reset();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth() - getPaddingLeft() - getPaddingRight();
        int height = getHeight() - getPaddingTop() - getPaddingBottom();
        if (width <= 0 || height <= 0) return;

        meter.copyHistory(bars);
        int count = bars.length;
        float slotWidth = (float) width / count;
        float barWidth = Math.max(2f, slotWidth * BAR_WIDTH_RATIO);
        float radius = barWidth * 0.5f;
        float centerY = getPaddingTop() + height * 0.5f;
        float maxBarHeight = Math.max(barWidth, height - 2f);
        float minBarHeight = Math.max(barWidth, maxBarHeight * MIN_BAR_FRACTION);

        for (int i = 0; i < count; i++) {
            float level = bars[i];
            // Taper the outermost edges slightly so the scrolling strip feels organic.
            float edgeWeight = edgeEnvelope(i, count);
            float effective = level * edgeWeight;
            float barHeight = minBarHeight + effective * (maxBarHeight - minBarHeight);
            float left = getPaddingLeft() + i * slotWidth + (slotWidth - barWidth) * 0.5f;
            float top = centerY - barHeight * 0.5f;
            barRect.set(left, top, left + barWidth, top + barHeight);
            barPaint.setColor(colorForLevel(level));
            canvas.drawRoundRect(barRect, radius, radius, barPaint);
        }
    }

    private int colorForLevel(float level) {
        if (level < 0.06f) return idleColor;
        if (level < 0.65f) {
            return blendColors(idleColor, activeColor, (level - 0.06f) / 0.59f);
        }
        return blendColors(activeColor, peakColor, (level - 0.65f) / 0.35f);
    }

    private static float edgeEnvelope(int index, int count) {
        if (count <= 2) return 1f;
        float normalized = (float) index / (count - 1);
        float distanceFromEdge = Math.min(normalized, 1f - normalized);
        return distanceFromEdge < 0.14f ? 0.65f + (distanceFromEdge / 0.14f) * 0.35f : 1f;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private static int blendColors(int from, int to, float fraction) {
        float t = Math.max(0f, Math.min(1f, fraction));
        int a = Math.round(((from >>> 24) & 0xFF) * (1f - t) + ((to >>> 24) & 0xFF) * t);
        int r = Math.round(((from >>> 16) & 0xFF) * (1f - t) + ((to >>> 16) & 0xFF) * t);
        int g = Math.round(((from >>> 8) & 0xFF) * (1f - t) + ((to >>> 8) & 0xFF) * t);
        int b = Math.round((from & 0xFF) * (1f - t) + (to & 0xFF) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
