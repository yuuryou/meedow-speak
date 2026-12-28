package app.meedow.stt.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import app.meedow.stt.MeedowApp;
import app.meedow.stt.R;
import app.meedow.stt.Settings;
import app.meedow.stt.audio.RecordingController;
import app.meedow.stt.data.HistoryStore;
import app.meedow.stt.dictation.DictationService;


public final class MainActivity extends BaseActivity {

    private RecordingController controller;
    private HistoryStore history;
    private Settings settings;
    private HistoryAdapter adapter;
    private TextView historyEmpty;
    private Switch continuousListeningSwitch;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        MeedowApp app = MeedowApp.of(this);
        controller = app.controller();
        history = app.history();
        settings = Settings.get(this);

        findViewById(R.id.quick_dictate_button).setOnClickListener(
                view -> startActivity(new Intent(this, QuickCaptureActivity.class)
                        .setAction(QuickCaptureActivity.ACTION_START)));
        findViewById(R.id.settings_button).setOnClickListener(
                view -> startActivity(new Intent(this, SettingsActivity.class)));
        findViewById(R.id.setup_button).setOnClickListener(
                view -> startActivity(new Intent(this, SetupActivity.class)));

        adapter = new HistoryAdapter();
        findViewById(R.id.tools24).setOnClickListener(v -> startActivity(new Intent(this, ToolsActivity.class)));
        findViewById(R.id.review24).setOnClickListener(v -> {
            String value = app.controller().recovery();
            if (value.isEmpty()) { refreshHistory(); return; }
            TextView draft = new TextView(this);
            draft.setText(value);
            draft.setSaveEnabled(false);
            draft.setTextIsSelectable(true);
            draft.setPadding(32,32,32,32);
            android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this).setView(draft)
                    .setTitle(R.string.review24).setPositiveButton(R.string.forget24, (d,i) -> {
                        app.controller().forget();
                        refreshHistory();
                    }).setNegativeButton(android.R.string.cancel,null).show();
            android.view.Window dialogWindow = dialog.getWindow();
            if (dialogWindow != null) {
                dialogWindow.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            }
            draft.postDelayed(() -> {
                if (!isDestroyed() && !isFinishing() && dialog.isShowing()) {
                    dialog.dismiss();
                }
            }, 60000);
        });
        filterAll = findViewById(R.id.filter_all);
        filterPinned = findViewById(R.id.filter_pinned);
        statsView = findViewById(R.id.history_stats);
        updateFilterChips();
        filterAll.setOnClickListener(v -> {
            if (!pinnedOnly) return;
            pinnedOnly = false;
            offset = 0;
            updateFilterChips();
            refreshHistory();
        });
        filterPinned.setOnClickListener(v -> {
            if (pinnedOnly) return;
            pinnedOnly = true;
            offset = 0;
            updateFilterChips();
            refreshHistory();
        });
        findViewById(R.id.prev24).setOnClickListener(v -> { offset = Math.max(0,offset-20); refreshHistory(); });
        findViewById(R.id.next24).setOnClickListener(v -> { offset += 20; refreshHistory(); });
        ((android.widget.SearchView)findViewById(R.id.search24)).setOnQueryTextListener(
            new android.widget.SearchView.OnQueryTextListener() {
                public boolean onQueryTextSubmit(String s) { return false; }
                public boolean onQueryTextChange(String s) { term=s; offset=0; refreshHistory(); return true; }
            });
        ListView list = findViewById(R.id.history_list);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= adapter.entries.size()) return;
            HistoryStore.Entry entry = adapter.entries.get(position);
            startActivity(new Intent(this, HistoryDetailActivity.class)
                    .putExtra(HistoryDetailActivity.EXTRA_ID, entry.id));
        });
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= adapter.entries.size()) return false;
            showHistoryActions(adapter.entries.get(position));
            return true;
        });
        historyEmpty = findViewById(R.id.history_empty);

        continuousListeningSwitch = findViewById(R.id.continuous_listening_switch);
        continuousListeningSwitch.setSaveFromParentEnabled(false);
        continuousListeningSwitch.setChecked(settings.continuousListening());
        continuousListeningSwitch.setOnCheckedChangeListener((view, checked) ->
                settings.setContinuousListening(checked));

        controller.prepare();

        if (savedInstanceState == null && !settings.setupDone()) {
            // First run: setup owns the whole flow. Voiceprint enrollment is optional
            // there, and the bubble works without it until the gate is turned on.
            startActivity(new Intent(this, SetupActivity.class));
        }
    }

    private boolean voiceprintEnrolled;
    private boolean pinnedOnly;
    private TextView filterAll;
    private TextView filterPinned;
    private TextView statsView;

    private void updateFilterChips() {
        if (filterAll != null) filterAll.setSelected(!pinnedOnly);
        if (filterPinned != null) filterPinned.setSelected(pinnedOnly);
    }

    private void updateStats() {
        if (statsView == null) return;
        long words = settings.statWords();
        int minutes = app.meedow.stt.DictationStats.estimatedMinutesSaved(words);
        statsView.setText(getString(R.string.stats_compact, settings.statSessions(), words, minutes));
    }

    private void showHistoryActions(HistoryStore.Entry entry) {
        if (entry == null) return;
        CharSequence[] items = {
                getString(entry.pinned ? R.string.history_unpin : R.string.history_pin),
                getString(R.string.action_copy),
                getString(R.string.action_delete)
        };
        new android.app.AlertDialog.Builder(this)
                .setItems(items, (dialog, which) -> {
                    if (which == 0) {
                        boolean nextPin = !entry.pinned;
                        queries.execute(() -> {
                            try { history.setPinned(entry.id, nextPin); }
                            catch (RuntimeException ignored) { }
                            runOnUiThread(() -> {
                                if (!isDestroyed() && !isFinishing()) refreshHistory();
                            });
                        });
                    } else if (which == 1) {
                        android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
                        if (clipboard == null) return;
                        android.content.ClipData clip = android.content.ClipData.newPlainText(
                                getString(R.string.detail_title), entry.clean);
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                            android.os.PersistableBundle extras = new android.os.PersistableBundle();
                            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                            clip.getDescription().setExtras(extras);
                        }
                        clipboard.setPrimaryClip(clip);
                        android.widget.Toast.makeText(this, R.string.copied, android.widget.Toast.LENGTH_SHORT).show();
                    } else if (which == 2) {
                        queries.execute(() -> {
                            try { history.delete(entry.id); }
                            catch (RuntimeException ignored) { }
                            runOnUiThread(() -> {
                                if (!isDestroyed() && !isFinishing()) refreshHistory();
                            });
                        });
                    }
                })
                .show();
    }

    private final RecordingController.Listener engineListener = new RecordingController.Listener() {
        @Override
        public void onState(RecordingController.State state) {
            if (isDestroyed() || isFinishing()) return;
            updateEngineStatus();
            if (state == RecordingController.State.READY) {
                controller.checkEnrolled(enrolled -> {
                    if (isDestroyed() || isFinishing()) return;
                    voiceprintEnrolled = enrolled;
                    showDiagnostics(enrolled);
                });
            }
        }

        @Override
        public void onProgress(int percent, String fileName) {
            if (isDestroyed() || isFinishing()) return;
            updateEngineStatus();
        }

        @Override
        public void onPartial(String raw, String clean) { }

        @Override
        public void onSegment(String raw, String clean, long historyId) {
            if (isDestroyed() || isFinishing()) return;
            refreshHistory();
        }

        @Override
        public void onFinished(String raw, String clean, long historyId) {
            if (isDestroyed() || isFinishing()) return;
            refreshHistory();
        }

        @Override
        public void onFailure(RecordingController.Failure failure) {
            if (isDestroyed() || isFinishing()) return;
            updateEngineStatus();
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        updateStats();
        refreshHistory();
        if (continuousListeningSwitch != null
                && continuousListeningSwitch.isChecked() != settings.continuousListening()) {
            continuousListeningSwitch.setChecked(settings.continuousListening());
        }
        DictationService.refreshBubble();
        RecordingController.State state = controller.state();
        if (state == RecordingController.State.IDLE || state == RecordingController.State.FAILED) {
            controller.prepare();
        }
        controller.addListener(engineListener);
        controller.checkEnrolled(enrolled -> {
            if (isDestroyed() || isFinishing()) return;
            voiceprintEnrolled = enrolled;
            showDiagnostics(enrolled);
        });
        showDiagnostics(voiceprintEnrolled);
    }

    @Override
    protected void onPause() {
        controller.removeListener(engineListener);
        super.onPause();
    }

    private void showDiagnostics(boolean enrolled) {
        setCard(R.id.diag_mic, R.string.diag_mic, Permissions.hasMicrophone(this));
        setCard(R.id.diag_overlay, R.string.diag_overlay, Permissions.hasOverlay(this));
        setCard(R.id.diag_accessibility, R.string.diag_accessibility,
                DictationService.isEnabled(this));
        setCard(R.id.diag_battery, R.string.diag_battery,
                Permissions.isBatteryUnrestricted(this));
        setCard(R.id.diag_voiceprint, R.string.diag_voiceprint, enrolled);
        updateEngineStatus();
    }

    private void updateEngineStatus() {
        TextView engineView = findViewById(R.id.diag_engine);
        RecordingController.State state = controller.state();
        if (state == RecordingController.State.DOWNLOADING) {
            engineView.setText(getString(R.string.status_downloading, controller.downloadPercent()));
            return;
        }
        if (state == RecordingController.State.LOADING) {
            engineView.setText(getString(R.string.status_loading));
            return;
        }
        if (state == RecordingController.State.FAILED) {
            engineView.setText(getString(R.string.status_failed));
            return;
        }
        String provider = controller.provider();
        engineView.setText(
                getString(R.string.model_label) + ": " + getString(R.string.model_value)
                        + " · " + getString(R.string.provider_label) + ": "
                        + (provider == null || provider.isEmpty()
                        ? getString(R.string.provider_unknown) : provider));
    }

    private void setCard(int viewId, int label, boolean ready) {
        TextView view = findViewById(viewId);
        view.setText(getString(label) + " — " + getString(ready
                ? R.string.diag_state_ok : R.string.diag_state_missing));
        view.setTextColor(getColor(ready ? R.color.meedow_accent : R.color.meedow_error));
    }

    private int offset, serial;
    private String term = "";
    private final java.util.concurrent.ExecutorService queries = java.util.concurrent.Executors.newSingleThreadExecutor();
    @Override protected void onDestroy() { queries.shutdownNow(); super.onDestroy(); }

    private void refreshHistory() {
        updateStats();
        int request = ++serial, start = offset;
        boolean filterPin = pinnedOnly;
        String search = term;
        findViewById(R.id.review24).setVisibility(MeedowApp.of(this).controller().recovery().isEmpty() ? View.GONE : View.VISIBLE);
        queries.execute(() -> {
            try {
                List<HistoryStore.Entry> entries = history.page(search, filterPin, start, 21);
                runOnUiThread(() -> {
                    if (serial != request || isDestroyed()) return;
                    if (entries.isEmpty() && offset > 0) { offset = 0; refreshHistory(); return; }
                    findViewById(R.id.prev24).setEnabled(start > 0);
                    findViewById(R.id.next24).setEnabled(entries.size() > 20);
                    adapter.setEntries(entries.subList(0,Math.min(20,entries.size())));
                    historyEmpty.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
                });
            } catch (RuntimeException unavailable) {
                runOnUiThread(() -> android.widget.Toast.makeText(this,R.string.failed24,android.widget.Toast.LENGTH_SHORT).show());
            }
        });
    }

    /** History rows. Kept as a plain adapter so the app needs no UI library. */
    private final class HistoryAdapter extends BaseAdapter {
        private final List<HistoryStore.Entry> entries = new ArrayList<>();
        private final DateFormat format = DateFormat.getDateTimeInstance(
                DateFormat.MEDIUM, DateFormat.SHORT);

        void setEntries(List<HistoryStore.Entry> next) {
            entries.clear();
            entries.addAll(next);
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return entries.size();
        }

        @Override
        public Object getItem(int position) {
            return entries.get(position);
        }

        @Override
        public long getItemId(int position) {
            return entries.get(position).id;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View view = convertView;
            if (view == null) {
                view = LayoutInflater.from(MainActivity.this)
                        .inflate(R.layout.item_history, parent, false);
            }
            HistoryStore.Entry entry = entries.get(position);
            view.findViewById(R.id.item_pin).setVisibility(entry.pinned ? View.VISIBLE : View.GONE);
            ((TextView) view.findViewById(R.id.item_date))
                    .setText(format.format(new Date(entry.createdAt)));
            TextView statusBadge = view.findViewById(R.id.item_status);
            if (entry.status != null && !entry.status.isEmpty()) {
                boolean ok = entry.status.startsWith("INSERTED");
                statusBadge.setText(ok ? R.string.diag_state_ok : R.string.review_status);
                statusBadge.setTextColor(getColor(ok ? R.color.meedow_accent : R.color.meedow_warning));
                statusBadge.setVisibility(View.VISIBLE);
            } else {
                statusBadge.setVisibility(View.GONE);
            }
            ((TextView) view.findViewById(R.id.item_text)).setText(entry.clean);
            return view;
        }
    }
}
