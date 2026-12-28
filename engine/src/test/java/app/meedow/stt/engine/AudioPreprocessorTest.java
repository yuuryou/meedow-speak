package app.meedow.stt.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class AudioPreprocessorTest {

    @Test
    public void optimalInferenceThreadsScalesWithCoreCount() {
        assertEquals(1, AudioPreprocessor.optimalInferenceThreads(1));
        assertEquals(2, AudioPreprocessor.optimalInferenceThreads(2));
        assertEquals(3, AudioPreprocessor.optimalInferenceThreads(4));
        assertEquals(4, AudioPreprocessor.optimalInferenceThreads(6));
        assertEquals(6, AudioPreprocessor.optimalInferenceThreads(8));
        assertEquals(6, AudioPreprocessor.optimalInferenceThreads(12));
    }

    @Test
    public void pcm16ToFloatRemovesConstantDcBias() {
        short[] biased = new short[2048];
        for (int i = 0; i < biased.length; i++) {
            biased[i] = 4000;
        }
        float[] state = new float[2];
        float[] out = AudioPreprocessor.pcm16ToFloat(biased, biased.length, state);
        // After the DC blocker settles, the tail should be near zero.
        float tailAbs = Math.abs(out[out.length - 1]);
        assertTrue("Expected DC bias to decay near zero, got " + tailAbs, tailAbs < 0.01f);
    }

    @Test
    public void prepareSegmentRejectsShortAndSilentAudio() {
        assertNull(AudioPreprocessor.prepareSegmentForDecode(null));
        assertNull(AudioPreprocessor.prepareSegmentForDecode(new float[1000]));

        float[] quietNoise = new float[8000];
        for (int i = 0; i < quietNoise.length; i++) {
            quietNoise[i] = (i % 2 == 0 ? 1 : -1) * 0.001f;
        }
        assertNull(AudioPreprocessor.prepareSegmentForDecode(quietNoise));
    }

    @Test
    public void prepareSegmentBoostsQuietSpeechWithoutClipping() {
        float[] quietSpeech = new float[8000];
        for (int i = 0; i < quietSpeech.length; i++) {
            quietSpeech[i] = 0.05f + 0.10f * (float) Math.sin(2.0 * Math.PI * 440.0 * i / 16000.0);
        }
        float[] conditioned = AudioPreprocessor.prepareSegmentForDecode(quietSpeech);
        assertNotNull(conditioned);
        float maxAbs = 0f;
        double mean = 0;
        for (float v : conditioned) {
            maxAbs = Math.max(maxAbs, Math.abs(v));
            mean += v;
        }
        mean /= conditioned.length;
        assertTrue("Residual DC offset should be removed", Math.abs(mean) < 0.01);
        assertTrue("Quiet speech should be boosted for accuracy", maxAbs > 0.45f && maxAbs <= 1.0f);
    }

    @Test
    public void prepareSegmentPreservesLoudSpeechGain() {
        float[] loudSpeech = new float[8000];
        for (int i = 0; i < loudSpeech.length; i++) {
            loudSpeech[i] = 0.60f * (float) Math.sin(2.0 * Math.PI * 440.0 * i / 16000.0);
        }
        float[] conditioned = AudioPreprocessor.prepareSegmentForDecode(loudSpeech);
        assertNotNull(conditioned);
        float maxAbs = 0f;
        for (float v : conditioned) maxAbs = Math.max(maxAbs, Math.abs(v));
        assertEquals(0.60f, maxAbs, 0.02f);
    }

    @Test
    public void padShortSegmentPadsOnlyBelowThreshold() {
        float[] shortAudio = new float[4000];
        shortAudio[0] = 0.25f;
        float[] padded = AudioPreprocessor.padShortSegment(shortAudio, 16000);
        assertEquals(shortAudio.length + 2 * AudioPreprocessor.SHORT_PAD_SAMPLES, padded.length);
        assertEquals(0f, padded[0], 0f);
        assertEquals(0.25f, padded[AudioPreprocessor.SHORT_PAD_SAMPLES], 0f);
        assertEquals(0f, padded[padded.length - 1], 0f);

        float[] longAudio = new float[AudioPreprocessor.SHORT_SEGMENT_SAMPLES];
        float[] untouched = AudioPreprocessor.padShortSegment(longAudio, 16000);
        assertEquals(longAudio.length, untouched.length);
    }
}
