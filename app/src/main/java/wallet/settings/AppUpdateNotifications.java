package wallet.settings;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import android.Manifest;
import android.content.pm.PackageManager;

import wallet.main.R;

/** Creates and manages the notification shown when a newer application version is found. */
final class AppUpdateNotifications {
    private static final String CHANNEL_ID = "application_updates";
    private static final int NOTIFICATION_ID = 1004;
    private static final int CONTENT_REQUEST_CODE = 180009;

    private AppUpdateNotifications() { }

    static boolean canPost(Context context) {
        Context appContext = context.getApplicationContext();
        if (!NotificationManagerCompat.from(appContext).areNotificationsEnabled()) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(appContext,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = appContext.getSystemService(NotificationManager.class);
            NotificationChannel channel = manager == null
                    ? null : manager.getNotificationChannel(CHANNEL_ID);
            return channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
        }
        return true;
    }

    static void show(Context context, String versionName) {
        Context appContext = context.getApplicationContext();
        createChannel(appContext);

        Intent openUpdatePage = new Intent(appContext, AppUpdateActivity.class)
                .putExtra(AppUpdateActivity.EXTRA_OPENED_FROM_UPDATE_NOTIFICATION, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(
                appContext,
                CONTENT_REQUEST_CODE,
                openUpdatePage,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String content = appContext.getString(
                R.string.app_update_notification_text, versionName);
        NotificationCompat.Builder notification = new NotificationCompat.Builder(
                appContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_bitcoin_notification)
                .setContentTitle(appContext.getString(R.string.app_update_notification_title))
                .setContentText(content)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(content))
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setOnlyAlertOnce(false);

        NotificationManagerCompat.from(appContext).notify(NOTIFICATION_ID, notification.build());
    }

    static void cancel(Context context) {
        NotificationManagerCompat.from(context.getApplicationContext()).cancel(NOTIFICATION_ID);
    }

    private static void createChannel(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || manager.getNotificationChannel(CHANNEL_ID) != null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.app_update_notification_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT);
        channel.setDescription(context.getString(
                R.string.app_update_notification_channel_description));
        manager.createNotificationChannel(channel);
    }
}
