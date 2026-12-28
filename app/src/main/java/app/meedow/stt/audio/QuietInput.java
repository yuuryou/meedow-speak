package app.meedow.stt.audio;

/** Session state is confined to the microphone reader. */
public final class QuietInput {
    public static final boolean AVAILABLE = load();

    private static boolean load() {
        try {
            System.loadLibrary("quiet");
            return true;
        } catch (UnsatisfiedLinkError unsupportedAbi) {
            return false;
        }
    }

    private float gain = 1f;
    // [gain, noise_floor, hpf_x1, hpf_x2, hpf_y1, hpf_y2, shelf_x1, shelf_y1]
    private final float[] state = new float[] { 1f, 14f, 0f, 0f, 0f, 0f, 0f, 0f };
    private final boolean whisperMode;

    public QuietInput() {
        this(true);
    }

    public QuietInput(boolean whisperMode) {
        this.whisperMode = whisperMode;
    }

    private static native float process(short[] frame, float gain);
    private static native void processAdaptive(short[] frame, float[] state, boolean whisperMode);

    void apply(short[] frame) {
        try {
            processAdaptive(frame, state, whisperMode);
        } catch (UnsatisfiedLinkError legacyLibrary) {
            gain = process(frame, gain);
        }
    }
}
