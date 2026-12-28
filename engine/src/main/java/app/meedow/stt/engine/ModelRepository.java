package app.meedow.stt.engine;

import android.content.Context;
import android.content.res.AssetManager;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Automatically downloads, SHA-256 verifies, and installs the pinned speech models directly
 * from HuggingFace (with verified fallback URLs) into private app storage so users do not
 * need to manually fetch or sideload model files.
 *
 * If models are already bundled in APK assets, they are used directly without any network
 * access. Once downloaded to private storage, subsequent launches skip downloading and verify
 * the cached install metadata immediately.
 */
public final class ModelRepository {
    private static final String WHISPER_HF_BASE =
            "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-turbo/resolve/"
            + "2ca6ff69fc878651b770880507669577ac41c2ff/";
    private static final String SPEAKER_HF_URL =
            "https://huggingface.co/csukuangfj/speaker-embedding-models/resolve/main/"
            + "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx";
    private static final String SHERPA_RELEASE_BASE =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/";

    public static final ModelSpec ENCODER = new ModelSpec(
            "turbo-encoder.int8.onnx",
            "models/turbo-encoder.int8.onnx",
            "b02dcdf54f348741e93fe732b67d933c8dcb6735655f710640143081db38878b",
            674_716_297L,
            Collections.singletonList(WHISPER_HF_BASE + "turbo-encoder.int8.onnx"));

    public static final ModelSpec DECODER = new ModelSpec(
            "turbo-decoder.int8.onnx",
            "models/turbo-decoder.int8.onnx",
            "20accd02388482eb3a46bd615631adfdc85e1eb2c7db9ea3f02a40ffe6b81547",
            361_080_764L,
            Collections.singletonList(WHISPER_HF_BASE + "turbo-decoder.int8.onnx"));

    public static final ModelSpec TOKENS = new ModelSpec(
            "turbo-tokens.txt",
            "models/turbo-tokens.txt",
            "b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126",
            816_730L,
            Collections.singletonList(WHISPER_HF_BASE + "turbo-tokens.txt"));

    public static final ModelSpec VAD = new ModelSpec(
            "silero_vad.onnx",
            "models/silero_vad.onnx",
            "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6",
            643_854L,
            Collections.singletonList(SHERPA_RELEASE_BASE + "asr-models/silero_vad.onnx"));

    public static final ModelSpec SPEAKER = new ModelSpec(
            "speaker.onnx",
            "models/speaker.onnx",
            "53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b",
            28_281_165L,
            Arrays.asList(
                    SPEAKER_HF_URL,
                    SHERPA_RELEASE_BASE
                            + "speaker-recongition-models/"
                            + "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx"));

    public static final ModelSpec TEN_VAD = new ModelSpec(
            "ten-vad.onnx",
            "models/ten-vad.onnx",
            "718cb7eef47e3cf5ddbe7e967a7503f46b8b469c0706872f494dfa921b486206",
            332_211L,
            Collections.singletonList(SHERPA_RELEASE_BASE + "asr-models/ten-vad.onnx"));

    public static final ModelSpec DENOISER_GTCRN = new ModelSpec(
            "gtcrn_simple.onnx",
            "models/gtcrn_simple.onnx",
            "e77603ac0c23dac3227dd2d7135b3a585cbee2679048aecfa886657d3ae1b534",
            535_638L,
            Collections.singletonList(SHERPA_RELEASE_BASE + "speech-enhancement-models/gtcrn_simple.onnx"));

    public static final ModelSpec DENOISER_DPDFNET = new ModelSpec(
            "dpdfnet_baseline.onnx",
            "models/dpdfnet_baseline.onnx",
            "debaf0e8893479fca91b8b4c1eae8db195aa8980ccc9012f5809fde2b738151a",
            8_791_035L,
            Collections.singletonList(SHERPA_RELEASE_BASE + "speech-enhancement-models/dpdfnet_baseline.onnx"));

    public static final List<ModelSpec> CORE_MODELS = Collections.unmodifiableList(
            Arrays.asList(TOKENS, VAD, ENCODER, DECODER));

    private static final int CONNECT_TIMEOUT_MS = 20_000;
    private static final int READ_TIMEOUT_MS = 60_000;
    private static final int MAX_REDIRECTS = 8;
    private static final int MAX_RETRIES = 3;
    private static final int BUFFER_BYTES = 65_536;

    public static final class ModelSpec {
        public final String fileName;
        public final String assetPath;
        public final String sha256;
        public final long expectedBytes;
        public final List<String> urls;

        public ModelSpec(String fileName, String assetPath, String sha256,
                         long expectedBytes, List<String> urls) {
            this.fileName = fileName;
            this.assetPath = assetPath;
            this.sha256 = sha256.toLowerCase(Locale.ROOT);
            this.expectedBytes = expectedBytes;
            this.urls = Collections.unmodifiableList(urls);
        }
    }

    public interface ProgressListener {
        /** Called as models are downloaded and verified. {@code overallPercent} is 0..100. */
        void onProgress(int overallPercent, String currentFileName, long downloadedBytes, long totalBytes);
    }

    public static final class ResolvedCoreModels {
        public final AssetManager assets;
        public final String encoderPath;
        public final String decoderPath;
        public final String tokensPath;
        public final String vadPath;

        ResolvedCoreModels(AssetManager assets, String encoderPath, String decoderPath,
                           String tokensPath, String vadPath) {
            this.assets = assets;
            this.encoderPath = encoderPath;
            this.decoderPath = decoderPath;
            this.tokensPath = tokensPath;
            this.vadPath = vadPath;
        }
    }

    public static final class ResolvedModel {
        public final AssetManager assets;
        public final String path;

        ResolvedModel(AssetManager assets, String path) {
            this.assets = assets;
            this.path = path;
        }
    }

    /** Pluggable HTTPS transport so download, resume, retry, and verification logic is unit-testable. */
    interface Transport {
        Response open(String url, long rangeStart) throws IOException;
    }

    static final class Response implements AutoCloseable {
        final int statusCode;
        final long contentLength;
        final boolean partialContent;
        final InputStream body;

        Response(int statusCode, long contentLength, boolean partialContent, InputStream body) {
            this.statusCode = statusCode;
            this.contentLength = contentLength;
            this.partialContent = partialContent;
            this.body = body;
        }

        @Override
        public void close() throws IOException {
            if (body != null) body.close();
        }
    }

    private final File storageDir;
    private final AssetManager assets;
    private final Transport transport;
    private final long retryBaseDelayMs;

    public ModelRepository(Context context) {
        this(new File(context.getNoBackupFilesDir(), "models"),
                context.getAssets(),
                new HttpsTransport(),
                500L);
    }

    ModelRepository(File storageDir, AssetManager assets, Transport transport, long retryBaseDelayMs) {
        this.storageDir = storageDir;
        this.assets = assets;
        this.transport = transport;
        this.retryBaseDelayMs = Math.max(0L, retryBaseDelayMs);
    }

    /** True when all four core speech models are already present locally (bundled or downloaded). */
    public boolean areCoreModelsReady() {
        if (allBundledInAssets(CORE_MODELS)) return true;
        for (ModelSpec spec : CORE_MODELS) {
            if (!isInstalledLocally(spec)) return false;
        }
        return true;
    }

    /**
     * Ensures the 4 core models (tokens, Silero VAD, Whisper Small encoder & decoder) are
     * verified and ready. Automatically downloads missing models from HuggingFace if not
     * bundled in APK assets.
     */
    public ResolvedCoreModels ensureCoreModels(ProgressListener listener) throws IOException {
        if (allBundledInAssets(CORE_MODELS)) {
            verifyAsset(ENCODER);
            verifyAsset(DECODER);
            verifyAsset(TOKENS);
            verifyAsset(VAD);
            return new ResolvedCoreModels(
                    assets,
                    ENCODER.assetPath,
                    DECODER.assetPath,
                    TOKENS.assetPath,
                    VAD.assetPath);
        }

        ensureDirectory();
        long totalBytes = 0;
        long completedBytes = 0;
        for (ModelSpec spec : CORE_MODELS) {
            totalBytes += Math.max(0L, spec.expectedBytes);
            if (isInstalledLocally(spec)) {
                completedBytes += Math.max(0L, spec.expectedBytes);
            }
        }

        for (ModelSpec spec : CORE_MODELS) {
            if (isInstalledLocally(spec)) continue;
            final long baseCompleted = completedBytes;
            final long grandTotal = Math.max(1L, totalBytes);
            downloadAndInstall(spec, (fileDownloaded, fileTotal) -> {
                if (listener == null) return;
                long current = Math.min(grandTotal, baseCompleted + fileDownloaded);
                int percent = (int) Math.min(100L, Math.max(0L, (current * 100L) / grandTotal));
                listener.onProgress(percent, spec.fileName, current, grandTotal);
            });
            completedBytes += Math.max(0L, spec.expectedBytes);
        }

        if (listener != null) {
            listener.onProgress(100, "", totalBytes, totalBytes);
        }
        return new ResolvedCoreModels(
                null,
                targetFile(ENCODER).getAbsolutePath(),
                targetFile(DECODER).getAbsolutePath(),
                targetFile(TOKENS).getAbsolutePath(),
                targetFile(VAD).getAbsolutePath());
    }

    /**
     * Ensures the optional 3D-Speaker model is verified and installed, downloading directly
     * from HuggingFace automatically if absent.
     */
    public ResolvedModel ensureSpeakerModel(ProgressListener listener) throws IOException {
        return ensureModel(SPEAKER, listener);
    }

    public boolean isTenVadReady() {
        return isBundledInAssets(TEN_VAD) || isInstalledLocally(TEN_VAD);
    }

    public ResolvedModel ensureTenVadModel(ProgressListener listener) throws IOException {
        return ensureModel(TEN_VAD, listener);
    }

    public boolean isDenoiserReady(SpeechEngine.Denoiser denoiser) {
        ModelSpec spec = denoiserSpec(denoiser);
        return spec == null || isBundledInAssets(spec) || isInstalledLocally(spec);
    }

    public ResolvedModel ensureDenoiserModel(SpeechEngine.Denoiser denoiser,
                                             ProgressListener listener) throws IOException {
        ModelSpec spec = denoiserSpec(denoiser);
        if (spec == null) return null;
        return ensureModel(spec, listener);
    }

    static ModelSpec denoiserSpec(SpeechEngine.Denoiser denoiser) {
        if (denoiser == SpeechEngine.Denoiser.GTCRN) return DENOISER_GTCRN;
        if (denoiser == SpeechEngine.Denoiser.DPDFNET) return DENOISER_DPDFNET;
        return null;
    }

    ResolvedModel ensureModel(ModelSpec spec, ProgressListener listener) throws IOException {
        if (isBundledInAssets(spec)) {
            verifyAsset(spec);
            return new ResolvedModel(assets, spec.assetPath);
        }
        ensureDirectory();
        if (!isInstalledLocally(spec)) {
            final long total = Math.max(1L, spec.expectedBytes);
            downloadAndInstall(spec, (fileDownloaded, fileTotal) -> {
                if (listener == null) return;
                long denom = fileTotal > 0 ? fileTotal : total;
                int percent = (int) Math.min(100L, Math.max(0L, (fileDownloaded * 100L) / denom));
                listener.onProgress(percent, spec.fileName, fileDownloaded, denom);
            });
        }
        if (listener != null) {
            listener.onProgress(100, spec.fileName, spec.expectedBytes, spec.expectedBytes);
        }
        return new ResolvedModel(null, targetFile(spec).getAbsolutePath());
    }

    private interface FileProgress {
        void onBytes(long downloaded, long total);
    }

    private void downloadAndInstall(ModelSpec spec, FileProgress progress) throws IOException {
        File destination = targetFile(spec);
        File partFile = new File(storageDir, spec.fileName + ".part");
        IOException lastFailure = null;

        for (String url : spec.urls) {
            for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
                try {
                    fetchToPart(url, spec, partFile, progress);
                    String actualHash = sha256File(partFile);
                    if (!spec.sha256.equals(actualHash)) {
                        // Delete corrupt partial file so the next attempt starts clean.
                        deleteQuietly(partFile);
                        throw new IOException("SHA-256 mismatch for " + spec.fileName);
                    }
                    commitAtomically(partFile, destination);
                    writeVerifiedMarker(spec, destination.length());
                    return;
                } catch (IOException failure) {
                    lastFailure = failure;
                    if (attempt < MAX_RETRIES && retryBaseDelayMs > 0L) {
                        try {
                            Thread.sleep(retryBaseDelayMs * attempt);
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new IOException("Model download interrupted", interrupted);
                        }
                    }
                }
            }
        }
        throw lastFailure != null
                ? lastFailure
                : new IOException("Failed to download model: " + spec.fileName);
    }

    private void fetchToPart(String url, ModelSpec spec, File partFile, FileProgress progress)
            throws IOException {
        long existing = partFile.isFile() ? partFile.length() : 0L;
        if (spec.expectedBytes > 0 && existing > spec.expectedBytes) {
            deleteQuietly(partFile);
            existing = 0L;
        }
        if (spec.expectedBytes > 0 && existing == spec.expectedBytes) {
            if (progress != null) progress.onBytes(existing, spec.expectedBytes);
            return;
        }

        try (Response response = transport.open(url, existing)) {
            boolean append = existing > 0 && response.partialContent;
            long downloaded = append ? existing : 0L;
            long total = spec.expectedBytes > 0
                    ? spec.expectedBytes
                    : (response.contentLength > 0 ? downloaded + response.contentLength : -1L);
            if (progress != null) progress.onBytes(downloaded, total);

            try (InputStream input = new BufferedInputStream(response.body, BUFFER_BYTES);
                 OutputStream output = new FileOutputStream(partFile, append)) {
                byte[] buffer = new byte[BUFFER_BYTES];
                long lastReported = downloaded;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                    downloaded += count;
                    if (progress != null && downloaded - lastReported >= 131_072L) {
                        lastReported = downloaded;
                        progress.onBytes(downloaded, total);
                    }
                }
                output.flush();
                if (progress != null) progress.onBytes(downloaded, total);
            }
        }
    }

    private boolean isInstalledLocally(ModelSpec spec) {
        File file = targetFile(spec);
        if (!file.isFile() || file.length() <= 0) return false;
        File marker = markerFile(spec);
        if (!marker.isFile()) return false;
        String expectedMarker = spec.sha256 + ":" + file.length();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(marker), StandardCharsets.UTF_8))) {
            String line = reader.readLine();
            return expectedMarker.equals(line);
        } catch (IOException ignored) {
            return false;
        }
    }

    private void writeVerifiedMarker(ModelSpec spec, long size) throws IOException {
        File marker = markerFile(spec);
        String payload = spec.sha256 + ":" + size;
        try (FileOutputStream out = new FileOutputStream(marker, false)) {
            out.write(payload.getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
    }

    private boolean allBundledInAssets(List<ModelSpec> specs) {
        if (assets == null) return false;
        for (ModelSpec spec : specs) {
            if (!isBundledInAssets(spec)) return false;
        }
        return true;
    }

    private boolean isBundledInAssets(ModelSpec spec) {
        if (assets == null) return false;
        try (InputStream ignored = assets.open(spec.assetPath, AssetManager.ACCESS_STREAMING)) {
            return true;
        } catch (IOException missing) {
            return false;
        }
    }

    private void verifyAsset(ModelSpec spec) throws IOException {
        try (InputStream input = assets.open(spec.assetPath, AssetManager.ACCESS_STREAMING)) {
            if (!SpeechEngine.verifyStream(input, null, spec.sha256)) {
                throw new IOException("Model integrity check failed: " + spec.assetPath);
            }
        }
    }

    private void ensureDirectory() throws IOException {
        if (!storageDir.isDirectory() && !storageDir.mkdirs()) {
            throw new IOException("Unable to create model storage directory");
        }
    }

    private File targetFile(ModelSpec spec) {
        return new File(storageDir, spec.fileName);
    }

    private File markerFile(ModelSpec spec) {
        return new File(storageDir, spec.fileName + ".verified");
    }

    private static void commitAtomically(File partFile, File destination) throws IOException {
        if (destination.exists() && !destination.delete()) {
            throw new IOException("Could not replace existing model file: " + destination.getName());
        }
        if (!partFile.renameTo(destination)) {
            throw new IOException("Could not finalize model file: " + destination.getName());
        }
    }

    private static void deleteQuietly(File file) {
        if (file != null && file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    static String sha256File(File file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[BUFFER_BYTES];
            try (InputStream input = new FileInputStream(file)) {
                int count;
                while ((count = input.read(buffer)) != -1) {
                    digest.update(buffer, 0, count);
                }
            }
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest.digest()) {
                hex.append(Character.forDigit((b >>> 4) & 15, 16));
                hex.append(Character.forDigit(b & 15, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    /**
     * HTTPS-only transport that explicitly follows cross-host 301/302/303/307/308 redirects
     * (required for HuggingFace LFS/CDN endpoints) and supports HTTP Range resume.
     */
    static final class HttpsTransport implements Transport {
        @Override
        public Response open(String initialUrl, long rangeStart) throws IOException {
            String currentUrl = initialUrl;
            for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
                URI uri = URI.create(currentUrl);
                if (!"https".equalsIgnoreCase(uri.getScheme())) {
                    throw new IOException("Refusing non-HTTPS model URL: " + uri.getScheme());
                }
                HttpURLConnection connection = (HttpURLConnection) new URL(currentUrl).openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
                connection.setReadTimeout(READ_TIMEOUT_MS);
                connection.setRequestProperty("User-Agent", "MeedowSpeak/0.1.4");
                if (rangeStart > 0) {
                    connection.setRequestProperty("Range", "bytes=" + rangeStart + "-");
                }
                int status = connection.getResponseCode();
                if (status == HttpURLConnection.HTTP_MOVED_PERM
                        || status == HttpURLConnection.HTTP_MOVED_TEMP
                        || status == HttpURLConnection.HTTP_SEE_OTHER
                        || status == 307
                        || status == 308) {
                    String location = connection.getHeaderField("Location");
                    connection.disconnect();
                    if (location == null || location.trim().isEmpty()) {
                        throw new IOException("Redirect without Location header");
                    }
                    currentUrl = uri.resolve(location.trim()).toString();
                    continue;
                }
                if (status == HttpURLConnection.HTTP_OK || status == HttpURLConnection.HTTP_PARTIAL) {
                    long length = connection.getContentLengthLong();
                    boolean partial = status == HttpURLConnection.HTTP_PARTIAL;
                    return new Response(status, length, partial, connection.getInputStream());
                }
                connection.disconnect();
                throw new IOException("Model server returned HTTP " + status);
            }
            throw new IOException("Too many redirects while downloading model");
        }
    }
}
