package app.meedow.stt.bubble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Tests for the bubble press rules the spec calls out explicitly: both press modes active
 * at once, and no double trigger.
 */
public class PressGestureTest {

    private static final long LONG_PRESS = 500L;
    private static final float SLOP = 20f;

    /** Records what the gesture reported, and lets a test fire the long-press timer. */
    private static final class Harness implements PressGesture.Listener,
            PressGesture.Scheduler, RecordingModes.Listener {
        final List<PressGesture.Event> events = new ArrayList<>();
        final List<RecordingModes.Command> commands = new ArrayList<>();
        final List<Float> drags = new ArrayList<>();
        Runnable pending;

        @Override public void onEvent(PressGesture.Event event) { events.add(event); }

        @Override public void onDrag(float dx, float dy) { drags.add(dx); }

        @Override public void onCommand(RecordingModes.Command command) { commands.add(command); }

        @Override public void postDelayed(Runnable action, long delayMillis) { pending = action; }

        @Override public void cancel() { pending = null; }

        void fireLongPress() {
            Runnable action = pending;
            pending = null;
            if (action != null) action.run();
        }
    }

    private Harness harness;
    private PressGesture gesture;
    private RecordingModes modes;

    @Before
    public void setUp() {
        harness = new Harness();
        gesture = new PressGesture(harness, harness, LONG_PRESS, SLOP);
        modes = new RecordingModes(harness);
    }

    private void press(PressGesture.Event event) {
        harness.events.add(event);
        modes.onEvent(event);
    }

    @Test
    public void shortPressIsATap() {
        gesture.onDown(0, 100f, 100f);
        gesture.onUp(0);
        assertEquals(1, harness.events.size());
        assertEquals(PressGesture.Event.TAP, harness.events.get(0));
    }

    @Test
    public void longPressBecomesAHoldAndReleaseEndsIt() {
        gesture.onDown(0, 100f, 100f);
        harness.fireLongPress();
        assertTrue(gesture.isHolding());
        gesture.onUp(0);

        assertEquals(2, harness.events.size());
        assertEquals(PressGesture.Event.HOLD_START, harness.events.get(0));
        assertEquals(PressGesture.Event.HOLD_END, harness.events.get(1));
    }

    /** The core rule: a hold must not also fire a toggle. */
    @Test
    public void holdNeverAlsoFiresATap() {
        gesture.onDown(0, 100f, 100f);
        harness.fireLongPress();
        gesture.onUp(0);

        assertFalse(harness.events.contains(PressGesture.Event.TAP));
    }

    @Test
    public void holdStartsRecordingAndReleaseStopsIt() {
        press(PressGesture.Event.HOLD_START);
        assertTrue(modes.isRecording());
        press(PressGesture.Event.HOLD_END);

        assertEquals(2, harness.commands.size());
        assertEquals(RecordingModes.Command.START, harness.commands.get(0));
        assertEquals(RecordingModes.Command.STOP, harness.commands.get(1));
        assertFalse(modes.isRecording());
    }

    @Test
    public void tapTogglesRecordingOnAndOff() {
        press(PressGesture.Event.TAP);
        assertTrue(modes.isRecording());
        press(PressGesture.Event.TAP);
        assertFalse(modes.isRecording());

        assertEquals(2, harness.commands.size());
        assertEquals(RecordingModes.Command.START, harness.commands.get(0));
        assertEquals(RecordingModes.Command.STOP, harness.commands.get(1));
    }

    /** A hold while a toggle recording is running must not start a second session. */
    @Test
    public void holdDuringToggleRecordingDoesNotStartAgain() {
        press(PressGesture.Event.TAP);
        press(PressGesture.Event.HOLD_START);

        assertEquals(1, harness.commands.size());
        assertEquals(RecordingModes.Command.START, harness.commands.get(0));
    }

    /** A stray hold release must not stop a toggle recording; a tap does that. */
    @Test
    public void holdReleaseDoesNotStopToggleRecording() {
        press(PressGesture.Event.TAP);
        press(PressGesture.Event.HOLD_END);

        assertTrue(modes.isRecording());
        assertEquals(1, harness.commands.size());

        press(PressGesture.Event.TAP);
        assertFalse(modes.isRecording());
    }

    @Test
    public void dragNeverRecords() {
        gesture.onDown(0, 100f, 100f);
        gesture.onMove(0, 100f + SLOP * 3, 100f);
        // The timer may still fire, but the gesture has already become a drag.
        harness.fireLongPress();
        gesture.onUp(0);

        assertTrue(harness.events.isEmpty());
    }

    @Test
    public void dragReportsMovement() {
        gesture.onDown(0, 100f, 100f);
        gesture.onMove(0, 100f + SLOP * 3, 100f);
        gesture.onMove(0, 100f + SLOP * 5, 100f);

        assertEquals(2, harness.drags.size());
        assertEquals(SLOP * 3, harness.drags.get(0), 0.01f);
        assertEquals(SLOP * 2, harness.drags.get(1), 0.01f);
    }

    /** Moving the bubble while holding must not drop the hold. */
    @Test
    public void movingWhileHoldingKeepsTheHold() {
        gesture.onDown(0, 100f, 100f);
        harness.fireLongPress();
        gesture.onMove(0, 400f, 400f);

        assertTrue(gesture.isHolding());
        gesture.onUp(0);
        assertEquals(PressGesture.Event.HOLD_END,
                harness.events.get(harness.events.size() - 1));
    }

    @Test
    public void secondFingerDoesNotInterfere() {
        gesture.onDown(0, 100f, 100f);
        gesture.onDown(1, 300f, 300f);
        harness.fireLongPress();
        // A second finger lifting must not end the first finger's hold.
        gesture.onUp(1);
        assertTrue(gesture.isHolding());

        gesture.onUp(0);
        assertEquals(PressGesture.Event.HOLD_END,
                harness.events.get(harness.events.size() - 1));
    }

    /** If the system takes the touch away mid-hold, recording must stop. */
    @Test
    public void cancelDuringHoldEndsTheHold() {
        gesture.onDown(0, 100f, 100f);
        harness.fireLongPress();
        gesture.onCancel();

        assertEquals(PressGesture.Event.HOLD_END,
                harness.events.get(harness.events.size() - 1));
    }

    @Test
    public void cancelDuringPressRecordsNothing() {
        gesture.onDown(0, 100f, 100f);
        gesture.onCancel();
        assertTrue(harness.events.isEmpty());
    }

    @Test
    public void resetClearsAModeThatEndedOutsideTheGesture() {
        press(PressGesture.Event.TAP);
        modes.reset();
        assertFalse(modes.isRecording());
        press(PressGesture.Event.TAP);
        assertEquals(RecordingModes.Command.START,
                harness.commands.get(harness.commands.size() - 1));
    }
}
