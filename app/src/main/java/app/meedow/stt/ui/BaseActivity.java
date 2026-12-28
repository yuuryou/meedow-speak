package app.meedow.stt.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;

import app.meedow.stt.LocaleOverride;
import app.meedow.stt.ThemeOverride;

/**
 * Applies the in-app language and theme choices plus edge-to-edge safe insets and
 * status/navigation bar icon contrast to every screen.
 */
public abstract class BaseActivity extends Activity {

    /**
     * Override to return true on screens whose top app bar sits on a light surface
     * (such as SettingsActivity) rather than the primary dark-green bar.
     */
    protected boolean usesLightHeader() {
        return false;
    }

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(ThemeOverride.wrap(LocaleOverride.wrap(base)));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // Must run before any subclass inflates a layout.
        LocaleOverride.forceResources(this);
        super.onCreate(savedInstanceState);
    }

    @Override
    public void onContentChanged() {
        super.onContentChanged();
        applySystemBarAppearance();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return;
        // Edge-to-edge is enforced on these versions. Keep the header and controls
        // outside the system bars and display cutout.
        View content = findViewById(android.R.id.content);
        if (content == null) return;
        content.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets safeArea = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout());
            view.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom);
            return insets;
        });
        content.requestApplyInsets();
    }

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        applySystemBarAppearance();
    }

    static int systemBarsAppearanceFlags(boolean dark, boolean lightHeader) {
        boolean lightStatus = !dark && lightHeader;
        boolean lightNav = !dark;
        return (lightStatus ? WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS : 0)
                | (lightNav ? WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS : 0);
    }

    @SuppressWarnings("deprecation")
    static int legacySystemUiFlags(int currentFlags, boolean dark, boolean lightHeader) {
        boolean lightStatus = !dark && lightHeader;
        boolean lightNav = !dark;
        int flags = currentFlags;
        if (lightStatus) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        else flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (lightNav) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        else flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        return flags;
    }

    @SuppressWarnings("deprecation")
    private void applySystemBarAppearance() {
        android.view.Window window = getWindow();
        if (window == null) return;
        // PhoneWindow.getInsetsController() dereferences mDecor on API 30+, so ensure the
        // decor view exists before querying WindowInsetsController.
        View decor = window.getDecorView();
        if (decor == null) return;
        boolean dark = ThemeOverride.isDark(this);
        boolean lightHeader = usesLightHeader();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller == null) return;
            int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            controller.setSystemBarsAppearance(systemBarsAppearanceFlags(dark, lightHeader), mask);
        } else {
            decor.setSystemUiVisibility(
                    legacySystemUiFlags(decor.getSystemUiVisibility(), dark, lightHeader));
        }
    }
}
