package app.meedow.stt.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Build;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.widget.Toast;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.meedow.stt.MeedowApp;
import app.meedow.stt.R;
import app.meedow.stt.data.HistoryStore;

/**
 * Lightweight internal target for launcher shortcuts such as Copy Last Transcript.
 * Performs SQLite lookup off the main thread to avoid ANR risks.
 */
public final class ShortcutActionActivity extends BaseActivity {

    public static final String ACTION_COPY_LAST = "app.meedow.stt.action.COPY_LAST";

    private ExecutorService executor;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String action = getIntent() == null ? null : getIntent().getAction();
        if (!ACTION_COPY_LAST.equals(action)) {
            finish();
            return;
        }
        executor = Executors.newSingleThreadExecutor();
        HistoryStore history = MeedowApp.of(this).history();
        executor.execute(() -> {
            String value = "";
            try {
                List<HistoryStore.Entry> recent = history.page("", false, 0, 1);
                if (!recent.isEmpty() && recent.get(0).clean != null) {
                    value = recent.get(0).clean;
                }
            } catch (RuntimeException unavailable) {
                value = "";
            }
            final String copied = value;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                if (copied.isEmpty()) {
                    Toast.makeText(this, R.string.history_empty, Toast.LENGTH_SHORT).show();
                } else {
                    ClipboardManager clipboard = getSystemService(ClipboardManager.class);
                    if (clipboard != null) {
                        ClipData clip = ClipData.newPlainText(getString(R.string.detail_title), copied);
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            PersistableBundle extras = new PersistableBundle();
                            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                            clip.getDescription().setExtras(extras);
                        }
                        clipboard.setPrimaryClip(clip);
                        Toast.makeText(this, R.string.shortcut_copied_last, Toast.LENGTH_SHORT).show();
                    }
                }
                finish();
            });
        });
    }

    @Override
    protected void onDestroy() {
        if (executor != null) executor.shutdownNow();
        super.onDestroy();
    }
}
