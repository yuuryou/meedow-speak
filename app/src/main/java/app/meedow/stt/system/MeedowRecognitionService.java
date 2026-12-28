package app.meedow.stt.system;

import android.content.AttributionSource;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.speech.RecognitionService;
import android.speech.RecognitionSupport;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import app.meedow.stt.MeedowApp;
import app.meedow.stt.Settings;
import app.meedow.stt.audio.RecordingController;
import app.meedow.stt.engine.ModelRepository;
import app.meedow.stt.ui.Permissions;

/**
 * Offline Android RecognitionService backed by the shared {@link RecordingController}.
 * Requires no new permissions and never touches the clipboard.
 */
public final class MeedowRecognitionService extends RecognitionService {

    private static final List<String> SUPPORTED_LANGUAGES = Arrays.asList(
            "en-US", "en", "zh-TW", "zh-CN", "zh");
    private static final long READY_TIMEOUT_MS = 15_000L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private RecordingController controller;
    private Callback activeCallback;
    private boolean sessionStarted;
    private boolean waitingForReady;
    private boolean stopped;
    private String callerPackage = "";
    private String lastPartial = "";

    private final Runnable readyTimeout = new Runnable() {
        @Override
        public void run() {
            if (!waitingForReady || activeCallback == null) return;
            Callback cb = activeCallback;
            cleanupSession();
            safeError(cb, SpeechRecognizer.ERROR_SERVER_DISCONNECTED);
        }
    };

    private final RecordingController.Listener sessionListener = new RecordingController.Listener() {
        @Override
        public void onState(RecordingController.State state) {
            if (activeCallback == null) return;
            if (waitingForReady && !stopped) {
                if (state == RecordingController.State.READY) {
                    waitingForReady = false;
                    main.removeCallbacks(readyTimeout);
                    beginRecording(activeCallback);
                } else if (state == RecordingController.State.DOWNLOADING) {
                    Callback cb = activeCallback;
                    cleanupSession();
                    safeError(cb, unavailableLanguageError());
                } else if (state == RecordingController.State.FAILED) {
                    Callback cb = activeCallback;
                    cleanupSession();
                    safeError(cb, SpeechRecognizer.ERROR_CLIENT);
                }
            }
        }

        @Override
        public void onAudioLevel(float level) {
            if (!sessionStarted || activeCallback == null) return;
            try {
                activeCallback.rmsChanged(Math.max(0f, Math.min(10f, level * 10f)));
            } catch (RemoteException ignored) { }
        }

        @Override
        public void onPartial(String raw, String clean) {
            if (!sessionStarted || activeCallback == null) return;
            String text = clean == null ? "" : clean.trim();
            if (text.isEmpty() || text.equals(lastPartial)) return;
            lastPartial = text;
            Bundle bundle = new Bundle();
            ArrayList<String> list = new ArrayList<>();
            list.add(text);
            bundle.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, list);
            try {
                activeCallback.partialResults(bundle);
            } catch (RemoteException ignored) { }
        }

        @Override
        public void onFinished(String raw, String clean, long historyId) {
            if (!sessionStarted || activeCallback == null) return;
            Callback cb = activeCallback;
            String text = clean == null ? "" : clean.trim();
            cleanupSession();
            if (text.isEmpty()) {
                safeError(cb, SpeechRecognizer.ERROR_NO_MATCH);
                return;
            }
            Settings.get(MeedowRecognitionService.this).recordDictationStats(text);
            Bundle results = new Bundle();
            ArrayList<String> list = new ArrayList<>();
            list.add(text);
            results.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, list);
            results.putFloatArray(SpeechRecognizer.CONFIDENCE_SCORES, new float[]{1.0f});
            try {
                cb.results(results);
            } catch (RemoteException ignored) { }
        }

        @Override
        public void onFailure(RecordingController.Failure failure) {
            if (activeCallback == null) return;
            Callback cb = activeCallback;
            cleanupSession();
            int code;
            if (failure == RecordingController.Failure.MIC_UNAVAILABLE
                    || failure == RecordingController.Failure.MIC_UNSUPPORTED
                    || failure == RecordingController.Failure.AUDIO_OVERFLOW) {
                code = SpeechRecognizer.ERROR_AUDIO;
            } else if (failure == RecordingController.Failure.ALREADY_ACTIVE) {
                code = SpeechRecognizer.ERROR_RECOGNIZER_BUSY;
            } else {
                code = SpeechRecognizer.ERROR_CLIENT;
            }
            safeError(cb, code);
        }
    };

    @Override
    protected void onStartListening(Intent recognizerIntent, Callback listener) {
        if (!Permissions.hasMicrophone(this)) {
            safeError(listener, SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS);
            return;
        }
        controller = MeedowApp.of(this).controller();
        if (controller == null) {
            safeError(listener, SpeechRecognizer.ERROR_CLIENT);
            return;
        }
        if (activeCallback != null || controller.isRecording()) {
            safeError(listener, SpeechRecognizer.ERROR_RECOGNIZER_BUSY);
            return;
        }
        RecordingController.State state = controller.state();
        if (state == RecordingController.State.DOWNLOADING) {
            safeError(listener, unavailableLanguageError());
            return;
        }

        activeCallback = listener;
        sessionStarted = false;
        waitingForReady = false;
        stopped = false;
        lastPartial = "";
        callerPackage = resolveCallerPackage(listener);

        controller.addListener(sessionListener);
        if (state == RecordingController.State.READY) {
            beginRecording(listener);
        } else {
            waitingForReady = true;
            main.postDelayed(readyTimeout, READY_TIMEOUT_MS);
            if (state == RecordingController.State.IDLE || state == RecordingController.State.FAILED) {
                controller.prepare();
            }
        }
    }

    private void beginRecording(Callback listener) {
        if (listener == null || activeCallback != listener || stopped) return;
        sessionStarted = true;
        try {
            listener.readyForSpeech(new Bundle());
        } catch (RemoteException ignored) {
            cleanupSession();
            return;
        }
        controller.startFor(sessionListener, false, callerPackage);
    }

    @Override
    protected void onStopListening(Callback listener) {
        if (activeCallback == null || activeCallback != listener) return;
        stopped = true;
        if (waitingForReady) {
            Callback cb = activeCallback;
            cleanupSession();
            safeError(cb, SpeechRecognizer.ERROR_NO_MATCH);
            return;
        }
        try {
            listener.endOfSpeech();
        } catch (RemoteException ignored) { }
        if (controller != null && sessionStarted) {
            controller.stop();
        }
    }

    @Override
    protected void onCancel(Callback listener) {
        if (activeCallback == null || activeCallback != listener) return;
        boolean wasStarted = sessionStarted;
        cleanupSession();
        if (controller != null && wasStarted) {
            controller.cancel();
        }
    }

    @Override
    public void onCheckRecognitionSupport(Intent recognizerIntent, SupportCallback supportCallback) {
        replySupport(supportCallback);
    }

    @Override
    public void onCheckRecognitionSupport(Intent recognizerIntent,
                                          AttributionSource attributionSource,
                                          SupportCallback supportCallback) {
        replySupport(supportCallback);
    }

    private void replySupport(SupportCallback supportCallback) {
        if (supportCallback == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        boolean ready = new ModelRepository(this).areCoreModelsReady();
        RecognitionSupport.Builder builder = new RecognitionSupport.Builder()
                .setSupportedOnDeviceLanguages(SUPPORTED_LANGUAGES);
        if (ready) {
            builder.setInstalledOnDeviceLanguages(SUPPORTED_LANGUAGES);
        }
        supportCallback.onSupportResult(builder.build());
    }

    @Override
    public void onDestroy() {
        boolean wasStarted = sessionStarted;
        cleanupSession();
        if (controller != null && wasStarted) {
            controller.cancel();
        }
        super.onDestroy();
    }

    private void cleanupSession() {
        main.removeCallbacks(readyTimeout);
        if (controller != null) {
            controller.removeListener(sessionListener);
        }
        activeCallback = null;
        sessionStarted = false;
        waitingForReady = false;
        stopped = false;
        lastPartial = "";
        callerPackage = "";
    }

    private String resolveCallerPackage(Callback listener) {
        try {
            int uid = listener.getCallingUid();
            String[] packages = getPackageManager().getPackagesForUid(uid);
            if (packages != null && packages.length > 0 && packages[0] != null) {
                return packages[0];
            }
        } catch (RuntimeException ignored) { }
        return "";
    }

    private static int unavailableLanguageError() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                : SpeechRecognizer.ERROR_CLIENT;
    }

    private static void safeError(Callback listener, int code) {
        if (listener == null) return;
        try {
            listener.error(code);
        } catch (RemoteException ignored) { }
    }
}
