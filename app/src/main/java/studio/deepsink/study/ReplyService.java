package studio.deepsink.study;

import android.app.*;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/** Only while user-initiated chat transfers are active. Never restart or replay requests. */
public final class ReplyService extends Service {
    private static final String CHANNEL = "chat_stream";
    static void begin(Context context) {
        Intent intent = new Intent(context, ReplyService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent);
            else context.startService(intent);
        } catch (RuntimeException denied) {
            android.util.Log.w("ReplyService", "Foreground transfer unavailable", denied);
        }
    }

    static void end(Context context) { context.stopService(new Intent(context, ReplyService.class)); }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            Notification.Builder builder;
            String text = AppLanguage.text("正在接收回复");
            if (Build.VERSION.SDK_INT >= 26) {
                getSystemService(NotificationManager.class).createNotificationChannel(
                        new NotificationChannel(CHANNEL, text, NotificationManager.IMPORTANCE_LOW));
                builder = new Notification.Builder(this, CHANNEL);
            } else builder = new Notification.Builder(this).setPriority(Notification.PRIORITY_LOW);
            Intent open = new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            Notification notice = builder.setContentTitle(getString(R.string.app_name)).setContentText(text)
                    .setSmallIcon(R.drawable.reply_regenerate).setOngoing(true).setOnlyAlertOnce(true)
                    .setContentIntent(PendingIntent.getActivity(this, 0, open,
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)).build();
            startForeground(1008, notice);
            if (!ChatStore.get(this).replies.busy()) stopSelf(startId);
        } catch (RuntimeException denied) {
            android.util.Log.w("ReplyService", "Cannot promote transfer", denied);
            stopSelf(startId);
        }
        return START_NOT_STICKY;
    }

    // Android 15 may limit dataSync time across multiple transfers.
    @Override public void onTimeout(int startId, int type) { stopSelf(); }

    @Override public IBinder onBind(Intent intent) { return null; }
}
