package app.meedow.stt.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import app.meedow.stt.MeedowApp;
import app.meedow.stt.R;
import app.meedow.stt.audio.RecordingController;
import app.meedow.stt.engine.LocalCleanup;

/**
 * Handles Android's system-wide text selection menu (ACTION_PROCESS_TEXT) using
 * Meedow's local Qwen2.5 model. Never uploads selected text anywhere.
 */
public final class ProcessTextActivity extends BaseActivity {

    private static final int MAX_TEXT_LENGTH = 500;

    private String sourceText = "";
    private String resultText = "";
    private boolean readOnly = true;
    private boolean busy;
    private TextView resultView;
    private ProgressBar progressBar;
    private Button copyButton;
    private Button replaceButton;
    private Button openSettingsButton;
    private LinearLayout chipsContainer;
    private RecordingController controller;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        if (intent == null || !Intent.ACTION_PROCESS_TEXT.equals(intent.getAction())) {
            finish();
            return;
        }
        CharSequence raw = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
        if (raw == null) {
            finish();
            return;
        }
        sourceText = raw.toString().trim();
        readOnly = intent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true);

        setContentView(R.layout.activity_process_text);
        controller = MeedowApp.of(this).controller();

        TextView sourceView = findViewById(R.id.pt_source);
        resultView = findViewById(R.id.pt_result);
        progressBar = findViewById(R.id.pt_progress);
        copyButton = findViewById(R.id.pt_copy);
        replaceButton = findViewById(R.id.pt_replace);
        openSettingsButton = findViewById(R.id.pt_open_settings);
        chipsContainer = findViewById(R.id.pt_chips);

        sourceView.setText(sourceText);
        if (!readOnly) replaceButton.setVisibility(View.VISIBLE);

        findViewById(R.id.pt_scrim).setOnClickListener(v -> finish());
        findViewById(R.id.pt_close).setOnClickListener(v -> finish());
        findViewById(R.id.pt_cancel).setOnClickListener(v -> finish());
        openSettingsButton.setOnClickListener(v -> {
            startActivity(new Intent(this, SettingsActivity.class));
            finish();
        });
        copyButton.setOnClickListener(v -> {
            copy(resultText);
            finish();
        });
        replaceButton.setOnClickListener(v -> {
            if (readOnly || resultText.isEmpty()) return;
            setResult(RESULT_OK, new Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, resultText));
            finish();
        });

        if (sourceText.isEmpty() || sourceText.length() > MAX_TEXT_LENGTH || sourceText.contains("<|")) {
            resultView.setText(R.string.pt_invalid_input);
            return;
        }

        buildActionChips();
        if (controller.cleanupProgress() != 100 || controller.state() != RecordingController.State.READY) {
            resultView.setText(R.string.unavailable26);
            openSettingsButton.setVisibility(View.VISIBLE);
        }
    }

    private void buildActionChips() {
        int[] labels = {
                R.string.ai_action_proofread,
                R.string.ai_action_concise,
                R.string.ai_action_professional,
                R.string.ai_action_casual,
                R.string.ai_action_summarize,
                R.string.ai_action_translate,
                R.string.ai_action_actions
        };
        LocalCleanup.Transform[] actions = {
                LocalCleanup.Transform.PROOFREAD,
                LocalCleanup.Transform.CONCISE,
                LocalCleanup.Transform.PROFESSIONAL,
                LocalCleanup.Transform.CASUAL,
                LocalCleanup.Transform.SUMMARIZE,
                LocalCleanup.Transform.TRANSLATE,
                LocalCleanup.Transform.ACTION_ITEMS
        };
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < labels.length; i++) {
            final LocalCleanup.Transform action = actions[i];
            TextView chip = new TextView(this, null, 0, R.style.Pref_CategoryChip);
            chip.setText(labels[i]);
            chip.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, Math.round(36 * density));
            lp.setMarginEnd(Math.round(8 * density));
            chip.setLayoutParams(lp);
            chip.setBackgroundResource(R.drawable.bg_chip);
            chip.setTextColor(getColorStateList(R.color.segment_text));
            chip.setPadding(Math.round(14 * density), 0, Math.round(14 * density), 0);
            chip.setOnClickListener(v -> runAction(chip, action));
            chipsContainer.addView(chip);
        }
    }

    private void runAction(View selectedChip, LocalCleanup.Transform action) {
        if (busy) return;
        for (int i = 0; i < chipsContainer.getChildCount(); i++) {
            chipsContainer.getChildAt(i).setSelected(chipsContainer.getChildAt(i) == selectedChip);
        }
        busy = true;
        resultText = "";
        copyButton.setEnabled(false);
        replaceButton.setEnabled(false);
        openSettingsButton.setVisibility(View.GONE);
        progressBar.setVisibility(View.VISIBLE);
        resultView.setText(R.string.ai_working);

        controller.transform(sourceText, action, result -> {
            if (isDestroyed() || isFinishing()) return;
            busy = false;
            progressBar.setVisibility(View.GONE);
            if (result.isEmpty()) {
                resultView.setText(R.string.unavailable26);
                openSettingsButton.setVisibility(View.VISIBLE);
                return;
            }
            resultText = result;
            resultView.setText(result);
            copyButton.setEnabled(true);
            replaceButton.setEnabled(!readOnly);
        });
    }

    private void copy(String value) {
        if (value == null || value.isEmpty()) return;
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard == null) return;
        ClipData clip = ClipData.newPlainText(getString(R.string.process_text_label), value);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PersistableBundle extras = new PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
            clip.getDescription().setExtras(extras);
        }
        clipboard.setPrimaryClip(clip);
        Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show();
    }
}
