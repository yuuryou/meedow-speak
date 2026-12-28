package app.meedow.stt;

import android.content.Context;
import android.content.SharedPreferences;

import app.meedow.stt.audio.AudioCapture;
import app.meedow.stt.bubble.BubbleAppearance;
import app.meedow.stt.engine.LocalCleanup;
import app.meedow.stt.engine.SpeechEngine;

/**
 * On-device settings. Backed by private SharedPreferences, which live in the app's
 * private storage and are excluded from backup (see xml/data_extraction_rules.xml).
 *
 * Nothing here is ever written to a log.
 */
public final class Settings {

    /** UI language choice. SYSTEM follows the device language, as the spec requires. */
    public enum UiLanguage { SYSTEM, EN, ZH }

    /** App appearance theme choice. */
    public enum ThemeMode { SYSTEM, LIGHT, DARK }

    private static final String FILE = "meedow-settings";
    private static final String KEY_UI_LANGUAGE = "ui_language";
    private static final String KEY_THEME_MODE = "theme_mode";
    private static final String KEY_DICTATION_LANGUAGE = "dictation_language";
    private static final String KEY_WRITING_STYLE = "writing_style";
    private static final String KEY_VAD_ENGINE = "vad_engine";
    private static final String KEY_DENOISER = "denoiser_mode";
    private static final String KEY_MIC_PREFERENCE = "mic_preference";
    private static final String KEY_MEDIA_DUCKING = "media_ducking";
    private static final String KEY_APP_STYLE_ENABLED = "app_style_enabled";
    private static final String KEY_APP_STYLE_RULES = "app_style_rules";
    private static final String KEY_AUTO_EMOJI = "auto_emoji";
    private static final String KEY_DISCLOSURE_SHOWN = "disclosure_shown";
    private static final String KEY_SETUP_DONE = "setup_done";
    private static final String KEY_BUBBLE_SIZE_DP = "bubble_size_dp";
    private static final String KEY_BUBBLE_ALPHA_PERCENT = "bubble_alpha_percent";
    private static final String KEY_BUBBLE_IDLE_SECONDS = "bubble_idle_seconds";
    private static final String KEY_VOICEPRINT_ENABLED = "voiceprint_enabled";
    private static final String KEY_CONTINUOUS_LISTENING = "continuous_listening";
    private static final String KEY_HAPTIC_FEEDBACK = "haptic_feedback";
    private static final String KEY_SOUND_CUES = "sound_cues";
    private static final String KEY_AUTO_COPY_QUICK = "auto_copy_quick";
    private static final String KEY_HISTORY_RETENTION_DAYS = "history_retention_days";
    private static final String KEY_STAT_SESSIONS = "stat_sessions";
    private static final String KEY_STAT_WORDS = "stat_words";

    private static volatile Settings instance;

    private final SharedPreferences preferences;

    private Settings(Context context) {
        // Use the context as given. This is reached from Application.attachBaseContext,
        // where getApplicationContext() is still null, so it must not be called here.
        preferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static Settings get(Context context) {
        Settings local = instance;
        if (local == null) {
            synchronized (Settings.class) {
                local = instance;
                if (local == null) {
                    local = new Settings(context);
                    instance = local;
                }
            }
        }
        return local;
    }


    public SpeechEngine.Backend backend() {
        try {
            return SpeechEngine.Backend.valueOf(preferences.getString("backend", "AUTO"));
        } catch (ClassCastException | IllegalArgumentException invalidPreference) {
            return SpeechEngine.Backend.AUTO;
        }
    }

    public void setBackend(SpeechEngine.Backend value) {
        SpeechEngine.Backend safe = value == null ? SpeechEngine.Backend.AUTO : value;
        preferences.edit().putString("backend", safe.name()).apply();
    }

    public UiLanguage uiLanguage() {
        try {
            String value = preferences.getString(KEY_UI_LANGUAGE, null);
            return value == null ? UiLanguage.SYSTEM : UiLanguage.valueOf(value);
        } catch (ClassCastException | IllegalArgumentException invalidPreference) {
            return UiLanguage.SYSTEM;
        }
    }

    public void setUiLanguage(UiLanguage language) {
        UiLanguage safe = language == null ? UiLanguage.SYSTEM : language;
        preferences.edit().putString(KEY_UI_LANGUAGE, safe.name()).apply();
    }

    public ThemeMode themeMode() {
        try {
            String value = preferences.getString(KEY_THEME_MODE, null);
            return value == null ? ThemeMode.SYSTEM : ThemeMode.valueOf(value);
        } catch (ClassCastException | IllegalArgumentException invalidPreference) {
            return ThemeMode.SYSTEM;
        }
    }

    public void setThemeMode(ThemeMode mode) {
        ThemeMode safe = mode == null ? ThemeMode.SYSTEM : mode;
        preferences.edit().putString(KEY_THEME_MODE, safe.name()).apply();
    }

    public LocalCleanup.Style writingStyle() {
        try {
            String value = preferences.getString(KEY_WRITING_STYLE, null);
            return value == null ? LocalCleanup.Style.NATURAL : LocalCleanup.Style.valueOf(value);
        } catch (ClassCastException | IllegalArgumentException invalidPreference) {
            return LocalCleanup.Style.NATURAL;
        }
    }

    public void setWritingStyle(LocalCleanup.Style style) {
        LocalCleanup.Style safe = style == null ? LocalCleanup.Style.NATURAL : style;
        preferences.edit().putString(KEY_WRITING_STYLE, safe.name()).apply();
    }

    public SpeechEngine.VadEngine vadEngine() {
        try {
            String value = preferences.getString(KEY_VAD_ENGINE, null);
            return value == null ? SpeechEngine.VadEngine.SILERO : SpeechEngine.VadEngine.valueOf(value);
        } catch (ClassCastException | IllegalArgumentException invalidPreference) {
            return SpeechEngine.VadEngine.SILERO;
        }
    }

    public void setVadEngine(SpeechEngine.VadEngine engine) {
        SpeechEngine.VadEngine safe = engine == null ? SpeechEngine.VadEngine.SILERO : engine;
        preferences.edit().putString(KEY_VAD_ENGINE, safe.name()).apply();
    }

    public SpeechEngine.Denoiser denoiser() {
        try {
            String value = preferences.getString(KEY_DENOISER, null);
            return value == null ? SpeechEngine.Denoiser.OFF : SpeechEngine.Denoiser.valueOf(value);
        } catch (ClassCastException | IllegalArgumentException invalidPreference) {
            return SpeechEngine.Denoiser.OFF;
        }
    }

    public void setDenoiser(SpeechEngine.Denoiser mode) {
        SpeechEngine.Denoiser safe = mode == null ? SpeechEngine.Denoiser.OFF : mode;
        preferences.edit().putString(KEY_DENOISER, safe.name()).apply();
    }

    public AudioCapture.MicPreference micPreference() {
        try {
            String value = preferences.getString(KEY_MIC_PREFERENCE, null);
            return value == null ? AudioCapture.MicPreference.AUTO : AudioCapture.MicPreference.valueOf(value);
        } catch (ClassCastException | IllegalArgumentException invalidPreference) {
            return AudioCapture.MicPreference.AUTO;
        }
    }

    public void setMicPreference(AudioCapture.MicPreference mic) {
        AudioCapture.MicPreference safe = mic == null ? AudioCapture.MicPreference.AUTO : mic;
        preferences.edit().putString(KEY_MIC_PREFERENCE, safe.name()).apply();
    }

    public AudioCapture.MediaDucking mediaDucking() {
        try {
            String value = preferences.getString(KEY_MEDIA_DUCKING, null);
            return value == null ? AudioCapture.MediaDucking.OFF : AudioCapture.MediaDucking.valueOf(value);
        } catch (ClassCastException | IllegalArgumentException invalidPreference) {
            return AudioCapture.MediaDucking.OFF;
        }
    }

    public void setMediaDucking(AudioCapture.MediaDucking ducking) {
        AudioCapture.MediaDucking safe = ducking == null ? AudioCapture.MediaDucking.OFF : ducking;
        preferences.edit().putString(KEY_MEDIA_DUCKING, safe.name()).apply();
    }

    public boolean appStyleEnabled() {
        return readBoolean(KEY_APP_STYLE_ENABLED);
    }

    public void setAppStyleEnabled(boolean enabled) {
        preferences.edit().putBoolean(KEY_APP_STYLE_ENABLED, enabled).apply();
    }

    public String appStyleRules() {
        try {
            String value = preferences.getString(KEY_APP_STYLE_RULES, "");
            return value == null ? "" : value;
        } catch (ClassCastException invalidPreference) {
            return "";
        }
    }

    public void setAppStyleRules(String rules) {
        preferences.edit().putString(KEY_APP_STYLE_RULES, rules == null ? "" : rules).apply();
    }

    /**
     * Dictation language restriction for the speech model. Defaults to AUTO, which restricts
     * Whisper strictly to English and Mandarin candidates ("en,zh").
     */
    public SpeechEngine.Language dictationLanguage() {
        try {
            String value = preferences.getString(KEY_DICTATION_LANGUAGE, null);
            return value == null ? SpeechEngine.Language.AUTO : SpeechEngine.Language.valueOf(value);
        } catch (ClassCastException | IllegalArgumentException invalidPreference) {
            return SpeechEngine.Language.AUTO;
        }
    }

    public void setDictationLanguage(SpeechEngine.Language language) {
        SpeechEngine.Language safe = language == null ? SpeechEngine.Language.AUTO : language;
        preferences.edit().putString(KEY_DICTATION_LANGUAGE, safe.name()).apply();
    }

    /** Off by default, per the spec. */
    public boolean autoEmoji() {
        return readBoolean(KEY_AUTO_EMOJI);
    }

    public void setAutoEmoji(boolean enabled) {
        preferences.edit().putBoolean(KEY_AUTO_EMOJI, enabled).apply();
    }

    /**
     * Off by default. Dictation works without a voiceprint; when this is on, a session is
     * allowed only if the engine has an enrolled voiceprint.
     */
    public boolean voiceprintEnabled() {
        return readBoolean(KEY_VOICEPRINT_ENABLED);
    }

    public void setVoiceprintEnabled(boolean enabled) {
        preferences.edit().putBoolean(KEY_VOICEPRINT_ENABLED, enabled).apply();
    }

    /**
     * Off by default. When on, speech recognition stays active automatically while an eligible
     * text field is focused and commits each spoken utterance without pressing start/stop.
     */
    public boolean continuousListening() {
        return readBoolean(KEY_CONTINUOUS_LISTENING);
    }

    public void setContinuousListening(boolean enabled) {
        preferences.edit().putBoolean(KEY_CONTINUOUS_LISTENING, enabled).apply();
    }

    /** On by default. Controls haptic tick on recording start/stop. */
    public boolean hapticFeedback() {
        try {
            return preferences.getBoolean(KEY_HAPTIC_FEEDBACK, true);
        } catch (ClassCastException invalidPreference) {
            return true;
        }
    }

    public void setHapticFeedback(boolean enabled) {
        preferences.edit().putBoolean(KEY_HAPTIC_FEEDBACK, enabled).apply();
    }

    /** Off by default. Optional subtle tone cue on recording start/stop. */
    public boolean soundCues() {
        return readBoolean(KEY_SOUND_CUES);
    }

    public void setSoundCues(boolean enabled) {
        preferences.edit().putBoolean(KEY_SOUND_CUES, enabled).apply();
    }

    /** On by default. Copies finished Quick Dictate text to the clipboard automatically. */
    public boolean autoCopyQuickCapture() {
        try {
            return preferences.getBoolean(KEY_AUTO_COPY_QUICK, true);
        } catch (ClassCastException invalidPreference) {
            return true;
        }
    }

    public void setAutoCopyQuickCapture(boolean enabled) {
        preferences.edit().putBoolean(KEY_AUTO_COPY_QUICK, enabled).apply();
    }

    public int bubbleIdleSeconds() {
        return DictationStats.clampIdleSeconds(
                readInt(KEY_BUBBLE_IDLE_SECONDS, DictationStats.DEFAULT_IDLE_SECONDS));
    }

    public void setBubbleIdleSeconds(int seconds) {
        preferences.edit().putInt(KEY_BUBBLE_IDLE_SECONDS,
                DictationStats.clampIdleSeconds(seconds)).apply();
    }

    public int historyRetentionDays() {
        return DictationStats.clampRetentionDays(
                readInt(KEY_HISTORY_RETENTION_DAYS, DictationStats.DEFAULT_RETENTION_DAYS));
    }

    public void setHistoryRetentionDays(int days) {
        preferences.edit().putInt(KEY_HISTORY_RETENTION_DAYS,
                DictationStats.clampRetentionDays(days)).apply();
    }

    public void resetBubbleDefaults() {
        preferences.edit()
                .putInt(KEY_BUBBLE_SIZE_DP, BubbleAppearance.DEFAULT_SIZE_DP)
                .putInt(KEY_BUBBLE_ALPHA_PERCENT, BubbleAppearance.DEFAULT_ALPHA_PERCENT)
                .putInt(KEY_BUBBLE_IDLE_SECONDS, DictationStats.DEFAULT_IDLE_SECONDS)
                .putBoolean("left", false)
                .putInt("dock", 380)
                .apply();
    }

    public long statSessions() {
        try {
            return Math.max(0L, preferences.getLong(KEY_STAT_SESSIONS, 0L));
        } catch (ClassCastException invalidPreference) {
            return 0L;
        }
    }

    public long statWords() {
        try {
            return Math.max(0L, preferences.getLong(KEY_STAT_WORDS, 0L));
        } catch (ClassCastException invalidPreference) {
            return 0L;
        }
    }

    public synchronized void recordDictationStats(String text) {
        if (flag("private")) return;
        int units = DictationStats.countUnits(text);
        if (units <= 0) return;
        preferences.edit()
                .putLong(KEY_STAT_SESSIONS, statSessions() + 1L)
                .putLong(KEY_STAT_WORDS, statWords() + units)
                .apply();
    }

    public synchronized void resetStats() {
        preferences.edit()
                .putLong(KEY_STAT_SESSIONS, 0L)
                .putLong(KEY_STAT_WORDS, 0L)
                .apply();
    }

    public int bubbleSizeDp() {
        return BubbleAppearance.clampSizeDp(
                readInt(KEY_BUBBLE_SIZE_DP, BubbleAppearance.DEFAULT_SIZE_DP));
    }

    public void setBubbleSizeDp(int dp) {
        preferences.edit().putInt(KEY_BUBBLE_SIZE_DP, BubbleAppearance.clampSizeDp(dp)).apply();
    }

    /** Stored as a percentage; the view gets a 0..1 alpha. */
    public int bubbleAlphaPercent() {
        return BubbleAppearance.clampAlphaPercent(
                readInt(KEY_BUBBLE_ALPHA_PERCENT, BubbleAppearance.DEFAULT_ALPHA_PERCENT));
    }

    public void setBubbleAlphaPercent(int percent) {
        preferences.edit().putInt(KEY_BUBBLE_ALPHA_PERCENT,
                BubbleAppearance.clampAlphaPercent(percent)).apply();
    }

    public float bubbleAlpha() {
        return BubbleAppearance.alphaFromPercent(bubbleAlphaPercent());
    }

    /** Used by the running bubble to ignore unrelated preference writes. */
    public static boolean isBubbleAppearanceKey(String key) {
        return KEY_BUBBLE_SIZE_DP.equals(key)
                || KEY_BUBBLE_ALPHA_PERCENT.equals(key)
                || KEY_BUBBLE_IDLE_SECONDS.equals(key);
    }

    /** Used by the bubble and UI screens to react immediately to continuous-mode toggles. */
    public static boolean isContinuousListeningKey(String key) {
        return KEY_CONTINUOUS_LISTENING.equals(key);
    }

    public void addPreferenceListener(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        preferences.registerOnSharedPreferenceChangeListener(listener);
    }

    public void removePreferenceListener(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        preferences.unregisterOnSharedPreferenceChangeListener(listener);
    }

    /** True once the user has read the privacy disclosure, so it is shown only once. */
    public boolean disclosureShown() {
        return readBoolean(KEY_DISCLOSURE_SHOWN);
    }

    public void setDisclosureShown() {
        preferences.edit().putBoolean(KEY_DISCLOSURE_SHOWN, true).apply();
    }

    /**
     * True once first-run setup has been finished with everything the bubble needs.
     *
     * The rebuild has no manual bubble switch: the bubble appears with the keyboard whenever
     * dictation access is on, so this only decides whether the app opens on the setup screen.
     * Voiceprint enrollment is deliberately not part of this check.
     */
    public boolean setupDone() {
        return readBoolean(KEY_SETUP_DONE);
    }

    public boolean flag(String key) { return readBoolean(key); }
    public void flag(String key, boolean value) { preferences.edit().putBoolean(key, value).apply(); }
    public String rules() {
        try {
            String value = preferences.getString("rules", "");
            return value == null ? "" : value;
        } catch (ClassCastException invalidPreference) {
            return "";
        }
    }
    public void rules(String value) {
        preferences.edit().putString("rules", value == null ? "" : value).apply();
    }
    public int dockHeight() { return readInt("dock", 380); }
    public void dock(boolean left, int height) {
        preferences.edit().putBoolean("left", left).putInt("dock", height).apply();
    }

    private boolean readBoolean(String key) {
        try {
            return preferences.getBoolean(key, false);
        } catch (ClassCastException invalidPreference) {
            return false;
        }
    }

    private int readInt(String key, int defaultValue) {
        try {
            return preferences.getInt(key, defaultValue);
        } catch (ClassCastException invalidPreference) {
            return defaultValue;
        }
    }

    public void setSetupDone() {
        preferences.edit().putBoolean(KEY_SETUP_DONE, true).apply();
    }
}
