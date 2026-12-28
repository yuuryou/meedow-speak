package app.meedow.stt.ui;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.os.SystemClock;
import android.speech.RecognizerIntent;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Locale;

import app.meedow.stt.MeedowApp;
import app.meedow.stt.R;
import app.meedow.stt.Settings;
import app.meedow.stt.audio.RecordingController;
import app.meedow.stt.engine.LocalCleanup;

/**
 * Translucent bottom-sheet dictation overlay launched from the Quick Settings tile,
 * launcher shortcut, MainActivity toolbar, or RecognizerIntent.ACTION_RECOGNIZE_SPEECH.
 */
public final class QuickCaptureActivity extends BaseActivity implements RecordingController.Listener {

    public static final String ACTION_START = "app.meedow.stt.action.QUICK_DICTATE";

    private RecordingController controller;
    private Settings settings;
    private TextView promptView;
    private TextView timerView;
    private TextView statusView;
    private TextView textView;
    private TextView scriptChip;
    private TextView styleChip;
    private WaveformView waveform;
    private Button primaryButton;
    private View actionsRow;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean active;
    private boolean autoStarted;
    private boolean finishedWithText;
    private boolean recognizerIntentMode;
    private String callerPackage = "";
    private long startedAt;
    private String currentText = "";

    private final Runnable tickTimer = new Runnable() {
        @Override
        public void run() {
            if (!active) return;
            long seconds = Math.max(0L, (SystemClock.elapsedRealtime() - startedAt) / 1000L);
            timerView.setText(String.format(Locale.US, "%02d:%02d", seconds / 60L, seconds % 60L));
            handler.postDelayed(this, 500L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_quick_capture);

        settings = Settings.get(this);
        controller = MeedowApp.of(this).controller();

        promptView = findViewById(R.id.qc_prompt);
        timerView = findViewById(R.id.qc_timer);
        statusView = findViewById(R.id.qc_status);
        textView = findViewById(R.id.qc_text);
        scriptChip = findViewById(R.id.qc_script_chip);
        styleChip = findViewById(R.id.qc_style_chip);
        waveform = findViewById(R.id.qc_waveform);
        primaryButton = findViewById(R.id.qc_primary);
        actionsRow = findViewById(R.id.qc_actions);

        Intent intent = getIntent();
        recognizerIntentMode = intent != null
                && RecognizerIntent.ACTION_RECOGNIZE_SPEECH.equals(intent.getAction());
        String caller = getCallingPackage();
        callerPackage = caller == null ? "" : caller;
        if (recognizerIntentMode) {
            String prompt = sanitizePrompt(intent.getStringExtra(RecognizerIntent.EXTRA_PROMPT));
            if (!prompt.isEmpty()) {
                promptView.setText(prompt);
                promptView.setVisibility(View.VISIBLE);
            }
        }

        findViewById(R.id.qc_scrim).setOnClickListener(v -> finish());
        findViewById(R.id.qc_close).setOnClickListener(v -> finish());

        refreshChips();
        scriptChip.setOnClickListener(v -> {
            settings.flag("cn", !settings.flag("cn"));
            refreshChips();
        });
        styleChip.setOnClickListener(v -> {
            LocalCleanup.Style[] styles = LocalCleanup.Style.values();
            int next = (settings.writingStyle().ordinal() + 1) % styles.length;
            settings.setWritingStyle(styles[next]);
            refreshChips();
        });

        primaryButton.setOnClickListener(v -> {
            if (active) {
                primaryButton.setEnabled(false);
                statusView.setText(R.string.status_loading);
                controller.stop();
            } else {
                startCapture();
            }
        });

        findViewById(R.id.qc_copy).setOnClickListener(v -> copyText(currentText, true));
        findViewById(R.id.qc_share).setOnClickListener(v -> {
            if (currentText.isEmpty()) return;
            Intent send = new Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, currentText);
            try {
                startActivity(Intent.createChooser(send, getString(R.string.share_chooser)));
            } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
                Toast.makeText(this, R.string.failed24, Toast.LENGTH_SHORT).show();
            }
        });
        findViewById(R.id.qc_ai).setOnClickListener(v -> showAiMenu());

        if (!Permissions.hasMicrophone(this)) {
            statusView.setText(R.string.permission_denied_mic_bubble);
            primaryButton.setText(R.string.settings_setup);
            primaryButton.setOnClickListener(v -> {
                startActivity(new Intent(this, SetupActivity.class));
                finish();
            });
            return;
        }

        controller.prepare();
    }

    private static String sanitizePrompt(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ')
                .replaceAll("\\s+", " ").trim();
        return cleaned.length() > 80 ? cleaned.substring(0, 80) : cleaned;
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (controller != null) controller.addListener(this);
        if (!autoStarted && Permissions.hasMicrophone(this)
                && controller.state() == RecordingController.State.READY) {
            autoStarted = true;
            startCapture();
        }
    }

    @Override
    protected void onStop() {
        if (controller != null) controller.removeListener(this);
        handler.removeCallbacks(tickTimer);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(tickTimer);
        if (active && controller != null) {
            controller.cancel();
            active = false;
        }
        super.onDestroy();
    }

    private void startCapture() {
        if (active) return;
        if (!Permissions.hasMicrophone(this)) {
            statusView.setText(R.string.permission_denied_mic_bubble);
            return;
        }
        if (controller.state() != RecordingController.State.READY) {
            statusView.setText(controller.state() == RecordingController.State.DOWNLOADING
                    ? getString(R.string.status_downloading, controller.downloadPercent())
                    : getString(R.string.status_loading));
            controller.prepare();
            return;
        }
        active = true;
        finishedWithText = false;
        currentText = "";
        textView.setText("");
        actionsRow.setVisibility(View.GONE);
        primaryButton.setEnabled(true);
        primaryButton.setText(R.string.stop24);
        statusView.setText(R.string.status_recording);
        waveform.reset();
        startedAt = SystemClock.elapsedRealtime();
        timerView.setText("00:00");
        handler.removeCallbacks(tickTimer);
        handler.post(tickTimer);
        controller.startFor(this, false, callerPackage);
    }

    private void refreshChips() {
        boolean cn = settings.flag("cn");
        scriptChip.setText(cn ? "簡" : "繁");
        scriptChip.setContentDescription(getString(cn ? R.string.cn_mode : R.string.tw_mode));
        styleChip.setText(styleLabel(settings.writingStyle()));
    }

    private int styleLabel(LocalCleanup.Style style) {
        switch (style) {
            case CONCISE: return R.string.style_concise;
            case PROFESSIONAL: return R.string.style_professional;
            case CASUAL: return R.string.style_casual;
            case BULLETS: return R.string.style_bullets;
            case NATURAL:
            default: return R.string.style_natural;
        }
    }

    private void showAiMenu() {
        if (currentText.trim().isEmpty()) return;
        CharSequence[] items = {
                getString(R.string.ai_action_summarize),
                getString(R.string.ai_action_concise),
                getString(R.string.ai_action_professional),
                getString(R.string.ai_action_casual),
                getString(R.string.ai_action_bullets),
                getString(R.string.ai_action_translate),
                getString(R.string.ai_action_actions)
        };
        LocalCleanup.Transform[] actions = {
                LocalCleanup.Transform.SUMMARIZE,
                LocalCleanup.Transform.CONCISE,
                LocalCleanup.Transform.PROFESSIONAL,
                LocalCleanup.Transform.CASUAL,
                LocalCleanup.Transform.BULLETS,
                LocalCleanup.Transform.TRANSLATE,
                LocalCleanup.Transform.ACTION_ITEMS
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.ai_menu_title)
                .setItems(items, (dialog, which) -> {
                    statusView.setText(R.string.ai_working);
                    controller.transform(currentText, actions[which], result -> {
                        if (isDestroyed() || isFinishing()) return;
                        if (result.isEmpty()) {
                            statusView.setText(R.string.unavailable26);
                            return;
                        }
                        currentText = result;
                        textView.setText(result);
                        statusView.setText(R.string.ai_done);
                    });
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void copyText(String value, boolean notify) {
        if (value == null || value.isEmpty()) return;
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard == null) return;
        ClipData clip = ClipData.newPlainText(getString(R.string.detail_title), value);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PersistableBundle extras = new PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
            clip.getDescription().setExtras(extras);
        }
        clipboard.setPrimaryClip(clip);
        if (notify) Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onState(RecordingController.State state) {
        if (isDestroyed() || isFinishing()) return;
        if (!autoStarted && !active && state == RecordingController.State.READY
                && Permissions.hasMicrophone(this)) {
            autoStarted = true;
            startCapture();
        } else if (!active && !finishedWithText) {
            if (state == RecordingController.State.DOWNLOADING) {
                statusView.setText(getString(R.string.status_downloading, controller.downloadPercent()));
            } else if (state == RecordingController.State.LOADING) {
                statusView.setText(R.string.status_loading);
            } else if (state == RecordingController.State.FAILED) {
                statusView.setText(R.string.status_failed);
            } else if (state == RecordingController.State.READY) {
                statusView.setText(R.string.status_ready);
            }
        }
    }

    @Override
    public void onProgress(int percent, String fileName) {
        if (isDestroyed() || isFinishing()) return;
        if (!active) statusView.setText(getString(R.string.status_downloading, percent));
    }

    @Override
    public void onAudioLevel(float level) {
        if (isDestroyed() || isFinishing()) return;
        if (active) waveform.pushLevel(level);
    }

    @Override
    public void onPartial(String raw, String clean) {
        if (isDestroyed() || isFinishing()) return;
        if (!active) return;
        currentText = clean == null ? "" : clean;
        textView.setText(currentText);
    }

    @Override
    public void onFinished(String raw, String clean, long historyId) {
        if (isDestroyed() || isFinishing()) return;
        active = false;
        handler.removeCallbacks(tickTimer);
        waveform.reset();
        primaryButton.setEnabled(true);
        primaryButton.setText(R.string.qc_again);
        currentText = clean == null ? "" : clean.trim();
        textView.setText(currentText);
        if (currentText.isEmpty()) {
            statusView.setText(R.string.bubble_state_empty);
            actionsRow.setVisibility(View.GONE);
            return;
        }
        finishedWithText = true;
        settings.recordDictationStats(currentText);
        if (recognizerIntentMode) {
            Intent result = new Intent();
            ArrayList<String> matches = new ArrayList<>();
            matches.add(currentText);
            result.putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, matches);
            result.putExtra(RecognizerIntent.EXTRA_CONFIDENCE_SCORES, new float[]{1.0f});
            setResult(RESULT_OK, result);
            finish();
            return;
        }
        actionsRow.setVisibility(View.VISIBLE);
        if (settings.autoCopyQuickCapture()) {
            copyText(currentText, false);
            statusView.setText(R.string.qc_copied_ready);
        } else {
            statusView.setText(R.string.status_ready);
        }
    }

    @Override
    public void onFailure(RecordingController.Failure failure) {
        if (isDestroyed() || isFinishing()) return;
        active = false;
        handler.removeCallbacks(tickTimer);
        waveform.reset();
        primaryButton.setEnabled(true);
        primaryButton.setText(R.string.listen24);
        statusView.setText(R.string.failed24);
    }
}
