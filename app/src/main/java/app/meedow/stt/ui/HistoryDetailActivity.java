package app.meedow.stt.ui;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DateFormat;
import java.util.Date;

import app.meedow.stt.DictationStats;
import app.meedow.stt.MeedowApp;
import app.meedow.stt.R;
import app.meedow.stt.Settings;
import app.meedow.stt.data.HistoryStore;
import app.meedow.stt.engine.DictationRules;
import app.meedow.stt.engine.LocalCleanup;

/**
 * One saved transcript, with Back navigation, pin toggle, word/char metadata,
 * raw/polished segmented toggle, multi-action On-Device AI transforms, copy, share and delete.
 */
public final class HistoryDetailActivity extends BaseActivity {

    public static final String EXTRA_ID = "app.meedow.stt.extra.ID";

    private HistoryStore history;
    private HistoryStore.Entry entry;
    private boolean showingClean = true;

    private TextView text;
    private TextView meta;
    private ImageButton pinButton;
    private Button cleanButton;
    private Button rawButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_detail);

        history = MeedowApp.of(this).history();
        text = findViewById(R.id.detail_text);
        meta = findViewById(R.id.detail_meta);
        pinButton = findViewById(R.id.detail_pin);
        cleanButton = findViewById(R.id.view_clean);
        rawButton = findViewById(R.id.view_raw);

        findViewById(R.id.detail_back).setOnClickListener(v -> finish());

        long id = getIntent().getLongExtra(EXTRA_ID, -1L);
        entry = id < 0 ? null : history.find(id);
        if (entry == null) {
            finish();
            return;
        }

        TextView dateView = findViewById(R.id.detail_date);
        dateView.setText(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(new Date(entry.createdAt)));
        if (entry.status != null && !entry.status.isEmpty()) {
            dateView.append(" · " + getString(entry.status.startsWith("INSERTED")
                    ? R.string.bubble_state_inserted : R.string.review_status));
        }

        updatePinIcon();
        pinButton.setOnClickListener(v -> {
            boolean nextPin = !entry.pinned;
            try {
                history.setPinned(entry.id, nextPin);
                entry.pinned = nextPin;
                updatePinIcon();
                Toast.makeText(this,
                        entry.pinned ? R.string.history_pinned : R.string.history_unpinned,
                        Toast.LENGTH_SHORT).show();
            } catch (RuntimeException unavailable) {
                Toast.makeText(this, R.string.failed24, Toast.LENGTH_SHORT).show();
            }
        });

        Button aiButton = findViewById(R.id.summary26);
        aiButton.setOnClickListener(v -> showAiMenu(aiButton));

        cleanButton.setOnClickListener(view -> show(true));
        rawButton.setOnClickListener(view -> show(false));
        findViewById(R.id.action_copy).setOnClickListener(view -> copy());
        findViewById(R.id.action_share).setOnClickListener(view -> share());
        findViewById(R.id.action_delete).setOnClickListener(view -> confirmDelete());

        findViewById(R.id.teach25).setEnabled(!Settings.get(this).flag("private"));
        findViewById(R.id.teach25).setOnClickListener(v -> findViewById(R.id.edit24).performLongClick());
        findViewById(R.id.edit24).setOnLongClickListener(v -> {
            if (Settings.get(this).flag("private")) return true;
            android.widget.EditText rule = new android.widget.EditText(this);
            String rawText = entry.raw == null ? "" : entry.raw;
            String cleanText = entry.clean == null ? "" : entry.clean;
            rule.setText(rawText + " => " + cleanText);
            new AlertDialog.Builder(this).setTitle(R.string.rules24).setView(rule)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.save24, (d, i) -> {
                        Settings prefs = Settings.get(this);
                        String value = prefs.rules() + "\n" + rule.getText();
                        try {
                            new DictationRules(value);
                            prefs.rules(value);
                            Toast.makeText(this, R.string.saved24, Toast.LENGTH_SHORT).show();
                        } catch (IllegalArgumentException invalid) {
                            Toast.makeText(this, R.string.failed24, Toast.LENGTH_SHORT).show();
                        }
                    }).show();
            return true;
        });

        findViewById(R.id.edit24).setOnClickListener(v -> {
            android.widget.EditText editor = new android.widget.EditText(this);
            editor.setText(current());
            new AlertDialog.Builder(this).setTitle(R.string.edit24).setView(editor)
                    .setPositiveButton(R.string.save24, (d, i) -> {
                        String value = editor.getText().toString().trim();
                        try {
                            if (!value.isEmpty() && history.revise(entry, value)) {
                                recreate();
                                return;
                            }
                        } catch (RuntimeException unavailable) { }
                        Toast.makeText(this, R.string.failed24, Toast.LENGTH_SHORT).show();
                    }).setNegativeButton(android.R.string.cancel, null).show();
        });
        show(true);
    }

    private void updatePinIcon() {
        pinButton.setImageResource(entry.pinned ? R.drawable.ic_star : R.drawable.ic_star_outline);
        pinButton.setContentDescription(getString(entry.pinned ? R.string.history_unpin : R.string.history_pin));
    }

    private void showAiMenu(Button aiButton) {
        CharSequence[] items = {
                getString(R.string.ai_action_summarize),
                getString(R.string.ai_action_concise),
                getString(R.string.ai_action_professional),
                getString(R.string.ai_action_casual),
                getString(R.string.ai_action_bullets),
                getString(R.string.ai_action_actions),
                getString(R.string.ai_action_translate)
        };
        LocalCleanup.Transform[] actions = {
                LocalCleanup.Transform.SUMMARIZE,
                LocalCleanup.Transform.CONCISE,
                LocalCleanup.Transform.PROFESSIONAL,
                LocalCleanup.Transform.CASUAL,
                LocalCleanup.Transform.BULLETS,
                LocalCleanup.Transform.ACTION_ITEMS,
                LocalCleanup.Transform.TRANSLATE
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.ai_menu_title)
                .setItems(items, (dialog, which) -> {
                    aiButton.setEnabled(false);
                    aiButton.setText(R.string.ai_working);
                    MeedowApp.of(this).controller().transform(current(), actions[which], result -> {
                        if (isDestroyed() || isFinishing()) return;
                        aiButton.setEnabled(true);
                        aiButton.setText(R.string.ai_menu_short);
                        AlertDialog.Builder preview = new AlertDialog.Builder(this)
                                .setTitle(items[which])
                                .setNegativeButton(R.string.action_cancel, null);
                        if (result.isEmpty()) {
                            preview.setMessage(R.string.unavailable26);
                        } else {
                            preview.setMessage(result)
                                    .setPositiveButton(R.string.action_copy, (d, i) -> copy(result))
                                    .setNeutralButton(R.string.ai_save_polished, (d, i) -> {
                                        try {
                                            if (history.revise(entry, result)) {
                                                recreate();
                                                return;
                                            }
                                        } catch (RuntimeException unavailable) { }
                                        Toast.makeText(this, R.string.failed24, Toast.LENGTH_SHORT).show();
                                    });
                        }
                        preview.show();
                    });
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void show(boolean clean) {
        showingClean = clean;
        String value = clean ? entry.clean : entry.raw;
        String display = value == null ? "" : value;
        text.setText(display);
        cleanButton.setSelected(clean);
        rawButton.setSelected(!clean);
        int words = DictationStats.countUnits(display);
        meta.setText(getString(R.string.detail_meta_format, words, display.length()));
    }

    private String current() {
        String value = showingClean ? entry.clean : entry.raw;
        return value == null ? "" : value;
    }

    private void copy() { copy(current()); }

    private void copy(String value) {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard == null) return;
        ClipData clip = ClipData.newPlainText(getString(R.string.detail_title), value);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PersistableBundle extras = new PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
            clip.getDescription().setExtras(extras);
        }
        clipboard.setPrimaryClip(clip);
        Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show();
    }

    private void share() {
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, current());
        try {
            startActivity(Intent.createChooser(send, getString(R.string.share_chooser)));
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(this, R.string.failed24, Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmDelete() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.confirm_delete_title)
                .setMessage(R.string.confirm_delete_message)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_delete, (dialog, which) -> {
                    try {
                        history.delete(entry.id);
                    } catch (RuntimeException unavailable) {
                        Toast.makeText(this, R.string.failed24, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    finish();
                })
                .show();
    }

    static boolean canOpen(Context context, long id) {
        return id >= 0 && MeedowApp.of(context).history().find(id) != null;
    }
}
