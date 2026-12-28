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
            EditorSnapshot snapshot = observe(target, true);
            AccessibilityNodeInfo node = snapshot.node;
            DeliveryGuard.Observation live = snapshot.observation;
            if (!DeliveryGuard.matchesOrigin(target.key, target.inputKey, live)) {
                return DictationOutcome.REFUSED_TARGET_CHANGED;
            }
            boolean connected = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    && live.currentInput != null && live.currentInput.isAvailable()
                    && AccessibilityInput.connected(this);
            boolean useInputConnection = connected && !AccessibilityInput.composing(this);
            int a = live.selectionStart;
            int b = live.selectionEnd;
            String field = null;
            boolean readableNode = false;
            if (node != null) {
                CharSequence value = node.isShowingHintText() ? "" : node.getText();
                if (value == null && (a <= 0 && b <= 0)) value = "";
                if (value != null && value.length() <= 32768) {
                    if (a < 0 || b < 0) {
                        if (value.length() == 0) {
                            a = 0;
                            b = 0;
                        }
                    }
                    if (TextSplice.validRange(value, a, b)) {
                        field = value.toString();
                        readableNode = true;
                    }
                }
            }
            if (!useInputConnection) {
                if (node == null || !readableNode
                        || !node.getActionList().contains(
                                AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT)) {
                    return DictationOutcome.REFUSED_AMBIGUOUS;
                }
                CharSequence rawVal = node.isShowingHintText() ? "" : node.getText();
                if (rawVal instanceof android.text.Spanned && ((android.text.Spanned) rawVal)
                        .getSpans(0, rawVal.length(), android.text.style.CharacterStyle.class).length > 0) {
                    return DictationOutcome.REFUSED_AMBIGUOUS;
                }
            }
            if (target.draft == null) {
                DeliveryGuard guard = new DeliveryGuard(target.key, target.inputKey,
                        target.selectionPolicy, target.selectionStart, target.selectionEnd);
                DeliveryGuard.Write requiredWrite = useInputConnection
                        ? DeliveryGuard.Write.PRIMARY_COMMIT : DeliveryGuard.Write.SET_TEXT;
                if (guard.authorize(live, requiredWrite) != DeliveryGuard.Decision.ALLOW) {
                    return DictationOutcome.REFUSED_AMBIGUOUS;
                }
                target.draft = readableNode
                        ? new InlineDraft(field, a, b)
                        : InlineDraft.forInputConnection(Math.min(a, b));
            }
            InlineDraft draft = target.draft;
            long nowMs = android.os.SystemClock.elapsedRealtime();
            if (!draft.matchesOrPending(field, a, b, nowMs)) {
                return DictationOutcome.REFUSED_TARGET_CHANGED;
            }
            if (text.equals(draft.current())) return DictationOutcome.INSERTED;
            if (useInputConnection) {
                InlineDraft.Patch patch = draft.patch(text);
                CommitStatus status = AccessibilityInput.replaceBeforeCursor(
                        this, live.currentInput, patch.deleteBefore, patch.insert);
                if (status != CommitStatus.DISPATCHED) return DictationOutcome.UNCONFIRMED;
                draft.sent(text, nowMs);
                return DictationOutcome.DISPATCHED;
            }
            // Older plain EditText with no input connection. Recheck before a whole-field write.
            if (!node.refresh() || !stillFocused(target)) {
                return DictationOutcome.REFUSED_TARGET_CHANGED;
            }
            CharSequence latest = node.isShowingHintText() ? "" : node.getText();
            String latestStr = latest == null ? "" : latest.toString();
            int latestA = node.getTextSelectionStart();
            int latestB = node.getTextSelectionEnd();
            if ((latestA < 0 || latestB < 0) && latestStr.isEmpty()) {
                latestA = 0;
                latestB = 0;
            }
            if (!draft.matches(latestStr, latestA, latestB)) {
                return DictationOutcome.REFUSED_TARGET_CHANGED;
            }
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                    draft.contents(text));
            if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                return DictationOutcome.FAILED;
            }
            draft.sent(text, nowMs);
            CharSequence refreshed;
            if (node.refresh() && stillFocused(target) && (refreshed = node.getText()) != null
                    && draft.contents(text).contentEquals(refreshed)
                    && node.getActionList().contains(
                            AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_SELECTION)) {
                select(node, draft.end(), draft.end());
            }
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
        main.removeCallbacks(midKeyboard);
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

    private final Runnable midKeyboard = this::refresh;
    private final Runnable lateKeyboard = this::refresh;
    private final BubbleTrigger trigger = new BubbleTrigger();

    private void refresh() { refresh(false); }

    private boolean canCommitViaInput(InputSessionKey input) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && input != null && input.isAvailable()
                && AccessibilityInput.connected(this);
    }

    private void refresh(boolean focusedAgain) {
        if (instance != this) return;
        DeliveryGuard.Observation editor = observe(null, false).observation;
        boolean keyboard = keyboardTop() >= 0;
        FieldGuard.Verdict verdict = editor.focusedVerdict;
        boolean hasSelection = editor.selectionStart >= 0 && editor.selectionEnd >= 0;
        if (verdict == FieldGuard.Verdict.ELIGIBLE && (editor.focusedKey == null
                || (!hasSelection && !canCommitViaInput(editor.currentInput)))) {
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
            main.removeCallbacks(midKeyboard);
            main.postDelayed(midKeyboard, 450);
            main.removeCallbacks(lateKeyboard);
            main.postDelayed(lateKeyboard, 1200);
        }
    }

    private void settleKeyboard() {
        // Some IMEs announce the window before its opening or closing animation completes.
        main.removeCallbacks(refreshEditor);
        main.postDelayed(refreshEditor, 150);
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
        boolean hasSelection = editor.selectionStart >= 0 && editor.selectionEnd >= 0;
        if (editor.focusedVerdict != FieldGuard.Verdict.ELIGIBLE || editor.focusedKey == null
                || (!hasSelection && !canCommitViaInput(editor.currentInput))) return null;
        DeliveryGuard.SelectionPolicy policy = hasSelection && editor.selectionStart != editor.selectionEnd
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
        CharSequence existing = editor.isShowingHintText() ? "" : editor.getText();
        int start = snapshot.observation.selectionStart;
        int end = snapshot.observation.selectionEnd;
        if (existing == null && start == 0 && end == 0) existing = "";
        if (existing == null || !TextSplice.validRange(existing, start, end)) {
            return DictationOutcome.REFUSED_AMBIGUOUS;
        }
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
     * Finds the focused editable node even when another interactive window (such as the IME
     * or an in-app overlay panel like WeChat's chat footer) temporarily holds active window focus.
     */
    private AccessibilityNodeInfo findFocusedEditorNode(InputSessionKey input) {
        AccessibilityNodeInfo direct = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        String wantedPkg = input == null ? null : input.packageName;
        if (direct != null && direct.isEditable() && direct.isFocused()
                && (wantedPkg == null || wantedPkg.equals(packageOf(direct)))) {
            return direct;
        }
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows != null) {
            AccessibilityNodeInfo fallback = null;
            for (AccessibilityWindowInfo window : windows) {
                if (window == null || window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) {
                    continue;
                }
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                String rootPkg = packageOf(root);
                boolean matchesInputPkg = wantedPkg != null && wantedPkg.equals(rootPkg);
                AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                if (focused != null && focused.isEditable() && focused.isFocused()) {
                    if (matchesInputPkg) return focused;
                    if (fallback == null) fallback = focused;
                } else if (matchesInputPkg) {
                    AccessibilityNodeInfo nested = findFocusedEditableInTree(root, 256);
                    if (nested != null) return nested;
                }
            }
            if (fallback != null) return fallback;
        }
        return direct;
    }

    private static AccessibilityNodeInfo findFocusedEditableInTree(
            AccessibilityNodeInfo root, int maxNodes) {
        // Traverse last-child-first so bottom-docked chat composers (e.g. WeChat ChatFooter)
        // are inspected before large message lists.
        java.util.ArrayDeque<AccessibilityNodeInfo> stack = new java.util.ArrayDeque<>();
        stack.push(root);
        int visited = 0;
        while (!stack.isEmpty() && visited < maxNodes) {
            AccessibilityNodeInfo current = stack.pop();
            if (current == null) continue;
            visited++;
            if (current.isEditable() && current.isFocused() && current.isEnabled()) {
                return current;
            }
            int children = current.getChildCount();
            int start = Math.max(0, children - maxNodes);
            for (int i = start; i < children; i++) {
                AccessibilityNodeInfo child = current.getChild(i);
                if (child != null) stack.push(child);
            }
        }
        return null;
    }

    private static String packageOf(AccessibilityNodeInfo node) {
        if (node == null || node.getPackageName() == null) return null;
        return node.getPackageName().toString();
    }

    private boolean isApplicationWindowNode(AccessibilityNodeInfo node) {
        if (node == null) return false;
        AccessibilityWindowInfo win = node.getWindow();
        return win == null || win.getType() == AccessibilityWindowInfo.TYPE_APPLICATION;
    }

    /**
     * Reacquires the real focused editor and current input session immediately before a write.
     * The captured node is never trusted as the current target on its own.
     */
    private EditorSnapshot observe(DictationTarget target, boolean readText) {
        InputSessionKey input = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? AccessibilityInput.snapshot(this) : null;
        AccessibilityNodeInfo node = findFocusedEditorNode(input);
        String owner = packageOf(node);
        FieldGuard.Verdict nodeVerdict = node == null ? FieldGuard.Verdict.NOT_EDITABLE
                : FieldGuard.classify(node.isEditable(), node.isPassword(), node.getInputType(), owner);
        FieldGuard.Verdict inputVerdict = input == null ? FieldGuard.Verdict.NOT_EDITABLE
                : FieldGuard.classifyInput(input.inputType, input.packageName);
        FieldGuard.Verdict verdict = nodeVerdict;
        if (FieldGuard.isProtected(inputVerdict)) verdict = inputVerdict;
        boolean sameOwner = input == null || owner == null || owner.equals(input.packageName);
        boolean connectedToInput = canCommitViaInput(input);
        // Some custom editors (such as WeChat's chat footer) transiently report isVisibleToUser=false
        // while overlapped by IME/panel chrome even though Android's InputConnection is live on them.
        boolean visibleEnough = node != null && (node.isVisibleToUser()
                || (connectedToInput && sameOwner && node.isEditable()));
        if ((!sameOwner || node != null && (!node.isFocused() || !visibleEnough
                || !node.isEnabled())) && !FieldGuard.isProtected(verdict)) {
            verdict = FieldGuard.Verdict.NOT_EDITABLE;
        }

        // Web views, launcher search, and custom chat composers can expose a live input session
        // even when no editable AccessibilityNodeInfo is available.
        boolean sameInputWhileNodeRefreshes = target != null && target.node != null
                && target.inputKey != null && target.inputKey.matches(input)
                && nodeVerdict == FieldGuard.Verdict.NOT_EDITABLE
                && (node == null || node.getWindowId() == target.key.windowId);
        boolean preferInput = target != null
                ? target.node == null || sameInputWhileNodeRefreshes
                : verdict != FieldGuard.Verdict.ELIGIBLE;
        // Ignore a non-editable focus node belonging to a non-application window (e.g. IME).
        boolean nodeAbsentOrNonApp = node == null || !isApplicationWindowNode(node);
        boolean virtualNodeActive = node != null && node.isFocused() && node.isEnabled()
                && (node.isVisibleToUser() || connectedToInput);
        boolean continuingInputOnly = target != null && target.node == null
                && target.inputKey != null && target.inputKey.matches(input) && sameOwner;
        boolean inputOnly = preferInput && inputVerdict == FieldGuard.Verdict.ELIGIBLE
                && !FieldGuard.isProtected(verdict) && !FieldGuard.isProtected(nodeVerdict)
                && (continuingInputOnly || BubbleTrigger.virtualEditor(
                        nodeAbsentOrNonApp, sameOwner && owner != null,
                        virtualNodeActive, nodeVerdict, inputVerdict))
                && connectedToInput;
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
            if ((start < 0 || end < 0) && (node.isShowingHintText()
                    || node.getText() == null || node.getText().length() == 0)) {
                start = 0;
                end = 0;
            }
        }
        boolean inputRequired = input != null || (target != null && target.inputKey != null);
        boolean textReadable = readText && node != null && verdict == FieldGuard.Verdict.ELIGIBLE
                && key != null && sameNode
                && (node.isShowingHintText() || node.getText() != null);
        return new EditorSnapshot(node, new DeliveryGuard.Observation(key, verdict, sameNode, input,
                inputRequired, textReadable, start, end));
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
