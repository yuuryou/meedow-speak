package app.meedow.stt.ui;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.PowerManager;

/** The permissions and system switches this app depends on, and nothing else. */
public final class Permissions {

    private Permissions() {
    }

    public static boolean hasMicrophone(Context context) {
        return context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** "Display over other apps", the permission the floating bubble needs. */
    public static boolean hasOverlay(Context context) {
        return android.provider.Settings.canDrawOverlays(context);
    }

    /**
     * True when Android will not kill this app's background work.
     *
     * On Samsung this is only half the story: One UI also needs the app in "Never sleeping
     * apps" and "Put unused apps to sleep" switched off, and neither of those is readable
     * from here. Setup therefore explains those two by hand and only checks this one.
     */
    public static boolean isBatteryUnrestricted(Context context) {
        PowerManager power = context.getSystemService(PowerManager.class);
        return power != null && power.isIgnoringBatteryOptimizations(context.getPackageName());
    }

    /** Notifications only matter on Android 13+, where the grant is a runtime permission. */
    public static boolean hasNotifications(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true;
        return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }
}
