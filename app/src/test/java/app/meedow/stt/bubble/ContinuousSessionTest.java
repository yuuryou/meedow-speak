package app.meedow.stt.bubble;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class ContinuousSessionTest {

    @Test
    public void disabledModeNeverTriggersContinuousActions() {
        ContinuousSession session = new ContinuousSession(false);
        assertEquals(ContinuousSession.Action.NONE,
                session.evaluate(true, false, true, false));
        assertEquals(ContinuousSession.Action.NONE,
                session.onBubbleTap(false, true, false, true));
        assertEquals(ContinuousSession.Action.NONE,
                session.onCancel(true));
    }

    @Test
    public void enabledModeAutoStartsOnceAndStopsWhenFieldOrProtectionChanges() {
        ContinuousSession session = new ContinuousSession(true);

        // Waiting for engine -> no start yet.
        assertEquals(ContinuousSession.Action.NONE,
                session.evaluate(true, false, false, false));

        // Engine ready + eligible field -> auto-start once, suppress duplicate in-flight triggers.
        assertEquals(ContinuousSession.Action.START_CONTINUOUS,
                session.evaluate(true, false, true, false));
        assertEquals(ContinuousSession.Action.NONE,
                session.evaluate(true, false, true, false));

        session.onRecordingState(true);

        // Protected field -> immediately stop.
        assertEquals(ContinuousSession.Action.STOP_CONTINUOUS,
                session.evaluate(false, true, true, true));

        // Returning to eligible field -> automatically resumes without pressing Start.
        assertEquals(ContinuousSession.Action.START_CONTINUOUS,
                session.evaluate(true, false, true, false));
    }

    @Test
    public void bubbleTapPausesAndResumesWithoutDisablingMode() {
        ContinuousSession session = new ContinuousSession(true);
        assertEquals(ContinuousSession.Action.START_CONTINUOUS,
                session.evaluate(true, false, true, false));
        session.onRecordingState(true);

        // Tap while active -> pauses and stops recording.
        assertEquals(ContinuousSession.Action.STOP_CONTINUOUS,
                session.onBubbleTap(true, true, false, true));
        assertTrue(session.isPausedByUser());
        assertTrue(session.isEnabled());

        // Environment stays ready, but manual pause prevents auto-restart.
        assertEquals(ContinuousSession.Action.NONE,
                session.evaluate(true, false, true, false));

        // Tap again -> unpauses and resumes continuous listening immediately.
        assertEquals(ContinuousSession.Action.START_CONTINUOUS,
                session.onBubbleTap(false, true, false, true));
        assertFalse(session.isPausedByUser());
    }

    @Test
    public void togglingSettingOffStopsActiveSessionAndReEnablingClearsPause() {
        ContinuousSession session = new ContinuousSession(true);
        assertEquals(ContinuousSession.Action.START_CONTINUOUS,
                session.evaluate(true, false, true, false));
        session.onRecordingState(true);

        // Turning off global toggle stops active continuous recording.
        assertEquals(ContinuousSession.Action.STOP_CONTINUOUS,
                session.onEnabledChanged(false, true, true, false, true));
        assertFalse(session.isEnabled());

        // Turning back on starts immediately when field and engine are ready.
        assertEquals(ContinuousSession.Action.START_CONTINUOUS,
                session.onEnabledChanged(true, false, true, false, true));
        assertTrue(session.isEnabled());
        assertFalse(session.isPausedByUser());
    }

    @Test
    public void failurePausesAutoRestartUntilUserTaps() {
        ContinuousSession session = new ContinuousSession(true);
        assertEquals(ContinuousSession.Action.START_CONTINUOUS,
                session.evaluate(true, false, true, false));
        session.onFailure();

        assertTrue(session.isPausedByUser());
        assertEquals(ContinuousSession.Action.NONE,
                session.evaluate(true, false, true, false));

        assertEquals(ContinuousSession.Action.START_CONTINUOUS,
                session.onBubbleTap(false, true, false, true));
    }

    @Test
    public void formatForCommitHandlesEnglishAndMandarinSpacing() {
        assertEquals("Hello world.", ContinuousSession.formatForCommit("", "Hello world."));
        assertEquals(" How are you?",
                ContinuousSession.formatForCommit("Hello world.", "How are you?"));
        assertEquals("今天天氣很好",
                ContinuousSession.formatForCommit("你好。", "今天天氣很好"));
        assertEquals("今天天氣很好",
                ContinuousSession.formatForCommit("Hello", "今天天氣很好"));
        assertEquals("API test",
                ContinuousSession.formatForCommit("我們來做", "API test"));
        assertEquals("", ContinuousSession.formatForCommit("Hello", "   "));
    }
}
