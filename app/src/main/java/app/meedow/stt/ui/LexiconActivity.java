package app.meedow.stt.ui;

import android.app.AlertDialog;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import app.meedow.stt.MeedowApp;
import app.meedow.stt.R;
import app.meedow.stt.data.LexiconStore;

import java.util.ArrayList;
import java.util.List;


public final class LexiconActivity extends BaseActivity {

    private LexiconStore store;
    private EntryAdapter adapter;
    private TextView empty;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_lexicon);

        store = MeedowApp.of(this).lexicon();
        empty = findViewById(R.id.lexicon_empty);
        adapter = new EntryAdapter();

        ListView list = findViewById(R.id.lexicon_list);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> edit(position));

        findViewById(R.id.lexicon_add).setOnClickListener(view -> prompt(-1));
        refresh();
    }

    private void refresh() {
        adapter.setEntries(store.entries());
        empty.setVisibility(adapter.getCount() == 0 ? View.VISIBLE : View.GONE);
    }

    private void prompt(int index) {
        List<String> current = store.entries();
        if (index >= current.size()) return;
        EditText input = new EditText(this);
        input.setHint(R.string.lexicon_hint);
        input.setSingleLine(false);
        if (index >= 0) input.setText(current.get(index));
        new AlertDialog.Builder(this)
                .setTitle(index >= 0 ? R.string.lexicon_edit_title : R.string.lexicon_add)
                .setView(input)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_ok, (dialog, which) -> {
                    String value = input.getText().toString();
                    if (value.trim().isEmpty()) {
                        toast(R.string.lexicon_blank);
                        return;
                    }
                    boolean ok = index >= 0 ? store.update(index, value) : store.add(value);
                    if (!ok) {
                        toast(store.size() >= LexiconStore.MAX_ENTRIES
                                ? R.string.lexicon_full : R.string.lexicon_duplicate);
                        return;
                    }
                    toast(R.string.lexicon_saved);
                    // The engine must be rebuilt so the new entry is protected.
                    MeedowApp.of(this).controller().prepare();
                    refresh();
                })
                .show();
    }

    private void edit(int index) {
        List<String> current = store.entries();
        if (index < 0 || index >= current.size()) return;
        new AlertDialog.Builder(this)
                .setTitle(R.string.lexicon_delete_title)
                .setMessage(current.get(index))
                .setNeutralButton(R.string.action_cancel, null)
                .setNegativeButton(R.string.action_delete, (dialog, which) -> {
                    store.remove(index);
                    MeedowApp.of(this).controller().prepare();
                    refresh();
                })
                .setPositiveButton(R.string.action_ok, (dialog, which) -> prompt(index))
                .show();
    }

    private void toast(int message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private final class EntryAdapter extends BaseAdapter {
        private final List<String> entries = new ArrayList<>();

        void setEntries(List<String> next) {
            entries.clear();
            entries.addAll(next);
            notifyDataSetChanged();
        }

        @Override public int getCount() { return entries.size(); }

        @Override public Object getItem(int position) { return entries.get(position); }

        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View view = convertView;
            if (view == null) {
                view = LayoutInflater.from(LexiconActivity.this)
                        .inflate(R.layout.item_lexicon, parent, false);
            }
            ((TextView) view.findViewById(R.id.item_entry)).setText(entries.get(position));
            return view;
        }
    }
}
