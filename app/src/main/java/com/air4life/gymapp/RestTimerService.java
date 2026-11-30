package com.air4life.gymapp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

public final class RestTimerService extends Service {
    private static final String CHANNEL = "gymapp_rest_timer";
    private static final String PAUSE = "gymapp.timer.pause";
    private static final String EXTEND = "gymapp.timer.extend";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable end = this::onDeadline;
    private PowerManager.WakeLock wake;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, "Таймер отдыха",
                NotificationManager.IMPORTANCE_LOW));

        RestTimer.State current = RestTimer.state(this);
        if (intent != null && current.workout().equals(intent.getStringExtra("workout"))) {
            if (PAUSE.equals(intent.getAction())) RestTimer.toggle(this, current.workout());
            else if (EXTEND.equals(intent.getAction()) && current.remaining() > 0) RestTimer.add15(this, current.workout());
        }
        current = RestTimer.state(this);
        Notification note = notification(current, current.remaining() == 0);
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(RestTimer.NOTIFICATION, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(RestTimer.NOTIFICATION, note);
        }
        schedule(current);
        return current.remaining() > 0 ? START_STICKY : START_NOT_STICKY;
    }

    private Notification notification(RestTimer.State state, boolean finished) {
        PendingIntent open = PendingIntent.getActivity(this, 7150,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle(finished ? "Отдых окончен" : "Таймер отдыха")
                .setContentIntent(open).setOngoing(!finished).setAutoCancel(finished)
                .setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PUBLIC);
        if (finished) return builder.build();
        if (state.pausedNow()) {
            long seconds = (state.remaining() + 999) / 1000;
            builder.setContentText("Пауза · " + seconds + " сек");
        } else {
            builder.setContentText("Отдых между подходами").setShowWhen(true).setUsesChronometer(true)
                    .setChronometerCountDown(true).setWhen(state.deadline());
        }
        builder.addAction(new Notification.Action.Builder(null, state.pausedNow() ? "Продолжить" : "Пауза",
                action(PAUSE, state.workout(), 7151)).build());
        builder.addAction(new Notification.Action.Builder(null, "+15 сек", action(EXTEND, state.workout(), 7152)).build());
        return builder.build();
    }

    private PendingIntent action(String action, String workout, int code) {
        Intent intent = new Intent(this, RestTimerService.class).setAction(action).putExtra("workout", workout);
        return PendingIntent.getService(this, code, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void schedule(RestTimer.State state) {
        handler.removeCallbacks(end);
        releaseWake();
        long duration = state.remaining();
        if (duration <= 0) {
            onDeadline();
        } else if (!state.pausedNow()) {
            wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GymApp:RestTimer");
            wake.setReferenceCounted(false);
            wake.acquire(duration + 2000);
            handler.postDelayed(end, duration);
        }
    }

    private void onDeadline() {
        RestTimer.State state = RestTimer.state(this);
        if (state.remaining() > 0) { schedule(state); return; }
        releaseWake();
        if (RestTimer.finishIfDue(this, state.workout())) {
            getSystemService(NotificationManager.class).notify(RestTimer.NOTIFICATION, notification(state, true));
            stopForeground(STOP_FOREGROUND_DETACH);
        } else stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void releaseWake() {
        if (wake != null && wake.isHeld()) wake.release();
        wake = null;
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(end);
        releaseWake();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
