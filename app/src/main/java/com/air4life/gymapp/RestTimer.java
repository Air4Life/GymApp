package com.air4life.gymapp;

import android.Manifest;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

final class RestTimer {
    static final int PERMISSION = 7120;
    static final int NOTIFICATION = 1420;

    record State(String workout, long deadline, long paused) {
        boolean pausedNow() { return paused > 0; }
        long remaining() { return pausedNow() ? paused : Math.max(0, deadline - System.currentTimeMillis()); }
    }

    static State state(Context context) {
        SharedPreferences values = preferences(context);
        return new State(values.getString("workout", ""), values.getLong("deadline", 0), values.getLong("paused", 0));
    }

    static State state(Context context, String workout) {
        State current = state(context);
        return current.workout().equals(workout) ? current : new State(workout, 0, 0);
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("rest_timer", Context.MODE_PRIVATE);
    }

    private static void write(Context context, State state) {
        preferences(context).edit().putString("workout", state.workout())
                .putLong("deadline", state.deadline()).putLong("paused", state.paused()).apply();
    }

    static boolean notifications(Context context) {
        if (Build.VERSION.SDK_INT >= 33
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        return context.getSystemService(NotificationManager.class).areNotificationsEnabled();
    }

    static void arm(Context context, String workout, int seconds) {
        if (seconds <= 0) { cancel(context); return; }
        write(context, new State(workout, System.currentTimeMillis() + seconds * 1000L, 0));
        sync(context);
    }

    static void migrate(Context context, String workout, long deadline, long paused) {
        if (!state(context).workout().equals(workout) && (paused > 0 || deadline > System.currentTimeMillis())) {
            write(context, new State(workout, deadline, paused));
            sync(context);
        }
    }

    static boolean toggle(Context context, String workout) {
        State current = state(context, workout);
        long remaining = current.remaining();
        if (remaining <= 0) return false;
        if (current.pausedNow()) write(context, new State(workout, System.currentTimeMillis() + remaining, 0));
        else write(context, new State(workout, 0, remaining));
        return true;
    }

    static void add15(Context context, String workout) {
        State current = state(context, workout);
        long duration = current.remaining() + 15_000;
        if (current.pausedNow()) write(context, new State(workout, 0, duration));
        else write(context, new State(workout, System.currentTimeMillis() + duration, 0));
    }

    static void sync(Context context) {
        State current = state(context);
        if (current.workout().isEmpty() || current.remaining() <= 0 || !notifications(context)) return;
        try {
            context.startForegroundService(new Intent(context, RestTimerService.class));
        } catch (IllegalStateException | SecurityException restricted) {
            // The in-app timer continues even when Android blocks foreground services.
        }
    }

    static boolean finishIfDue(Context context, String workout) {
        State current = state(context, workout);
        if (current.deadline() <= 0 || current.remaining() > 0) return false;
        write(context, new State(workout, 0, 0));
        Vibrator vibrator = Build.VERSION.SDK_INT >= 31
                ? context.getSystemService(VibratorManager.class).getDefaultVibrator()
                : context.getSystemService(Vibrator.class);
        if (vibrator != null && vibrator.hasVibrator()) {
            VibrationEffect effect = VibrationEffect.createOneShot(450, VibrationEffect.DEFAULT_AMPLITUDE);
            if (Build.VERSION.SDK_INT >= 33) {
                vibrator.vibrate(effect, android.os.VibrationAttributes.createForUsage(
                        android.os.VibrationAttributes.USAGE_NOTIFICATION));
            } else {
                vibrator.vibrate(effect, new android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION).build());
            }
        }
        return true;
    }

    static void cancel(Context context) {
        preferences(context).edit().clear().apply();
        context.stopService(new Intent(context, RestTimerService.class));
        context.getSystemService(NotificationManager.class).cancel(NOTIFICATION);
    }
}
