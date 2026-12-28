package app.meedow.stt.bubble;

/**
 * Decides what a bubble press means, given what the bubble is already doing.
 *
 * The spec requires hold-to-talk and tap-to-toggle to be active at the same time with no
 * settings switch, and requires that a hold never also fires a toggle. Splitting this out
 * of the view keeps that rule in one pure, testable place.
 *
 * Rules:
 * - Idle + tap: start recording in toggle mode.
 * - Idle + hold: start recording in hold mode.
 * - Toggle recording + tap: stop. This is the "tap again to stop" half of the toggle.
 * - Toggle recording + hold: ignored. Recording is already running; starting again would
 *   be a double trigger.
 * - Toggle recording + hold release: ignored. A tap is what stops a toggle recording, so
 *   releasing a stray hold cannot stop it.
 * - Hold recording + release: stop. This is the "release to stop" half of hold-to-talk.
 *
 * Pure logic, no Android types.
 */
public final class RecordingModes {

    /** What the bubble is doing. */
    public enum Mode { IDLE, TOGGLE, HOLD }

    /** What the caller should do. */
    public enum Command { START, STOP, NONE }

    public interface Listener {
        void onCommand(Command command);
    }

    private final Listener listener;
    private Mode mode = Mode.IDLE;

    public RecordingModes(Listener listener) {
        this.listener = listener;
    }

    public Mode mode() {
        return mode;
    }

    public boolean isRecording() {
        return mode != Mode.IDLE;
    }

    /** Applies one gesture event. */
    public void onEvent(PressGesture.Event event) {
        switch (event) {
            case TAP:
                if (mode == Mode.IDLE) {
                    mode = Mode.TOGGLE;
                    listener.onCommand(Command.START);
                } else if (mode == Mode.TOGGLE) {
                    mode = Mode.IDLE;
                    listener.onCommand(Command.STOP);
                }
                // A TAP cannot arrive while HOLDING: PressGesture never emits one.
                break;
            case HOLD_START:
                if (mode == Mode.IDLE) {
                    mode = Mode.HOLD;
                    listener.onCommand(Command.START);
                }
                // Already recording: ignore, so a hold cannot start a second session.
                break;
            case HOLD_END:
                if (mode == Mode.HOLD) {
                    mode = Mode.IDLE;
                    listener.onCommand(Command.STOP);
                }
                // A toggle recording is stopped by a tap, not by a stray hold release.
                break;
            default:
                break;
        }
    }

    /**
     * Forces the mode back to idle when recording ended for a reason other than the
     * gesture, e.g. the engine reported a failure or the microphone was taken away.
     */
    public void reset() {
        mode = Mode.IDLE;
    }
}
