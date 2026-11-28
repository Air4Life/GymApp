package com.air4life.gymapp;

import org.json.JSONObject;

record Nutrients(Double protein, Double fat, Double carbs) {
    static final Nutrients EMPTY = new Nutrients(null, null, null);

    static Nutrients fromJson(JSONObject data) {
        return new Nutrients(read(data, "protein"), read(data, "fat"), read(data, "carbs"));
    }

    static Double read(JSONObject data, String key) {
        double value = data.optDouble(key);
        return Double.isFinite(value) && value >= 0 ? value : null;
    }

    JSONObject toJson() { return LocalStore.json("protein", protein, "fat", fat, "carbs", carbs); }

    boolean known() { return protein != null || fat != null || carbs != null; }

    boolean complete() { return protein != null && fat != null && carbs != null; }

    Nutrients scaled(double factor) {
        return new Nutrients(scale(protein, factor), scale(fat, factor), scale(carbs, factor));
    }

    private static Double scale(Double value, double factor) {
        return value == null ? null : value * factor;
    }

    Nutrients plus(Nutrients other) {
        return new Nutrients(sum(protein, other.protein), sum(fat, other.fat), sum(carbs, other.carbs));
    }

    private static Double sum(Double first, Double second) {
        if (first == null) return second;
        return second == null ? first : first + second;
    }

    String label() {
        return "Б " + grams(protein) + " · Ж " + grams(fat) + " · У " + grams(carbs);
    }

    private static String grams(Double value) {
        return value == null ? "—" : MainActivity.decimal(value) + " г";
    }
}
