package app.meedow.stt.audio;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;

import app.meedow.stt.Settings;
import app.meedow.stt.data.HistoryStore;
import app.meedow.stt.data.LexiconStore;
import app.meedow.stt.engine.ModelRepository;
import app.meedow.stt.engine.SpeechEngine;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Owns the engine and the microphone. This is the only place that touches
 * {@link SpeechEngine}, and every engine call happens on one worker thread, which is what
 * the engine's contract requires.
 *
 * The worker thread also owns the AudioRecord drain loop, so audio is fed to the engine
 * from the same thread that runs inference. That keeps ordering trivially correct and
 * means no engine state is ever touched concurrently.
 *
 * Security notes:
 * - No transcript or audio content is ever written to logcat. Failures are reported to
 *   the UI as coarse kinds, not as text.
 * - Audio lives only in the bounded queue and in engine memory for the length of a
 *   recording; nothing is written to disk.
 * - The engine verifies each model file's SHA-256 before loading it, so a tampered asset
 *   is refused rather than executed.
 */
public final class RecordingController {

    /** Recorded on every transcript: the recogniser accepts English and zh-TW together. */
    private static final String DICTATION_LANGUAGE = "EN+ZH_TW";

    /** What the controller is doing, as shown by the UI and the bubble. */
    public enum State { IDLE, DOWNLOADING, LOADING, READY, RECORDING, ENROLLING, FAILED }

    /** Why something could not happen. Deliberately coarse: never carries user content. */
    public enum Failure {
        ENGINE_LOAD_FAILED, NOT_ENROLLED, ALREADY_ACTIVE, NOTHING_TO_STOP,
        MIC_UNAVAILABLE, MIC_UNSUPPORTED, ENROLLMENT_TOO_SHORT, ENROLLMENT_FAILED,
        AUDIO_OVERFLOW, NOT_READY
    }

    public interface Listener {
        default void onReview() { }
        void onState(State state);

        /** Model download progress (0..100) while state is {@link State#DOWNLOADING}. */
        default void onProgress(int percent, String fileName) { }

        /** Real-time normalized microphone level in [0, 1] while recording speech. */
        default void onAudioLevel(float level) { }

        /** Live snapshot while recording. {@code clean} is the polished text. */
        void onPartial(String raw, String clean);

        /**
         * One completed utterance emitted during continuous listening mode, already saved to
         * history, while recognition remains active.
         */
        default void onSegment(String raw, String clean, long historyId) { }

        /** Final transcript after the post-stop pass, already saved to history. */
        void onFinished(String raw, String clean, long historyId);

        void onFailure(Failure failure);
    }

    private final Context context;
    private final HistoryStore history;
    private final app.meedow.stt.engine.LocalCleanup cleanup;
    private boolean useCleanup;
    private app.meedow.stt.engine.LocalCleanup.Style writingStyle =
            app.meedow.stt.engine.LocalCleanup.Style.NATURAL;

    public void summarize(String source, java.util.function.Consumer<String> callback) {
        transform(source, app.meedow.stt.engine.LocalCleanup.Transform.SUMMARIZE, callback);
    }

    public void transform(String source, app.meedow.stt.engine.LocalCleanup.Transform action,
                          java.util.function.Consumer<String> callback) {
        if (callback == null) return;
        boolean cn = Settings.get(context).flag("cn");
        if (source == null || action == null || state != State.READY
                || Settings.get(context).flag("disable_cleanup")
                || cleanup.progress() != 100) {
            callback.accept("");
            return;
        }
        worker.post(() -> {
            String result = state == State.READY && thermal < 3
                    ? cleanup.transform(source, cn, action) : "";
            if (result.isEmpty()) {
                app.meedow.stt.ErrorLog.record(context, app.meedow.stt.ErrorLog.Code.AI_FAILED);
            }
            main.post(() -> callback.accept(result));
        });
    }

    public int cleanupProgress() { return cleanup.progress(); }
    public void prepareCleanup() { cleanup.prepare(); }
    private final LexiconStore lexicon;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread workerThread;
    private final Handler worker;
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private AudioPump pump;
    private volatile long generation;
    private boolean privateSession, simplified;
    private long began;
    private volatile long firstText = -1;
    private volatile int thermal;
    private volatile String route = "";
    private volatile long recoveryExpiry;
    private volatile String recovery = "";

    public String diagnostics() {
        return provider + " · " + lastDecodeMillis + " ms / " + firstText
                + " ms · " + route + " · " + thermal;
    }

    public String formattedDiagnostics() {
        String providerText = provider == null || provider.isEmpty() ? "—" : provider;
        String decodeText = lastDecodeMillis >= 0 ? lastDecodeMillis + " ms" : "—";
        String firstTextStr = firstText >= 0 ? firstText + " ms" : "—";
        String routeText = route == null || route.isEmpty() ? "—" : route;
        String vadText = activeVad == null || activeVad.isEmpty() ? "Silero" : activeVad;
        String denoiseText = activeDenoiser == null || activeDenoiser.isEmpty() ? "Off" : activeDenoiser;
        return providerText + " · " + vadText + " · " + denoiseText
                + " · " + decodeText + " / " + firstTextStr
                + " · " + routeText + " · " + thermalLabel(thermal);
    }

    public String activeVadLabel() { return activeVad; }
    public String activeDenoiserLabel() { return activeDenoiser; }

    public long firstTextMillis() { return firstText; }
    public String audioRoute() { return route; }
    public int thermalStatus() { return thermal; }

    public static String thermalLabel(int status) {
        switch (status) {
            case 0: return "Nominal";
            case 1: return "Light";
            case 2: return "Moderate";
            case 3: return "Severe";
            default: return status >= 4 ? "Critical" : "—";
        }
    }

    public String recovery() {
        return android.os.SystemClock.elapsedRealtime() < recoveryExpiry ? recovery : "";
    }

    public void forget() { recovery = ""; recoveryExpiry = 0; forgetAudio(); }

    public void recover(String value) {
        recovery = value;
        recoveryExpiry = android.os.SystemClock.elapsedRealtime() + 60000;
        main.postDelayed(() -> { if (recovery().isEmpty()) forget(); }, 60000);
    }

    public void delivered(long id, String outcome) {
        if (id > 0) worker.post(() -> {
            try { history.status(id, outcome); } catch (RuntimeException unavailable) { }
        });
    }

    private long save(String raw, String clean) {
        if (privateSession || Settings.get(context).flag("private")) return -1;
        try { return history.insert(raw, clean, currentLanguageTag()); }
        catch (RuntimeException unavailable) { return -2; }
    }

    private void configure() {
        Settings settings = Settings.get(context);
        privateSession = settings.flag("private");
        useCleanup = !settings.flag("disable_cleanup") && !settings.flag("literal");
        simplified = settings.flag("cn");
        writingStyle = app.meedow.stt.dictation.AppStyleResolver.resolve(
                targetPackage, settings.writingStyle(),
                settings.appStyleEnabled(), settings.appStyleRules());
        engine.configure(simplified, settings.flag("literal"), settings.flag("case"),
                settings.flag("punct"), settings.flag("smart"), settings.rules());
    }

    private void abort() {
        generation++;
        discard = true;
        recording = continuousSession = false;
        AudioCapture active = capture;
        capture = null;
        if (active != null) active.close();
        if (pump != null) pump.finish(true);
        pump = null;
        forgetAudio();
        try { engine.cancel(); } catch (RuntimeException | LinkageError ignored) { }
        publishAudioLevel(0);
        publish(State.FAILED);
        fail(Failure.ENGINE_LOAD_FAILED);
    }

    private void reviewCandidate() {
        String value = engine.takeCandidate();
        if (value.isEmpty() || discard) return;
        long ticket = generation;
        main.post(() -> {
            if (ticket != generation || discard) return;
            recover(value);
            for (Listener listener : listeners) listener.onReview();
        });
    }
    private volatile boolean stopping;

    private SpeechEngine engine;
    private boolean pendingPrepare;
    private volatile AudioCapture capture;
    private volatile State state = State.IDLE;
    private volatile boolean recording;
    private volatile boolean continuousSession;
    private String targetPackage = "";
    /** Set by {@link #cancel()}: the finished transcript must not be saved or inserted. */
    private volatile boolean discard;
    /** Settings the live engine is configured with; updated in place without model reloads. */
    private SpeechEngine.Backend engineBackend;
    private SpeechEngine.VadEngine engineVad = SpeechEngine.VadEngine.SILERO;
    private SpeechEngine.Denoiser engineDenoiser = SpeechEngine.Denoiser.OFF;
    private boolean engineWhisper;
    private SpeechEngine.Language engineLanguage = SpeechEngine.Language.AUTO;
    private boolean engineAutoEmoji;
    private List<String> engineLexicon = Collections.emptyList();
    private volatile String provider = "";
    private volatile String activeVad = "Silero";
    private volatile String activeDenoiser = "Off";
    private volatile long lastDecodeMillis = -1;
    private volatile int downloadPercent;
    private volatile String downloadingFile = "";

    public RecordingController(Context context, HistoryStore history, LexiconStore lexicon) {
        this.context = context.getApplicationContext();
        this.history = history;
        cleanup = new app.meedow.stt.engine.LocalCleanup(this.context);
        if (!Settings.get(context).flag("disable_cleanup")) cleanup.prepare();
        this.lexicon = lexicon;
        workerThread = new HandlerThread("meedow-engine");
        workerThread.start();
        worker = new Handler(workerThread.getLooper());
    }

    public void addListener(Listener listener) {
        listeners.add(listener);
        // Bring the newcomer up to date instead of leaving it to guess.
        listener.onState(state);
        if (state == State.DOWNLOADING) {
            listener.onProgress(downloadPercent, downloadingFile);
        }
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public State state() {
        return state;
    }

    public boolean isRecording() {
        return recording;
    }

    /** True while the active recording session is running in continuous listening mode. */
    public boolean isContinuousSession() {
        return recording && continuousSession;
    }

    /** The backend actually running, e.g. CPU. Empty until the engine has loaded. */
    public String provider() {
        return provider;
    }

    public long lastDecodeMillis() {
        return lastDecodeMillis;
    }

    public int downloadPercent() {
        return downloadPercent;
    }

    public String downloadingFile() {
        return downloadingFile;
    }

    private void updateRecognitionDiagnostics() {
        provider = engine.effectiveProvider();
        activeVad = engine.activeVadLabel();
        activeDenoiser = engine.activeDenoiserLabel();
        lastDecodeMillis = engine.lastDecodeMillis();
    }

    /**
     * Loads the engine on the worker thread, or updates its dictation language, auto-emoji,
     * and custom lexicon in place if the ONNX models are already loaded. Safe to call
     * repeatedly after settings changes.
     */
    public void prepare() {
        worker.post(() -> {
            if (recording) {
                pendingPrepare = true;
                return;
            }
            Settings settings = Settings.get(context);
            SpeechEngine.Language language = settings.dictationLanguage();
            SpeechEngine.Backend backend = settings.backend();
            SpeechEngine.VadEngine vadEngine = settings.vadEngine();
            SpeechEngine.Denoiser denoiser = settings.denoiser();
            boolean whisper = QuietInput.AVAILABLE;
            if (engine != null && (engineBackend != backend || whisper != engineWhisper
                    || engineVad != vadEngine || engineDenoiser != denoiser)) {
                publish(State.LOADING);
                engine.close();
                engine = null;
                provider = "";
                activeVad = "Silero";
                activeDenoiser = "Off";
                lastDecodeMillis = -1;
            }
            boolean autoEmoji = settings.autoEmoji();
            List<String> entries = lexicon.entries();
            if (engine != null) {
                if (language != engineLanguage
                        || autoEmoji != engineAutoEmoji
                        || !entries.equals(engineLexicon)) {
                    engine.updateOptions(language, autoEmoji, entries);
                    engineLanguage = language;
                    engineAutoEmoji = autoEmoji;
                    engineLexicon = entries;
                }
                publish(State.READY);
                return;
            }
            ModelRepository repo = new ModelRepository(context);
            boolean needsDownload = !repo.areCoreModelsReady()
                    || (vadEngine == SpeechEngine.VadEngine.TEN && !repo.isTenVadReady())
                    || (denoiser != SpeechEngine.Denoiser.OFF && !repo.isDenoiserReady(denoiser));
            downloadPercent = 0;
            downloadingFile = "";
            publish(needsDownload ? State.DOWNLOADING : State.LOADING);
            try {
                engine = new SpeechEngine(
                        context,
                        language,
                        autoEmoji,
                        entries,
                        backend,
                        whisper,
                        vadEngine,
                        denoiser,
                        (percent, fileName, downloadedBytes, totalBytes) -> {
                            downloadPercent = percent;
                            downloadingFile = fileName == null ? "" : fileName;
                            publishProgress(percent, downloadingFile);
                            if (percent >= 100 && state == State.DOWNLOADING) {
                                publish(State.LOADING);
                            }
                        });
                engineBackend = backend;
                engineVad = vadEngine;
                engineDenoiser = denoiser;
                engineWhisper = whisper;
                engineLanguage = language;
                engineAutoEmoji = autoEmoji;
                engineLexicon = entries;
                updateRecognitionDiagnostics();
                publish(State.READY);
            } catch (IOException | RuntimeException | LinkageError failure) {
                // Model download failure, integrity failure, missing asset, or native load error.
                publish(State.FAILED);
                fail(Failure.ENGINE_LOAD_FAILED);
            }
        });
    }

    /** True when a voiceprint is enrolled, so recording is allowed. */
    public void checkEnrolled(EnrolledCallback callback) {
        worker.post(() -> {
            if (engine == null) {
                main.post(() -> callback.onResult(false));
                return;
            }
            boolean enrolled = engine.isEnrolled();
            main.post(() -> callback.onResult(enrolled));
        });
    }

    public interface EnrolledCallback {
        void onResult(boolean enrolled);
    }

    /**
     * Starts recording. Voiceprint gating is optional and off by default: the setting is
     * read for every session, so toggling it in Settings takes effect on the next press
     * without rebuilding the engine. With the gate off, no enrollment is consulted.
     */
    public void start() {
        start(false, "");
    }

    /**
     * Starts recording. When {@code continuous} is true, each completed spoken utterance is
     * saved and delivered via {@link Listener#onSegment} while the microphone stays active.
     */
    private volatile Listener owner;
    private boolean interrupted;
    private volatile long retryUntil;
    private final Runnable clearAudio = () -> {
        if (engine != null && !canRetry() && !recording) engine.clearRetry();
    };

    public boolean canRetry() {
        return retryUntil > android.os.SystemClock.elapsedRealtime()
                && Settings.get(context).flag("retry") && !Settings.get(context).flag("private");
    }

    public void forgetAudio() {
        retryUntil = 0;
        worker.post(() -> { if (engine != null) engine.clearRetry(); });
    }

    public void retry(java.util.function.Consumer<String> callback) {
        worker.post(() -> {
            if (recording || !canRetry() || engine == null) { main.post(() -> callback.accept("")); return; }
            String result;
            long ticket = retryUntil;
            try { result = engine.retry(); }
            catch (RuntimeException | LinkageError error) { result = ""; }
            final String value = result;
            main.post(() -> {
                if (ticket != retryUntil || !canRetry()) { callback.accept(""); return; }
                forgetAudio();
                callback.accept(value);
            });
        });
    }

    public void start(boolean continuous) { start(continuous, ""); }

    public void start(boolean continuous, String packageName) { startFor(null, continuous, packageName); }

    public boolean independent() { return owner != null; }

    public void startFor(Listener client, boolean continuous) {
        startFor(client, continuous, "");
    }

    public void startFor(Listener client, boolean continuous, String packageName) {
        worker.post(() -> {
            if (recording && client == null && owner != null) {
                main.post(() -> {
                    for (Listener listener : listeners) listener.onFailure(Failure.ALREADY_ACTIVE);
                });
                return;
            }
            if (recording && client != null) {
                main.post(() -> client.onFailure(Failure.ALREADY_ACTIVE));
                return;
            }
            if (!recording) owner = client;
            if (recording) {
                fail(Failure.ALREADY_ACTIVE);
                return;
            }
            if (engine == null) {
                fail(Failure.NOT_READY);
                return;
            }
            Settings settings = Settings.get(context);
            boolean requireVoiceprint = settings.voiceprintEnabled();
            if (requireVoiceprint && !engine.isEnrolled()) {
                fail(Failure.NOT_ENROLLED);
                return;
            }
            targetPackage = packageName == null ? "" : packageName;
            interrupted = false;
            retryUntil = 0;
            engine.clearRetry();
            generation++;
            firstText = -1;
            stopping = false;
            pump = new AudioPump(task -> worker.post(() -> {
                try { task.run(); } catch (RuntimeException | LinkageError failure) { abort(); }
            }), this::feed, engineWhisper);
            discard = false;
            AudioCapture local = new AudioCapture(context, settings.micPreference(), settings.mediaDucking());
            try {
                configure();
                engine.start(requireVoiceprint, continuous);
                engine.allowRetry(!privateSession && !continuous && client == null && !requireVoiceprint
                        && settings.flag("retry"));
                began = android.os.SystemClock.elapsedRealtime();
                local.startStreaming(pump,
                        () -> captureFailed(local, Failure.AUDIO_OVERFLOW),
                        () -> captureFailed(local, Failure.MIC_UNAVAILABLE),
                        this::publishAudioLevel);
            } catch (AudioCapture.CaptureException failure) {
                local.close();
                engine.cancel();
                fail(failure.kind == AudioCapture.CaptureException.Kind.UNSUPPORTED
                        ? Failure.MIC_UNSUPPORTED : Failure.MIC_UNAVAILABLE);
                return;
            } catch (RuntimeException | LinkageError failure) {
                local.close();
                abort();
                return;
            }
            capture = local;
            continuousSession = continuous;
            recording = true;
            publish(State.RECORDING);
        });
    }

    private void captureFailed(AudioCapture source, Failure failure) {
        worker.post(() -> {
            if (source != capture) return;
            interrupted = true;
            if (!discard) stopping = true;
            stopCapture();
            fail(failure);
        });
    }

    private String finalText(String raw, String clean) {
        if (!useCleanup || discard || interrupted || clean.trim().isEmpty()
                || cleanup.progress() != 100 || thermal >= 3) return clean;
        // Publish the acoustic result before inference. Only the final cleaned text is saved.
        long ticket = generation;
        Listener dest = owner;
        if (cleanup.eligible(clean)) {
            main.post(() -> {
                if (ticket != generation || discard) return;
                if (dest != null) dest.onPartial(raw,clean);
                else for (Listener listener : listeners) listener.onPartial(raw,clean);
            });
        }
        List<String> hints = app.meedow.stt.engine.LexiconMatcher.retrieveCandidates(clean, engineLexicon, 6);
        String result = cleanup.correct(clean, simplified, writingStyle, hints);
        for (String entry : engineLexicon)
            if (clean.contains(entry) && !result.contains(entry)) return clean;
        return result;
    }

    private int ticks;
    private void feed(short[] chunk) {
        if (discard) return;
        SpeechEngine.Transcript transcript = engine.acceptPcm(chunk, chunk.length);
        reviewCandidate();
        if (capture != null && !capture.route.equals(route)) route = capture.route;
        if (android.os.Build.VERSION.SDK_INT >= 29 && (++ticks % 64 == 1)) {
            android.os.PowerManager pm = context.getSystemService(android.os.PowerManager.class);
            if (pm != null) {
                thermal = pm.getCurrentThermalStatus();
                if (engine != null) engine.setThermalLevel(thermal);
            }
        }
        boolean provisional = transcript == null;
        if (provisional && !discard && recording && pump != null) {
            transcript = engine.preview(pump.caughtUp() && !stopping && thermal < 3);
        }
        updateRecognitionDiagnostics();
        if (discard || transcript == null) return;
        String raw = transcript.raw == null ? "" : transcript.raw;
        String base = transcript.clean == null ? "" : transcript.clean;
        String clean = continuousSession && !provisional && !stopping ? finalText(raw,base) : base;
        long ticket = generation;
        if (firstText < 0 && !clean.isEmpty()) firstText = android.os.SystemClock.elapsedRealtime() - began;
        if (interrupted && continuousSession && !provisional) {
            main.post(() -> { if (ticket == generation && !discard) recover(clean); });
            return;
        }
        if (continuousSession && !provisional) {
            if (discard || clean.trim().isEmpty()) return;
            long id = save(raw, clean);
            main.post(() -> {
                if (ticket != generation || discard) return;
                if (id == -2) recover(clean);
                for (Listener listener : listeners) listener.onSegment(raw, clean, id);
            });
            return;
        }
        Listener dest = owner;
        main.post(() -> {
            if (ticket != generation || discard) return;
            if (dest != null) dest.onPartial(raw, clean);
            else for (Listener listener : listeners) listener.onPartial(raw, clean);
        });
    }

    /** Stops recording. The final transcript arrives through {@link Listener#onFinished}. */
    public void stop() {
        requestStop(false);
    }

    /** Discard pending audio and text without running a final decode. */
    public void cancel() {
        requestStop(true);
    }

    private void requestStop(boolean cancel) {
        // Stop collecting audio even if a native decode is still occupying the worker.
        if (cancel) { discard = true; forgetAudio(); }
        AudioCapture active = capture;
        if (active != null) {
            stopping = true;
            if (cancel) discard = true;
            active.requestStop();
        }
        worker.post(() -> {
            if (!recording) {
                fail(Failure.NOTHING_TO_STOP);
                return;
            }
            if (cancel) discard = true;
            stopCapture();
        });
    }

    private void stopCapture() {
        try { drainCapture(); }
        catch (RuntimeException | LinkageError failure) { abort(); }
    }

    private void drainCapture() {
        recording = false;
        AudioCapture local = capture;
        capture = null;
        if (local != null) local.close();
        AudioPump activePump = pump;
        pump = null;
        if (activePump != null) activePump.finish(discard);
        if (discard) {
            if (engine != null) {
                engine.clearRetry();
                engine.cancel();
            }
            continuousSession = false;
            publishAudioLevel(0f);
            publish(State.READY);
            Listener destination = owner;
            owner = null;
            main.post(() -> {
                if (destination != null) { destination.onFinished("", "", -1); return; }
                for (Listener listener : listeners) listener.onFinished("", "", -1);
            });
        } else {
            finish();
        }
        if (pendingPrepare) {
            pendingPrepare = false;
            prepare();
        }
    }

    private void finish() {
        SpeechEngine.Transcript transcript;
        try {
            transcript = engine.finish();
            updateRecognitionDiagnostics();
        } catch (IllegalStateException failure) {
            discard = false;
            continuousSession = false;
            publish(State.READY);
            fail(Failure.NOTHING_TO_STOP);
            return;
        }
        continuousSession = false;
        publishAudioLevel(0f);
        String raw = transcript.raw == null ? "" : transcript.raw;
        String clean = finalText(raw,transcript.clean == null ? "" : transcript.clean);
        // Saving happens on the worker thread so a large transcript does not stall the UI.
        reviewCandidate();
        long ticket = generation;
        if (!discard && engine.hasRetry()) {
            retryUntil = android.os.SystemClock.elapsedRealtime() + 60000;
            worker.postDelayed(clearAudio, 60000);
        }
        boolean reviewOnly = interrupted;
        long id = discard || clean.trim().isEmpty() ? -1 : save(raw, clean);
        Listener destination = owner;
        owner = null;
        publish(State.READY);
        main.post(() -> {
            if (reviewOnly && !discard && ticket == generation) {
                if (!clean.isEmpty()) recover(clean);
                if (destination != null) destination.onFailure(Failure.MIC_UNAVAILABLE);
                else for (Listener listener : listeners) listener.onFinished("", "", -1);
                return;
            }
            if (destination != null) {
                if (ticket == generation && !discard) destination.onFinished(raw, clean, id);
                else destination.onFinished("", "", -1);
                return;
            }
            if (ticket != generation || discard) {
                for (Listener listener : listeners) listener.onFinished("", "", -1);
                return;
            }
            if (id == -2) recover(clean);
            for (Listener listener : listeners) listener.onFinished(raw, clean, id);
        });
    }

    private String currentLanguageTag() {
        return engineLanguage == SpeechEngine.Language.EN ? "EN"
                : engineLanguage == SpeechEngine.Language.ZH_TW ? (simplified ? "ZH_CN" : "ZH_TW")
                : simplified ? "EN+ZH_CN" : DICTATION_LANGUAGE;
    }

    /**
     * Enrollment completion, reported once and independently of recording state.
     *
     * This callback exists because 0.1.0 published READY before reporting an enrollment
     * failure. The activity read READY as success, cleared its samples and then ignored the
     * real failure. Callers must use this callback, never {@link Listener#onState} to decide
     * whether enrollment worked.
     */
    public interface EnrollmentCallback {
        void onEnrolled();

        void onFailure(Failure failure);
    }

    /**
     * Enrolls a voiceprint from at least three separate samples, each two to fifteen
     * seconds. The engine rejects anything shorter, which is enforced here too so the
     * user gets the reason before the engine refuses it.
     */
    public void enroll(List<float[]> samples, EnrollmentCallback callback) {
        if (callback == null) throw new IllegalArgumentException("Enrollment callback is required");
        worker.post(() -> {
            if (recording) {
                enrollmentFailure(callback, Failure.ALREADY_ACTIVE);
                return;
            }
            if (engine == null) {
                enrollmentFailure(callback, Failure.NOT_READY);
                return;
            }
            if (samples == null || samples.size() < 3) {
                enrollmentFailure(callback, Failure.ENROLLMENT_TOO_SHORT);
                return;
            }
            publish(State.ENROLLING);
            try {
                engine.enroll(new ArrayList<>(samples));
                publish(State.READY);
                main.post(callback::onEnrolled);
            } catch (IllegalArgumentException failure) {
                publish(State.READY);
                enrollmentFailure(callback, Failure.ENROLLMENT_TOO_SHORT);
            } catch (IOException | RuntimeException | LinkageError failure) {
                publish(State.READY);
                enrollmentFailure(callback, Failure.ENROLLMENT_FAILED);
            }
        });
    }

    private void enrollmentFailure(EnrollmentCallback callback, Failure failure) {
        main.post(() -> callback.onFailure(failure));
    }

    /**
     * Records one enrollment sample of {@code seconds} seconds. Runs on the worker thread
     * because it owns the microphone and because the engine must not be used from
     * anywhere else.
     */
    public void recordEnrollmentSample(int seconds, SampleCallback callback) {
        worker.post(() -> {
            if (recording) {
                main.post(() -> callback.onFailure(Failure.ALREADY_ACTIVE));
                return;
            }
            // The engine accepts two to fifteen seconds per sample.
            int wanted = Math.min(Math.max(seconds, 2), 15) * AudioCapture.SAMPLE_RATE;
            Settings settings = Settings.get(context);
            AudioCapture local = new AudioCapture(context, settings.micPreference(), settings.mediaDucking());
            try {
                float[] samples = local.recordSample(
                        wanted, 2 * AudioCapture.SAMPLE_RATE, this::publishAudioLevel);
                publishAudioLevel(0f);
                main.post(() -> callback.onSample(samples));
            } catch (AudioCapture.CaptureException failure) {
                publishAudioLevel(0f);
                main.post(() -> callback.onFailure(
                        failure.kind == AudioCapture.CaptureException.Kind.TOO_SHORT
                                ? Failure.ENROLLMENT_TOO_SHORT
                                : failure.kind == AudioCapture.CaptureException.Kind.UNSUPPORTED
                                ? Failure.MIC_UNSUPPORTED : Failure.MIC_UNAVAILABLE));
            }
        });
    }

    public interface SampleCallback {
        void onSample(float[] samples);

        void onFailure(Failure failure);
    }

    /** Frees the engine and the worker thread. Called only when the process is going away. */
    public void transcribe(android.net.Uri file, java.util.concurrent.atomic.AtomicBoolean cancel,
                           java.util.function.Consumer<String> callback) {
        worker.post(() -> {
            if (recording || engine == null) { main.post(() -> callback.accept(null)); return; }
            publish(State.LOADING);
            try {
                configure();
                String result = new Meeting(engine, cancel).read(context, file, Settings.get(context).voiceprintEnabled());
                updateRecognitionDiagnostics();
                main.post(() -> callback.accept(result));
            } catch (Exception | LinkageError failure) {
                main.post(() -> callback.accept(null));
            } finally {
                publish(State.READY);
            }
        });
    }

    public void trimMemory() {
        worker.post(() -> {
            if (!recording) cleanup.releaseContext();
        });
    }

    public void transcribeMeeting(android.net.Uri file,
                                  java.util.concurrent.atomic.AtomicBoolean cancel,
                                  Meeting.ProgressListener progress,
                                  java.util.function.Consumer<MeetingTranscript> callback) {
        worker.post(() -> {
            if (recording || engine == null) {
                main.post(() -> callback.accept(null));
                return;
            }
            publish(State.LOADING);
            try {
                configure();
                Meeting.ProgressListener bridged = progress == null ? null : (percent, partial) ->
                        main.post(() -> progress.onProgress(percent, partial));
                MeetingTranscript result = new Meeting(engine, cancel, bridged)
                        .readTranscript(context, file, Settings.get(context).voiceprintEnabled());
                updateRecognitionDiagnostics();
                main.post(() -> callback.accept(result));
            } catch (Exception | LinkageError failure) {
                main.post(() -> callback.accept(null));
            } finally {
                publish(State.READY);
            }
        });
    }

    public void shutdown() {
        worker.post(() -> {
            recording = false;
            AudioCapture local = capture;
            capture = null;
            if (local != null) local.close();
            if (pump != null) pump.finish(true);
            cleanup.releaseContext();
            SpeechEngine previous = engine;
            engine = null;
            if (previous != null) previous.close();
        });
        workerThread.quitSafely();
    }

    private void publish(State next) {
        state = next;
        main.post(() -> {
            for (Listener listener : listeners) listener.onState(next);
        });
    }

    private void publishProgress(int percent, String fileName) {
        main.post(() -> {
            for (Listener listener : listeners) listener.onProgress(percent, fileName);
        });
    }

    private void publishAudioLevel(float level) {
        if (listeners.isEmpty()) return;
        main.post(() -> {
            for (Listener listener : listeners) listener.onAudioLevel(level);
        });
    }

    void reportMicrophoneUnavailable() {
        fail(Failure.MIC_UNAVAILABLE);
    }

    private void fail(Failure failure) {
        app.meedow.stt.ErrorLog.record(context,failure);
        Listener destination = owner;
        if (!recording) owner = null;
        main.post(() -> {
            if (destination != null) { destination.onFailure(failure); return; }
            for (Listener listener : listeners) listener.onFailure(failure);
        });
    }
}
