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
        applySystemBarAppearance();
    }

    @Override
    public void onContentChanged() {
        super.onContentChanged();
        applySystemBarAppearance();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return;
        // Edge-to-edge is enforced on these versions. Keep the header and controls
        // outside the system bars and display cutout.
        View content = findViewById(android.R.id.content);
        content.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets safeArea = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout());
            view.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom);
            return insets;
        });
        content.requestApplyInsets();
    }

    @SuppressWarnings("deprecation")
    private void applySystemBarAppearance() {
        boolean dark = ThemeOverride.isDark(this);
        boolean lightStatus = !dark && usesLightHeader();
        boolean lightNav = !dark;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller == null) return;
            int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            int appearance = (lightStatus ? WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS : 0)
                    | (lightNav ? WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS : 0);
            controller.setSystemBarsAppearance(appearance, mask);
        } else {
            View decor = getWindow().getDecorView();
            int flags = decor.getSystemUiVisibility();
            if (lightStatus) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            else flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (lightNav) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            else flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            decor.setSystemUiVisibility(flags);
        }
    }
}
