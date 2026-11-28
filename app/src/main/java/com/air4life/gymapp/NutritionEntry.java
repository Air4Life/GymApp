package com.air4life.gymapp;

import org.json.JSONObject;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Comparator;
import java.util.List;

import static com.air4life.gymapp.LocalStore.json;

record NutritionEntry(String id, Kind kind, LocalDate date, LocalTime time, String name,
                      double amount, String unit, Double energy, String meal, String note, String source) {
    enum Kind { FOOD, SUPPLEMENT }

    static final Comparator<NutritionEntry> RECENT_FIRST = Comparator.comparing(NutritionEntry::date)
            .thenComparing(NutritionEntry::time).reversed();

    static NutritionEntry fromJson(JSONObject value) {
        double energy = value.optDouble("energy");
        return new NutritionEntry(value.optString("id"), Kind.valueOf(value.optString("kind")),
                LocalDate.parse(value.optString("date")), LocalTime.parse(value.optString("time")),
                value.optString("name"), value.optDouble("amount"), value.optString("unit"),
                Double.isFinite(energy) ? energy : null, value.optString("meal"),
                value.optString("note"), value.optString("source"));
    }

    JSONObject toJson() {
        return json("id", id, "kind", kind.name(), "date", date.toString(), "time", time.toString(),
                "name", name, "amount", amount, "unit", unit, "energy", energy,
                "meal", meal, "note", note, "source", source, "savedAt", System.currentTimeMillis());
    }

    double calories() {
        if (energy == null) return 0;
        return kind == Kind.FOOD ? energy * amount / 100 : energy;
    }

    record Total(double calories, int uncounted) {
        static Total of(List<NutritionEntry> entries) {
            double calories = 0;
            int uncounted = 0;
            for (NutritionEntry entry : entries) {
                if (entry.energy == null) uncounted++;
                calories += entry.calories();
            }
            return new Total(calories, uncounted);
        }
    }
}
