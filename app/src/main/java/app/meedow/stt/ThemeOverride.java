package app.meedow.stt;

import android.app.UiModeManager;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;

/**
 * Applies the in-app Light / Dark / System theme preference across API 28-36.
 *
 * API 31+ uses UiModeManager.setApplicationNightMode so the platform persists and
 * synchronizes configuration across activities and system surfaces. API 28-30 wraps
 * the base context configuration with the chosen night-mode bit.
 */
public final class ThemeOverride {

    private ThemeOverride() {
    }

    public static void apply(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            UiModeManager manager = context.getSystemService(UiModeManager.class);
            if (manager == null) return;
            Settings.ThemeMode mode = Settings.get(context).themeMode();
            int nightMode = mode == Settings.ThemeMode.DARK ? UiModeManager.MODE_NIGHT_YES
                    : mode == Settings.ThemeMode.LIGHT ? UiModeManager.MODE_NIGHT_NO
                    : UiModeManager.MODE_NIGHT_AUTO;
            manager.setApplicationNightMode(nightMode);
        }
    }

    public static Context wrap(Context base) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return base;
        }
        Settings.ThemeMode mode = Settings.get(base).themeMode();
        if (mode == Settings.ThemeMode.SYSTEM) {
            return base;
        }
        Configuration configuration = new Configuration(base.getResources().getConfiguration());
        int bits = mode == Settings.ThemeMode.DARK
                ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO;
        configuration.uiMode = (configuration.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | bits;
        return base.createConfigurationContext(configuration);
    }

    public static boolean isDark(Context context) {
        int mask = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mask == Configuration.UI_MODE_NIGHT_YES;
    }
}
