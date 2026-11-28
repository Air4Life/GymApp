package com.air4life.gymapp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/** Keeps the loopback callback reachable while the browser is in front of GymApp. */
public final class ChatGptSignInService extends Service {
    private static final String CHANNEL = "chatgpt_sign_in";

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(
                CHANNEL, "Вход в ChatGPT", NotificationManager.IMPORTANCE_LOW));
        PendingIntent gym = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE);
        Notification note = new Notification.Builder(this, CHANNEL)
                .setContentTitle("Подключение ChatGPT")
                .setContentText("Заверши вход в браузере и вернись в GymApp.")
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentIntent(gym)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE);
        } else {
            startForeground(1, note);
        }
        return START_NOT_STICKY;
    }

    @Override public void onTimeout(int startId) { stopSelf(startId); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
