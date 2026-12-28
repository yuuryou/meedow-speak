package app.meedow.stt.dictation;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * T13/T15/W04/B02/B12: every write revalidates the real focused editor and input generation,
 * and an unacknowledged commit freezes all later writes.
 */
public class DeliveryGuardTest {

    private static final TargetKey TARGET =
            TargetKey.of("com.whatsapp", 7, "node-1", "entry", "EditText");
    private static final Object TOKEN = new Object();
    private static final InputSessionKey INPUT =
            InputSessionKey.of(TOKEN, "com.whatsapp", "entry", 1);

    @Test
    public void primaryCommitIsAllowedOnlyWhenEverythingMatches() {
        DeliveryGuard guard = cursorGuard();
        assertEquals(DeliveryGuard.Decision.ALLOW, guard.authorize(observation(),
                DeliveryGuard.Write.PRIMARY_COMMIT));
    }

    @Test
    public void changedFocusedFieldIsRefused() {
        DeliveryGuard guard = cursorGuard();
        DeliveryGuard.Observation changed = new DeliveryGuard.Observation(
                TargetKey.of("com.whatsapp", 7, "node-2", "entry", "EditText"),
                FieldGuard.Verdict.ELIGIBLE, true, INPUT, true, true, 5, 5);
        assertEquals(DeliveryGuard.Decision.REFUSED_TARGET_CHANGED,
                guard.authorize(changed, DeliveryGuard.Write.PRIMARY_COMMIT));
    }

    @Test
    public void staleNodeIsRefusedEvenWhenKeysMatch() {
        DeliveryGuard guard = cursorGuard();
        DeliveryGuard.Observation stale = new DeliveryGuard.Observation(TARGET,
                FieldGuard.Verdict.ELIGIBLE, false, INPUT, true, true, 5, 5);
        assertEquals(DeliveryGuard.Decision.REFUSED_TARGET_CHANGED,
                guard.authorize(stale, DeliveryGuard.Write.PRIMARY_COMMIT));
    }

    @Test
    public void protectedFieldIsRefused() {
        DeliveryGuard guard = cursorGuard();
        DeliveryGuard.Observation protectedField = new DeliveryGuard.Observation(TARGET,
                FieldGuard.Verdict.PASSWORD, true, INPUT, true, true, 5, 5);
        assertEquals(DeliveryGuard.Decision.REFUSED_PROTECTED,
                guard.authorize(protectedField, DeliveryGuard.Write.PRIMARY_COMMIT));
    }

    @Test
    public void changedInputGenerationIsRefused() {
        DeliveryGuard guard = cursorGuard();
        DeliveryGuard.Observation changed = new DeliveryGuard.Observation(TARGET,
                FieldGuard.Verdict.ELIGIBLE, true,
                InputSessionKey.of(new Object(), "com.whatsapp", "entry", 1), true, true, 5, 5);
        assertEquals(DeliveryGuard.Decision.REFUSED_AMBIGUOUS,
                guard.authorize(changed, DeliveryGuard.Write.PRIMARY_COMMIT));
    }

    @Test
    public void sameComposerCanRefreshItsConnectionWithoutLosingDictation() {
        InputSessionKey restarted = InputSessionKey.afterStart(INPUT, true, new Object(),
                0, "com.whatsapp", "entry", 1, 5, 5);
        DeliveryGuard.Observation current = new DeliveryGuard.Observation(TARGET,
                FieldGuard.Verdict.ELIGIBLE, true, restarted, true, true, 5, 5);
        assertEquals(true, DeliveryGuard.matchesOrigin(TARGET, INPUT, current));
        assertEquals(DeliveryGuard.Decision.ALLOW,
                cursorGuard().authorize(current, DeliveryGuard.Write.PRIMARY_COMMIT));
        assertEquals(DeliveryGuard.Decision.REFUSED_AMBIGUOUS,
                cursorGuard().authorize(current, DeliveryGuard.Write.SET_TEXT));
    }

    @Test
    public void restartCannotAuthorizeAnUnidentifiedInputOnlyEditor() {
        TargetKey inputOnly = TargetKey.of("com.whatsapp", -1, null, "InputConnection");
        InputSessionKey restarted = InputSessionKey.afterStart(INPUT, true, new Object(),
                0, "com.whatsapp", "entry", 1, 5, 5);
        DeliveryGuard guard = new DeliveryGuard(inputOnly, INPUT,
                DeliveryGuard.SelectionPolicy.INSERT_AT_CURSOR, 5, 5);
        DeliveryGuard.Observation current = new DeliveryGuard.Observation(inputOnly,
                FieldGuard.Verdict.ELIGIBLE, true, restarted, true, false, 5, 5);
        assertEquals(DeliveryGuard.Decision.REFUSED_AMBIGUOUS,
                guard.authorize(current, DeliveryGuard.Write.PRIMARY_COMMIT));
    }

    @Test
    public void missingInputGenerationOnApi33IsRefused() {
        DeliveryGuard guard = cursorGuard();
        DeliveryGuard.Observation missing = new DeliveryGuard.Observation(TARGET,
                FieldGuard.Verdict.ELIGIBLE, true, null, true, true, 5, 5);
        assertEquals(DeliveryGuard.Decision.REFUSED_AMBIGUOUS,
                guard.authorize(missing, DeliveryGuard.Write.PRIMARY_COMMIT));
    }

    @Test
    public void noInputSessionIsRequiredOnOlderAndroid() {
        DeliveryGuard guard = new DeliveryGuard(TARGET, null,
                DeliveryGuard.SelectionPolicy.INSERT_AT_CURSOR, 5, 5);
        DeliveryGuard.Observation legacy = new DeliveryGuard.Observation(TARGET,
                FieldGuard.Verdict.ELIGIBLE, true, null, false, true, 5, 5);
        assertEquals(DeliveryGuard.Decision.ALLOW,
                guard.authorize(legacy, DeliveryGuard.Write.PRIMARY_COMMIT));
    }

    @Test
    public void selectionCreatedAfterCaptureIsRefusedInsteadOfOverwritten() {
        DeliveryGuard guard = cursorGuard();
        DeliveryGuard.Observation selected = new DeliveryGuard.Observation(TARGET,
                FieldGuard.Verdict.ELIGIBLE, true, INPUT, true, true, 3, 7);
        assertEquals(DeliveryGuard.Decision.REFUSED_AMBIGUOUS,
                guard.authorize(selected, DeliveryGuard.Write.PRIMARY_COMMIT));
        assertEquals(DeliveryGuard.Decision.REFUSED_AMBIGUOUS,
                guard.authorize(selected, DeliveryGuard.Write.SET_TEXT));
    }

    @Test
    public void setTextRefusesUnreadableOrUnknownSelection() {
        DeliveryGuard guard = cursorGuard();
        DeliveryGuard.Observation unreadable = new DeliveryGuard.Observation(TARGET,
                FieldGuard.Verdict.ELIGIBLE, true, INPUT, true, false, 5, 5);
        assertEquals(DeliveryGuard.Decision.REFUSED_AMBIGUOUS,
                guard.authorize(unreadable, DeliveryGuard.Write.SET_TEXT));
        DeliveryGuard.Observation unknown = new DeliveryGuard.Observation(TARGET,
                FieldGuard.Verdict.ELIGIBLE, true, INPUT, true, true, -1, -1);
        assertEquals(DeliveryGuard.Decision.REFUSED_AMBIGUOUS,
                guard.authorize(unknown, DeliveryGuard.Write.SET_TEXT));
    }

    @Test
    public void verifiedSelectionMustRemainUnchangedBeforeRewrite() {
        DeliveryGuard guard = new DeliveryGuard(TARGET, INPUT,
                DeliveryGuard.SelectionPolicy.REPLACE_VERIFIED_SELECTION, 3, 7);
        DeliveryGuard.Observation unchanged = new DeliveryGuard.Observation(TARGET,
                FieldGuard.Verdict.ELIGIBLE, true, INPUT, true, true, 3, 7);
        assertEquals(DeliveryGuard.Decision.ALLOW,
                guard.authorize(unchanged, DeliveryGuard.Write.SET_TEXT));
        DeliveryGuard.Observation edited = new DeliveryGuard.Observation(TARGET,
                FieldGuard.Verdict.ELIGIBLE, true, INPUT, true, true, 3, 8);
        assertEquals(DeliveryGuard.Decision.REFUSED_TARGET_CHANGED,
                guard.authorize(edited, DeliveryGuard.Write.SET_TEXT));
    }

    @Test
    public void dispatchedCommitBlocksEveryLaterWriteIncludingClipboard() {
        DeliveryGuard guard = cursorGuard();
        guard.markCommit(CommitStatus.DISPATCHED);
        assertEquals(DeliveryGuard.Decision.BLOCKED_UNCERTAIN,
                guard.authorize(observation(), DeliveryGuard.Write.SET_TEXT));
        assertEquals(DeliveryGuard.Decision.BLOCKED_UNCERTAIN,
                guard.authorize(observation(), DeliveryGuard.Write.SET_SELECTION));
        assertEquals(DeliveryGuard.Decision.BLOCKED_UNCERTAIN,
                guard.authorize(observation(), DeliveryGuard.Write.CLIPBOARD));
    }

    @Test
    public void unknownCommitAlsoBlocksEveryLaterWrite() {
        DeliveryGuard guard = cursorGuard();
        guard.markCommit(CommitStatus.UNKNOWN);
        assertEquals(DeliveryGuard.Decision.BLOCKED_UNCERTAIN,
                guard.authorize(observation(), DeliveryGuard.Write.SET_TEXT));
        assertEquals(DeliveryGuard.Decision.BLOCKED_UNCERTAIN,
                guard.authorize(observation(), DeliveryGuard.Write.CLIPBOARD));
    }

    @Test
    public void refusedCommitDoesNotPretendTextWasDispatched() {
        DeliveryGuard guard = cursorGuard();
        guard.markCommit(CommitStatus.REFUSED);
        assertEquals(DeliveryGuard.Decision.ALLOW,
                guard.authorize(observation(), DeliveryGuard.Write.SET_TEXT));
    }

    @Test
    public void clipboardWriteStillValidatesTheFocusedTarget() {
        DeliveryGuard guard = cursorGuard();
        DeliveryGuard.Observation changed = new DeliveryGuard.Observation(
                TargetKey.of("com.other", 7, "node-1", "entry", "EditText"),
                FieldGuard.Verdict.ELIGIBLE, true, INPUT, true, true, 5, 5);
        assertEquals(DeliveryGuard.Decision.REFUSED_TARGET_CHANGED,
                guard.authorize(changed, DeliveryGuard.Write.CLIPBOARD));
    }

    private static DeliveryGuard cursorGuard() {
        return new DeliveryGuard(TARGET, INPUT,
                DeliveryGuard.SelectionPolicy.INSERT_AT_CURSOR, 5, 5);
    }

    private static DeliveryGuard.Observation observation() {
        return new DeliveryGuard.Observation(TARGET, FieldGuard.Verdict.ELIGIBLE, true, INPUT,
                true, true, 5, 5);
    }
    @Test public void continuousOriginRequiresSameNodeAndInputGeneration() {
        assertEquals(true, DeliveryGuard.matchesOrigin(TARGET, INPUT, observation()));
        assertEquals(false, DeliveryGuard.matchesOrigin(TARGET,
                InputSessionKey.of(new Object(), "com.whatsapp", "entry", 1), observation()));
        assertEquals(false, DeliveryGuard.matchesOrigin(
                TargetKey.of("com.whatsapp",7,"node-2","entry","EditText"), INPUT, observation()));
    }
}
