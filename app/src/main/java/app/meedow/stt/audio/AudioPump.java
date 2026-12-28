package app.meedow.stt.audio;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** One session. The mic offers frames, the serial engine worker processes one per turn. */
final class AudioPump {
    // About a minute of 32 ms frames (~2 MiB) to accommodate slower large-model decodes.
    private final ArrayBlockingQueue<short[]> frames = new ArrayBlockingQueue<>(1875);
    private final AtomicBoolean scheduled = new AtomicBoolean();
    private final Executor worker;
    private final Consumer<short[]> feed;
    private volatile boolean closed;
    private final QuietInput quiet;

    AudioPump(Executor worker, Consumer<short[]> feed) {
        this(worker, feed, false);
    }

    AudioPump(Executor worker, Consumer<short[]> feed, boolean whisper) {
        quiet = whisper ? new QuietInput() : null;
        this.worker = worker;
        this.feed = feed;
    }

    boolean caughtUp() { return frames.size() <= 2; }

    boolean offer(short[] frame) {
        if (closed) return false;
        if (quiet != null) quiet.apply(frame);
        if (!frames.offer(frame)) return false;
        schedule();
        return true;
    }

    private void schedule() {
        if (scheduled.compareAndSet(false, true)) worker.execute(this::step);
    }

    private void step() {
        if (closed) return;
        short[] frame = frames.poll();
        try {
            if (frame != null) feed.accept(frame);
        } catch (RuntimeException | LinkageError failure) {
            finish(true);
            throw failure;
        } finally {
            scheduled.set(false);
            if (!closed && !frames.isEmpty()) schedule();
        }
    }

    /** Worker only, after stopping the microphone. Pending steps become harmless. */
    void finish(boolean discard) {
        closed = true;
        if (discard) {
            frames.clear();
            return;
        }
        short[] frame;
        while ((frame = frames.poll()) != null) feed.accept(frame);
    }
}
