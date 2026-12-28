package app.meedow.stt.bubble;

/**
 * Tells a tap from a hold, and a press from a drag, for the floating bubble.
 *
 * This is a pure state machine with no Android types, so the "a hold must never also fire
 * a toggle" rule can be unit tested rather than hoped for.
 *
 * How it works:
 * - onDown starts a long-press timer and remembers where the finger landed.
 * - If the timer fires while the finger is still down and has not moved past the slop,
 *   the gesture becomes a HOLD and reports HOLD_START exactly once.
 * - If the finger lifts before the timer fires, the gesture was a TAP.
 * - If the finger moves past the slop before the timer fires, the gesture is a DRAG and
 *   will never record.
 * - Once a gesture has become a HOLD, lifting reports HOLD_END and never TAP. That is the
 *   rule that stops a hold from also firing a toggle.
 *
 * The timer is injected through {@link Scheduler} so tests can fire it on demand instead
 * of waiting in real time.
 */
public final class PressGesture {

    /** What the gesture decided. */
    public enum Event { TAP, HOLD_START, HOLD_END }

    public interface Listener {
        void onEvent(Event event);

        /** Movement in pixels since the last call, while dragging. */
        void onDrag(float dx, float dy);
    }

    /** Indirection over the long-press timer so the state machine stays testable. */
    public interface Scheduler {
        void postDelayed(Runnable action, long delayMillis);

        void cancel();
    }

    private enum Mode { IDLE, PRESSING, HOLDING, DRAGGING }


    public interface DragListener {
        void onDragEnd();
    }

    private final Listener listener;
    private final Scheduler scheduler;
    private final long longPressMillis;
    private final float touchSlop;
    private DragListener dragListener;

    private Mode mode = Mode.IDLE;
    private float downX;
    private float downY;
    private float lastX;
    private float lastY;
    /** Which pointer started the gesture, so a second finger cannot interfere. */
    private int activePointer = -1;

    private final Runnable onLongPress = new Runnable() {
        @Override
        public void run() {
            // Only a finger that is still down and has not become a drag may become a hold.
            if (mode == Mode.PRESSING) {
                mode = Mode.HOLDING;
                listener.onEvent(Event.HOLD_START);
            }
        }
    };

    public PressGesture(Listener listener, Scheduler scheduler,
                        long longPressMillis, float touchSlop) {
        this.listener = listener;
        this.scheduler = scheduler;
        this.longPressMillis = longPressMillis;
        this.touchSlop = touchSlop;
    }

    public boolean isHolding() {
        return mode == Mode.HOLDING;
    }

    public boolean isDragging() {
        return mode == Mode.DRAGGING;
    }

    /** Lets the caller learn when a drag has finished, for edge snapping. */
    public void setDragListener(DragListener dragListener) {
        this.dragListener = dragListener;
    }

    public void onDown(int pointerId, float x, float y) {
        // Ignore additional fingers: a second touch must not restart or cancel a gesture.
        if (mode != Mode.IDLE) return;
        mode = Mode.PRESSING;
        activePointer = pointerId;
        downX = lastX = x;
        downY = lastY = y;
        scheduler.postDelayed(onLongPress, longPressMillis);
    }

    public void onMove(int pointerId, float x, float y) {
        if (pointerId != activePointer) return;
        if (mode == Mode.PRESSING) {
            float movedX = x - downX;
            float movedY = y - downY;
            if (movedX * movedX + movedY * movedY > touchSlop * touchSlop) {
                // The user is moving the bubble, not talking. Cancel the pending hold so a
                // drag can never start a recording.
                mode = Mode.DRAGGING;
                scheduler.cancel();
            }
        }
        if (mode == Mode.DRAGGING || mode == Mode.HOLDING) {
            // Dragging is allowed while holding: moving the bubble must not drop a hold.
            listener.onDrag(x - lastX, y - lastY);
        }
        lastX = x;
        lastY = y;
    }

    public void onUp(int pointerId) {
        if (pointerId != activePointer) return;
        scheduler.cancel();
        Mode finished = mode;
        reset();
        if (finished == Mode.PRESSING) {
            // Lifted before the long-press timer: this was a tap.
            listener.onEvent(Event.TAP);
        } else if (finished == Mode.HOLDING) {
            // A hold ends on release and must not also count as a tap.
            listener.onEvent(Event.HOLD_END);
        } else if (finished == Mode.DRAGGING && dragListener != null) {
            // DRAGGING ends silently as far as recording goes: moving the bubble is not a
            // recording action. The caller is only told so it can dock the bubble.
            dragListener.onDragEnd();
        }
    }

    public void onCancel() {
        if (mode == Mode.IDLE) return;
        scheduler.cancel();
        Mode finished = mode;
        reset();
        if (finished == Mode.HOLDING) {
            // The system took the touch away mid-hold. Stop recording rather than leaving
            // the microphone open with no way for the user to release it.
            listener.onEvent(Event.HOLD_END);
        } else if (finished == Mode.DRAGGING && dragListener != null) {
            dragListener.onDragEnd();
        }
    }

    private void reset() {
        mode = Mode.IDLE;
        activePointer = -1;
    }
}
