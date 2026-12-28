package app.meedow.stt;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.os.Bundle;
import android.os.SystemClock;

import app.meedow.stt.engine.SpeechEngine;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

/** Test APK only. Feed a local fixture through the installed APK's actual native runtime. */
public final class DeviceBenchmark extends Instrumentation {
    @Override public void callApplicationOnCreate(Application application) {
        // The regular Application starts a second engine and would distort measurements.
    }

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        int status = Activity.RESULT_CANCELED;
        File fixture = new File(getTargetContext().getCacheDir(), "meedow-benchmark.bin");
        try (DataInputStream input = new DataInputStream(new FileInputStream(fixture))) {
            int count = input.readInt();
            int size = input.readInt();
            if (count < 1 || count > SpeechEngine.SAMPLE_RATE * 18 || size < 1 || size > 8192) {
                throw new IOException("Bad fixture");
            }
            boolean chinese = input.readBoolean();
            byte[] reference = new byte[size];
            input.readFully(reference);
            short[] samples = new short[count];
            for (int i = 0; i < count; i++) samples[i] = input.readShort();
            String expected = new String(reference, StandardCharsets.UTF_8);
            long loading = SystemClock.elapsedRealtime();
            try (SpeechEngine engine = new SpeechEngine(getTargetContext(), SpeechEngine.Language.AUTO,
                    false, Collections.emptyList(), Settings.get(getTargetContext()).backend(), null)) {
                result.putLong("load_ms", SystemClock.elapsedRealtime() - loading);
                measure(engine, samples, expected, chinese, "auto", result);
                engine.updateOptions(chinese ? SpeechEngine.Language.ZH_TW : SpeechEngine.Language.EN,
                        false, Collections.emptyList());
                measure(engine, samples, expected, chinese, "locked", result);
                status = Activity.RESULT_OK;
            }
        } catch (IOException | RuntimeException | LinkageError error) {
            result.putString("failure", error.getClass().getSimpleName());
        } finally {
            fixture.delete();
            finish(status, result);
        }
    }

    private static void measure(SpeechEngine engine, short[] samples, String reference,
                                boolean chinese, String mode, Bundle out) {
        long started = SystemClock.elapsedRealtime();
        engine.start(false, false);
        short[] frame = new short[512];
        for (int i = 0; i < samples.length; i += frame.length) {
            int n = Math.min(frame.length, samples.length - i);
            System.arraycopy(samples, i, frame, 0, n);
            engine.acceptPcm(frame, n);
        }
        SpeechEngine.Transcript transcript = engine.finish();
        out.putLong(mode + "_ms", SystemClock.elapsedRealtime() - started);
        out.putString(mode + "_provider", engine.effectiveProvider());
        out.putBoolean(mode + "_has_text", !transcript.raw.trim().isEmpty());
        String[] truth = TranscriptScore.units(reference, chinese);
        out.putInt(mode + "_units", truth.length);
        out.putInt(mode + "_raw_errors", TranscriptScore.errors(truth, TranscriptScore.units(transcript.raw, chinese)));
        out.putInt(mode + "_clean_errors", TranscriptScore.errors(truth, TranscriptScore.units(transcript.clean, chinese)));
    }
}
