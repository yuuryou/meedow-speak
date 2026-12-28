package app.meedow.stt.engine;

/**
 * Pure audio conditioning and threading helpers for on-device recognition.
 *
 * Kept free of Android and native dependencies so every threshold and filter can be
 * unit-tested on the JVM.
 */
public final class AudioPreprocessor {
    /** Minimum voiced segment length worth sending to Whisper (250 ms at 16 kHz). */
    public static final int MIN_DECODE_SAMPLES = 4000;
    /** Minimum RMS energy required to run Whisper; lower segments are treated as silence. */
    static final float MIN_SPEECH_RMS = 0.004f;
    /** Soft speech peak threshold below which gentle gain normalization is applied. */
    static final float SOFT_SPEECH_PEAK = 0.35f;
    /** Target peak amplitude when normalizing quiet speech segments. */
    static final float TARGET_PEAK = 0.80f;
    /** Maximum gain factor so low-level background noise is never over-amplified. */
    static final float MAX_GAIN = 5.0f;
    /** First-order DC-blocking high-pass coefficient (~13 Hz cutoff at 16 kHz). */
    private static final float DC_BLOCK_ALPHA = 0.995f;
    /** Segments shorter than 1 s receive leading/trailing silence to curb Whisper hallucinations. */
    public static final int SHORT_SEGMENT_SAMPLES = 16000;
    public static final int SHORT_PAD_SAMPLES = 1280;

    private AudioPreprocessor() {
    }

    /**
     * Chooses an ONNX Runtime thread count that uses performance cores efficiently while
     * leaving headroom for real-time microphone capture and UI responsiveness.
     */
    public static int optimalInferenceThreads(int availableProcessors) {
        if (availableProcessors <= 1) return 1;
        if (availableProcessors <= 3) return Math.min(2, availableProcessors);
        if (availableProcessors <= 5) return Math.max(2, availableProcessors - 1);
        if (availableProcessors <= 7) return 4;
        return 6;
    }

    /**
     * Converts mono PCM16 samples into normalized floats while removing microphone DC bias
     * and sub-15 Hz handling rumble using a stateful first-order high-pass filter.
     *
     * @param dcState 2-element state array {@code [prevInput, prevOutput]} preserved across chunks
     */
    public static float[] pcm16ToFloat(short[] pcm, int count, float[] dcState) {
        float[] out = new float[count];
        pcm16ToFloat(pcm, count, dcState, out);
        return out;
    }

    /** Reuse the frame buffer for synchronous VAD calls on the engine worker. */
    static void pcm16ToFloat(short[] pcm, int count, float[] dcState, float[] out) {
        float prevIn = dcState != null && dcState.length >= 2 ? dcState[0] : 0f;
        float prevOut = dcState != null && dcState.length >= 2 ? dcState[1] : 0f;
        for (int i = 0; i < count; i++) {
            float x = pcm[i] / 32768f;
            float y = x - prevIn + DC_BLOCK_ALPHA * prevOut;
            prevIn = x;
            prevOut = y;
            if (y > 1f) y = 1f;
            else if (y < -1f) y = -1f;
            out[i] = y;
        }
        if (dcState != null && dcState.length >= 2) {
            dcState[0] = prevIn;
            dcState[1] = prevOut;
        }
    }

    /**
     * Conditions a VAD-extracted speech segment before sending it to Whisper.
     *
     * Removes any residual DC offset, skips segments that are too short or below the speech
     * energy floor (preventing wasted encoder runs and silence hallucinations), and gently
     * boosts quiet speech toward {@link #TARGET_PEAK}.
     *
     * @return conditioned float waveform, or {@code null} if the segment should be skipped
     */
    public static float[] prepareSegmentForDecode(float[] samples) {
        if (samples == null || samples.length < MIN_DECODE_SAMPLES) {
            return null;
        }
        double meanSum = 0.0;
        for (float sample : samples) {
            meanSum += sample;
        }
        float mean = (float) (meanSum / samples.length);

        double energySum = 0.0;
        float peak = 0f;
        float[] centered = new float[samples.length];
        for (int i = 0; i < samples.length; i++) {
            float v = samples[i] - mean;
            centered[i] = v;
            energySum += (double) v * v;
            float abs = Math.abs(v);
            if (abs > peak) peak = abs;
        }
        float rms = (float) Math.sqrt(energySum / samples.length);
        if (rms < MIN_SPEECH_RMS || peak < MIN_SPEECH_RMS) {
            return null;
        }

        if (peak < SOFT_SPEECH_PEAK) {
            float gain = Math.min(MAX_GAIN, TARGET_PEAK / peak);
            for (int i = 0; i < centered.length; i++) {
                float boosted = centered[i] * gain;
                if (boosted > 1f) boosted = 1f;
                else if (boosted < -1f) boosted = -1f;
                centered[i] = boosted;
            }
        }
        return centered;
    }

    /**
     * Pads segments shorter than 1 second with 80 ms of leading and trailing silence to
     * stabilize Whisper's temporal grounding and suppress short-clip hallucinations.
     */
    public static float[] padShortSegment(float[] samples, int sampleRate) {
        if (samples == null || samples.length == 0 || sampleRate <= 0 || samples.length >= sampleRate) {
            return samples;
        }
        int pad = Math.max(1, (sampleRate * 80) / 1000);
        float[] padded = new float[samples.length + pad * 2];
        System.arraycopy(samples, 0, padded, pad, samples.length);
        return padded;
    }
}
