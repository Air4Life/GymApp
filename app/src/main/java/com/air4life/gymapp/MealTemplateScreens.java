package com.air4life.gymapp;

import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

final class MealTemplateScreens {
    private final MainActivity app;
    private final Ui ui;
    private final LocalStore store;

    MealTemplateScreens(MainActivity app) { this.app = app; ui = app.ui; store = app.store; }

    void show(LocalDate date, Runnable back) {
        LinearLayout screen = app.screen("", "Шаблоны питания", back, false);
        ui.block(screen, ui.note("День добавления — " + MainActivity.dateYear(date)), 6);
        app.action(screen, "Сохранить из дневника", Ui.Style.OUTLINE, 12, () -> create(date, back));
        List<JSONObject> templates = store.mealTemplates();
        if (templates.isEmpty()) ui.block(screen, ui.note("Сохрани привычный приём пищи из дневника."), 10);
        for (JSONObject template : templates) {
            List<NutritionEntry> items = items(template);
            double calories = NutritionEntry.Total.of(items).calories();
            ui.block(screen, ui.item(template.optString("name"), items.size() + " прод. · "
                    + NutritionScreens.kcal(calories), "›", () -> use(template, date, back)), 7);
        }
    }

    private void create(LocalDate date, Runnable back) {
        LinearLayout screen = app.screen("", "Новый шаблон", () -> show(date, back), false);
        List<NutritionEntry> available = store.nutrition().stream()
                .filter(entry -> entry.kind() == NutritionEntry.Kind.FOOD && entry.date().equals(date))
                .collect(java.util.stream.Collectors.toList());
        if (available.isEmpty()) {
            ui.block(screen, ui.note("На выбранный день нет записей еды."), 12);
            return;
        }
        EditText name = ui.edit("", "Название шаблона", MainActivity.WORDS, 90);
        ui.block(screen, name, 12);
        ui.block(screen, ui.heading("Продукты из дневника"), 13);
        List<CheckBox> choices = new ArrayList<>();
        for (NutritionEntry entry : available) {
            CheckBox choice = new CheckBox(app);
            choice.setText(app.getString(R.string.meal_template_item, entry.name(), NutritionScreens.amount(entry)));
            choice.setTextColor(Ui.TEXT);
            choice.setMinHeight(ui.dp(48));
            ui.block(screen, choice, 2);
            choices.add(choice);
        }
        app.footer("Сохранить шаблон", () -> {
            String value = MainActivity.value(name);
            if (value.isEmpty()) { name.setError("Введи название"); return; }
            JSONArray selected = new JSONArray();
            for (int i = 0; i < choices.size(); i++) {
                if (choices.get(i).isChecked()) selected.put(available.get(i).toJson());
            }
            if (selected.length() == 0) { app.message("Выбери хотя бы один продукт."); return; }
            JSONObject template = LocalStore.json("id", LocalStore.newId(), "name", value,
                    "items", selected, "savedAt", System.currentTimeMillis());
            app.hideKeyboard();
            if (app.save(() -> store.saveMealTemplate(template))) show(date, back);
        });
    }

    private void use(JSONObject template, LocalDate date, Runnable back) {
        LinearLayout screen = app.screen("", template.optString("name"), () -> show(date, back), false);
        ui.block(screen, ui.note("Добавить на " + MainActivity.dateYear(date)), 6);
        ui.block(screen, ui.note("Количество порций шаблона"), 12);
        EditText size = ui.edit("1", "Количество порций", MainActivity.DECIMAL, 8);
        ui.block(screen, size, 4);

        List<NutritionEntry> items = items(template);
        NutritionEntry.Total base = NutritionEntry.Total.of(items);
        TextView estimate = ui.heading("");
        ui.block(screen, estimate, 8);
        TextView macros = ui.note("");
        if (base.nutrients().known()) ui.block(screen, macros, 3);
        Runnable refresh = () -> {
            Double factor = MainActivity.number(MainActivity.value(size));
            if (factor == null || factor <= 0) return;
            estimate.setText(NutritionScreens.kcal(base.calories() * factor));
            macros.setText(base.nutrients().scaled(factor).label());
        };
        ui.watch(size, ignored -> refresh.run());
        refresh.run();
        if (base.uncounted() > 0) ui.block(screen, ui.note("Часть продуктов без калорийности."), 4);
        for (NutritionEntry item : items) {
            ui.block(screen, ui.item(item.name(), NutritionScreens.amount(item) + " за 1 порцию шаблона", "", null), 6);
        }
        app.action(screen, "Удалить шаблон", Ui.Style.QUIET, 8, () ->
                app.confirm("Удалить шаблон?", template.optString("name"), "Удалить", () -> {
                    if (app.save(() -> store.deleteMealTemplate(template.optString("id")))) show(date, back);
                }));
        app.footer("Добавить в дневник", () -> {
            Double factor = MainActivity.number(MainActivity.value(size));
            if (factor == null || factor <= 0) { size.setError("Укажи положительное количество порций"); return; }
            List<NutritionEntry> added = new ArrayList<>();
            LocalTime time = LocalTime.now().truncatedTo(ChronoUnit.MINUTES);
            for (NutritionEntry item : items) {
                NutritionEntry entry = item.onDay(date, time, factor);
                if (!Double.isFinite(entry.amount()) || entry.amount() <= 0 || !Double.isFinite(entry.calories())) {
                    size.setError("Укажи другое количество порций");
                    return;
                }
                added.add(entry);
            }
            app.hideKeyboard();
            if (!added.isEmpty() && app.save(() -> store.saveNutrition(added))) back.run();
        });
    }

    private static List<NutritionEntry> items(JSONObject template) {
        List<NutritionEntry> items = new ArrayList<>();
        for (JSONObject entry : LocalStore.rows(LocalStore.array(template, "items"))) {
            items.add(NutritionEntry.fromJson(entry));
        }
        return items;
    }
}
