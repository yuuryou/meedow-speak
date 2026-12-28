package app.meedow.stt.bubble;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.TextView;

import app.meedow.stt.LocaleOverride;
import app.meedow.stt.MeedowApp;
import app.meedow.stt.R;
import app.meedow.stt.Settings;
import app.meedow.stt.audio.RecordingController;
import app.meedow.stt.audio.RecordingService;
import app.meedow.stt.dictation.DictationOutcome;
import app.meedow.stt.dictation.DictationService;
import app.meedow.stt.dictation.DictationTarget;
import app.meedow.stt.dictation.TargetKey;
import app.meedow.stt.ui.Permissions;
import app.meedow.stt.ui.WaveformView;


public final class BubbleService extends Service
        implements RecordingController.Listener, DictationService.Listener {

    /** Hold threshold. Long enough to avoid accidental holds, short enough to feel direct. */
    private static final long LONG_PRESS_MILLIS = 220L;
    /** How long a confirmed insertion stays on the panel before the panel clears. */
    private static final long CONFIRM_MILLIS = 2500L;
    /** Distance from the screen edge the bubble docks at. */
    private static final int EDGE_MARGIN = 12;

    private final IBinder binder = new Binder();
    private boolean starting;

    private enum EndRequest { NONE, SUBMIT, CANCEL }
    private EndRequest endRequest = EndRequest.NONE;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final SharedPreferences.OnSharedPreferenceChangeListener settingsListener =
            (preferences, key) -> {
                if (Settings.isBubbleAppearanceKey(key) || "cn".equals(key) || "dictation_language".equals(key)) {
                    main.post(this::applyAppearance);
                } else if (Settings.isContinuousListeningKey(key)) {
                    main.post(this::applyContinuousSetting);
                }
            };

    private WindowManager windowManager;
    private View root;
    private ImageButton mic;
    private boolean dot;
    private long dismissedVisit = -1;
    private long visibleVisit = -1;
    private TextView dropZone;
    private android.media.ToneGenerator toneGenerator;
    private int originX, originY;
    private boolean dropping;
    private final Runnable shrink = () -> setDot(true);

    private void playCue(boolean startingTone) {
        if (!Settings.get(this).soundCues()) return;
        try {
            if (toneGenerator == null) {
                toneGenerator = new android.media.ToneGenerator(
                        android.media.AudioManager.STREAM_NOTIFICATION, 45);
            }
            toneGenerator.startTone(startingTone
                    ? android.media.ToneGenerator.TONE_PROP_BEEP
                    : android.media.ToneGenerator.TONE_PROP_ACK, 85);
        } catch (RuntimeException unavailable) {
            // Optional audio cue must never block or fail dictation.
        }
    }

    private void hapticTick() {
        if (mic != null && Settings.get(this).hapticFeedback()) {
            mic.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private void setDot(boolean small) {
        if (root == null || (small && (starting || recording || target != null))) return;
        dot = small;
        mic.setImageResource(small ? 0 : R.drawable.ic_bubble_cat);
        mic.setContentDescription(getString(small ? R.string.expand_mic : R.string.bubble_mic));
        applyAppearance();
    }

    private void armIdle() {
        main.removeCallbacks(shrink);
        int idleSeconds = Settings.get(this).bubbleIdleSeconds();
        if (idleSeconds <= 0) return;
        if (!recording && !starting && !dot && target == null && visibleVisit >= 0) {
            main.postDelayed(shrink, idleSeconds * 1000L);
        }
    }

    private void updateDrop(float x, float y) {
        if (dropZone == null) {
            TextView zone = new TextView(this);
            zone.setText(R.string.hide_once);
            zone.setGravity(Gravity.CENTER);
            zone.setTextColor(android.graphics.Color.WHITE);
            zone.setBackgroundColor(0xff18575b);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    Math.min(dp(260), getResources().getDisplayMetrics().widthPixels - dp(16)),
                    dp(64), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.y = dp(28);
            lp.alpha = 0.8f;
            try {
                windowManager.addView(zone, lp);
                dropZone = zone;
            } catch (RuntimeException revoked) { return; }
        }
        int[] pos = new int[2];
        dropZone.getLocationOnScreen(pos);
        dropping = x >= pos[0] && x < pos[0] + dropZone.getWidth()
                && y >= pos[1] && y < pos[1] + dropZone.getHeight();
        dropZone.setBackgroundColor(dropping ? 0xffb62636 : 0xff18575b);
    }

    private void clearDrop() {
        if (dropZone != null) {
            try { windowManager.removeView(dropZone); }
            catch (IllegalArgumentException detached) { /* already removed */ }
            dropZone = null;
        }
        dropping = false;
    }

    private void endDrag() {
        boolean dismiss = dropping;
        clearDrop();
        if (!dismiss) {
            snapToNearestEdge();
            return;
        }
        main.removeCallbacks(shrink);
        visibleVisit = -1;
        dismissedVisit = DictationService.environment().visit;
        modes.reset();
        if (starting || recording) requestEnd(EndRequest.CANCEL);
        root.setVisibility(View.GONE);
        params.x = originX;
        params.y = originY;
        applyLayout();
    }
    private ImageButton done;
    private ImageButton cancel;
    private View actions;
    private View panelContainer;
    private TextView panel, script;
    private boolean invalidated;
    private void refreshScript() {
        Settings settings = Settings.get(this);
        boolean cn = settings.flag("cn");
        script.setText(cn ? "簡" : "繁");
        script.setContentDescription(getString(cn ? R.string.cn_mode : R.string.tw_mode));
        script.setVisibility(dot || settings.dictationLanguage() == app.meedow.stt.engine.SpeechEngine.Language.EN
                ? View.GONE : View.VISIBLE);
        script.setAlpha(settings.bubbleAlpha());
    }
    private WaveformView waveform;
    private WindowManager.LayoutParams params;

    private RecordingController controller;
    private PressGesture gesture;
    private RecordingModes modes;
    private ContinuousSession continuousSession;

    /** The field this dictation started in. Held until the text is inserted or refused. */
    private DictationTarget target;
    /** Tracks the last field and utterance committed in continuous mode for clean spacing. */
    private TargetKey lastCommittedKey;
    private String lastCommittedText = "";
    /** True while the active recording was started in continuous listening mode. */
    private boolean continuousActive;
    /** True once Cancel was pressed, so the finished transcript is thrown away. */
    private boolean cancelling;
    private boolean recording;

    private boolean problemShowing;
    /** True while showing the live model download progress message on the bubble panel. */
    private boolean showingDownloadNotice;

    private final Runnable clearConfirmation = () -> {
        if (!recording && !problemShowing) {
            hidePanel();
        }
    };

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(app.meedow.stt.ThemeOverride.wrap(LocaleOverride.wrap(base)));
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        controller = MeedowApp.of(this).controller();

        if (!Permissions.hasOverlay(this)) {
            // Without the permission there is nothing to draw. Stop rather than fail quietly.
            return;
        }

        windowManager = getSystemService(WindowManager.class);
        if (windowManager == null) return;
        LayoutInflater inflater = LayoutInflater.from(this);
        root = inflater.inflate(R.layout.bubble_overlay, null);
        mic = root.findViewById(R.id.bubble_mic);
        script = root.findViewById(R.id.script);
        script.setFilterTouchesWhenObscured(true);
        script.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) main.removeCallbacks(shrink);
            if (event.getActionMasked() == MotionEvent.ACTION_CANCEL
                    || event.getActionMasked() == MotionEvent.ACTION_UP) armIdle();
            return false;
        });
        script.setOnClickListener(v -> {
            if (starting || target != null && !continuousActive) return;
            Settings settings = Settings.get(this);
            settings.flag("cn", !settings.flag("cn"));
            refreshScript();
            script.announceForAccessibility(script.getContentDescription());
            if (recording && continuousActive) requestEnd(EndRequest.SUBMIT);
            armIdle();
        });
        refreshScript();
        done = root.findViewById(R.id.bubble_done);
        cancel = root.findViewById(R.id.bubble_cancel);
        actions = root.findViewById(R.id.bubble_actions);
        panelContainer = root.findViewById(R.id.bubble_panel);
        panel = root.findViewById(R.id.bubble_text);
        waveform = root.findViewById(R.id.bubble_waveform);

        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                // Not focusable: the keyboard underneath must stay the input method.
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        dockToRightEdge();

        continuousSession = new ContinuousSession(Settings.get(this).continuousListening());
        modes = new RecordingModes(command -> {
            if (command == RecordingModes.Command.START) startDictation();
            else if (command == RecordingModes.Command.STOP) submitDictation();
        });
        gesture = new PressGesture(new PressGesture.Listener() {
            @Override
            public void onEvent(PressGesture.Event event) {
                if (dot) {
                    if (event == PressGesture.Event.TAP) setDot(false);
                    return;
                }
                if (continuousSession.isEnabled()) {
                    if (event == PressGesture.Event.TAP) {
                        onContinuousBubbleTap();
                    }
                    return;
                }
                modes.onEvent(event);
            }

            @Override
            public void onDrag(float dx, float dy) {
                move(dx, dy);
            }
        }, new HandlerScheduler(new Handler(Looper.getMainLooper())),
                LONG_PRESS_MILLIS, ViewConfiguration.get(this).getScaledTouchSlop());
        // Wispr Flow returns the bubble to the nearest edge when a drag ends.
        gesture.setDragListener(this::endDrag);

        mic.setOnClickListener(view -> {
            if (dot) setDot(false);
            else if (continuousSession.isEnabled()) onContinuousBubbleTap();
            else modes.onEvent(PressGesture.Event.TAP);
            armIdle();
        });
        mic.setOnTouchListener((view, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    main.removeCallbacks(shrink);
                    originX = params.x;
                    originY = params.y;
                    gesture.onDown(event.getPointerId(0), event.getRawX(), event.getRawY());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    gesture.onMove(event.getPointerId(0), event.getRawX(), event.getRawY());
                    if (gesture.isDragging()) updateDrop(event.getRawX(), event.getRawY());
                    return true;
                case MotionEvent.ACTION_UP:
                    if (gesture.isDragging()) updateDrop(event.getRawX(), event.getRawY());
                    gesture.onUp(event.getPointerId(0));
                    armIdle();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    clearDrop();
                    gesture.onCancel();
                    armIdle();
                    return true;
                default:
                    return false;
            }
        });
        // Refuse touches that arrive while something else covers the bubble.
        mic.setFilterTouchesWhenObscured(true);
        done.setFilterTouchesWhenObscured(true);
        cancel.setFilterTouchesWhenObscured(true);

        done.setOnClickListener(view -> {
            modes.reset();
            submitDictation();
        });
        cancel.setOnClickListener(view -> cancelDictation());

        root.setVisibility(View.GONE);
        try {
            windowManager.addView(root, params);
        } catch (RuntimeException failure) {
            // The permission was revoked between the check and the add.
            root = null;
            return;
        }

        root.addOnLayoutChangeListener((v,l,t,r,b,oldL,oldT,oldR,oldB) -> {
            if (root != null && b-t != oldB-oldT && !gesture.isDragging()) avoidKeyboard();
        });
        controller.addListener(this);
        DictationService.addListener(this);
        Settings.get(this).addPreferenceListener(settingsListener);
        applyAppearance();
    }

    @Override
    public void onDestroy() {
        DictationService.discardDraft(target);
        if (starting || recording) {
            controller.cancel();
            stopService(new Intent(this, RecordingService.class));
        }
        Settings.get(this).removePreferenceListener(settingsListener);
        DictationService.removeListener(this);
        if (controller != null) controller.removeListener(this);
        clearDrop();
        if (gesture != null) gesture.onCancel();
        if (toneGenerator != null) {
            toneGenerator.release();
            toneGenerator = null;
        }
        main.removeCallbacksAndMessages(null);
        if (root != null && windowManager != null) {
            try {
                windowManager.removeView(root);
            } catch (IllegalArgumentException ignored) {
                // Already removed.
            }
        }
        root = null;
        super.onDestroy();
    }

    // --- placement ---

    private int currentBubblePx() {
        return Math.round(Settings.get(this).bubbleSizeDp() * getResources().getDisplayMetrics().density);
    }

    private void dockToRightEdge() {
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        Settings settings = Settings.get(this);
        int bubble = currentBubblePx() + (script.getVisibility() == View.VISIBLE ? dp(50) : 0);
        params.x = Math.max(EDGE_MARGIN, metrics.widthPixels - bubble - EDGE_MARGIN);
        // Roughly the middle of the screen: above where a keyboard usually opens, and


        params.y = Math.round(metrics.heightPixels * settings.dockHeight() / 1000f);
        if (settings.flag("left")) params.x = EDGE_MARGIN;
    }

    private void snapToNearestEdge() {
        if (params == null || windowManager == null || root == null) return;
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        int bubble = Math.max(root.getWidth(), currentBubblePx());
        int centre = params.x + bubble / 2;
        params.x = centre < metrics.widthPixels / 2
                ? EDGE_MARGIN
                : Math.max(EDGE_MARGIN, metrics.widthPixels - bubble - EDGE_MARGIN);
        avoidKeyboard();
        Settings.get(this).dock(params.x == EDGE_MARGIN, params.y * 1000 / Math.max(metrics.heightPixels, 1));
        applyLayout();
    }

    /** Called on the main thread when the size or opacity setting changes. */
    private void applyAppearance() {
        if (root == null || mic == null || params == null) return;
        Settings settings = Settings.get(this);
        refreshScript();
        int px = dot ? dp(44) : currentBubblePx();
        ViewGroup.LayoutParams layout = mic.getLayoutParams();
        if (layout == null) {
            layout = new ViewGroup.LayoutParams(px, px);
        }
        layout.width = px;
        layout.height = px;
        mic.setLayoutParams(layout);
        mic.setAlpha(settings.bubbleAlpha());
        if (dot) {
            mic.setBackground(new android.graphics.drawable.InsetDrawable(
                    getDrawable(R.drawable.bg_circle_primary), dp(15)));
        } else {
            mic.setBackgroundResource(recording ? R.drawable.bg_circle_recording : R.drawable.bg_circle_primary);
        }

        // A larger bubble must not be pushed off screen, and a smaller one should keep the

        DisplayMetrics metrics = getResources().getDisplayMetrics();
        params.x = Math.max(EDGE_MARGIN,
                Math.min(params.x, metrics.widthPixels - px - (script.getVisibility() == View.VISIBLE ? dp(50) : 0) - EDGE_MARGIN));
        params.y = Math.max(0,
                Math.min(params.y, metrics.heightPixels - px - EDGE_MARGIN));
        applyLayout();
        armIdle();
    }

    private void move(float dx, float dy) {
        if (params == null || windowManager == null || root == null) return;
        DisplayMetrics m = getResources().getDisplayMetrics();
        params.x = Math.max(0, Math.min(m.widthPixels - root.getWidth(), params.x + Math.round(dx)));
        params.y = Math.max(0, Math.min(m.heightPixels - mic.getHeight(), params.y + Math.round(dy)));
        applyLayout();
    }

    private void avoidKeyboard() {
        int top = DictationService.keyboardTop();
        if (top <= 0) return;
        int bottom = Math.max(root.getHeight(), currentBubblePx()) + dp(8);
        if (params.y + bottom > top) {
            params.y = Math.max(0, top - bottom);
            applyLayout();
        }
    }

    private void applyLayout() {
        try {
            windowManager.updateViewLayout(root, params);
        } catch (IllegalArgumentException ignored) {
            // The view was removed underneath us; onDestroy will clean up.
        }
    }

    // --- dictation ---

    private void startDictation() {
        if (root == null || starting || target != null || controller.independent()) return;
        if (!Permissions.hasMicrophone(this)) {

            // that asks for the microphone. It says what is wrong, and keeps saying it.
            refuse(R.string.permission_denied_mic_bubble);
            return;
        }
        if (!DictationService.isEnabled(this)) {
            refuse(R.string.bubble_state_no_service);
            return;
        }
        if (controller.state() == RecordingController.State.DOWNLOADING) {
            modes.reset();
            showingDownloadNotice = true;
            showProblemText(getString(R.string.bubble_state_downloading, controller.downloadPercent()));
            return;
        }
        if (controller.state() == RecordingController.State.IDLE
                || controller.state() == RecordingController.State.FAILED) {
            controller.prepare();
        }
        DictationService.Environment environment = DictationService.environment();
        if (!environment.ready()) {
            refuse(environment.protectedField()
                    ? R.string.bubble_state_protected : R.string.bubble_state_no_field);
            return;
        }
        DictationTarget captured = DictationService.beginDictation();
        if (captured == null) {
            refuse(environment.protectedField()
                    ? R.string.bubble_state_protected : R.string.bubble_state_no_field);
            return;
        }
        invalidated = false;
        target = captured;
        continuousActive = false;
        cancelling = false;
        problemShowing = false;
        main.removeCallbacks(clearConfirmation);
        hidePanel();
        // The panel is not shown here. The controller still has to agree that recording may
        // start, and it refuses without an enrolled voiceprint; showing "Listening" first
        // would leave the bubble claiming to listen when nothing is being recorded.
        // onState(RECORDING) shows the panel once the microphone is genuinely open.
        if (!requestStart(false)) refuse(R.string.bubble_state_mic_unavailable);
    }

    private boolean isEngineReady() {
        return controller != null && controller.state() == RecordingController.State.READY;
    }

    private void applyContinuousSetting() {
        if (root == null || continuousSession == null) return;
        boolean enabled = Settings.get(this).continuousListening();
        if (enabled) setDot(false);
        armIdle();
        modes.reset();
        DictationService.Environment env = DictationService.environment();
        ContinuousSession.Action action = continuousSession.onEnabledChanged(
                enabled, recording, env.ready(), env.protectedField(), isEngineReady());
        executeContinuousAction(action, false);
    }

    private void onContinuousBubbleTap() {
        if (root == null || continuousSession == null) return;
        if (controller.state() == RecordingController.State.DOWNLOADING) {
            showingDownloadNotice = true;
            showProblemText(getString(R.string.bubble_state_downloading, controller.downloadPercent()));
            return;
        }
        if (controller.state() == RecordingController.State.IDLE
                || controller.state() == RecordingController.State.FAILED) {
            controller.prepare();
        }
        DictationService.Environment env = DictationService.environment();
        ContinuousSession.Action action = continuousSession.onBubbleTap(
                recording, env.ready(), env.protectedField(), isEngineReady());
        if (action == ContinuousSession.Action.STOP_CONTINUOUS) {
            executeContinuousAction(action, false);
            showProblem(R.string.status_continuous_paused);
        } else if (action == ContinuousSession.Action.START_CONTINUOUS) {
            executeContinuousAction(action, true);
        } else if (!continuousSession.isPausedByUser() && !isEngineReady()) {
            refuse(R.string.bubble_state_not_ready);
        }
    }

    private void executeContinuousAction(ContinuousSession.Action action, boolean userInitiated) {
        if (action == ContinuousSession.Action.START_CONTINUOUS) {
            if (DictationService.environment().visit == dismissedVisit
                    || (!userInitiated && !DictationService.environment().keyboardVisible)) {
                continuousSession.onStartAborted();
                return;
            }
            startContinuousDictation(userInitiated);
        } else if (action == ContinuousSession.Action.STOP_CONTINUOUS) {
            stopContinuousDictation();
        }
    }

    private void startContinuousDictation(boolean userInitiated) {
        if (root == null || target != null || controller.independent()) { continuousSession.onStartAborted(); return; }
        if (!Permissions.hasMicrophone(this)) {
            continuousSession.onFailure();
            if (userInitiated) refuse(R.string.permission_denied_mic_bubble);
            return;
        }
        if (!DictationService.isEnabled(this)) {
            continuousSession.onFailure();
            if (userInitiated) refuse(R.string.bubble_state_no_service);
            return;
        }
        DictationService.Environment env = DictationService.environment();
        if (!env.ready()) {
            continuousSession.onStartAborted();
            if (userInitiated) {
                refuse(env.protectedField()
                        ? R.string.bubble_state_protected : R.string.bubble_state_no_field);
            }
            return;
        }
        DictationTarget captured = DictationService.beginDictation();
        if (captured == null) {
            continuousSession.onStartAborted();
            if (userInitiated) refuse(R.string.bubble_state_no_field);
            return;
        }
        invalidated = false;
        target = captured;
        continuousActive = true;
        cancelling = false;
        problemShowing = false;
        showingDownloadNotice = false;
        main.removeCallbacks(clearConfirmation);
        if (!requestStart(true)) {
            continuousSession.onFailure();
            if (userInitiated) refuse(R.string.bubble_state_mic_unavailable);
        }
    }

    private boolean requestStart(boolean continuous) {
        try {
            Intent start = new Intent(this, RecordingService.class)
                    .setAction(RecordingService.ACTION_START)
                    .putExtra(RecordingService.EXTRA_CONTINUOUS, continuous);
            if (target != null && target.key() != null && target.key().packageName != null) {
                start.putExtra(RecordingService.EXTRA_TARGET_PACKAGE, target.key().packageName);
            }
            starting = startForegroundService(start) != null;
        } catch (IllegalStateException | SecurityException denied) {
            starting = false;
        }
        if (!starting) {
            target = null;
            armIdle();
            continuousActive = false;
        }
        return starting;
    }

    private void stopContinuousDictation() {
        lastCommittedKey = null;
        lastCommittedText = "";
        requestEnd(EndRequest.SUBMIT);
    }

    private void submitDictation() {
        requestEnd(EndRequest.SUBMIT);
    }

    private void cancelDictation() {
        if (!starting && !recording) return;
        if (continuousSession.isEnabled() && continuousActive) {
            continuousSession.onCancel(recording);
            requestEnd(EndRequest.CANCEL);
            showProblem(R.string.status_continuous_paused);
            return;
        }
        requestEnd(EndRequest.CANCEL);
        showProblem(R.string.bubble_state_cancelled);
    }

    private void requestEnd(EndRequest request) {
        if (!starting && !recording) return;
        // Cancel can supersede a release while the microphone is still starting.
        if (endRequest != EndRequest.CANCEL) endRequest = request;
        if (!recording || starting) return;
        if (endRequest == EndRequest.CANCEL) {
            DictationService.discardDraft(target);
            cancelling = true;
            controller.cancel();
        } else {
            controller.stop();
        }
        hapticTick();
        playCue(false);
        recording = false;
        stopService(new Intent(this, RecordingService.class));
    }


    private void refuse(int message) {
        modes.reset();
        showProblem(message);
    }

    private void showProblem(int message) {
        showingDownloadNotice = false;
        showProblemText(getString(message));
    }

    private void showProblemText(String message) {
        if (root == null) return;
        problemShowing = true;
        main.removeCallbacks(clearConfirmation);
        actions.setVisibility(View.GONE);
        mic.setBackgroundResource(R.drawable.bg_circle_primary);
        waveform.reset();
        waveform.setVisibility(View.GONE);
        panel.setText(message);
        panelContainer.setVisibility(View.VISIBLE);
    }

    private void showConfirmation(int message) {
        if (root == null) return;
        problemShowing = false;
        showingDownloadNotice = false;
        actions.setVisibility(View.GONE);
        waveform.reset();
        waveform.setVisibility(View.GONE);
        panel.setText(message);
        panelContainer.setVisibility(View.VISIBLE);
        main.removeCallbacks(clearConfirmation);
        main.postDelayed(clearConfirmation, CONFIRM_MILLIS);
    }

    private void hidePanel() {
        panel.scrollTo(0, 0);
        if (waveform != null) {
            waveform.reset();
            waveform.setVisibility(View.GONE);
        }
        if (panelContainer != null) {
            panelContainer.setVisibility(View.GONE);
        }
    }

    // --- DictationService.Listener ---

    @Override
    public void onEnvironment(DictationService.Environment environment) {
        if (root == null) return;
        refreshScript();
        if (environment.protectedField()) controller.forgetAudio();
        if (target != null && (!environment.ready() || !DictationService.stillFocused(target))) {
            if (!invalidated && !environment.ready()) DictationService.discardDraft(target);
            invalidated = true;
            if (recording || starting) requestEnd(environment.ready() ? EndRequest.SUBMIT : EndRequest.CANCEL);
        }
        if (environment.keyboardVisible && !gesture.isDragging()) avoidKeyboard();
        if (environment.visit == dismissedVisit && environment.ready()) {
            root.setVisibility(View.GONE);
            return;
        }
        if (!environment.ready()) {
            visibleVisit = -1;
            main.removeCallbacks(shrink);
            clearDrop();
            if (starting || recording) requestEnd(EndRequest.CANCEL);
            gesture.onCancel();
            modes.reset();
        } else if (root.getVisibility() != View.VISIBLE || visibleVisit != environment.visit) {
            visibleVisit = environment.visit;
            setDot(false);
            armIdle();
            if (controller.state() == RecordingController.State.IDLE) controller.prepare();
        }
        if (continuousSession.isEnabled()) {
            if (environment.protectedField() && recording) {
                executeContinuousAction(
                        continuousSession.evaluate(false, true, isEngineReady(), recording),
                        false);
                showProblem(R.string.bubble_state_protected);
                return;
            }
            root.setVisibility(environment.ready() ? View.VISIBLE : View.GONE);
            if (!environment.ready()) {
                lastCommittedKey = null;
                lastCommittedText = "";
            }
            executeContinuousAction(
                    continuousSession.evaluate(
                            environment.ready(), environment.protectedField(), isEngineReady(), recording),
                    false);
            return;
        }
        root.setVisibility(environment.ready() ? View.VISIBLE : View.GONE);
        if (!environment.ready() && (starting || recording)) {
            modes.reset();
            requestEnd(EndRequest.CANCEL);
        }
    }

    // --- RecordingController.Listener ---

    @Override
    public void onState(RecordingController.State state) {
        if (root == null) return;
        boolean nowRecording = state == RecordingController.State.RECORDING;
        if (nowRecording && (target == null || controller.independent())) return;
        if (nowRecording != recording) {
            hapticTick();
            playCue(nowRecording);
        }
        recording = nowRecording;
        continuousSession.onRecordingState(nowRecording);
        if (nowRecording) {
            main.removeCallbacks(shrink);
            setDot(false);
        } else {
            applyAppearance();
        }
        if (nowRecording) {
            starting = false;
            if (endRequest != EndRequest.NONE) {
                requestEnd(endRequest);
                return;
            }
            problemShowing = false;
            showingDownloadNotice = false;
            boolean inContinuous = controller.isContinuousSession() || continuousActive;
            done.setVisibility(inContinuous ? View.GONE : View.VISIBLE);
            actions.setVisibility(View.VISIBLE);
            panel.setText(inContinuous
                    ? R.string.status_continuous_listening : R.string.status_recording);
            waveform.reset();
            waveform.setContinuousAccent(inContinuous);
            waveform.setVisibility(View.VISIBLE);
            panelContainer.setVisibility(View.VISIBLE);
        } else {
            done.setVisibility(View.VISIBLE);
            actions.setVisibility(View.GONE);
            waveform.reset();
            waveform.setVisibility(View.GONE);
            if (showingDownloadNotice && state == RecordingController.State.READY) {
                showingDownloadNotice = false;
                problemShowing = false;
                hidePanel();
            } else if (!problemShowing) {
                hidePanel();
            }
            if (target == null && state == RecordingController.State.READY && continuousSession.isEnabled()) {
                DictationService.Environment env = DictationService.environment();
                executeContinuousAction(
                        continuousSession.evaluate(env.ready() && env.visit != dismissedVisit, env.protectedField(), true, false),
                        false);
            }
        }
    }

    @Override
    public void onProgress(int percent, String fileName) {
        if (root == null || recording || !showingDownloadNotice) return;
        panel.setText(getString(R.string.bubble_state_downloading, percent));
    }

    @Override
    public void onAudioLevel(float level) {
        if (root == null || !recording || waveform == null) return;
        waveform.pushLevel(level);
    }

    @Override
    public void onPartial(String raw, String clean) {
        if (root == null || target == null || cancelling || invalidated) return;
        String liveText = (clean != null && !clean.trim().isEmpty())
                ? clean : (raw == null ? "" : raw);
        if (liveText.trim().isEmpty()) return;
        if (panel != null && panelContainer != null) {
            panel.setText(liveText);
            panelContainer.setVisibility(View.VISIBLE);
        }
        String draft = continuousActive
                ? ContinuousSession.formatForCommit(lastCommittedText, liveText) : liveText;
        DictationService.preview(target, draft);
    }

    @Override
    public void onSegment(String raw, String clean, long historyId) {
        if (root == null || target == null || cancelling) return;
        String text = clean == null ? "" : clean.trim();
        if (text.isEmpty()) return;
        int rawLength = raw == null ? 0 : raw.length();
        if (text.length() > rawLength + 40) {
            DictationService.discardDraft(target);
            reportDelivery(historyId,text,DictationOutcome.REFUSED_AMBIGUOUS);
            return;
        }
        DictationTarget liveTarget = target;
        if (invalidated || !DictationService.stillFocused(liveTarget)) {
            invalidated = true;
            reportDelivery(historyId, text, DictationOutcome.REFUSED_TARGET_CHANGED);
            requestEnd(EndRequest.SUBMIT);
            return;
        }

        String previous = (lastCommittedKey != null && lastCommittedKey.isSameField(liveTarget.key()))
                ? lastCommittedText : "";
        String formatted = ContinuousSession.formatForCommit(previous, text);
        DictationOutcome outcome = DictationService.submit(liveTarget, formatted);
        reportDelivery(historyId, text, outcome);
        switch (outcome) {
            case INSERTED:
            case INSERTED_FALLBACK:
                lastCommittedKey = liveTarget.key();
                lastCommittedText = text;
                panel.setText(R.string.status_continuous_listening);
                panelContainer.setVisibility(View.VISIBLE);
                break;
            case REFUSED_PROTECTED:
                executeContinuousAction(
                        continuousSession.evaluate(false, true, isEngineReady(), recording),
                        false);
                showProblem(R.string.bubble_state_protected);
                break;
            case DISPATCHED:
                showConfirmation(R.string.bubble_state_dispatched);
                break;
            default:
                break;
        }
    }

    @Override public void onReview() {
        if (root != null && target != null) showProblem(R.string.recover_text);
    }

    private void reportDelivery(long id, String text, DictationOutcome outcome) {
        if (!outcome.inserted() && outcome != DictationOutcome.DISPATCHED)
            app.meedow.stt.ErrorLog.record(this,outcome);
        else
            Settings.get(this).recordDictationStats(text);
        controller.delivered(id, outcome.name());
        if (id == -2 || outcome != DictationOutcome.INSERTED && outcome != DictationOutcome.INSERTED_FALLBACK) {
            controller.recover(text);
            showProblem(R.string.recover_text);
        }
    }

    @Override
    public void onFinished(String raw, String clean, long historyId) {
        if (root == null || target == null) return;
        if (continuousSession.isEnabled()) main.post(() -> {
            if (root != null && target == null) onEnvironment(DictationService.environment());
        });
        DictationTarget started = target;
        endRequest = EndRequest.NONE;
        modes.reset();
        boolean wasContinuous = continuousActive;
        target = null;
        armIdle();
        continuousActive = false;
        recording = false;
        if (cancelling) {
            // The cancel or pause state is already on the panel.
            cancelling = false;
            lastCommittedKey = null;
            lastCommittedText = "";
            return;
        }
        String text = clean == null ? "" : clean;
        if (text.trim().isEmpty()) {
            DictationService.discardDraft(started);
            lastCommittedKey = null;
            lastCommittedText = "";
            if (!wasContinuous && controller.recovery().isEmpty()) {
                showProblem(R.string.bubble_state_empty);
            }
            return;
        }
        int rawLength = raw == null ? 0 : raw.length();
        if (text.length() > rawLength + 40) {
            DictationService.discardDraft(started);
            reportDelivery(historyId,text,DictationOutcome.REFUSED_AMBIGUOUS);
            return;
        }
        String toSubmit = text;
        if (wasContinuous) {
            String previous = (started != null && lastCommittedKey != null
                    && lastCommittedKey.isSameField(started.key()))
                    ? lastCommittedText : "";
            toSubmit = ContinuousSession.formatForCommit(previous, text);
            lastCommittedKey = null;
            lastCommittedText = "";
        }
        DictationOutcome outcome = invalidated || !DictationService.stillFocused(started)
                ? DictationOutcome.REFUSED_TARGET_CHANGED : DictationService.submit(started, toSubmit);
        reportDelivery(historyId, text, outcome);
        if (historyId == -2) return;
        switch (outcome) {
            case INSERTED:
            case INSERTED_FALLBACK:
                if (!wasContinuous || !continuousSession.isPausedByUser()) {
                    showConfirmation(R.string.bubble_state_inserted);
                }
                break;
            case DISPATCHED:
                showConfirmation(R.string.bubble_state_dispatched);
                break;
            case UNCONFIRMED:
                showProblem(R.string.bubble_state_unconfirmed);
                break;
            case REFUSED_AMBIGUOUS:
            case REFUSED_TARGET_CHANGED:
                if (!wasContinuous) showProblem(R.string.bubble_state_target_changed);
                break;
            case REFUSED_PROTECTED:
                showProblem(R.string.bubble_state_protected);
                break;
            case REFUSED_NO_TARGET:
                if (!wasContinuous) showProblem(R.string.bubble_state_no_field);
                break;
            default:
                if (!wasContinuous) showProblem(R.string.bubble_state_failed);
                break;
        }
    }

    @Override
    public void onFailure(RecordingController.Failure failure) {
        if (root == null) return;
        DictationService.discardDraft(target);
        recording = false;
        starting = false;
        endRequest = EndRequest.NONE;
        continuousActive = false;
        target = null;
        armIdle();
        lastCommittedKey = null;
        lastCommittedText = "";
        continuousSession.onFailure();
        if (failure == RecordingController.Failure.NOT_READY
                && controller.state() == RecordingController.State.DOWNLOADING) {
            modes.reset();
            showingDownloadNotice = true;
            showProblemText(getString(R.string.bubble_state_downloading, controller.downloadPercent()));
            return;
        }
        int message;
        switch (failure) {
            case NOT_ENROLLED: message = R.string.bubble_state_not_enrolled; break;
            case ENGINE_LOAD_FAILED: message = R.string.bubble_state_engine_failed; break;
            case MIC_UNAVAILABLE: message = R.string.bubble_state_mic_unavailable; break;
            case MIC_UNSUPPORTED: message = R.string.bubble_state_mic_unsupported; break;
            case AUDIO_OVERFLOW: message = R.string.bubble_state_audio_overflow; break;
            case NOT_READY: message = R.string.bubble_state_not_ready; break;
            default: message = R.string.bubble_state_failed; break;
        }
        refuse(message);
    }
}
