package app.meedow.stt.bubble;

import android.os.Handler;

/** Runs {@link PressGesture}'s long-press timer on a real {@link Handler}. */
public final class HandlerScheduler implements PressGesture.Scheduler {

    private final Handler handler;
    private Runnable pending;

    public HandlerScheduler(Handler handler) {
        this.handler = handler;
    }

    @Override
    public void postDelayed(Runnable action, long delayMillis) {
        pending = action;
        handler.postDelayed(action, delayMillis);
    }

    @Override
    public void cancel() {
        if (pending != null) {
            handler.removeCallbacks(pending);
            pending = null;
        }
    }
}
