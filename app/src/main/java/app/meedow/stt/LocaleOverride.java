package app.meedow.stt;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;
import android.os.LocaleList;

import java.util.Locale;

/**
 * Applies the in-app UI language choice.
 *
 * The spec requires the whole UI in both Chinese and English, switchable in settings,
 * defaulting to the system language. Android's resource system already resolves
 * values/ vs values-zh by system locale; this class only overrides that when the user
 * has picked a language explicitly.
 *
 * Three paths are used together, because no single one proved sufficient on its own:
 * - API 33+ per-app locales (LocaleManager) so the system setting agrees with the in-app
 *   one.
 * - A wrapped base context for API 28-32, which have no per-app locale API.
 * - A direct resource override applied in {@code onCreate}, before any view is inflated.
 *   This is the one that actually took effect on the API 34 test device: the activity's
 *   reported configuration already read {@code [zh_TW]} while its strings still resolved
 *   to the default set, so the context wrapping alone was not reaching the inflater.
 *   {@code Resources.updateConfiguration} is deprecated but is the mechanism that works
 *   across every supported release without adding a support library.
 */
public final class LocaleOverride {

    private LocaleOverride() {
    }

    /** Call after the user changes the language, so the platform picks the new one up. */
    public static void apply(Context context) {
        Settings.UiLanguage choice = Settings.get(context).uiLanguage();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                android.app.LocaleManager manager =
                        context.getSystemService(android.app.LocaleManager.class);
                if (manager != null) {
                    LocaleList desired = choice == Settings.UiLanguage.SYSTEM
                            ? LocaleList.getEmptyLocaleList()
                            : LocaleList.forLanguageTags(tag(choice));
                    if (!desired.equals(manager.getApplicationLocales())) {
                        manager.setApplicationLocales(desired);
                    }
                }
            } catch (RuntimeException ignored) { }
        }
        // Older releases have no platform switch; forceResources() does the work there.
    }

    public static Context wrap(Context base) {
        Settings.UiLanguage choice = Settings.get(base).uiLanguage();
        if (choice == Settings.UiLanguage.SYSTEM) {
            // Default behaviour: follow the system language.
            return base;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // The platform applies the app locale to the base context itself; overriding
            // it again here is what previously left framework and app strings disagreeing.
            return base;
        }
        Locale locale = locale(choice);
        Configuration configuration = new Configuration(base.getResources().getConfiguration());
        configuration.setLocale(locale);
        configuration.setLayoutDirection(locale);
        return base.createConfigurationContext(configuration);
    }

    /**
     * Pins this context's resources to the chosen language. Call before inflating any
     * view, otherwise the first layout is built from the wrong resource set.
     */
    @SuppressWarnings("deprecation")
    public static void forceResources(Context context) {
        Settings.UiLanguage choice = Settings.get(context).uiLanguage();
        if (choice == Settings.UiLanguage.SYSTEM) return;
        Locale locale = locale(choice);
        Resources resources = context.getResources();
        Configuration configuration = new Configuration(resources.getConfiguration());
        configuration.setLocale(locale);
        configuration.setLayoutDirection(locale);
        resources.updateConfiguration(configuration, resources.getDisplayMetrics());
    }

    static Locale locale(Settings.UiLanguage choice) {
        return choice == Settings.UiLanguage.ZH ? Locale.TRADITIONAL_CHINESE : Locale.ENGLISH;
    }

    static String tag(Settings.UiLanguage choice) {
        return choice == Settings.UiLanguage.ZH ? "zh-TW" : "en";
    }

    /** The locale currently in force, for formatting dates in the history list. */
    public static Locale current(Context context) {
        LocaleList locales = context.getResources().getConfiguration().getLocales();
        return locales == null || locales.isEmpty() ? Locale.getDefault() : locales.get(0);
    }
}
