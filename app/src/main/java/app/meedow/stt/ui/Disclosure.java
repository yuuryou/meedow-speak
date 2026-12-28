package app.meedow.stt.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.view.WindowManager;
import android.widget.TextView;

import app.meedow.stt.R;

/**
 * The in-app privacy disclosure, shown before any permission is requested.
 *
 * The spec requires the disclosure to state that processing is on-device, that the
 * microphone is used only while recording, and that the overlay is only the bubble. It is
 * shown once, before the first permission request, and is not a substitute for the
 * system permission dialogs.
 */
public final class Disclosure {

    private Disclosure() {
    }

    public static void show(Context context, Runnable onAccepted) {
        TextView body = new TextView(context);
        body.setText(R.string.disclosure_body);
        body.setPadding(48, 32, 48, 8);
        body.setTextSize(15f);
        new AlertDialog.Builder(context)
                .setTitle(R.string.disclosure_title)
                .setView(body)
                .setCancelable(false)
                .setPositiveButton(R.string.disclosure_accept, (dialog, which) -> onAccepted.run())
                .show();
    }

    /** Explains why the microphone is needed, then lets the caller request it. */
    public static void explainMicrophone(Context context, Runnable onProceed) {
        new AlertDialog.Builder(context)
                .setTitle(R.string.permission_mic_title)
                .setMessage(R.string.permission_mic_message)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_grant, (dialog, which) -> onProceed.run())
                .show();
    }

    /** Explains the overlay permission, then sends the user to the system screen for it. */
    public static void explainOverlay(Context context, Runnable onProceed) {
        new AlertDialog.Builder(context)
                .setTitle(R.string.permission_overlay_title)
                .setMessage(R.string.permission_overlay_message)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_open_settings, (dialog, which) -> onProceed.run())
                .show();
    }

    /**
     * The plain-language disclosure the spec requires before dictation access is requested.
     *
     * It says what the service does, what it does not do, and where the switch is on Samsung.
     * Only after Agree does the caller open Android's accessibility settings.
     */
    public static void explainAccessibility(Context context, Runnable onProceed) {
        new AlertDialog.Builder(context)
                .setTitle(R.string.accessibility_disclosure_title)
                .setMessage(R.string.accessibility_disclosure_body)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.accessibility_disclosure_agree,
                        (dialog, which) -> onProceed.run())
                .show();
    }
}
