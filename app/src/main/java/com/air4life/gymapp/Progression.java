package com.air4life.gymapp;

import org.json.JSONObject;

import java.time.LocalDate;
import java.util.List;

final class Progression {
    record Suggestion(double previous, double next, int reps) {}

    static Suggestion suggest(JSONObject target, List<JSONObject> workouts, LocalDate date, String excludeWorkout) {
        int upper = target.optInt("upperReps");
        int minimumSets = target.optInt("targetSets");
        double step = target.optDouble("stepKg", 0);
        if (upper < 1 || minimumSets < 1 || step <= 0) return null;
        String exercise = target.optString("id");
        for (JSONObject workout : workouts) {
            if (excludeWorkout.equals(workout.optString("id"))
                    || LocalDate.parse(workout.optString("date")).isAfter(date)) continue;
            for (JSONObject movement : LocalStore.rows(LocalStore.array(workout, "exercises"))) {
                if (!exercise.equals(movement.optString("id"))) continue;
                List<JSONObject> sets = LocalStore.rows(LocalStore.array(movement, "sets"));
                if (sets.size() < minimumSets) return null;
                double weight = sets.get(0).optDouble("weight");
                if (!Double.isFinite(weight) || weight < 0) return null;
                for (JSONObject set : sets) {
                    if (set.optInt("reps") < upper || Math.abs(set.optDouble("weight", -1) - weight) > 0.0001) {
                        return null;
                    }
                }
                double next = java.math.BigDecimal.valueOf(weight).add(java.math.BigDecimal.valueOf(step)).doubleValue();
                return next <= 1000 ? new Suggestion(weight, next, upper) : null;
            }
        }
        return null;
    }
}
