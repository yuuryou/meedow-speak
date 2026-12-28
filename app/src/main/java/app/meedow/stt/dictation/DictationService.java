package app.meedow.stt.dictation;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.InputMethod;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import app.meedow.stt.bubble.BubbleService;
import app.meedow.stt.ui.Permissions;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;


public final class DictationService extends AccessibilityService {

    /** What the bubble needs to know to decide whether it should be on screen. */
    public static final class Environment {
        /** True when an on-screen keyboard window is present. */
        public final boolean keyboardVisible;
        public final long visit;
        /** The verdict for the focused field, or NOT_EDITABLE when there is none. */
        public final FieldGuard.Verdict verdict;

        Environment(boolean keyboardVisible, FieldGuard.Verdict verdict) {
            this(keyboardVisible, verdict, 0);
        }

        Environment(boolean keyboardVisible, FieldGuard.Verdict verdict, long visit) {
            this.visit = visit;
            this.keyboardVisible = keyboardVisible;
            this.verdict = verdict;
        }

        /** Only a focused, eligible text editor with the on-screen keyboard open. */
        public boolean ready() {
            return BubbleTrigger.visible(keyboardVisible, verdict);
        }

        /** True when a field is focused but must never receive dictation. */
        public boolean protectedField() {
            return verdict == FieldGuard.Verdict.PASSWORD
                    || verdict == FieldGuard.Verdict.NUMERIC
                    || verdict == FieldGuard.Verdict.PHONE
                    || verdict == FieldGuard.Verdict.PROTECTED_APP;
        }
    }

    public interface Listener {
        void onEnvironment(Environment environment);
    }

    private static volatile DictationService instance;
    private static volatile Environment environment =
            new Environment(false, FieldGuard.Verdict.NOT_EDITABLE);
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable refreshEditor = this::refresh;
    private boolean bubbleBound;
    private final ServiceConnection bubbleConnection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) { }
        @Override public void onServiceDisconnected(ComponentName name) { }

        @Override public void onBindingDied(ComponentName name) {
            unbindBubble();
            refresh();
        }
    };

    /** Rechecks overlay permission when the user returns from system Settings. */
    public static void refreshBubble() {
        DictationService service = instance;
        if (service != null) service.refresh();
    }

    private void syncBubble(Environment current) {
        if (!Permissions.hasOverlay(this)) {
            unbindBubble();
        } else if (current.ready() && !bubbleBound) {
            bubbleBound = bindService(new Intent(this, BubbleService.class), bubbleConnection,
                    Context.BIND_AUTO_CREATE);
            if (!bubbleBound) app.meedow.stt.ErrorLog.record(this, app.meedow.stt.ErrorLog.Code.OVERLAY_BIND);
        }
    }

    private void unbindBubble() {
        if (!bubbleBound) return;
        bubbleBound = false;
        try {
            unbindService(bubbleConnection);
        } catch (IllegalArgumentException ignored) { }
    }


    // --- static surface used by the bubble and the app ---

    public static void addListener(Listener listener) {
        LISTENERS.add(listener);
        listener.onEnvironment(environment);
    }

    public static void removeListener(Listener listener) {
        LISTENERS.remove(listener);
    }

    public static Environment environment() {
        return environment;
    }

    /** True when Android has the service switched on. */
    public static boolean isEnabled(Context context) {
        String enabled = Settings.Secure.getString(context.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null || enabled.isEmpty()) return false;
        ComponentName component = new ComponentName(context, DictationService.class);
        String flat = component.flattenToString();
        String shortForm = component.flattenToShortString();
        for (String entry : enabled.split(":")) {
            String trimmed = entry.trim();
            if (trimmed.equalsIgnoreCase(flat) || trimmed.equalsIgnoreCase(shortForm)) return true;
        }
        return false;
    }

    /**
     * Captures the field a dictation is starting in, after the user's explicit press.
     *
     * @return the immutable session target, or null when there is no eligible field right now
     */
    public static DictationTarget beginDictation() {
        DictationService service = instance;
        if (service == null) return null;
        return service.capture();
    }

    /**
     * Inserts the finalized text into the field the dictation started in.
     *
     * Every write reacquires the focused editor and current input session. A changed,
     * protected or uncertain target refuses. Once commitText has been dispatched, no later
     * write is attempted. Must be called on the main thread; callers are main-thread listeners.
     */
    public static boolean stillFocused(DictationTarget target) {
        DictationService service = instance;
        return service != null && target != null && DeliveryGuard.matchesOrigin(
                target.key, target.inputKey, service.observe(target, false).observation);
    }

    public static DictationOutcome submit(DictationTarget target, String text) {
        DictationService service = instance;
        if (service == null) return DictationOutcome.REFUSED_NO_TARGET;
        if (target == null) return DictationOutcome.REFUSED_NO_TARGET;
        if (text == null || text.trim().isEmpty()) return DictationOutcome.REFUSED_NO_TARGET;
        if (target.draft == null) return service.insert(target, text);
        DictationOutcome result = service.updateDraft(target,text);
        target.draft = null;
        return result;
    }

    /** Keep a single tentative range. Never append again after a disputed draft. */
    public static void preview(DictationTarget target, String text) {
        DictationService service = instance;
        if (service == null || target == null || text == null || text.trim().isEmpty()
                || text.length() > 8192 || !environment.ready()) return;
        service.updateDraft(target,text);
    }

    public static void discardDraft(DictationTarget target) {
        if (target == null || target.draft == null) return;
        if (instance != null) instance.updateDraft(target,target.draft.original());
        target.draft = null;
    }

    private static boolean select(AccessibilityNodeInfo node, int start, int end) {
        Bundle range = new Bundle();
        range.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT,start);
        range.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT,end);
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION,range);
    }

    private DictationOutcome updateDraft(DictationTarget target, String text) {
        try {
            EditorSnapshot snapshot = observe(target,true);
            AccessibilityNodeInfo node = snapshot.node;
            DeliveryGuard.Observation live = snapshot.observation;
            if (!DeliveryGuard.matchesOrigin(target.key,target.inputKey,live) || node == null)
                return DictationOutcome.REFUSED_TARGET_CHANGED;
            int a = node.getTextSelectionStart(), b = node.getTextSelectionEnd();
            CharSequence value = node.isShowingHintText() ? "" : node.getText();
            if (value == null && a == 0 && b == 0 && target.inputKey != null) value = "";
            if (value == null || value.length() > 32768 || !TextSplice.validRange(value,a,b)
                    || !node.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_SELECTION))
                return DictationOutcome.REFUSED_AMBIGUOUS;
            String field = value.toString();
            boolean connected = target.inputKey != null && AccessibilityInput.connected(this);
            boolean useRange = connected && !AccessibilityInput.composing(this);
            if (!useRange && (!node.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT)
                    || value instanceof android.text.Spanned && ((android.text.Spanned)value).getSpans(
                    0,value.length(),android.text.style.CharacterStyle.class).length > 0))
                return DictationOutcome.REFUSED_AMBIGUOUS;
            if (target.draft == null) {
                DeliveryGuard guard = new DeliveryGuard(target.key,target.inputKey,target.selectionPolicy,
                        target.selectionStart,target.selectionEnd);
                if (guard.authorize(live, DeliveryGuard.Write.PRIMARY_COMMIT) != DeliveryGuard.Decision.ALLOW)
                    return DictationOutcome.REFUSED_AMBIGUOUS;
                target.draft = new InlineDraft(field,a,b);
            }
            InlineDraft draft = target.draft;
            if (!draft.matches(field,a,b)) return DictationOutcome.REFUSED_TARGET_CHANGED;
            if (text.equals(draft.current())) return DictationOutcome.INSERTED;
            if (useRange) {
                if (Math.min(a,b) != draft.start || Math.max(a,b) != draft.end()) {
                    CharSequence liveText;
                    if (!select(node,draft.start,draft.end()) || !node.refresh()
                            || node.getTextSelectionStart() != draft.start || node.getTextSelectionEnd() != draft.end()
                            || (liveText = node.getText()) == null || !field.contentEquals(liveText)
                            || !stillFocused(target))
                        return DictationOutcome.REFUSED_AMBIGUOUS;
                }
                CommitStatus status = AccessibilityInput.commit(this,live.currentInput,text);
                if (status != CommitStatus.DISPATCHED) return DictationOutcome.UNCONFIRMED;
                draft.sent(text);
                return DictationOutcome.DISPATCHED;
            }
            // Older plain EditText with no input connection. Recheck before a whole-field write.
            if (!node.refresh() || !stillFocused(target) || node.getText() == null
                    || !draft.matches(node.getText().toString(),node.getTextSelectionStart(),node.getTextSelectionEnd()))
                return DictationOutcome.REFUSED_TARGET_CHANGED;
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,draft.contents(text));
            if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args)) return DictationOutcome.FAILED;
            draft.sent(text);
            CharSequence refreshed;
            if (node.refresh() && stillFocused(target) && (refreshed = node.getText()) != null
                    && draft.contents(text).contentEquals(refreshed))
                select(node,draft.end(),draft.end());
            return DictationOutcome.INSERTED_FALLBACK;
        } catch (RuntimeException unavailable) {
            return DictationOutcome.UNCONFIRMED;
        }
    }

    // --- service lifecycle ---

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        refresh();
    }

    @Override
    public void onDestroy() {
        main.removeCallbacks(lateKeyboard);
        if (instance == this) instance = null;
        main.removeCallbacks(refreshEditor);
        unbindBubble();
        publish(new Environment(false, FieldGuard.Verdict.NOT_EDITABLE));
        super.onDestroy();
    }

    @Override
    public void onInterrupt() {
        // Nothing to interrupt: this service performs no speech output.
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        int type = event.getEventType();
        if (type == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            AccessibilityNodeInfo source = event.getSource();
            refresh(source != null && source.isFocused() && source.isEditable());
            settleKeyboard();
            return;
        }
        if (type != AccessibilityEvent.TYPE_VIEW_FOCUSED
                && type != AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            return;
        }
        refresh(type == AccessibilityEvent.TYPE_VIEW_FOCUSED);
        if (type != AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED) settleKeyboard();
    }

    // --- environment ---

    @Override
    public InputMethod onCreateInputMethod() {
        return AccessibilityInput.create(this, () -> {
            main.removeCallbacks(refreshEditor);
            main.post(refreshEditor);
            checkLateKeyboard();
        });
    }

    private final Runnable lateKeyboard = this::refresh;
    private final BubbleTrigger trigger = new BubbleTrigger();

    private void refresh() { refresh(false); }

    private void refresh(boolean focusedAgain) {
        if (instance != this) return;
        DeliveryGuard.Observation editor = observe(null, false).observation;
        boolean keyboard = keyboardTop() >= 0;
        FieldGuard.Verdict verdict = editor.focusedVerdict;
        if (verdict == FieldGuard.Verdict.ELIGIBLE && (editor.focusedKey == null
                || editor.selectionStart < 0 || editor.selectionEnd < 0)) {
            verdict = FieldGuard.Verdict.NOT_EDITABLE;
        }
        if (keyboard && verdict == FieldGuard.Verdict.NOT_EDITABLE && !environment.keyboardVisible)
            app.meedow.stt.ErrorLog.record(this, app.meedow.stt.ErrorLog.Code.EDITOR_UNAVAILABLE);
        long visit = trigger.visit(keyboard, verdict, editor.focusedKey, editor.currentInput, focusedAgain);
        publish(new Environment(keyboard, verdict, visit));
    }

    public static int keyboardTop() {
        DictationService service = instance;
        if (service == null) return -1;
        List<AccessibilityWindowInfo> windows = service.getWindows();
        if (windows == null) return -1;
        for (AccessibilityWindowInfo window : windows) {
            if (window != null && window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                android.graphics.Rect bounds = new android.graphics.Rect();
                window.getBoundsInScreen(bounds);
                if (!bounds.isEmpty() && bounds.bottom > 0) return Math.max(0, bounds.top);
            }
        }
        return -1;
    }

    private void checkLateKeyboard() {
        if (!environment.ready()) {
            main.removeCallbacks(lateKeyboard);
            main.postDelayed(lateKeyboard, 1200);
        }
    }

    private void settleKeyboard() {
        // Some IMEs announce the window before its opening or closing animation completes.
        main.removeCallbacks(refreshEditor);
        main.postDelayed(refreshEditor, 300);
        checkLateKeyboard();
    }

    private void publish(Environment next) {
        environment = next;
        for (Listener listener : LISTENERS) listener.onEnvironment(next);
        if (instance == this) syncBubble(next);
    }

    private DictationTarget capture() {
        EditorSnapshot snapshot = observe(null, false);
        DeliveryGuard.Observation editor = snapshot.observation;
        if (editor.focusedVerdict != FieldGuard.Verdict.ELIGIBLE || editor.focusedKey == null
                || editor.selectionStart < 0 || editor.selectionEnd < 0) return null;
        DeliveryGuard.SelectionPolicy policy = editor.selectionStart != editor.selectionEnd
                ? DeliveryGuard.SelectionPolicy.REPLACE_VERIFIED_SELECTION
                : DeliveryGuard.SelectionPolicy.INSERT_AT_CURSOR;
        return new DictationTarget(snapshot.node, editor.focusedKey, editor.currentInput, policy,
                editor.selectionStart, editor.selectionEnd);
    }

    // --- insertion ---

    private DictationOutcome insert(DictationTarget target, String text) {
        DeliveryGuard guard = new DeliveryGuard(target.key, target.inputKey,
                target.selectionPolicy, target.selectionStart, target.selectionEnd);

        EditorSnapshot snapshot = observe(target, false);
        DeliveryGuard.Decision decision = guard.authorize(snapshot.observation,
                DeliveryGuard.Write.PRIMARY_COMMIT);
        if (decision != DeliveryGuard.Decision.ALLOW) return outcomeFor(decision);

        // A pending IME composition can absorb a commit and replace the last typed word.
        // Use the guarded splice only for readable plain fields with a verified range.
        boolean spliceComposition = target.inputKey != null && snapshot.node != null
                && AccessibilityInput.composing(this) && snapshot.node.getActionList().contains(
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT);
        if (target.inputKey != null && !spliceComposition && AccessibilityInput.connected(this)) {
            CommitStatus status = AccessibilityInput.commit(this, snapshot.observation.currentInput, text);
            if (status == CommitStatus.REFUSED || status == CommitStatus.NONE) {
                // The input connection changed after the recheck. Never try another writer.
                return DictationOutcome.REFUSED_AMBIGUOUS;
            }
            guard.markCommit(status);
            if (status == CommitStatus.DISPATCHED) return DictationOutcome.DISPATCHED;
            if (status == CommitStatus.UNKNOWN) return DictationOutcome.UNCONFIRMED;
            if (status == CommitStatus.CONFIRMED) return DictationOutcome.INSERTED;
        }

        snapshot = observe(target, true);
        decision = guard.authorize(snapshot.observation, DeliveryGuard.Write.SET_TEXT);
        if (decision != DeliveryGuard.Decision.ALLOW) return outcomeFor(decision);

        AccessibilityNodeInfo editor = snapshot.node;
        CharSequence existing = editor.getText();
        int start = snapshot.observation.selectionStart;
        int end = snapshot.observation.selectionEnd;
        if (existing == null || editor.isShowingHintText()
                || !TextSplice.validRange(existing, start, end)) return DictationOutcome.REFUSED_AMBIGUOUS;
        TextSplice.Result result = TextSplice.splice(existing.toString(), start, end, text);
        Bundle arguments = new Bundle();
        arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                result.text);
        if (editor.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)) {
            // Cursor placement is a separate write, so it gets its own target recheck.
            EditorSnapshot cursor = observe(target, false);
            if (cursor.node != null
                    && guard.authorize(cursor.observation, DeliveryGuard.Write.SET_SELECTION)
                    == DeliveryGuard.Decision.ALLOW) {
                Bundle selection = new Bundle();
                selection.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT,
                        result.cursor);
                selection.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT,
                        result.cursor);
                cursor.node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selection);
            }
            return DictationOutcome.INSERTED_FALLBACK;
        }

        return DictationOutcome.FAILED;
    }

    /**
     * Reacquires the real focused editor and current input session immediately before a write.
     * The captured node is never trusted as the current target on its own.
     */
    private EditorSnapshot observe(DictationTarget target, boolean readText) {
        AccessibilityNodeInfo node = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        String owner = node == null || node.getPackageName() == null
                ? null : node.getPackageName().toString();
        FieldGuard.Verdict nodeVerdict = node == null ? FieldGuard.Verdict.NOT_EDITABLE
                : FieldGuard.classify(node.isEditable(), node.isPassword(), node.getInputType(), owner);
        InputSessionKey input = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? AccessibilityInput.snapshot(this) : null;
        FieldGuard.Verdict inputVerdict = input == null ? FieldGuard.Verdict.NOT_EDITABLE
                : FieldGuard.classifyInput(input.inputType, input.packageName);
        FieldGuard.Verdict verdict = nodeVerdict;
        if (FieldGuard.isProtected(inputVerdict)) verdict = inputVerdict;
        boolean sameOwner = input == null || owner == null || owner.equals(input.packageName);
        if ((!sameOwner || node != null && (!node.isFocused() || !node.isVisibleToUser()
                || !node.isEnabled())) && !FieldGuard.isProtected(verdict)) {
            verdict = FieldGuard.Verdict.NOT_EDITABLE;
        }

        // Web views and launcher search can expose an input session before an editable node.
        // The platform generation identifies that editor. Only offsets are tracked.
        boolean sameInputWhileNodeRefreshes = target != null && target.node != null
                && target.inputKey != null && target.inputKey.matches(input)
                && nodeVerdict == FieldGuard.Verdict.NOT_EDITABLE
                && (node == null || node.getWindowId() == target.key.windowId);
        boolean preferInput = target != null
                ? target.node == null || sameInputWhileNodeRefreshes
                : nodeVerdict != FieldGuard.Verdict.ELIGIBLE;
        // A stale EditorInfo can outlive the field. For node-less web editors, require
        // a live Android input connection, a valid selection and no conflicting focus.
        boolean inputOnly = preferInput && inputVerdict == FieldGuard.Verdict.ELIGIBLE
                && input.hasSelection() && !FieldGuard.isProtected(verdict)
                && BubbleTrigger.virtualEditor(node == null, sameOwner && owner != null,
                    node != null && node.isFocused() && node.isEnabled() && node.isVisibleToUser(),
                    nodeVerdict, inputVerdict)
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && AccessibilityInput.connected(this);
        TargetKey key = null;
        int start = -1;
        int end = -1;
        boolean sameNode = false;
        if (inputOnly) {
            verdict = FieldGuard.Verdict.ELIGIBLE;
            key = sameInputWhileNodeRefreshes ? target.key
                    : TargetKey.of(input.packageName, -1, input.fieldName, "InputConnection");
            sameNode = true;
            node = null;
            start = input.selectionStart;
            end = input.selectionEnd;
        } else if (node != null && owner != null && verdict == FieldGuard.Verdict.ELIGIBLE) {
            key = keyFor(node, owner);
            sameNode = target != null && node.equals(target.node);
            start = node.getTextSelectionStart();
            end = node.getTextSelectionEnd();
            if ((start < 0 || end < 0) && input != null && input.hasSelection()) {
                start = input.selectionStart;
                end = input.selectionEnd;
            }
        }
        boolean inputRequired = input != null || (target != null && target.inputKey != null);
        return new EditorSnapshot(node, new DeliveryGuard.Observation(key, verdict, sameNode, input,
                inputRequired, readText && node != null && verdict == FieldGuard.Verdict.ELIGIBLE
                && key != null && sameNode && node.getText() != null, start, end));
    }

    private TargetKey keyFor(AccessibilityNodeInfo node, String owner) {
        String nodeId = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? NodeIdentity.uniqueId(node) : null;
        CharSequence className = node.getClassName();
        return TargetKey.of(owner, node.getWindowId(), nodeId, node.getViewIdResourceName(),
                className == null ? null : className.toString());
    }

    private static DictationOutcome outcomeFor(DeliveryGuard.Decision decision) {
        switch (decision) {
            case REFUSED_PROTECTED:
                return DictationOutcome.REFUSED_PROTECTED;
            case REFUSED_AMBIGUOUS:
                return DictationOutcome.REFUSED_AMBIGUOUS;
            case BLOCKED_UNCERTAIN:
                return DictationOutcome.UNCONFIRMED;
            case REFUSED_TARGET_CHANGED:
            case ALLOW:
            default:
                return DictationOutcome.REFUSED_TARGET_CHANGED;
        }
    }


    private static final class EditorSnapshot {
        final AccessibilityNodeInfo node;
        final DeliveryGuard.Observation observation;

        EditorSnapshot(AccessibilityNodeInfo node, DeliveryGuard.Observation observation) {
            this.node = node;
            this.observation = observation;
        }
    }
}
