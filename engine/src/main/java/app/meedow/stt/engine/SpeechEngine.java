package app.meedow.stt.engine;

import android.content.Context;
import android.content.res.AssetManager;
import android.os.SystemClock;
import android.util.AtomicFile;
import com.k2fsa.sherpa.onnx.*;
import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Owns the native models. Call every method on the same background worker. */
public final class SpeechEngine implements AutoCloseable {
    public static final int SAMPLE_RATE = 16000;
    private static final int VAD_FRAME_SAMPLES = 512;

    public enum Backend { AUTO, PERFORMANCE, CPU }

    public enum VadEngine { SILERO, TEN }

    public enum Denoiser { OFF, GTCRN, DPDFNET }

    public static boolean supportsHexagon() {
        return BuildConfig.QNN_BUNDLED && QnnWhisper.supported();
    }

    public enum Language { AUTO, EN, ZH_TW }

    public static final class Transcript {
        public final String raw;
        public final String clean;

        private Transcript(String raw, String clean) {
            this.raw = raw;
            this.clean = clean;
        }
    }

    private final AssetManager modelAssets;
    private final ModelRepository modelRepository;
    private final OfflineRecognizerConfig cpuConfig;
    private OfflineRecognizer recognizer;
    private final Backend backend;
    private boolean qnnActive;
    private String cpuProvider = "CPU";
    private long lastDecodeMillis = -1;
    private final Vad vad;
    private VadEngine activeVad = VadEngine.SILERO;
    private OfflineSpeechDenoiser denoiser;
    private Denoiser activeDenoiser = Denoiser.OFF;
    private volatile int thermalLevel;
    private SpeakerEmbeddingExtractor speaker;
    private final AtomicFile voiceprint;
    private Language language;
    private TranscriptPolisher polisher;
    private float[] retryAudio;
    private boolean retain;
    public void allowRetry(boolean allowed) { retain = allowed; }
    public boolean hasRetry() { return retryAudio != null; }
    public void clearRetry() {
        retain = false;
        if (retryAudio != null) Arrays.fill(retryAudio, 0f);
        retryAudio = null;
    }
    public String retry() {
        if (retryAudio == null || recording) return "";
        try {
            // Vary the leading silence without altering the speaker or script.
            float[] padded = new float[retryAudio.length + SAMPLE_RATE / 4];
            System.arraycopy(retryAudio,0,padded,SAMPLE_RATE / 4,retryAudio.length);
            return format(decode(padded,true));
        } finally { clearRetry(); }
    }
    private String script = "tw", candidate = "", previousDraft = "";
    private boolean literal, smart;
    private DictationRules rules = new DictationRules("");

    public void setThermalLevel(int thermal) {
        this.thermalLevel = thermal;
    }

    public String activeVadLabel() {
        return activeVad == VadEngine.TEN ? "TEN-VAD" : "Silero";
    }

    public String activeDenoiserLabel() {
        if (activeDenoiser == Denoiser.GTCRN) return "GTCRN";
        if (activeDenoiser == Denoiser.DPDFNET) return "DPDFNet";
        return "Off";
    }

    public void configure(boolean simplified, boolean literal, boolean keepCase,
                          boolean keepPunctuation, boolean smart, String pairs) {
        script = simplified ? "cn" : "tw";
        this.literal = literal;
        this.smart = smart;
        polisher.keepCase = keepCase;
        polisher.keepPunctuation = keepPunctuation;
        rules = new DictationRules(pairs);
    }

    private String format(String text) {
        return literal ? text : rules.apply(polisher.polish(text), smart);
    }

    public String takeCandidate() {
        String value = candidate;
        candidate = "";
        return value;
    }

    public float[] meetingVoice(float[] samples) throws IOException {
        speaker();
        return embedding(samples);
    }

    private final StringBuilder raw = new StringBuilder();
    private Transcript lastSnapshot;
    private final LiveWindow live = new LiveWindow();
    private final float[] frame = new float[VAD_FRAME_SAMPLES];
    private final float[] dcState = new float[2];
    private float[] enrolled;
    private boolean voiceprintRequired;
    private boolean continuous;
    private boolean recording;
    private boolean closed;

    public SpeechEngine(Context context, boolean autoEmoji, List<String> lexicon) throws IOException {
        this(context, Language.AUTO, autoEmoji, lexicon, null);
    }

    public SpeechEngine(Context context, Language language, boolean autoEmoji,
                        List<String> lexicon) throws IOException {
        this(context, language, autoEmoji, lexicon, null);
    }

    public SpeechEngine(Context context, Language language, boolean autoEmoji,
                        List<String> lexicon, ModelRepository.ProgressListener progressListener)
            throws IOException {
        this(context, language, autoEmoji, lexicon, Backend.AUTO, progressListener);
    }

    public SpeechEngine(Context context, Language language, boolean autoEmoji,
                        List<String> lexicon, Backend backend,
                        ModelRepository.ProgressListener progressListener) throws IOException {
        this(context, language, autoEmoji, lexicon, backend, false, progressListener);
    }

    public SpeechEngine(Context context, Language language, boolean autoEmoji,
                        List<String> lexicon, Backend backend, boolean whisperMode,
                        ModelRepository.ProgressListener progressListener) throws IOException {
        this(context, language, autoEmoji, lexicon, backend, whisperMode,
                VadEngine.SILERO, Denoiser.OFF, progressListener);
    }

    public SpeechEngine(Context context, Language language, boolean autoEmoji,
                        List<String> lexicon, Backend backend, boolean whisperMode,
                        VadEngine vadEngine, Denoiser denoiserMode,
                        ModelRepository.ProgressListener progressListener) throws IOException {
        this.backend = backend;
        this.language = language == null ? Language.AUTO : language;
        polisher = new TranscriptPolisher(this.language, autoEmoji, lexicon, true);
        voiceprint = new AtomicFile(new File(context.getNoBackupFilesDir(), "voiceprint-v1"));
        modelRepository = new ModelRepository(context);

        ModelRepository.ResolvedCoreModels models =
                modelRepository.ensureCoreModels(progressListener);
        modelAssets = models.assets;

        // Keep the base recognizer in multilingual auto mode so every stream can apply
        // either strict EN+Mandarin language_candidates ("en,zh") or a locked single
        // language ("en" / "zh") without reloading the ONNX weights.
        cpuConfig = recognizerConfig(models, null);

        vad = openVad(models, whisperMode, vadEngine == null ? VadEngine.SILERO : vadEngine, progressListener);
        denoiser = openDenoiser(denoiserMode == null ? Denoiser.OFF : denoiserMode, progressListener);
        try {
            recognizer = openRecognizer(context, models);
        } catch (RuntimeException | LinkageError failure) {
            if (denoiser != null) {
                denoiser.release();
                denoiser = null;
            }
            vad.release();
            throw failure;
        }
    }

    private Vad openVad(ModelRepository.ResolvedCoreModels models, boolean whisperMode,
                        VadEngine requested, ModelRepository.ProgressListener progressListener) {
        if (requested == VadEngine.TEN) {
            try {
                ModelRepository.ResolvedModel resolved = modelRepository.ensureTenVadModel(progressListener);
                SileroVadModelConfig emptySilero = new SileroVadModelConfig();
                emptySilero.setModel("");
                TenVadModelConfig ten = new TenVadModelConfig();
                ten.setModel(resolved.path);
                ten.setThreshold(whisperMode ? 0.35f : 0.50f);
                ten.setMinSilenceDuration(0.30f);
                ten.setMinSpeechDuration(0.25f);
                ten.setWindowSize(256);
                ten.setMaxSpeechDuration(18f);
                VadModelConfig tenConfig = new VadModelConfig();
                tenConfig.setSileroVadModelConfig(emptySilero);
                tenConfig.setTenVadModelConfig(ten);
                tenConfig.setSampleRate(SAMPLE_RATE);
                tenConfig.setNumThreads(1);
                tenConfig.setProvider("cpu");
                Vad instance = new Vad(resolved.assets, tenConfig);
                activeVad = VadEngine.TEN;
                return instance;
            } catch (IOException | RuntimeException | LinkageError fallback) {
                activeVad = VadEngine.SILERO;
            }
        }
        SileroVadModelConfig silero = new SileroVadModelConfig();
        silero.setModel(models.vadPath);
        silero.setThreshold(whisperMode ? 0.32f : 0.45f);
        silero.setMinSilenceDuration(0.38f);
        silero.setMinSpeechDuration(0.30f);
        silero.setWindowSize(VAD_FRAME_SAMPLES);
        silero.setMaxSpeechDuration(18f);
        VadModelConfig segmentation = new VadModelConfig();
        segmentation.setSileroVadModelConfig(silero);
        segmentation.setSampleRate(SAMPLE_RATE);
        segmentation.setNumThreads(1);
        segmentation.setProvider("cpu");
        activeVad = VadEngine.SILERO;
        return new Vad(modelAssets, segmentation);
    }

    private OfflineSpeechDenoiser openDenoiser(Denoiser requested,
                                               ModelRepository.ProgressListener progressListener) {
        if (requested == Denoiser.OFF) {
            activeDenoiser = Denoiser.OFF;
            return null;
        }
        try {
            ModelRepository.ResolvedModel resolved =
                    modelRepository.ensureDenoiserModel(requested, progressListener);
            if (resolved == null) {
                activeDenoiser = Denoiser.OFF;
                return null;
            }
            OfflineSpeechDenoiserModelConfig modelConfig = new OfflineSpeechDenoiserModelConfig();
            if (requested == Denoiser.GTCRN) {
                modelConfig.setGtcrn(new OfflineSpeechDenoiserGtcrnModelConfig(resolved.path));
            } else {
                modelConfig.setDpdfnet(new OfflineSpeechDenoiserDpdfNetModelConfig(resolved.path, 12.0f));
            }
            modelConfig.setNumThreads(2);
            modelConfig.setProvider("cpu");
            OfflineSpeechDenoiserConfig config = new OfflineSpeechDenoiserConfig(modelConfig);
            OfflineSpeechDenoiser instance = new OfflineSpeechDenoiser(resolved.assets, config);
            activeDenoiser = requested;
            return instance;
        } catch (IOException | RuntimeException | LinkageError fallback) {
            activeDenoiser = Denoiser.OFF;
            return null;
        }
    }

    private float[] enhance(float[] samples, boolean preview) {
        if (denoiser == null || samples == null || samples.length < AudioPreprocessor.MIN_DECODE_SAMPLES
                || thermalLevel >= 3 || (preview && activeDenoiser == Denoiser.DPDFNET)) {
            return samples;
        }
        try {
            DenoisedAudio out = denoiser.run(samples, SAMPLE_RATE);
            float[] clean = out == null ? null : out.getSamples();
            return clean != null && clean.length >= AudioPreprocessor.MIN_DECODE_SAMPLES ? clean : samples;
        } catch (RuntimeException | LinkageError fallback) {
            return samples;
        }
    }

    /**
     * Updates dictation language restriction, auto-emoji, and custom lexicon in place without
     * reloading the ONNX weights. Call on the engine worker thread while not recording.
     */
    public void updateOptions(Language nextLanguage, boolean autoEmoji, List<String> lexicon) {
        requireOpen();
        if (recording) throw new IllegalStateException("Cannot update options while recording");
        this.language = nextLanguage == null ? Language.AUTO : nextLanguage;
        this.polisher = new TranscriptPolisher(this.language, autoEmoji, lexicon, true);
    }

    public Language language() {
        return language;
    }

    private static OfflineRecognizerConfig recognizerConfig(
            ModelRepository.ResolvedCoreModels models, QnnWhisper qnn) {
        OfflineWhisperModelConfig whisper = new OfflineWhisperModelConfig();
        whisper.setLanguage("");
        whisper.setTask("transcribe");
        whisper.setTailPaddings(300);
        whisper.setEnableTokenTimestamps(false);
        whisper.setEnableSegmentTimestamps(false);

        OfflineModelConfig model = new OfflineModelConfig();
        model.setWhisper(whisper);
        model.setNumThreads(AudioPreprocessor.optimalInferenceThreads(
                Runtime.getRuntime().availableProcessors()));
        if (qnn == null) {
            whisper.setEncoder(models.encoderPath);
            whisper.setDecoder(models.decoderPath);
            model.setTokens(models.tokensPath);
            model.setProvider("cpu");
        } else {
            whisper.setQnnConfig(qnn.config);
            model.setTokens(qnn.tokens);
            model.setProvider("qnn");
        }
        OfflineRecognizerConfig config = new OfflineRecognizerConfig();
        config.setModelConfig(model);
        config.setDecodingMethod("greedy_search");
        return config;
    }

    private OfflineRecognizer openRecognizer(
            Context context, ModelRepository.ResolvedCoreModels models) {
        if (!BuildConfig.QNN_BUNDLED || backend == Backend.CPU) {
            return new OfflineRecognizer(modelAssets, cpuConfig);
        }
        if (!QnnWhisper.supported()) {
            cpuProvider = "CPU (requires SM8650)";
            return new OfflineRecognizer(modelAssets, cpuConfig);
        }
        OfflineRecognizer accelerated = null;
        try {
            QnnWhisper qnn = QnnWhisper.prepare(context, backend == Backend.PERFORMANCE);
            accelerated = new OfflineRecognizer(null, recognizerConfig(models, qnn));
            accelerated.createStream().release();
            qnnActive = true;
            return accelerated;
        } catch (IOException | RuntimeException | LinkageError failure) {
            if (accelerated != null) accelerated.release();
            cpuProvider = "CPU (QNN initialization failed)";
            return new OfflineRecognizer(modelAssets, cpuConfig);
        }
    }

    public String effectiveProvider() {
        if (!qnnActive) return cpuProvider;
        if (lastDecodeMillis < 0) return "QNN (Hexagon ready)";
        return backend == Backend.PERFORMANCE ? "QNN (Hexagon · performance)" : "QNN (Hexagon)";
    }

    /** Milliseconds for the last successfully decoded VAD segment, or -1 before a decode. */
    public long lastDecodeMillis() {
        return lastDecodeMillis;
    }

    public boolean isEnrolled() {
        requireOpen();
        if (enrolled != null) return true;
        try {
            enrolled = loadEnrollment();
            return enrolled != null;
        } catch (IOException | RuntimeException | LinkageError failure) {
            // An unreadable or invalid voiceprint cannot authorize gated recording.
            return false;
        }
    }

    private SpeakerEmbeddingExtractor speaker() throws IOException {
        if (speaker == null) {
            ModelRepository.ResolvedModel resolved = modelRepository.ensureSpeakerModel(null);
            SpeakerEmbeddingExtractorConfig config = new SpeakerEmbeddingExtractorConfig(
                    resolved.path, 2, false, "cpu");
            speaker = new SpeakerEmbeddingExtractor(resolved.assets, config);
        }
        return speaker;
    }

    /** Enrollment samples are mono PCM captured locally during enrollment. */
    public void enroll(List<float[]> samples) throws IOException {
        requireOpen();
        if (recording || samples.size() < 3) {
            throw new IllegalStateException("Enrollment requires three separate samples");
        }
        float[] mean = new float[speaker().dim()];
        for (float[] sample : samples) {
            if (sample.length < 2 * SAMPLE_RATE || sample.length > 15 * SAMPLE_RATE) {
                throw new IllegalArgumentException("Record two to fifteen seconds per sample");
            }
            vad.reset();
            // Silero identifies segment transitions per call, so feed a frame at a time.
            for (int offset = 0; offset < sample.length; offset += VAD_FRAME_SAMPLES) {
                int end = Math.min(offset + VAD_FRAME_SAMPLES, sample.length);
                vad.acceptWaveform(Arrays.copyOfRange(sample, offset, end));
            }
            vad.flush();
            List<float[]> spokenSegments = new ArrayList<>();
            int spokenSamples = 0;
            while (!vad.empty()) {
                float[] segment = vad.front().getSamples();
                vad.pop();
                spokenSegments.add(segment);
                spokenSamples += segment.length;
            }
            vad.reset();
            if (spokenSamples < SAMPLE_RATE) {
                throw new IllegalArgumentException("Record at least a second of speech");
            }
            float[] speech = new float[spokenSamples];
            int copied = 0;
            for (float[] segment : spokenSegments) {
                System.arraycopy(segment, 0, speech, copied, segment.length);
                copied += segment.length;
            }
            float[] embedding = embedding(speech);
            if (embedding == null) throw new IllegalArgumentException("Record a clearer speech sample");
            for (int i = 0; i < mean.length; i++) mean[i] += embedding[i];
        }
        if (!normalize(mean)) throw new IllegalArgumentException("Invalid voiceprint");
        FileOutputStream file = voiceprint.startWrite();
        try {
            DataOutputStream output = new DataOutputStream(file);
            for (float value : mean) output.writeFloat(value);
            output.flush();
            voiceprint.finishWrite(file);
        } catch (IOException | RuntimeException failure) {
            voiceprint.failWrite(file);
            throw failure;
        }
        enrolled = mean;
    }

    public void start() {
        start(true, false);
    }

    public void start(boolean requireVoiceprint) {
        start(requireVoiceprint, false);
    }

    /**
     * Starts a recognition session. When {@code continuous} is true, each completed VAD
     * utterance is returned and flushed from the internal buffer immediately so recognition
     * can stay active indefinitely without pressing stop/start repeatedly.
     */
    public void start(boolean requireVoiceprint, boolean continuous) {
        clearRetry();
        candidate = previousDraft = "";
        requireOpen();
        if (recording) throw new IllegalStateException("Engine is already recording");
        if (requireVoiceprint && !isEnrolled()) {
            throw new IllegalStateException("Voiceprint required");
        }
        voiceprintRequired = requireVoiceprint;
        this.continuous = continuous;
        vad.reset();
        raw.setLength(0);
        dcState[0] = 0f;
        dcState[1] = 0f;
        recording = true;
    }

    /** Returns a snapshot whenever VAD completes one or more accepted speech segments. */
    public Transcript acceptPcm(short[] pcm, int count) {
        requireRecording();
        if (count < 0 || count > pcm.length) throw new IllegalArgumentException("Invalid PCM length");
        if (count == 0) return null;
        float[] audio = count == frame.length ? frame : new float[count];
        AudioPreprocessor.pcm16ToFloat(pcm, count, dcState, audio);
        vad.acceptWaveform(audio);
        if (!vad.empty()) { previousDraft = ""; live.reset(); }
        else live.add(audio);
        if (!drain()) return null;
        Transcript current = snapshot();
        if (continuous) {
            raw.setLength(0);
        } else {
            lastSnapshot = current;
        }
        return current;
    }

    /** No history, insertion or final transcript mutation for tentative text. */
    public Transcript preview(boolean caughtUp) {
        requireRecording();
        float[] samples = live.take(vad.isSpeechDetected(), caughtUp);
        if (samples == null) return null;
        samples = enhance(samples, true);
        float[] conditioned = AudioPreprocessor.prepareSegmentForDecode(samples);
        if (conditioned == null) return null;
        if (voiceprintRequired) {
            float[] candidate = embedding(conditioned);
            if (candidate == null || similarity(enrolled, candidate) < 0.65) return null;
        }
        float[] padded = AudioPreprocessor.padShortSegment(conditioned, SAMPLE_RATE);
        long started = SystemClock.elapsedRealtime();
        try {
            String draft = decode(padded, true);
            String stable = DictationRules.agreement(previousDraft, draft);
            previousDraft = draft;
            if (!stable.isEmpty()) draft = stable;
            if (draft.isEmpty()) return null;
            String text = raw.length() == 0 ? draft : raw.toString() + "\n" + draft;
            return new Transcript(text, format(text));
        } catch (RuntimeException | LinkageError unavailable) {
            // Speculative failure must never switch providers or discard the final audio.
            return null;
        } finally {
            live.decoded(SystemClock.elapsedRealtime() - started);
        }
    }

    public Transcript finish() {
        requireRecording();
        try {
            vad.flush();
            // A pause before release often means the final segment was already polished.
            if (!drain() && lastSnapshot != null) return lastSnapshot;
            return snapshot();
        } finally {
            cancel();
        }
    }

    /** Release session state without decoding a cancelled utterance. */
    public void cancel() {
        requireRecording();
        recording = false;
        live.reset();
        lastSnapshot = null;
        Arrays.fill(frame, 0f);
        continuous = false;
        raw.setLength(0);
        dcState[0] = 0f;
        dcState[1] = 0f;
        vad.reset();
    }

    private boolean drain() {
        int before = raw.length();
        while (!vad.empty()) {
            float[] samples = vad.front().getSamples();
            vad.pop();
            samples = enhance(samples, false);
            float[] conditioned = AudioPreprocessor.prepareSegmentForDecode(samples);
            if (conditioned == null) continue;
            if (voiceprintRequired) {
                float[] candidate = embedding(conditioned);

                if (candidate == null || similarity(enrolled, candidate) < 0.65) continue;
            }

            if (retain) {
                if (retryAudio != null) Arrays.fill(retryAudio, 0f);
                retryAudio = conditioned.length <= 15 * SAMPLE_RATE ? conditioned.clone() : null;
            }
            String text = recognize(AudioPreprocessor.padShortSegment(conditioned, SAMPLE_RATE));
            if (!text.isEmpty()) {
                if (raw.length() != 0) raw.append('\n');
                raw.append(text);
            }
        }
        return before != raw.length();
    }

    private String recognize(float[] samples) {
        try {
            return decode(samples, false);
        } catch (RuntimeException | LinkageError failure) {
            if (!qnnActive) throw failure;
            // Free both hardware contexts before allocating the CPU fallback.
            qnnActive = false;
            cpuProvider = "CPU (QNN decode fallback)";
            recognizer.release();
            recognizer = new OfflineRecognizer(modelAssets, cpuConfig);
            return decode(samples, false);
        }
    }

    private String decode(float[] samples, boolean preview) {
        OfflineStream stream = recognizer.createStream();
        try {
            long started = SystemClock.elapsedRealtime();
            stream.setOption("chinese_script", script);
            stream.setOption(
                    RecognitionPolicy.streamOptionKey(language),
                    RecognitionPolicy.streamOptionValue(language));
            stream.acceptWaveform(samples, SAMPLE_RATE);
            recognizer.decode(stream);
            OfflineRecognizerResult result = recognizer.getResult(stream);
            if (result == null) {
                lastDecodeMillis = SystemClock.elapsedRealtime() - started;
                return "";
            }
            String text = RecognitionPolicy.sanitizeDecodedSegment(
                    result.getText(), result.getLang(), language);
            if (!preview && text.isEmpty()) {
                candidate = RecognitionPolicy.reviewCandidate(result.getText(), result.getLang(), language);
            }
            lastDecodeMillis = SystemClock.elapsedRealtime() - started;
            return text;
        } finally {
            stream.release();
        }
    }

    private Transcript snapshot() {
        String text = raw.toString();
        return new Transcript(text, format(text));
    }

    private float[] embedding(float[] speech) {
        if (speech.length < SAMPLE_RATE) return null;
        OnlineStream stream = speaker.createStream();
        try {
            stream.acceptWaveform(speech, SAMPLE_RATE);
            stream.inputFinished();
            if (!speaker.isReady(stream)) return null;
            float[] value = speaker.compute(stream);
            return value.length == speaker.dim() && normalize(value) ? value : null;
        } finally {
            stream.release();
        }
    }

    private float[] loadEnrollment() throws IOException {
        try (DataInputStream input = new DataInputStream(voiceprint.openRead())) {
            float[] value = new float[speaker().dim()];
            for (int i = 0; i < value.length; i++) value[i] = input.readFloat();
            if (input.read() != -1 || !normalize(value)) throw new IOException("Invalid voiceprint");
            return value;
        } catch (FileNotFoundException missing) {
            return null;
        }
    }

    private static boolean normalize(float[] value) {
        double norm = Math.sqrt(similarity(value, value));
        if (!Double.isFinite(norm) || norm < 1e-8) return false;
        for (int i = 0; i < value.length; i++) value[i] /= (float) norm;
        return true;
    }

    private static double similarity(float[] left, float[] right) {
        double sum = 0;
        for (int i = 0; i < left.length; i++) sum += (double) left[i] * right[i];
        return sum;
    }

    private void requireOpen() {
        if (closed) throw new IllegalStateException("Engine closed");
    }

    private void requireRecording() {
        requireOpen();
        if (!recording) throw new IllegalStateException("No active recording");
    }

    @Override public void close() {
        clearRetry();
        if (closed) return;
        closed = true;
        raw.setLength(0);
        recognizer.release();
        vad.release();
        if (denoiser != null) denoiser.release();
        if (speaker != null) speaker.release();
    }

    static boolean verifyStream(InputStream input, OutputStream output, String expected)
            throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[65536];
            int count;
            while ((count = input.read(buffer)) != -1) {
                digest.update(buffer, 0, count);
                if (output != null) output.write(buffer, 0, count);
            }
            StringBuilder hash = new StringBuilder(64);
            for (byte value : digest.digest()) {
                hash.append(Character.forDigit((value >>> 4) & 15, 16));
                hash.append(Character.forDigit(value & 15, 16));
            }
            return expected.contentEquals(hash);
        } catch (NoSuchAlgorithmException failure) {
            throw new AssertionError(failure);
        }
    }
}
