package com.air4life.gymapp;

import org.json.JSONObject;

record CardioEntry(Type type, double minutes, double speed, double incline, int effort, boolean done) {
    enum Type {
        TREADMILL_WALK("Дорожка — ходьба", 2.8, 3.8, 5.5),
        TREADMILL_RUN("Дорожка — бег", 6.5, 8.5, 11),
        BIKE("Велотренажёр", 3.5, 6, 8.8),
        ELLIPTICAL("Эллиптический тренажёр", 4, 5, 9),
        ROW("Гребной тренажёр", 4, 5, 8.5),
        STAIRS("Степпер или лестница", 5, 7, 9.3),
        WALK("Ходьба", 2.8, 3.8, 5.5),
        RUN("Бег", 6.5, 8.5, 11),
        SWIM("Плавание", 4.8, 6, 9.8),
        ROPE("Скакалка", 7, 8.8, 11.8),
        OTHER("Другое кардио", 3, 5, 8);

        final String label;
        private final double low, middle, high;
        Type(String label, double low, double middle, double high) {
            this.label = label;
            this.low = low;
            this.middle = middle;
            this.high = high;
        }

        boolean treadmill() { return this == TREADMILL_WALK || this == TREADMILL_RUN; }

        double met(int effort) { return effort == 0 ? low : effort == 2 ? high : middle; }
    }

    static CardioEntry of(JSONObject row) {
        Type type;
        try { type = Type.valueOf(row.optString("type")); }
        catch (IllegalArgumentException unknown) { type = Type.OTHER; }
        return new CardioEntry(type, row.optDouble("minutes", 0), row.optDouble("speed", 0),
                row.optDouble("incline", 0), row.optInt("effort", 1), row.optBoolean("done"));
    }

    JSONObject json() {
        return LocalStore.json("type", type.name(), "minutes", minutes, "speed", speed,
                "incline", incline, "effort", effort, "done", done);
    }

    CardioEntry withDone(boolean value) { return new CardioEntry(type, minutes, speed, incline, effort, value); }

    double met() {
        double metresPerMinute = speed * 1000 / 60;
        double grade = Math.max(0, incline) / 100;
        if (type == Type.TREADMILL_WALK && speed >= 3 && speed <= 6 && incline >= 0 && incline <= 20) {
            return 1 + (0.1 * metresPerMinute + 1.8 * metresPerMinute * grade) / 3.5;
        }
        if (type == Type.TREADMILL_RUN && speed >= 8 && incline >= 0 && incline <= 20) {
            return 1 + (0.2 * metresPerMinute + 0.9 * metresPerMinute * grade) / 3.5;
        }
        return type.met(effort);
    }

    String details() {
        String duration = MainActivity.decimal(minutes) + " мин";
        return type.treadmill() ? duration + " · " + MainActivity.decimal(speed) + " км/ч · наклон "
                + MainActivity.decimal(incline) + "%" : duration + " · " + CardioScreens.EFFORT[clampedEffort()];
    }

    int clampedEffort() { return Math.max(0, Math.min(2, effort)); }
}
