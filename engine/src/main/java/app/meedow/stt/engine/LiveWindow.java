package app.meedow.stt.engine;

import java.util.Arrays;

/** Bounded recent audio for speculative text only. The VAD owns final segmentation. */
final class LiveWindow {
    private static final int RATE = 16000;
    private static final int INITIAL_INTERVAL = RATE * 3 / 4;
    private final float[] ring = new float[6 * RATE];
    private int head, length, sincePreview;
    private int interval = INITIAL_INTERVAL;

    void add(float[] frame) {
        for (float sample : frame) {
            ring[head++] = sample;
            if (head == ring.length) head = 0;
        }
        length = Math.min(ring.length, length + frame.length);
        sincePreview = Math.min(ring.length, sincePreview + frame.length);
    }

    float[] take(boolean speaking, boolean caughtUp) {
        if (!speaking) {
            sincePreview = 0;
            length = Math.min(length, RATE / 4);
        }
        if (!speaking || !caughtUp || sincePreview < interval) return null;
        sincePreview = 0;
        float[] out = new float[length];
        int first = (head + ring.length - length) % ring.length;
        int count = Math.min(length, ring.length - first);
        System.arraycopy(ring, first, out, 0, count);
        System.arraycopy(ring, 0, out, count, length - count);
        return out;
    }

    void decoded(long millis) {
        int floor = millis < 250L ? RATE / 2 : RATE;
        interval = (int) Math.max(floor, Math.min(3L * RATE, millis * 24L));
    }

    void reset() {
        head = length = sincePreview = 0;
        interval = INITIAL_INTERVAL;
        Arrays.fill(ring, 0f);
    }
}
