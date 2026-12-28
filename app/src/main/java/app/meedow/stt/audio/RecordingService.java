package app.meedow.stt.audio;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import app.meedow.stt.LocaleOverride;
import app.meedow.stt.MeedowApp;
import app.meedow.stt.R;

/**
 * Keeps the microphone alive while the floating bubble records over another app.
 *
 * Android blocks background microphone access unless a foreground service of type
 * "microphone" is running, so this service exists for that reason and no other. It holds
 * no audio itself; {@link RecordingController} does the work.
 *
 * Security notes:
 * - Not exported, so no other app can start or bind to it.
 * - The notification says what is happening and carries no transcript text.
 */
public final class RecordingService extends Service {

    public static final String ACTION_START = "app.meedow.stt.action.START";
    public static final String ACTION_STOP = "app.meedow.stt.action.STOP";
    public static final String ACTION_CANCEL = "app.meedow.stt.action.CANCEL";
    public static final String EXTRA_CONTINUOUS = "app.meedow.stt.extra.CONTINUOUS";
    public static final String EXTRA_TARGET_PACKAGE = "app.meedow.stt.extra.TARGET_PACKAGE";

    private static final String CHANNEL = "meedow-recording";
    private static final int NOTIFICATION_ID = 4101;

    /**
     * Releases the microphone when the controller refuses to record.
     *
     * The service must go foreground immediately, because Android kills a service that
     * does not, so by the time the controller answers it is already holding a microphone
     * foreground service. If the controller then refuses — no voiceprint, microphone
     * unavailable — nothing is recording, and staying foreground would keep the app
     * holding the microphone for no reason.
     */
    private final RecordingController.Listener listener = new RecordingController.Listener() {
        @Override public void onState(RecordingController.State state) { }

        @Override public void onPartial(String raw, String clean) { }

        @Override public void onFinished(String raw, String clean, long historyId) { }

        @Override
        public void onFailure(RecordingController.Failure failure) {
            if (MeedowApp.of(RecordingService.this).controller().isRecording()) return;
            stopForeground(true);
            stopSelf();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        MeedowApp.of(this).controller().addListener(listener);
    }

    @Override
    public void onDestroy() {
        MeedowApp.of(this).controller().removeListener(listener);
        super.onDestroy();
    }

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(LocaleOverride.wrap(base));
    }

    @Override
    public IBinder onBind(Intent intent) {
        // Started service only. Nothing may bind to it.
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action) || ACTION_CANCEL.equals(action)) {
            RecordingController controller = MeedowApp.of(this).controller();
            if (ACTION_CANCEL.equals(action)) controller.cancel();
            else controller.stop();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        boolean continuous = intent != null && intent.getBooleanExtra(EXTRA_CONTINUOUS, false);
        String targetPackage = intent == null ? null : intent.getStringExtra(EXTRA_TARGET_PACKAGE);
        try {
            startAsForeground(continuous);
        } catch (IllegalStateException | SecurityException denied) {
            MeedowApp.of(this).controller().reportMicrophoneUnavailable();
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (ACTION_START.equals(action)) {
            MeedowApp.of(this).controller().start(continuous, targetPackage);
        }
        // Not sticky: if the process is killed, recording must not silently resume.
        return START_NOT_STICKY;
    }

    private void startAsForeground(boolean continuous) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager != null) {
            NotificationChannel channel = new NotificationChannel(CHANNEL,
                    getString(R.string.channel_recording), NotificationManager.IMPORTANCE_LOW);
            // Silent: this is a status indicator, not an alert.
            channel.setSound(null, null);
            channel.setShowBadge(false);
            manager.createNotificationChannel(channel);
        }
        android.app.PendingIntent stopIntent = android.app.PendingIntent.getService(
                this, 1, new Intent(this, RecordingService.class).setAction(ACTION_STOP),
                android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
        android.app.PendingIntent cancelIntent = android.app.PendingIntent.getService(
                this, 2, new Intent(this, RecordingService.class).setAction(ACTION_CANCEL),
                android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
        Notification notification = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_meedow)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(continuous
                        ? R.string.notification_recording_continuous
                        : R.string.notification_recording))
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(
                        null, getString(R.string.stop24), stopIntent).build())
                .addAction(new Notification.Action.Builder(
                        null, getString(R.string.action_cancel), cancelIntent).build())
                .build();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }
}
