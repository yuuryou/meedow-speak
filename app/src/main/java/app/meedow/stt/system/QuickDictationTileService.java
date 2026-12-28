package app.meedow.stt.system;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import app.meedow.stt.MeedowApp;
import app.meedow.stt.R;
import app.meedow.stt.Settings;
import app.meedow.stt.audio.RecordingController;
import app.meedow.stt.engine.SpeechEngine;
import app.meedow.stt.ui.Permissions;
import app.meedow.stt.ui.QuickCaptureActivity;

/**
 * Quick Settings tile for one-tap offline dictation from anywhere on the phone.
 */
public final class QuickDictationTileService extends TileService {

    private static final int REQUEST_QUICK_CAPTURE = 101;

    @Override
    public void onStartListening() {
        super.onStartListening();
        updateTile();
    }

    @Override
    public void onClick() {
        super.onClick();
        Runnable launch = this::openQuickCapture;
        if (isLocked()) {
            unlockAndRun(launch);
        } else {
            launch.run();
        }
    }

    private void openQuickCapture() {
        Intent intent = new Intent(this, QuickCaptureActivity.class)
                .setAction(QuickCaptureActivity.ACTION_START)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                PendingIntent pending = PendingIntent.getActivity(
                        this,
                        REQUEST_QUICK_CAPTURE,
                        intent,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                startActivityAndCollapse(pending);
            } else {
                launchLegacy(intent);
            }
        } catch (RuntimeException ignored) { }
    }

    @SuppressWarnings("deprecation")
    private void launchLegacy(Intent intent) {
        startActivityAndCollapse(intent);
    }

    private void updateTile() {
        Tile tile = getQsTile();
        if (tile == null) return;
        if (!Permissions.hasMicrophone(this)) {
            tile.setState(Tile.STATE_UNAVAILABLE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.setSubtitle(getString(R.string.tile_needs_mic));
            }
            tile.updateTile();
            return;
        }
        RecordingController controller = MeedowApp.of(this).controller();
        boolean recording = controller != null && controller.isRecording();
        tile.setState(recording ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (recording) {
                tile.setSubtitle(getString(R.string.status_recording));
            } else {
                Settings settings = Settings.get(this);
                SpeechEngine.Language lang = settings.dictationLanguage();
                int label = lang == SpeechEngine.Language.EN ? R.string.tile_lang_en
                        : lang == SpeechEngine.Language.ZH_TW
                        ? (settings.flag("cn") ? R.string.tile_lang_cn : R.string.tile_lang_tw)
                        : R.string.tile_lang_auto;
                tile.setSubtitle(getString(label));
            }
        }
        tile.updateTile();
    }
}
