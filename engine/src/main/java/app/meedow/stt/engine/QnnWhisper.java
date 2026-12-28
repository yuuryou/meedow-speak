package app.meedow.stt.engine;

import android.content.Context;
import android.content.res.AssetManager;
import android.os.Build;
import android.util.AtomicFile;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.QnnConfig;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

final class QnnWhisper {
    private static final String DIRECTORY = "qnn-turbo-sm8650";
    private static final String ENCODER_HASH =
            "c9403eaa9c4b4313419d650e316be7cc1c9020cd8cd716ed909ddb0b61f0886a";
    private static final String DECODER_HASH =
            "a5597486dd53a0847fa042588279d6ab58f736078ea133c513b15e5d8c39d241";
    private static final String SKEL_HASH =
            "3e9774b74769915b4f54364f8fc25887b3439561a970dca57c9f4dc9612b38af";
    private static final String TOKENS_HASH =
            "b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126";

    final QnnConfig config;
    final String tokens;

    private QnnWhisper(QnnConfig config, String tokens) {
        this.config = config;
        this.tokens = tokens;
    }

    static boolean supportsChip(String soc) {
        return soc != null && soc.trim().toUpperCase(Locale.ROOT)
                .matches("SM8650(?:[-_ ][A-Z0-9]+)*");
    }

    static boolean supported() {
        return Build.VERSION.SDK_INT >= 31 && supportsChip(Build.SOC_MODEL);
    }

    static QnnWhisper prepare(Context context, boolean performance) throws IOException {
        File libraries = new File(context.getApplicationInfo().nativeLibraryDir);
        File backend = new File(libraries, "libQnnHtp.so");
        File system = new File(libraries, "libQnnSystem.so");
        File stub = new File(libraries, "libQnnHtpV75Stub.so");
        if (!backend.isFile() || !system.isFile() || !stub.isFile()) {
            throw new IOException("Incomplete Hexagon runtime");
        }
        // Resolve the vendor FastRPC dependency before copying large context binaries.
        System.load(stub.getAbsolutePath());

        AssetManager assets = context.getAssets();
        File directory = new File(context.getNoBackupFilesDir(), DIRECTORY);
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException("Unable to create private QNN model directory");
        }

        File encoder = stage(assets, directory, "encoder.bin", ENCODER_HASH);
        File decoder = stage(assets, directory, "decoder.bin", DECODER_HASH);
        stage(assets, directory, "libQnnHtpV75Skel.so", SKEL_HASH);
        File tokens = stage(assets, directory, "tokens.txt", TOKENS_HASH);
        OfflineRecognizer.prependAdspLibraryPath(directory.getAbsolutePath());
        QnnConfig config = new QnnConfig(backend.getAbsolutePath(),
                encoder.getAbsolutePath() + "," + decoder.getAbsolutePath(),
                system.getAbsolutePath(), performance);
        return new QnnWhisper(config, tokens.getAbsolutePath());
    }

    private static File stage(AssetManager assets, File directory, String name, String expected)
            throws IOException {
        File file = new File(directory, name);
        AtomicFile staged = new AtomicFile(file);
        if (file.isFile()) {
            try (InputStream input = staged.openRead()) {
                if (SpeechEngine.verifyStream(input, null, expected)) return file;
            }
        }
        try (InputStream input = assets.open("qnn-sm8650/" + name, AssetManager.ACCESS_STREAMING)) {
            FileOutputStream output = staged.startWrite();
            try {
                if (!SpeechEngine.verifyStream(input, output, expected)) {
                    throw new IOException("QNN asset checksum did not match");
                }
                staged.finishWrite(output);
            } catch (IOException | RuntimeException failure) {
                staged.failWrite(output);
                throw failure;
            }
        }
        return file;
    }
}
