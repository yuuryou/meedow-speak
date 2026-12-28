package app.meedow.stt.ui;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import app.meedow.stt.MeedowApp;
import app.meedow.stt.R;
import app.meedow.stt.Settings;
import app.meedow.stt.audio.MeetingTranscript;
import app.meedow.stt.audio.RecordingController;
import app.meedow.stt.engine.LocalCleanup;

/**
 * Live reading display, local audio file transcription (including ACTION_SEND audio/*
 * shares validated strictly to content:// URIs), live progress, quick excerpts, AI summary
 * and action items, and multi-format meeting transcript export.
 */
public final class ToolsActivity extends BaseActivity implements RecordingController.Listener {

    public static final String ACTION_TRANSCRIBE_FILE = "app.meedow.stt.action.TRANSCRIBE_FILE";
    private static final int FILE = 3;
    private static final int TEXT = 4;

    private TextView display;
    private TextView status;
    private ProgressBar progressBar;
    private TextView fontValue;
    private WaveformView waveform;
    private Button listen;
    private Button file;
    private MeedowApp app;
    private RecordingController controller;
    private ExecutorService ioExecutor;

    private boolean active;
    private boolean autoPickTriggered;
    private AtomicBoolean cancel;
    private Uri pendingSharedAudio;
    private String full = "";
    private MeetingTranscript lastMeeting;
    private String pendingExportExt = "txt";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setContentView(R.layout.activity_tools);

        app = MeedowApp.of(this);
        controller = app.controller();
        ioExecutor = Executors.newSingleThreadExecutor();

        findViewById(R.id.tools_back).setOnClickListener(v -> finish());
        findViewById(R.id.tools_settings).setOnClickListener(
                v -> startActivity(new Intent(this, SettingsActivity.class)));

        status = findViewById(R.id.tools_status);
        progressBar = findViewById(R.id.tools_progress);
        display = findViewById(R.id.tools_display);
        fontValue = findViewById(R.id.tools_font_value);
        waveform = findViewById(R.id.tools_waveform);
        listen = findViewById(R.id.tools_listen);
        file = findViewById(R.id.tools_file);

        findViewById(R.id.tools_retry).setOnClickListener(v -> controller.retry(value -> {
            if (value.isEmpty()) error();
            else {
                lastMeeting = null;
                show(value);
            }
        }));

        listen.setOnClickListener(v -> {
            if (active) {
                controller.stop();
                listen.setEnabled(false);
                return;
            }
            if (!Permissions.hasMicrophone(this)
                    || controller.state() != RecordingController.State.READY) {
                error();
                controller.prepare();
                return;
            }
            active = true;
            lastMeeting = null;
            show("");
            status.setText(R.string.status_recording);
            listen.setText(R.string.stop24);
            controller.startFor(this, false);
        });

        file.setOnClickListener(v -> {
            if (cancel != null) cancel.set(true);
            else pick(FILE);
        });

        SeekBar size = findViewById(R.id.tools_font_seek);
        size.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int value, boolean user) {
                int sp = 16 + value;
                display.setTextSize(sp);
                fontValue.setText(sp + " sp");
            }
            public void onStartTrackingTouch(SeekBar bar) { }
            public void onStopTrackingTouch(SeekBar bar) { }
        });

        findViewById(R.id.tools_copy).setOnClickListener(v -> copyDisplayed());
        findViewById(R.id.tools_save_history).setOnClickListener(v -> saveToHistory());
        findViewById(R.id.tools_summary).setOnClickListener(v -> {
            if (!display.getText().toString().equals(full)) {
                display.setText(full);
                return;
            }
            if (full.trim().isEmpty()) return;
            List<String> lines = new ArrayList<>(Arrays.asList(full.split("\\n+|(?<=[。！？.!?])\\s*")));
            lines.sort(Comparator.comparingInt(String::length).reversed());
            display.setText(String.join("\n", lines.subList(0, Math.min(3, lines.size()))));
        });
        findViewById(R.id.tools_ai_summary).setOnClickListener(
                v -> runAiAction(LocalCleanup.Transform.SUMMARIZE, R.string.summary26));
        findViewById(R.id.tools_ai_actions).setOnClickListener(
                v -> runAiAction(LocalCleanup.Transform.ACTION_ITEMS, R.string.ai_action_actions));
        findViewById(R.id.tools_export).setOnClickListener(v -> showExportPicker());

        handleIncomingIntent(getIntent());
        controller.prepare();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
        tryStartPendingAudio();
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action)) {
            String type = intent.getType();
            if (type == null || !type.startsWith("audio/")) {
                error();
                return;
            }
            Uri uri = readStreamUri(intent);
            if (uri == null || !"content".equalsIgnoreCase(uri.getScheme())) {
                // Refuse file:// or missing streams per Android Intent security rules.
                error();
                return;
            }
            pendingSharedAudio = uri;
            status.setText(R.string.status_loading);
        } else if (ACTION_TRANSCRIBE_FILE.equals(action) && !autoPickTriggered) {
            autoPickTriggered = true;
            pick(FILE);
        }
    }

    @SuppressWarnings("deprecation")
    private static Uri readStreamUri(Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
        }
        return intent.getParcelableExtra(Intent.EXTRA_STREAM);
    }

    @Override
    protected void onStart() {
        super.onStart();
        controller.addListener(this);
        tryStartPendingAudio();
    }

    @Override
    protected void onStop() {
        controller.removeListener(this);
        if (active) {
            controller.cancel();
            active = false;
            reset();
        }
        if (cancel != null) cancel.set(true);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (ioExecutor != null) ioExecutor.shutdownNow();
        super.onDestroy();
    }

    private void tryStartPendingAudio() {
        if (pendingSharedAudio == null || active || cancel != null) return;
        if (controller.state() == RecordingController.State.READY) {
            Uri uri = pendingSharedAudio;
            pendingSharedAudio = null;
            startFileTranscription(uri);
        } else if (controller.state() == RecordingController.State.IDLE) {
            controller.prepare();
        }
    }

    private void startFileTranscription(Uri uri) {
        if (uri == null || !"content".equalsIgnoreCase(uri.getScheme())) {
            error();
            return;
        }
        cancel = new AtomicBoolean();
        lastMeeting = null;
        file.setText(R.string.stop24);
        listen.setEnabled(false);
        status.setText(R.string.tools_transcribing);
        progressBar.setIndeterminate(true);
        progressBar.setVisibility(View.VISIBLE);
        show("");
        controller.transcribeMeeting(uri, cancel, (percent, partial) -> {
            if (isDestroyed() || isFinishing() || cancel == null || cancel.get()) return;
            if (percent >= 0) {
                progressBar.setIndeterminate(false);
                progressBar.setProgress(Math.min(100, percent));
                status.setText(getString(R.string.tools_transcribing_pct, Math.min(100, percent)));
            }
            if (partial != null && !partial.isEmpty()) {
                show(partial.toPlainText());
            }
        }, result -> {
            if (isDestroyed() || isFinishing()) return;
            progressBar.setVisibility(View.GONE);
            progressBar.setIndeterminate(false);
            if (cancel != null && !cancel.get()) {
                if (result == null || result.isEmpty()) {
                    error();
                } else {
                    lastMeeting = result;
                    show(result.toPlainText());
                }
            }
            file.setText(R.string.tools_pick_audio);
            cancel = null;
            reset();
        });
    }

    private void runAiAction(LocalCleanup.Transform action, int titleRes) {
        String source = display.getText().toString().trim();
        if (source.isEmpty()) return;
        if (source.length() > 500) source = source.substring(0, 500);
        status.setText(R.string.wait26);
        controller.transform(source, action, result -> {
            if (isDestroyed() || isFinishing()) return;
            status.setText(R.string.paused24);
            AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                    .setTitle(titleRes)
                    .setNegativeButton(R.string.action_cancel, null);
            if (result.isEmpty()) dialog.setMessage(R.string.unavailable26);
            else dialog.setMessage(result).setPositiveButton(R.string.action_copy, (d, i) -> copyText(result));
            dialog.show();
        });
    }

    private void showExportPicker() {
        if (active || cancel != null) return;
        if (lastMeeting == null || lastMeeting.isEmpty()) {
            pendingExportExt = "txt";
            pickSaveDocument("text/plain", "Meedow.txt");
            return;
        }
        CharSequence[] labels = {
                getString(R.string.export_fmt_txt),
                getString(R.string.export_fmt_md),
                getString(R.string.export_fmt_srt),
                getString(R.string.export_fmt_vtt),
                getString(R.string.export_fmt_json)
        };
        String[] exts = {"txt", "md", "srt", "vtt", "json"};
        String[] mimes = {
                "text/plain", "text/markdown", "application/x-subrip",
                "text/vtt", "application/json"
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.export_picker_title)
                .setItems(labels, (dialog, which) -> {
                    pendingExportExt = exts[which];
                    pickSaveDocument(mimes[which], "Meedow." + exts[which]);
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void pickSaveDocument(String mime, String title) {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                .setType(mime)
                .putExtra(Intent.EXTRA_TITLE, title);
        try {
            startActivityForResult(intent, TEXT);
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            error();
        }
    }

    private String renderExportContent() {
        if (lastMeeting == null || lastMeeting.isEmpty()) {
            return display.getText().toString();
        }
        if ("md".equals(pendingExportExt)) return lastMeeting.toMarkdown();
        if ("srt".equals(pendingExportExt)) return lastMeeting.toSrt();
        if ("vtt".equals(pendingExportExt)) return lastMeeting.toVtt();
        if ("json".equals(pendingExportExt)) return lastMeeting.toJson();
        return lastMeeting.toPlainText();
    }

    private void copyDisplayed() {
        String text = display.getText().toString();
        if (text.trim().isEmpty()) return;
        copyText(text);
    }

    private void copyText(String text) {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard == null) return;
        ClipData clip = ClipData.newPlainText(getString(R.string.detail_title), text);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PersistableBundle extras = new PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
            clip.getDescription().setExtras(extras);
        }
        clipboard.setPrimaryClip(clip);
        Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show();
    }

    private void saveToHistory() {
        String text = display.getText().toString().trim();
        if (text.isEmpty()) return;
        if (Settings.get(this).flag("private")) {
            Toast.makeText(this, R.string.tools_private_blocked, Toast.LENGTH_SHORT).show();
            return;
        }
        ioExecutor.execute(() -> {
            long id = -1L;
            try {
                id = app.history().insert(text, text, "TOOLS");
            } catch (RuntimeException unavailable) {
                id = -1L;
            }
            final boolean ok = id >= 0;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                Toast.makeText(this, ok ? R.string.saved24 : R.string.failed24, Toast.LENGTH_SHORT).show();
            });
        });
    }

    private void show(String text) {
        full = text == null ? "" : text;
        display.setText(full);
    }

    private void error() {
        if (isDestroyed() || isFinishing()) return;
        Toast.makeText(this, R.string.failed24, Toast.LENGTH_LONG).show();
    }

    private void reset() {
        active = false;
        waveform.reset();
        progressBar.setVisibility(View.GONE);
        status.setText(R.string.paused24);
        listen.setEnabled(true);
        listen.setText(R.string.listen24);
    }

    @Override
    public void onState(RecordingController.State state) {
        if (isDestroyed() || isFinishing()) return;
        if (state == RecordingController.State.READY) {
            tryStartPendingAudio();
        } else if (!active && cancel == null && state == RecordingController.State.DOWNLOADING) {
            status.setText(getString(R.string.status_downloading, controller.downloadPercent()));
        }
    }

    @Override
    public void onAudioLevel(float level) {
        if (isDestroyed() || isFinishing()) return;
        if (active) waveform.pushLevel(level);
    }

    @Override
    public void onPartial(String raw, String clean) {
        if (isDestroyed() || isFinishing()) return;
        if (active) show(clean);
    }

    @Override
    public void onFinished(String raw, String clean, long id) {
        if (isDestroyed() || isFinishing()) return;
        if (!active) return;
        String safeClean = clean == null ? "" : clean;
        show(safeClean.isEmpty() ? controller.recovery() : safeClean);
        reset();
    }

    @Override
    public void onFailure(RecordingController.Failure failure) {
        if (isDestroyed() || isFinishing()) return;
        reset();
        error();
    }

    private void pick(int action) {
        if (active || cancel != null) return;
        if (action == TEXT) {
            showExportPicker();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                .setType("audio/*");
        try {
            startActivityForResult(intent, action);
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            error();
        }
    }

    @Override
    protected void onActivityResult(int action, int result, Intent data) {
        super.onActivityResult(action, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (action == FILE) {
            startFileTranscription(uri);
            return;
        }
        final String content = renderExportContent();
        ioExecutor.execute(() -> {
            try {
                try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                    if (out == null) throw new java.io.IOException();
                    out.write(content.getBytes(StandardCharsets.UTF_8));
                }
                runOnUiThread(() -> {
                    if (!isDestroyed() && !isFinishing()) {
                        Toast.makeText(this, R.string.saved24, Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Exception failure) {
                runOnUiThread(this::error);
            }
        });
    }
}
