package app.meedow.stt;

import android.app.Application;
import android.content.Context;

import app.meedow.stt.audio.RecordingController;
import app.meedow.stt.data.HistoryStore;
import app.meedow.stt.data.LexiconStore;

/**
 * Process-wide singletons. Kept deliberately small: the engine worker, the two on-device
 * stores, and nothing else.
 */
public final class MeedowApp extends Application {

    private RecordingController controller;
    private HistoryStore history;
    private LexiconStore lexicon;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(ThemeOverride.wrap(LocaleOverride.wrap(base)));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        // Keep the platform's per-app locale in step with the stored choice. Without
        // this, a language picked in a previous session would not be applied on the next
        // launch, because the platform only learns the choice when it is changed.
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        if (previous != null) Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try { ErrorLog.record(this, ErrorLog.Code.APP_CRASH); }
            finally { previous.uncaughtException(thread,error); }
        });
        LocaleOverride.apply(this);
        ThemeOverride.apply(this);
        history = new HistoryStore(this);
        int retentionDays = Settings.get(this).historyRetentionDays();
        if (retentionDays > 0) {
            HistoryStore store = history;
            new Thread(() -> {
                try { store.pruneOlderThanDays(retentionDays); }
                catch (RuntimeException ignored) { }
            }, "meedow-retention").start();
        }
        lexicon = new LexiconStore(this);
        controller = new RecordingController(this, history, lexicon);
        controller.prepare();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_UI_HIDDEN && controller != null) {
            controller.trimMemory();
        }
    }

    public RecordingController controller() {
        return controller;
    }

    public HistoryStore history() {
        return history;
    }

    public LexiconStore lexicon() {
        return lexicon;
    }

    public static MeedowApp of(Context context) {
        return (MeedowApp) context.getApplicationContext();
    }
}
