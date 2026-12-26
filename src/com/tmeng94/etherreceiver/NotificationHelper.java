package com.tmeng94.etherreceiver;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;

/**
 * API-version isolated notification helper so Android 4.1 (API 16) Dalvik never
 * attempts to resolve NotificationChannel or API 23+/26+/29+ classes.
 */
final class NotificationHelper {
    private static final String CHANNEL_ID = "ether_receiver";

    private NotificationHelper() {
    }

    static void startForegroundCompat(Service service, int id, String title, String text) {
        Notification notification = buildNotification(service, title, text);
        if (Build.VERSION.SDK_INT >= 29) {
            Api29.startForeground(service, id, notification);
        } else {
            service.startForeground(id, notification);
        }
    }

    static void updateNotification(Service service, int id, String title, String text) {
        NotificationManager nm = (NotificationManager) service.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(id, buildNotification(service, title, text));
        }
    }

    private static Notification buildNotification(Context context, String title, String text) {
        Intent launch = new Intent(context, MainActivity.class);
        launch.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            piFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(context, 0, launch, piFlags);

        if (Build.VERSION.SDK_INT >= 26) {
            return Api26.build(context, title, text, pi);
        }
        return buildLegacy(context, title, text, pi);
    }

    @SuppressWarnings("deprecation")
    private static Notification buildLegacy(Context context, String title, String text, PendingIntent pi) {
        Notification.Builder b = new Notification.Builder(context);
        b.setSmallIcon(R.drawable.ic_launcher);
        b.setContentTitle(title);
        b.setContentText(text);
        b.setContentIntent(pi);
        b.setOngoing(true);
        return b.getNotification();
    }

    private static final class Api26 {
        static Notification build(Context context, String title, String text, PendingIntent pi) {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, context.getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW);
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
            return new Notification.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_launcher)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setContentIntent(pi)
                    .setOngoing(true)
                    .build();
        }
    }

    private static final class Api29 {
        static void startForeground(Service service, int id, Notification n) {
            service.startForeground(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        }
    }
}
