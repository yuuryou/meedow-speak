package app.meedow.stt.audio;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class AudioPumpTest {
    private final ArrayDeque<Runnable> worker = new ArrayDeque<>();
    private final List<Integer> seen = new ArrayList<>();
    private final AudioPump pump = new AudioPump(worker::add, frame -> seen.add((int) frame[0]));

    @Test public void stopGetsATurnEvenWithBacklogAndFlushesInOrderOnce() {
        for (short i = 1; i <= 3; i++) pump.offer(new short[]{i});
        assertEquals(1, worker.size());
        worker.add(() -> pump.finish(false));
        worker.remove().run();
        assertEquals(Arrays.asList(1), seen);
        worker.remove().run();
        assertEquals(Arrays.asList(1, 2, 3), seen);
        while (!worker.isEmpty()) worker.remove().run();
        assertEquals(3, seen.size());
    }

    @Test public void cancelledQueueCannotLeakIntoNextSession() {
        pump.offer(new short[]{1});
        pump.finish(true);
        new AudioPump(worker::add, frame -> seen.add((int) frame[0])).offer(new short[]{2});
        while (!worker.isEmpty()) worker.remove().run();
        assertEquals(Arrays.asList(2), seen);
    }

    @Test public void idlePumpSleepsUntilNextOffer() {
        for (int i = 0; i < 20; i++) {
            pump.offer(new short[]{1});
            worker.remove().run();
            assertTrue(worker.isEmpty());
        }
        assertEquals(20, seen.size());
    }
    @Test public void failedConsumerClosesSessionAndNextPumpWorks() {
        AudioPump broken = new AudioPump(worker::add, frame -> { throw new IllegalStateException(); });
        broken.offer(new short[]{1});
        try { worker.remove().run(); fail(); } catch (IllegalStateException expected) { }
        assertFalse(broken.offer(new short[]{2}));
        assertTrue(pump.offer(new short[]{3}));
        worker.remove().run();
        assertEquals(Arrays.asList(3), seen);
    }

    @Test public void caughtUpAllowsTwoFrameJitterForLivePreviews() {
        AudioPump local = new AudioPump(worker::add, frame -> seen.add((int) frame[0]));
        assertTrue(local.caughtUp());
        local.offer(new short[]{1});
        assertTrue(local.caughtUp());
        local.offer(new short[]{2});
        assertTrue(local.caughtUp());
        local.offer(new short[]{3});
        assertFalse(local.caughtUp());
    }
}
