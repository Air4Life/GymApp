package com.air4life.gymapp;

import android.widget.LinearLayout;

import org.json.JSONObject;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

final class WeeklyComparison {
    private final MainActivity app;
    private final Ui ui;
    private final LocalStore store;

    WeeklyComparison(MainActivity app) { this.app = app; ui = app.ui; store = app.store; }

    void open(Runnable back) {
        LocalDate week = LocalStore.monday(LocalDate.now());
        show(week.minusWeeks(1), week, back);
    }

    private void show(LocalDate left, LocalDate right, Runnable back) {
        LinearLayout screen = app.screen("", "Сравнение недель", back, false);
        LinearLayout dates = ui.row();
        ui.weight(dates, ui.button(period(left), Ui.Style.CARD,
                () -> app.datePicker(left, true, day -> show(LocalStore.monday(day), right, back))), 1, 0);
        ui.weight(dates, ui.button(period(right), Ui.Style.CARD,
                () -> app.datePicker(right, true, day -> show(left, LocalStore.monday(day), back))), 1, 6);
        ui.block(screen, dates, 11);

        Summary first = summarize(left);
        Summary second = summarize(right);
        metric(screen, "Тренировки", Integer.toString(first.workouts()), Integer.toString(second.workouts()));
        metric(screen, "Дни с тренировками", days(first.trainingDays()), days(second.trainingDays()));
        metric(screen, "Дни с записями еды", days(first.foodDays()), days(second.foodDays()));
        metric(screen, "Средние записанные калории за день", calories(first), calories(second));
        if (first.energyDays() > 0 || second.energyDays() > 0) ui.block(screen,
                ui.note("Среднее по дням с калорийностью еды. Указанные калории добавок включены."), 7);
        metric(screen, "Последний записанный вес тела", body(first), body(second));

        ui.block(screen, ui.heading("Рабочие веса"), 17);
        Set<String> ids = new HashSet<>(first.weights().keySet());
        ids.addAll(second.weights().keySet());
        if (ids.isEmpty()) ui.block(screen, ui.note("За эти недели нет записанных подходов."), 6);
        else {
            ui.block(screen, ui.note("Максимальный записанный вес в подходе за неделю."), 4);
            ids.stream().sorted(java.util.Comparator.comparing(app.catalog::name)).forEach(id ->
                    metric(screen, app.catalog.name(id), weight(first.weights().get(id)), weight(second.weights().get(id))));
        }
    }

    private Summary summarize(LocalDate start) {
        LocalDate end = start.plusDays(7);
        int workoutCount = 0;
        Set<LocalDate> training = new HashSet<>();
        Map<String, Double> weights = new TreeMap<>();
        for (JSONObject workout : store.workouts()) {
            LocalDate date = ProgressScreens.date(workout);
            if (!inWeek(date, start, end)) continue;
            workoutCount++;
            training.add(date);
            for (JSONObject exercise : LocalStore.rows(LocalStore.array(workout, "exercises"))) {
                for (JSONObject set : LocalStore.rows(LocalStore.array(exercise, "sets"))) {
                    double value = set.optDouble("weight");
                    if (Double.isFinite(value) && value >= 0) weights.merge(exercise.optString("id"), value, Math::max);
                }
            }
        }
        Set<LocalDate> food = new HashSet<>();
        Set<LocalDate> calorieDays = new HashSet<>();
        Map<LocalDate, Double> sums = new TreeMap<>();
        for (NutritionEntry entry : store.nutrition()) {
            LocalDate date = entry.date();
            if (!inWeek(date, start, end)) continue;
            if (entry.kind() == NutritionEntry.Kind.FOOD) {
                food.add(date);
                if (entry.energy() != null) calorieDays.add(date);
            }
            if (entry.energy() != null) sums.merge(date, entry.calories(), Double::sum);
        }
        double calories = 0;
        for (LocalDate date : calorieDays) calories += sums.getOrDefault(date, 0.0);

        LocalDate bodyDay = null;
        Double bodyWeight = null;
        for (JSONObject entry : store.measurements()) {
            LocalDate date = ProgressScreens.date(entry);
            double recorded = entry.optDouble("weight");
            if (inWeek(date, start, end) && Double.isFinite(recorded)) {
                bodyDay = date;
                bodyWeight = recorded;
                break;
            }
        }

        return new Summary(workoutCount, training.size(), food.size(), calorieDays.size(),
                calories, bodyDay, bodyWeight, weights);
    }

    private static boolean inWeek(LocalDate day, LocalDate start, LocalDate end) {
        return !day.isBefore(start) && day.isBefore(end);
    }

    private void metric(LinearLayout screen, String label, String first, String second) {
        LinearLayout card = ui.card();
        card.addView(ui.note(label));
        LinearLayout row = ui.row();
        ui.weight(row, ui.text(first, 17, Ui.TEXT, true), 1, 0);
        ui.weight(row, ui.text(second, 17, Ui.LIME, true), 1, 6);
        ui.block(card, row, 4);
        ui.block(screen, card, 6);
    }

    private static String days(int value) { return value + " из 7"; }

    private static String calories(Summary summary) {
        return summary.energyDays() == 0 ? "—" : NutritionScreens.kcal(summary.calories() / summary.energyDays())
                + "\n" + days(summary.energyDays());
    }

    private static String weight(Double value) { return value == null ? "—" : MainActivity.decimal(value) + " кг"; }

    private static String body(Summary trend) {
        return trend.bodyDay() == null ? "—" : weight(trend.bodyWeight()) + "\n" + MainActivity.date(trend.bodyDay());
    }

    private static String period(LocalDate date) {
        java.time.format.DateTimeFormatter format = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yy");
        return date.format(format) + "\n— " + date.plusDays(6).format(format);
    }

    private record Summary(int workouts, int trainingDays, int foodDays, int energyDays, double calories,
                           LocalDate bodyDay, Double bodyWeight, Map<String, Double> weights) {}
}
