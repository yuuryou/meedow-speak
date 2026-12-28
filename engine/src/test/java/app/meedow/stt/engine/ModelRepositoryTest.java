package app.meedow.stt.engine;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class ModelRepositoryTest {

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void downloadsVerifiesInstallsAndCachesWithoutRedownloading() throws Exception {
        byte[] payload = "whisper-model-binary-fixture-1234567890".getBytes(StandardCharsets.UTF_8);
        ModelRepository.ModelSpec spec = new ModelRepository.ModelSpec(
                "fixture.onnx",
                "models/fixture.onnx",
                sha256(payload),
                payload.length,
                Collections.singletonList("https://huggingface.co/example/fixture.onnx"));

        AtomicInteger requests = new AtomicInteger();
        ModelRepository repo = new ModelRepository(
                temp.newFolder("models"),
                null,
                (url, rangeStart) -> {
                    requests.incrementAndGet();
                    return new ModelRepository.Response(
                            200, payload.length, false, new ByteArrayInputStream(payload));
                },
                0L);

        List<Integer> percents = new ArrayList<>();
        ModelRepository.ResolvedModel first = repo.ensureModel(
                spec, (percent, file, downloaded, total) -> percents.add(percent));

        assertNull(first.assets);
        File installed = new File(first.path);
        assertTrue(installed.isFile());
        assertArrayEquals(payload, Files.readAllBytes(installed.toPath()));
        assertEquals(1, requests.get());
        assertEquals(Integer.valueOf(100), percents.get(percents.size() - 1));

        // Second call hits the verified cache without making another network request.
        ModelRepository.ResolvedModel second = repo.ensureModel(spec, null);
        assertEquals(first.path, second.path);
        assertEquals(1, requests.get());
    }

    @Test
    public void rejectsCorruptedPayloadAndCleansUpPartFile() throws Exception {
        byte[] expected = "good-model-bytes".getBytes(StandardCharsets.UTF_8);
        byte[] corrupted = "bad-corrupt-data".getBytes(StandardCharsets.UTF_8);
        ModelRepository.ModelSpec spec = new ModelRepository.ModelSpec(
                "corrupt.onnx",
                "models/corrupt.onnx",
                sha256(expected),
                expected.length,
                Collections.singletonList("https://huggingface.co/example/corrupt.onnx"));

        File storageDir = temp.newFolder("models-corrupt");
        ModelRepository repo = new ModelRepository(
                storageDir,
                null,
                (url, rangeStart) -> new ModelRepository.Response(
                        200, corrupted.length, false, new ByteArrayInputStream(corrupted)),
                0L);

        try {
            repo.ensureModel(spec, null);
            fail("Expected SHA-256 verification failure");
        } catch (IOException expectedFailure) {
            assertTrue(expectedFailure.getMessage().contains("SHA-256"));
        }
        assertFalse(new File(storageDir, "corrupt.onnx").exists());
        assertFalse(new File(storageDir, "corrupt.onnx.part").exists());
        assertFalse(new File(storageDir, "corrupt.onnx.verified").exists());
    }

    @Test
    public void fallsBackToSecondaryUrlWhenPrimaryFails() throws Exception {
        byte[] payload = "speaker-model-payload".getBytes(StandardCharsets.UTF_8);
        String primary = "https://huggingface.co/example/primary.onnx";
        String fallback = "https://github.com/example/fallback.onnx";
        ModelRepository.ModelSpec spec = new ModelRepository.ModelSpec(
                "speaker.onnx",
                "models/speaker.onnx",
                sha256(payload),
                payload.length,
                Arrays.asList(primary, fallback));

        List<String> tried = new ArrayList<>();
        ModelRepository repo = new ModelRepository(
                temp.newFolder("models-fallback"),
                null,
                (url, rangeStart) -> {
                    tried.add(url);
                    if (primary.equals(url)) {
                        throw new IOException("Simulated HuggingFace outage");
                    }
                    return new ModelRepository.Response(
                            200, payload.length, false, new ByteArrayInputStream(payload));
                },
                0L);

        ModelRepository.ResolvedModel resolved = repo.ensureModel(spec, null);
        assertArrayEquals(payload, Files.readAllBytes(new File(resolved.path).toPath()));
        assertTrue(tried.contains(primary));
        assertTrue(tried.contains(fallback));
    }

    @Test
    public void resumesInterruptedDownloadUsingRangeOffset() throws Exception {
        byte[] payload = "0123456789abcdefghijklmnopqrstuvwxyz".getBytes(StandardCharsets.UTF_8);
        int split = 12;
        ModelRepository.ModelSpec spec = new ModelRepository.ModelSpec(
                "resume.onnx",
                "models/resume.onnx",
                sha256(payload),
                payload.length,
                Collections.singletonList("https://huggingface.co/example/resume.onnx"));

        File storageDir = temp.newFolder("models-resume");
        File partFile = new File(storageDir, "resume.onnx.part");
        try (FileOutputStream out = new FileOutputStream(partFile)) {
            out.write(payload, 0, split);
        }

        List<Long> requestedRanges = new ArrayList<>();
        ModelRepository repo = new ModelRepository(
                storageDir,
                null,
                (url, rangeStart) -> {
                    requestedRanges.add(rangeStart);
                    byte[] remainder = Arrays.copyOfRange(payload, (int) rangeStart, payload.length);
                    return new ModelRepository.Response(
                            206, remainder.length, true, new ByteArrayInputStream(remainder));
                },
                0L);

        ModelRepository.ResolvedModel resolved = repo.ensureModel(spec, null);
        assertEquals(Collections.singletonList((long) split), requestedRanges);
        assertArrayEquals(payload, Files.readAllBytes(new File(resolved.path).toPath()));
    }

    @Test
    public void httpsTransportRefusesCleartextHttpUrls() {
        ModelRepository.HttpsTransport transport = new ModelRepository.HttpsTransport();
        try {
            transport.open("http://huggingface.co/example/model.onnx", 0L);
            fail("Expected cleartext HTTP URL to be rejected");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("non-HTTPS"));
        }
    }

    @Test
    public void pinnedCatalogSpecsUseHttpsAndValidSha256() {
        List<ModelRepository.ModelSpec> all = new ArrayList<>(ModelRepository.CORE_MODELS);
        all.add(ModelRepository.SPEAKER);
        all.add(ModelRepository.TEN_VAD);
        all.add(ModelRepository.DENOISER_GTCRN);
        all.add(ModelRepository.DENOISER_DPDFNET);
        for (ModelRepository.ModelSpec spec : all) {
            assertEquals("SHA-256 length for " + spec.fileName, 64, spec.sha256.length());
            assertTrue("SHA-256 hex for " + spec.fileName, spec.sha256.matches("[0-9a-f]{64}"));
            assertTrue("Expected bytes for " + spec.fileName, spec.expectedBytes > 0L);
            assertFalse("URLs present for " + spec.fileName, spec.urls.isEmpty());
            for (String url : spec.urls) {
                assertTrue("HTTPS required for " + url, url.startsWith("https://"));
            }
        }
        assertTrue(ModelRepository.ENCODER.urls.get(0).contains("huggingface.co"));
        assertTrue(ModelRepository.DECODER.urls.get(0).contains("huggingface.co"));
        assertTrue(ModelRepository.TOKENS.urls.get(0).contains("huggingface.co"));
        assertTrue(ModelRepository.SPEAKER.urls.get(0).contains("huggingface.co"));
        assertTrue(ModelRepository.TEN_VAD.urls.get(0).contains("github.com/k2-fsa/sherpa-onnx"));
        assertNull(ModelRepository.denoiserSpec(SpeechEngine.Denoiser.OFF));
        assertEquals(ModelRepository.DENOISER_GTCRN, ModelRepository.denoiserSpec(SpeechEngine.Denoiser.GTCRN));
        assertEquals(ModelRepository.DENOISER_DPDFNET, ModelRepository.denoiserSpec(SpeechEngine.Denoiser.DPDFNET));
    }

    private static String sha256(byte[] data) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] hash = digest.digest(data);
        StringBuilder hex = new StringBuilder(64);
        for (byte b : hash) {
            hex.append(Character.forDigit((b >>> 4) & 15, 16));
            hex.append(Character.forDigit(b & 15, 16));
        }
        return hex.toString();
    }
}
