package app.meedow.stt.audio;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class AudioLevelMeterTest {

    @Test
    public void computeLevelReturnsZeroForSilenceNullOrEmpty() {
        assertEquals(0f, AudioLevelMeter.computeLevel(null, 512), 1e-6f);
        assertEquals(0f, AudioLevelMeter.computeLevel(new short[512], 0), 1e-6f);
        assertEquals(0f, AudioLevelMeter.computeLevel(new short[512], 512), 1e-6f);

        short[] floorNoise = new short[512];
        Arrays.fill(floorNoise, (short) 20);
        assertEquals(0f, AudioLevelMeter.computeLevel(floorNoise, floorNoise.length), 1e-6f);
    }

    @Test
    public void computeLevelScalesMonotonicallyFromQuietToLoudSpeech() {
        short[] quiet = constantPcm(400);
        short[] normal = constantPcm(3000);
        short[] loud = constantPcm(12000);
        short[] clipped = constantPcm(Short.MAX_VALUE);

        float q = AudioLevelMeter.computeLevel(quiet, quiet.length);
        float n = AudioLevelMeter.computeLevel(normal, normal.length);
        float l = AudioLevelMeter.computeLevel(loud, loud.length);
        float c = AudioLevelMeter.computeLevel(clipped, clipped.length);

        assertTrue("Quiet speech should register visibly: " + q, q > 0.1f && q < n);
        assertTrue("Normal speech should sit mid-range: " + n, n > q && n < l);
        assertTrue("Loud speech should be near top: " + l, l > n && l <= 1f);
        assertEquals(1f, c, 1e-6f);
    }

    @Test
    public void envelopeRisesFasterThanItDecaysAndClampsInvalidInputs() {
        AudioLevelMeter meter = new AudioLevelMeter(4);
        float afterRise = meter.push(1.0f);
        assertTrue("Fast attack expected: " + afterRise, afterRise >= 0.6f);

        float afterDrop = meter.push(0.0f);
        assertTrue("Gradual release expected: " + afterDrop, afterDrop > 0.3f && afterDrop < afterRise);

        assertTrue(meter.push(Float.NaN) >= 0f);
        assertTrue(meter.push(5.0f) <= 1f);
        assertTrue(meter.push(-2.0f) >= 0f);
    }

    @Test
    public void copyHistoryOrdersOldestToNewestAcrossWrapAroundAndResetsCleanly() {
        AudioLevelMeter meter = new AudioLevelMeter(4);
        float[] pushed = new float[6];
        float[] inputs = {0.2f, 0.4f, 0.6f, 0.8f, 1.0f, 0.0f};
        for (int i = 0; i < inputs.length; i++) {
            pushed[i] = meter.push(inputs[i]);
        }

        float[] history = new float[4];
        meter.copyHistory(history);
        assertEquals(pushed[2], history[0], 1e-6f);
        assertEquals(pushed[3], history[1], 1e-6f);
        assertEquals(pushed[4], history[2], 1e-6f);
        assertEquals(pushed[5], history[3], 1e-6f);

        meter.reset();
        assertEquals(0f, meter.currentLevel(), 1e-6f);
        meter.copyHistory(history);
        for (float v : history) {
            assertEquals(0f, v, 1e-6f);
        }
    }

    private static short[] constantPcm(int amplitude) {
        short[] pcm = new short[512];
        for (int i = 0; i < pcm.length; i++) {
            pcm[i] = (short) ((i & 1) == 0 ? amplitude : -amplitude);
        }
        return pcm;
    }
}
