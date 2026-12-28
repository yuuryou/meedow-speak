package app.meedow.stt.dictation;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WeChatAndLiveDraftTest {

    private static final int CLASS_TEXT_MULTI_LINE = 0x00020001;

    @Test
    public void weChatTextComposerIsEligibleAndNotProtected() {
        assertFalse(FieldGuard.isProtectedPackage("com.tencent.mm"));
        assertEquals(FieldGuard.Verdict.ELIGIBLE,
                FieldGuard.classify(true, false, CLASS_TEXT_MULTI_LINE, "com.tencent.mm"));
        assertEquals(FieldGuard.Verdict.ELIGIBLE,
                FieldGuard.classifyInput(CLASS_TEXT_MULTI_LINE, "com.tencent.mm"));
        assertEquals(FieldGuard.Verdict.PASSWORD,
                FieldGuard.classify(true, true, CLASS_TEXT_MULTI_LINE, "com.tencent.mm"));
    }

    @Test
    public void unknownSelectionAllowsPrimaryCommitOnLiveInputConnectionButRefusesSetText() {
        Object token = new Object();
        TargetKey wechat = TargetKey.of("com.tencent.mm", -1, null, "InputConnection");
        InputSessionKey session = InputSessionKey.of(token, "com.tencent.mm", null, CLASS_TEXT_MULTI_LINE);
        DeliveryGuard guard = new DeliveryGuard(
                wechat, session, DeliveryGuard.SelectionPolicy.INSERT_AT_CURSOR, -1, -1);

        DeliveryGuard.Observation unknown = new DeliveryGuard.Observation(
                wechat, FieldGuard.Verdict.ELIGIBLE, true, session, true, false, -1, -1);
        assertEquals(DeliveryGuard.Decision.ALLOW,
                guard.authorize(unknown, DeliveryGuard.Write.PRIMARY_COMMIT));
        assertEquals(DeliveryGuard.Decision.REFUSED_AMBIGUOUS,
                guard.authorize(unknown, DeliveryGuard.Write.SET_TEXT));

        // If the user creates a selection range after capture, PRIMARY_COMMIT must still refuse.
        DeliveryGuard.Observation selected = new DeliveryGuard.Observation(
                wechat, FieldGuard.Verdict.ELIGIBLE, true, session, true, true, 2, 6);
        assertEquals(DeliveryGuard.Decision.REFUSED_AMBIGUOUS,
                guard.authorize(selected, DeliveryGuard.Write.PRIMARY_COMMIT));
    }

    @Test
    public void inlineDraftPatchComputesMinimalSurrogateSafeEdits() {
        InlineDraft draft = new InlineDraft("", 0, 0);
        InlineDraft.Patch first = draft.patch("Hello");
        assertEquals(0, first.deleteBefore);
        assertEquals("Hello", first.insert);
        draft.sent("Hello", 1000L);

        InlineDraft.Patch append = draft.patch("Hello world");
        assertEquals(0, append.deleteBefore);
        assertEquals(" world", append.insert);
        draft.sent("Hello world", 1500L);

        InlineDraft.Patch revise = draft.patch("Hello, world.");
        assertEquals(6, revise.deleteBefore);
        assertEquals(", world.", revise.insert);
        draft.sent("Hello, world.", 2000L);

        // Surrogate pair safety: two emojis sharing the same high surrogate (\uD83D)
        // must never split between high and low surrogate.
        InlineDraft emojiDraft = new InlineDraft("", 0, 0);
        emojiDraft.sent("hi \uD83D\uDE00", 1000L);
        InlineDraft.Patch emojiPatch = emojiDraft.patch("hi \uD83D\uDE01");
        assertEquals(2, emojiPatch.deleteBefore);
        assertEquals("\uD83D\uDE01", emojiPatch.insert);
    }

    @Test
    public void inlineDraftMatchesOrPendingBridgesBriefAccessibilityCacheLag() {
        InlineDraft draft = new InlineDraft("prefix ", 7, 7);
        draft.sent("你好", 1000L);

        // Normal refreshed accessibility snapshot matches.
        assertTrue(draft.matchesOrPending("prefix 你好", 9, 9, 1100L));
        // Stale pre-commit snapshot is accepted briefly within the grace window.
        assertTrue(draft.matchesOrPending("prefix ", 7, 7, 1200L));
        // Expired grace window refuses stale snapshot.
        assertFalse(draft.matchesOrPending("prefix ", 7, 7, 1500L));
        // Unrelated user edit is always refused, even inside the grace window.
        assertFalse(draft.matchesOrPending("prefix OTHER", 12, 12, 1050L));
    }

    @Test
    public void inputConnectionOnlyDraftTracksLivePatchesWithoutNodeText() {
        InlineDraft draft = InlineDraft.forInputConnection(-1);
        assertFalse(draft.tracksField());
        assertTrue(draft.matches(null, -1, -1));

        InlineDraft.Patch p1 = draft.patch("今天天氣");
        assertEquals(0, p1.deleteBefore);
        assertEquals("今天天氣", p1.insert);
        draft.sent("今天天氣", 100L);

        assertTrue(draft.matchesOrPending(null, -1, -1, 500L));
        InlineDraft.Patch p2 = draft.patch("今天天氣真好");
        assertEquals(0, p2.deleteBefore);
        assertEquals("真好", p2.insert);
    }
}
