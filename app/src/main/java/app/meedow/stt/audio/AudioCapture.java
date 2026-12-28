package app.meedow.stt.audio;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;

import java.util.concurrent.TimeUnit;

/**
 * Microphone capture at 16 kHz mono PCM16, the format the engine expects.
 *
 * Two modes:
 * - streaming: chunks are pushed into a bounded queue for the engine worker to drain.
 *   Reading never waits for the engine. The queue is bounded so a stuck engine cannot grow memory without limit.
 * - buffering: chunks are accumulated into one array, used for voiceprint enrollment.
 *
 * Security notes:
 * - Audio is held in memory only for the duration of a recording and is never written to
 *   disk, a log, or any buffer that outlives the session.
 * - The only consumer is the local engine.
 */
public final class AudioCapture {

    public enum MicPreference { AUTO, BUILT_IN, BLUETOOTH, WIRED }

    public enum MediaDucking { OFF, DUCK, PAUSE }

    public static final int SAMPLE_RATE = 16000;
    /** 32 ms per chunk: matches Silero VAD's 512-sample window 1:1 for lowest latency. */
    private static final int CHUNK_SAMPLES = 512;
    private final Context context;
    private final MicPreference micPreference;
    private final MediaDucking mediaDucking;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private AudioRecord recorder;
    private NoiseSuppressor noiseSuppressor;
    private AutomaticGainControl automaticGainControl;
    private Thread reader;
    private volatile boolean running;

    public AudioCapture() {
        this(null, MicPreference.AUTO, MediaDucking.OFF);
    }

    public AudioCapture(Context context, MicPreference micPreference, MediaDucking mediaDucking) {
        this.context = context == null ? null : context.getApplicationContext();
        this.micPreference = micPreference == null ? MicPreference.AUTO : micPreference;
        this.mediaDucking = mediaDucking == null ? MediaDucking.OFF : mediaDucking;
    }

    /** Receives normalized real-time microphone amplitude in [0, 1] per 32 ms capture frame. */
    public interface LevelListener {
        void onLevel(float level);
    }

    void requestStop() {
        running = false;
    }

    volatile String route = "";
    private boolean interrupted(AudioRecord source) {
        android.media.AudioDeviceInfo device = source.getRoutedDevice();
        if (device != null) {
            switch (device.getType()) {
                case 7: case 8: case 26: case 27: route = "Bluetooth"; break;
                case 3: case 4: case 22: route = "Headset"; break;
                case 15: route = "Mic"; break;
                default: route = "#" + device.getType();
            }
        }
        if (android.os.Build.VERSION.SDK_INT < 29) return false;
        android.media.AudioRecordingConfiguration active = source.getActiveRecordingConfiguration();
        return active != null && active.isClientSilenced();
    }

    void startStreaming(AudioPump sink, Runnable onOverflow, Runnable onReadFailure,
                        LevelListener levelListener) throws CaptureException {
        open();
        running = true;
        AudioRecord source = recorder;
        reader = new Thread(() -> {
            short[] buffer = new short[CHUNK_SAMPLES];
            try {
            int frames = 0;
            while (running) {
                if (frames++ % 16 == 0 && interrupted(source)) {
                    onReadFailure.run();
                    break;
                }
                int count = source.read(buffer, 0, buffer.length);
                if (count <= 0) {
                    if (running) onReadFailure.run();
                    break;
                }
                if (levelListener != null) {
                    levelListener.onLevel(AudioLevelMeter.computeLevel(buffer, count));
                }
                short[] chunk = new short[count];
                System.arraycopy(buffer, 0, chunk, 0, count);
                if (!sink.offer(chunk)) {
                    onOverflow.run();
                    break;
                }
            }
            } catch (RuntimeException | LinkageError failure) {
                if (running) onReadFailure.run();
            }
            // Native inference can occupy the worker long after Stop. End capture here
            // before the worker joins this reader and releases the AudioRecord.
            try {
                source.stop();
            } catch (IllegalStateException ignored) {
                // Device disconnected or recording already ended.
            }
        }, "meedow-audio-reader");
        reader.start();
    }

    /**
     * Records one enrollment sample of up to {@code maxSamples} and returns it as mono
     * float in [-1, 1], which is what the engine's enrollment path takes.
     */
    public float[] recordSample(int maxSamples, int minSamples) throws CaptureException {
        return recordSample(maxSamples, minSamples, null);
    }

    public float[] recordSample(int maxSamples, int minSamples, LevelListener levelListener)
            throws CaptureException {
        open();
        short[] collected = new short[maxSamples];
        int total = 0;
        short[] buffer = new short[CHUNK_SAMPLES];
        while (total < maxSamples) {
            int wanted = Math.min(buffer.length, maxSamples - total);
            int count = recorder.read(buffer, 0, wanted);
            if (count <= 0) {
                close();
                throw new CaptureException(CaptureException.Kind.UNAVAILABLE);
            }
            if (levelListener != null) {
                levelListener.onLevel(AudioLevelMeter.computeLevel(buffer, count));
            }
            System.arraycopy(buffer, 0, collected, total, count);
            total += count;
        }
        close();
        if (total < minSamples) {
            throw new CaptureException(CaptureException.Kind.TOO_SHORT);
        }
        float[] samples = new float[total];
        for (int i = 0; i < total; i++) samples[i] = collected[i] / 32768f;
        // Drop the raw PCM reference as soon as it is converted.
        java.util.Arrays.fill(collected, (short) 0);
        return samples;
    }

    private void open() throws CaptureException {
        int minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minimum <= 0) {
            throw new CaptureException(CaptureException.Kind.UNSUPPORTED);
        }
        // A generous internal buffer so a brief scheduling stall does not lose speech.
        int bufferSize = Math.max(minimum, CHUNK_SAMPLES * 2 * 16);
        try {
            recorder = new AudioRecord.Builder()
                    // VOICE_RECOGNITION avoids the aggressive gain and noise processing
                    // that the voice-call source applies, which would hurt recognition.
                    .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build())
                    .setBufferSizeInBytes(bufferSize)
                    .build();
        } catch (SecurityException denied) {
            throw new CaptureException(CaptureException.Kind.UNAVAILABLE);
        } catch (UnsupportedOperationException | IllegalArgumentException failure) {
            throw new CaptureException(CaptureException.Kind.UNSUPPORTED);
        }
        if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
            close();
            throw new CaptureException(CaptureException.Kind.UNAVAILABLE);
        }
        attachAudioEffects(recorder.getAudioSessionId());
        applyPreferredInputDevice(recorder);
        requestMediaFocus();
        try {
            recorder.startRecording();
        } catch (IllegalStateException failure) {
            close();
            throw new CaptureException(CaptureException.Kind.UNAVAILABLE);
        }
        if (recorder.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
            close();
            throw new CaptureException(CaptureException.Kind.UNAVAILABLE);
        }
    }

    private void applyPreferredInputDevice(AudioRecord source) {
        if (context == null || micPreference == MicPreference.AUTO) return;
        try {
            AudioManager manager = context.getSystemService(AudioManager.class);
            if (manager == null) return;
            AudioDeviceInfo[] inputs = manager.getDevices(AudioManager.GET_DEVICES_INPUTS);
            if (inputs == null) return;
            for (AudioDeviceInfo device : inputs) {
                int type = device.getType();
                boolean matches = false;
                if (micPreference == MicPreference.BUILT_IN) {
                    matches = type == AudioDeviceInfo.TYPE_BUILTIN_MIC;
                } else if (micPreference == MicPreference.BLUETOOTH) {
                    matches = type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                            || type == AudioDeviceInfo.TYPE_BLE_HEADSET;
                } else if (micPreference == MicPreference.WIRED) {
                    matches = type == AudioDeviceInfo.TYPE_WIRED_HEADSET
                            || type == AudioDeviceInfo.TYPE_USB_HEADSET
                            || type == AudioDeviceInfo.TYPE_USB_DEVICE;
                }
                if (matches) {
                    source.setPreferredDevice(device);
                    break;
                }
            }
        } catch (RuntimeException unavailable) {
            // Fall back to Android default input routing.
        }
    }

    private void requestMediaFocus() {
        if (context == null || mediaDucking == MediaDucking.OFF) return;
        try {
            AudioManager manager = context.getSystemService(AudioManager.class);
            if (manager == null) return;
            int gain = mediaDucking == MediaDucking.PAUSE
                    ? AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE
                    : AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK;
            AudioFocusRequest req = new AudioFocusRequest.Builder(gain)
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build())
                    .setWillPauseWhenDucked(mediaDucking == MediaDucking.PAUSE)
                    .build();
            if (manager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                audioManager = manager;
                focusRequest = req;
            }
        } catch (RuntimeException unavailable) {
            // Media ducking is optional and must never block dictation.
        }
    }

    private void abandonMediaFocus() {
        AudioManager manager = audioManager;
        AudioFocusRequest req = focusRequest;
        audioManager = null;
        focusRequest = null;
        if (manager != null && req != null) {
            try {
                manager.abandonAudioFocusRequest(req);
            } catch (RuntimeException ignored) { }
        }
    }

    private void attachAudioEffects(int sessionId) {
        if (NoiseSuppressor.isAvailable()) {
            try {
                NoiseSuppressor ns = NoiseSuppressor.create(sessionId);
                if (ns != null) {
                    ns.setEnabled(true);
                    noiseSuppressor = ns;
                }
            } catch (RuntimeException ignored) {
                // Hardware noise suppression is an enhancement, never required.
            }
        }
        if (AutomaticGainControl.isAvailable()) {
            try {
                AutomaticGainControl agc = AutomaticGainControl.create(sessionId);
                if (agc != null) {
                    agc.setEnabled(true);
                    automaticGainControl = agc;
                }
            } catch (RuntimeException ignored) {
                // Hardware AGC is an enhancement, never required.
            }
        }
    }

    /** Stops reading and releases the microphone. Safe to call more than once. */
    public void close() {
        running = false;
        abandonMediaFocus();
        Thread current = reader;
        reader = null;
        if (current != null) {
            current.interrupt();
            try {
                current.join(TimeUnit.SECONDS.toMillis(2));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        NoiseSuppressor ns = noiseSuppressor;
        noiseSuppressor = null;
        if (ns != null) {
            try {
                ns.release();
            } catch (RuntimeException ignored) {
                // Already released.
            }
        }
        AutomaticGainControl agc = automaticGainControl;
        automaticGainControl = null;
        if (agc != null) {
            try {
                agc.release();
            } catch (RuntimeException ignored) {
                // Already released.
            }
        }
        AudioRecord local = recorder;
        recorder = null;
        if (local != null) {
            try {
                if (local.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                    local.stop();
                }
            } catch (IllegalStateException ignored) {
                // Already stopped; releasing below is still correct.
            }
            local.release();
        }
    }

    /** Why capture could not start or finish, so the UI can say something true. */
    public static final class CaptureException extends Exception {
        public enum Kind { UNAVAILABLE, UNSUPPORTED, TOO_SHORT }

        public final Kind kind;

        public CaptureException(Kind kind) {
            super(kind.name());
            this.kind = kind;
        }
    }
}
