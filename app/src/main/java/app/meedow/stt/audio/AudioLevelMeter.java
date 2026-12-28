package app.meedow.stt.audio;

import java.util.Arrays;

/**
 * Pure PCM16 audio level computation and smoothed ring-buffer history for the real-time
 * waveform UI component.
 *
 * Pure Java, no Android types, so amplitude mapping, clamping, envelope smoothing, and
 * ring-buffer ordering are unit-tested directly on the JVM.
 */
public final class AudioLevelMeter {

    /** Quiet noise floor in dBFS mapped to 0.0. */
    private static final float MIN_DB = -52f;
    /** Strong speech peak in dBFS mapped to 1.0. */
    private static final float MAX_DB = -6f;
    /** Fast attack so spoken transients respond immediately. */
    private static final float ATTACK = 0.65f;
    /** Smoother release so bars settle gracefully between words. */
    private static final float RELEASE = 0.28f;

    private final float[] ring;
    private int head;
    private float smoothed;

    public AudioLevelMeter(int barCount) {
        if (barCount <= 0) throw new IllegalArgumentException("barCount must be positive");
        this.ring = new float[barCount];
    }

    public int barCount() {
        return ring.length;
    }

    public float currentLevel() {
        return smoothed;
    }

    /**
     * Computes a perceptually scaled audio level in {@code [0, 1]} from a PCM16 chunk.
     * Performs no heap allocations so it can run on every 32 ms capture frame.
     */
    public static float computeLevel(short[] pcm, int count) {
        if (pcm == null || count <= 0) return 0f;
        int n = Math.min(count, pcm.length);
        double sumSq = 0.0;
        for (int i = 0; i < n; i++) {
            double normalized = pcm[i] / 32768.0;
            sumSq += normalized * normalized;
        }
        double rms = Math.sqrt(sumSq / n);
        if (rms <= 1e-6) return 0f;
        float db = (float) (20.0 * Math.log10(rms));
        if (db <= MIN_DB) return 0f;
        if (db >= MAX_DB) return 1f;
        float linear = (db - MIN_DB) / (MAX_DB - MIN_DB);
        // Gentle gamma curve keeps normal speaking volume clearly legible without pinning at 1.0.
        return clamp((float) Math.pow(linear, 0.85));
    }

    /** Applies attack/release smoothing to {@code rawLevel} and appends it to the waveform history. */
    public float push(float rawLevel) {
        float target = clamp(rawLevel);
        float alpha = target > smoothed ? ATTACK : RELEASE;
        smoothed = clamp(smoothed + alpha * (target - smoothed));
        ring[head] = smoothed;
        head = (head + 1) % ring.length;
        return smoothed;
    }

    /**
     * Copies the waveform history from oldest (index 0) to newest (index {@code barCount - 1})
     * into {@code dest} without allocating.
     */
    public void copyHistory(float[] dest) {
        if (dest == null || dest.length < ring.length) {
            throw new IllegalArgumentException("Destination buffer too small");
        }
        int firstPart = ring.length - head;
        System.arraycopy(ring, head, dest, 0, firstPart);
        if (head > 0) {
            System.arraycopy(ring, 0, dest, firstPart, head);
        }
    }

    /** Clears the smoothed level and all historical bars back to zero. */
    public void reset() {
        Arrays.fill(ring, 0f);
        head = 0;
        smoothed = 0f;
    }

    private static float clamp(float value) {
        if (Float.isNaN(value) || value <= 0f) return 0f;
        return Math.min(1f, value);
    }
}
