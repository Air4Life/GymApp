package com.air4life.gymapp;

import org.json.JSONObject;

import java.time.LocalDate;
import java.time.Period;
import java.util.ArrayList;
import java.util.List;

final class EnergyModel {
    private static final double STRENGTH_MET = 3.5;
    static final String[] ACTIVITY = {"В основном сижу", "Много хожу", "Активный день"};
    private static final double[] DAILY_MULTIPLIERS = {1.20, 1.35, 1.50};

    record Body(Double weight, Double height) {}
    record Workout(Double calories, double cardioMinutes, boolean partial) {}
    record Day(LocalDate date, Double intake, Double baseline, Double exercise, int uncountedFood,
               int uncountedWorkouts, int workoutCount) {
        Double expenditure() {
            return baseline == null || (exercise == null && workoutCount > 0)
                    ? null : baseline + (exercise == null ? 0 : exercise);
        }
    }

    static Body body(List<JSONObject> measurements, JSONObject profile, LocalDate date) {
        Double weight = null;
        Double height = null;
        for (JSONObject row : measurements) {
            if (LocalDate.parse(row.optString("date")).isAfter(date)) continue;
            if (weight == null) weight = positive(row, "weight");
            if (height == null) height = positive(row, "height");
            if (weight != null && height != null) break;
        }
        if (profile != null) {
            if (weight == null) weight = positive(profile, "weight");
            if (height == null) height = positive(profile, "height");
        }
        return new Body(weight, height);
    }

    static Double baseline(JSONObject profile, Body body, LocalDate date) {
        if (profile == null || body.height() == null || body.weight() == null) return null;
        String sex = profile.optString("sex");
        if (!sex.equals("male") && !sex.equals("female")) return null;
        int age;
        try { age = Period.between(LocalDate.parse(profile.optString("birthDate")), date).getYears(); }
        catch (java.time.DateTimeException invalid) { return null; }
        if (age < 18) return null;
        double rest = 10 * body.weight() + 6.25 * body.height() - 5 * age + (sex.equals("male") ? 5 : -161);
        if (rest <= 0) return null;
        int activity = Math.max(0, Math.min(DAILY_MULTIPLIERS.length - 1, profile.optInt("activity")));
        return rest * DAILY_MULTIPLIERS[activity];
    }

    static Workout workout(JSONObject workout, Double weight) {
        double cardioMinutes = 0;
        double cardioEnergy = 0;
        boolean cardioKnown = false;
        for (JSONObject row : LocalStore.rows(LocalStore.array(workout, "cardio"))) {
            CardioEntry cardio = CardioEntry.of(row);
            if (!Double.isFinite(cardio.minutes()) || cardio.minutes() <= 0) continue;
            cardioMinutes += cardio.minutes();
            if (weight != null) {
                cardioEnergy += activeCalories(cardio.met(), cardio.minutes(), weight);
                cardioKnown = true;
            }
        }
        boolean strength = LocalStore.array(workout, "exercises").length() > 0;
        double strengthMinutes = strength ? Math.max(0, workout.optDouble("minutes", 0) - cardioMinutes) : 0;
        boolean strengthKnown = strengthMinutes > 0 && weight != null;
        Double calories = cardioKnown || strengthKnown
                ? cardioEnergy + (strengthKnown ? activeCalories(STRENGTH_MET, strengthMinutes, weight) : 0)
                : null;
        return new Workout(calories, cardioMinutes, (strength && !strengthKnown) || (cardioMinutes > 0 && !cardioKnown));
    }

    static Day day(List<JSONObject> workouts, List<NutritionEntry> nutrition, List<JSONObject> measurements,
                   JSONObject profile, LocalDate date) {
        Body body = body(measurements, profile, date);
        Double baseline = baseline(profile, body, date);
        List<NutritionEntry> eating = new ArrayList<>();
        for (NutritionEntry entry : nutrition) if (entry.date().equals(date)) eating.add(entry);
        NutritionEntry.Total food = NutritionEntry.Total.of(eating);
        Double intake = eating.size() > food.uncounted() ? food.calories() : null;
        Double exercise = null;
        int missing = 0;
        int count = 0;
        for (JSONObject row : workouts) {
            if (!date.toString().equals(row.optString("date"))) continue;
            count++;
            Workout result = workout(row, body.weight());
            if (result.partial() || result.calories() == null) missing++;
            if (result.calories() != null) exercise = (exercise == null ? 0 : exercise) + result.calories();
        }
        return new Day(date, intake, baseline, exercise, food.uncounted(), missing, count);
    }

    private static double activeCalories(double met, double minutes, double weight) {
        return Math.max(0, met - 1) * 3.5 * weight * minutes / 200;
    }

    private static Double positive(JSONObject row, String key) {
        double value = row.optDouble(key);
        return Double.isFinite(value) && value > 0 ? value : null;
    }
}
