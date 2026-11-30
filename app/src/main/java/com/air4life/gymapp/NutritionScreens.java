package com.air4life.gymapp;

import android.app.TimePickerDialog;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import com.journeyapps.barcodescanner.ScanOptions;
import com.google.zxing.client.android.Intents;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.air4life.gymapp.MainActivity.DECIMAL;
import static com.air4life.gymapp.MainActivity.NOTES;
import static com.air4life.gymapp.MainActivity.WORDS;
import static com.air4life.gymapp.NutritionEntry.Kind.FOOD;
import static com.air4life.gymapp.NutritionEntry.Kind.SUPPLEMENT;

final class NutritionScreens {
    static final int BARCODE = 4103;
    private static final String[] FOOD_UNITS = {"г", "мл"};
    private static final String[] SUPPLEMENT_UNITS = {"г", "мг", "мкг", "мл", "капс.", "табл.", "порц.", "Ед."};
    private static final String[] MEALS = {"Без категории", "Завтрак", "Обед", "Ужин", "Перекус"};
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", MainActivity.RU);

    private final MainActivity app;
    private final Ui ui;
    private final LocalStore store;
    private final MealTemplateScreens templates;
    private final FoodSearchClient foodSearch = new FoodSearchClient();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private LocalDate day = LocalDate.now();
    private NutritionEntry.Kind kind = FOOD;
    private boolean closed;

    NutritionScreens(MainActivity app) {
        this.app = app;
        ui = app.ui;
        store = app.store;
        templates = new MealTemplateScreens(app);
    }

    void saveNavigation(Bundle state) {
        state.putString("nutritionDay", day.toString());
        state.putBoolean("nutritionSupplements", kind == SUPPLEMENT);
    }

    void restoreNavigation(Bundle state) {
        if (state == null) return;
        String date = state.getString("nutritionDay");
        if (date != null) day = LocalDate.parse(date);
        kind = state.getBoolean("nutritionSupplements") ? SUPPLEMENT : FOOD;
    }

    void show() {
        app.keepScreenOn(false);
        LinearLayout screen = app.screen("", "Питание", null, true);
        LinearLayout tabs = ui.row();
        ui.weight(tabs, ui.chip("Еда", kind == FOOD, () -> { kind = FOOD; show(); }), 1, 0);
        ui.weight(tabs, ui.chip("Добавки и препараты", kind == SUPPLEMENT,
                () -> { kind = SUPPLEMENT; show(); }), 2, 6);
        ui.block(screen, tabs, 12);
        dateSelector(screen);

        List<NutritionEntry> entries = store.nutrition().stream()
                .filter(entry -> entry.date().equals(day)).collect(java.util.stream.Collectors.toList());
        NutritionEntry.Total total = NutritionEntry.Total.of(entries);
        LinearLayout summary = ui.card();
        summary.addView(ui.note("Калории за день"));
        ui.block(summary, ui.title(kcal(total.calories())), 2);
        if (total.uncounted() > 0) ui.block(summary,
                ui.note(app.getString(R.string.uncounted_entries, total.uncounted())), 4);
        if (entries.stream().anyMatch(entry -> entry.kind() == SUPPLEMENT && entry.energy() != null)) {
            double fromSupplements = entries.stream().filter(entry -> entry.kind() == SUPPLEMENT)
                    .mapToDouble(NutritionEntry::calories).sum();
            ui.block(summary, ui.note("Из добавок и препаратов " + kcal(fromSupplements)), 3);
        }
        if (total.nutrients().known()) {
            ui.block(summary, ui.note(total.nutrients().label()), 5);
            if (total.incompleteMacros() > 0) ui.block(summary,
                    ui.note(app.getString(R.string.partial_macros, total.incompleteMacros())), 3);
        }
        ui.block(screen, summary, 13);
        app.action(screen, "Энергобаланс", Ui.Style.OUTLINE, 7, () -> app.energy.show(day, this::show));

        if (kind == FOOD) {
            app.action(screen, "Найти продукт онлайн", Ui.Style.PRIMARY, 12, () -> search(new Search(false), false));
            LinearLayout foodActions = ui.row();
            ui.weight(foodActions, ui.button("По штрихкоду", Ui.Style.OUTLINE,
                    () -> search(new Search(true), false)), 1, 0);
            ui.weight(foodActions, ui.button("Ввести вручную", Ui.Style.OUTLINE, () -> editor(blank(FOOD), null)), 1, 6);
            ui.block(screen, foodActions, 6);
            app.action(screen, "Шаблоны питания", Ui.Style.CARD, 6, () -> templates.show(day, this::show));
        } else {
            app.action(screen, "Добавить приём", Ui.Style.PRIMARY, 12, () -> editor(blank(SUPPLEMENT), null));
        }

        ui.block(screen, ui.heading(kind == FOOD ? "Приёмы пищи" : "Записи о приёме"), 16);
        boolean shown = false;
        for (NutritionEntry entry : entries) {
            if (entry.kind() != kind) continue;
            shown = true;
            String details = TIME.format(entry.time()) + " · " + amount(entry);
            if (entry.kind() == FOOD && !entry.meal().isEmpty()) details += " · " + entry.meal();
            ui.block(screen, ui.item(entry.name(), details,
                    entry.energy() == null ? "›" : kcal(entry.calories()),
                    () -> editor(entry, this::show)), 7);
        }
        if (!shown) ui.block(screen, ui.note("За этот день записей пока нет."), 6);
        app.action(screen, "Общий анализ с ChatGPT", Ui.Style.QUIET, 13, () -> app.coach.combined(this::show));
    }

    private void dateSelector(LinearLayout screen) {
        LinearLayout switcher = ui.row();
        TextView previous = ui.button("‹", Ui.Style.CARD, () -> { day = day.minusDays(1); show(); });
        previous.setContentDescription("Предыдущий день");
        switcher.addView(previous, new LinearLayout.LayoutParams(ui.dp(48), -2));
        ui.weight(switcher, ui.button(MainActivity.dateYear(day), Ui.Style.CARD,
                () -> app.datePicker(day, true, selected -> { day = selected; show(); })), 1, 6);
        if (day.isBefore(LocalDate.now())) {
            TextView next = ui.button("›", Ui.Style.CARD, () -> { day = day.plusDays(1); show(); });
            next.setContentDescription("Следующий день");
            LinearLayout.LayoutParams place = new LinearLayout.LayoutParams(ui.dp(48), -2);
            place.leftMargin = ui.dp(6);
            switcher.addView(next, place);
        }
        ui.block(screen, switcher, 8);
    }

    private NutritionEntry blank(NutritionEntry.Kind recordKind) {
        return new NutritionEntry("", recordKind, day, LocalTime.now().truncatedTo(ChronoUnit.MINUTES),
                "", 0, "г", null, "", "", "");
    }

    private static final class Search {
        final boolean barcode;
        Search(boolean barcode) { this.barcode = barcode; }
        String query = "";
        List<FoodSearchClient.Product> matches = List.of();
        String status = "";
        boolean busy;
    }

    private void search(Search search, boolean autoFind) {
        LinearLayout screen = app.screen("", search.barcode ? "Поиск по штрихкоду" : "Найти продукт", this::show, false);
        if (search.barcode) app.action(screen, "Сканировать камерой", Ui.Style.OUTLINE, 10, this::scanBarcode);
        EditText terms = ui.edit(search.query, search.barcode ? "Цифры штрихкода" : "Название продукта или марка",
                search.barcode ? MainActivity.NUMBER : WORDS, search.barcode ? 14 : 120);
        ui.block(screen, terms, 14);
        TextView submit = ui.button("Найти", Ui.Style.PRIMARY, () -> {});
        ui.block(screen, submit, 7);
        ui.block(screen, ui.note(search.barcode ? "Штрихкод ищется в Open Food Facts."
                : "В поиск Open Food Facts отправится введённое название продукта."), 8);
        app.action(screen, "Ввести вручную", Ui.Style.OUTLINE, 8,
                () -> editor(blank(FOOD), () -> search(search, false)));
        LinearLayout results = ui.column();
        ui.block(screen, results, 12);

        Runnable render = () -> {
            results.removeAllViews();
            if (search.busy) {
                results.addView(ui.note("Ищем продукты…"));
                return;
            }
            if (!search.status.isEmpty()) results.addView(ui.note(search.status));
            for (FoodSearchClient.Product product : search.matches) {
                String value = product.energy() == null ? "Калорийность не указана"
                        : kcal(product.energy()) + " / 100 " + product.unit();
                String details = product.brand().isEmpty() ? value : product.brand() + " · " + value;
                ui.block(results, ui.item(product.name(), details, "›", () -> {
                    NutritionEntry base = blank(FOOD);
                    NutritionEntry choice = new NutritionEntry("", FOOD, base.date(), base.time(),
                            product.name(), 0, product.unit(), product.energy(), "", "", FoodSearchClient.NAME,
                            product.nutrients());
                    editor(choice, () -> search(search, false));
                }), 6);
            }
            if (!search.matches.isEmpty()) app.action(results, "Данные Open Food Facts", Ui.Style.QUIET, 7,
                    () -> app.openUrl(FoodSearchClient.LICENSE));
        };
        submit.setOnClickListener(view -> {
            if (search.busy) return;
            String query = MainActivity.value(terms);
            if (search.barcode ? !FoodSearchClient.validBarcode(query) : query.length() < 2) {
                terms.setError(search.barcode ? "Введи 8, 12, 13 или 14 цифр" : "Введи хотя бы два символа");
                return;
            }
            search.query = query;
            search.matches = List.of();
            search.status = "";
            if (!app.catalog.hasConnection()) {
                search.status = "Для онлайн-поиска подключись к интернету.";
                render.run();
                return;
            }
            search.busy = true;
            app.hideKeyboard();
            render.run();
            worker.execute(() -> {
                try {
                    List<FoodSearchClient.Product> products = search.barcode ? foodSearch.byBarcode(query) : foodSearch.search(query);
                    app.runOnUiThread(() -> {
                        if (closed) return;
                        search.busy = false;
                        search.matches = products;
                        search.status = products.isEmpty()
                                ? search.barcode ? "Штрихкод не найден." : "Продукты с указанной калорийностью не найдены."
                                : "";
                        if (app.currentScreen() == screen) render.run();
                    });
                } catch (IOException error) {
                    app.runOnUiThread(() -> {
                        if (closed) return;
                        search.busy = false;
                        search.status = error instanceof FoodSearchClient.SearchFailure ? error.getMessage()
                                : "Поиск временно недоступен. Можно ввести продукт вручную.";
                        if (app.currentScreen() == screen) render.run();
                    });
                }
            });
        });
        render.run();
        if (autoFind) submit.performClick();
    }

    private void scanBarcode() {
        try {
            ScanOptions options = new ScanOptions()
                    .setDesiredBarcodeFormats("EAN_8", "EAN_13", "UPC_A", "UPC_E", "ITF")
                    .setBeepEnabled(false).setPrompt("Наведи камеру на штрихкод");
            app.startActivityForResult(options.createScanIntent(app), BARCODE);
        } catch (android.content.ActivityNotFoundException unavailable) {
            app.alert("Камера недоступна", "Введи цифры штрихкода вручную.");
        }
    }

    void scanResult(int result, Intent data) {
        if (result != Activity.RESULT_OK || data == null) return;
        String value = data.getStringExtra(Intents.Scan.RESULT);
        if (value == null) return;
        Search search = new Search(true);
        search.query = value;
        search(search, true);
    }

    private void editor(NutritionEntry original, Runnable onBack) {
        boolean food = original.kind() == FOOD;
        boolean existing = !original.id().isEmpty();
        Runnable back = onBack == null ? this::show : onBack;
        String title = existing ? "Редактировать запись" : food ? "Добавить продукт" : "Добавить приём";
        LinearLayout screen = app.screen("", title, back, false);
        LocalDate[] date = {original.date()};
        LocalTime[] time = {original.time()};
        editDateTime(screen, date, time);

        EditText name = field(screen, food ? "Название продукта" : "Название добавки или препарата",
                original.name(), WORDS, 160);
        EditText amount = field(screen, food ? "Размер порции" : "Количество", original.amount() > 0 ? exact(original.amount()) : "",
                DECIMAL, 10);
        String[] unit = {original.unit()};
        String[] meal = {original.meal().isEmpty() ? MEALS[0] : original.meal()};
        TextView energyLabel = ui.note("");
        TextView macroLabel = ui.note(macroBasis(food, unit[0]));
        pick(screen, "Единица", unit, food ? FOOD_UNITS : SUPPLEMENT_UNITS, () -> {
            energyLabel.setText(energyLabel(food, unit[0]));
            macroLabel.setText(macroBasis(food, unit[0]));
        });
        if (food) pick(screen, "Приём пищи", meal, MEALS, () -> {});

        energyLabel.setText(energyLabel(food, unit[0]));
        ui.block(screen, energyLabel, 9);
        EditText energy = ui.edit(original.energy() == null ? "" : exact(original.energy()),
                "Калорийность", DECIMAL, 10);
        ui.block(screen, energy, 3);
        TextView calculated = ui.heading("");
        ui.block(screen, calculated, 7);
        Runnable recalculate = () -> {
            Double enteredEnergy = MainActivity.number(MainActivity.value(energy));
            Double portion = MainActivity.number(MainActivity.value(amount));
            if (enteredEnergy == null || enteredEnergy < 0 || (food && (portion == null || portion <= 0))) {
                calculated.setText("Калории за порцию появятся после ввода данных");
                return;
            }
            double total = food ? enteredEnergy * portion / 100 : enteredEnergy;
            calculated.setText(app.getString(R.string.portion_energy, kcal(total)));
        };
        ui.watch(amount, ignored -> recalculate.run());
        ui.watch(energy, ignored -> recalculate.run());
        recalculate.run();
        if (!original.source().isEmpty()) {
            ui.block(screen, ui.note("Данные Open Food Facts. Сверь единицу и калорийность с этикеткой."), 6);
        }
        Nutrients baseMacros = original.nutrients();
        ui.block(screen, macroLabel, 12);
        LinearLayout macros = ui.row();
        EditText[] macroFields = {
                ui.edit(decimal(baseMacros.protein()), "Белки", DECIMAL, 8),
                ui.edit(decimal(baseMacros.fat()), "Жиры", DECIMAL, 8),
                ui.edit(decimal(baseMacros.carbs()), "Углеводы", DECIMAL, 8)
        };
        for (int i = 0; i < macroFields.length; i++) ui.weight(macros, macroFields[i], 1, i == 0 ? 0 : 5);
        ui.block(screen, macros, 3);
        EditText note = field(screen, "Заметка (по желанию)", original.note(), NOTES, 1500);
        if (existing) app.action(screen, "Удалить запись", Ui.Style.QUIET, 8, () ->
                app.confirm("Удалить запись?", original.name(), "Удалить", () -> {
                    if (app.save(() -> store.deleteNutrition(original.id()))) show();
                }));

        app.footer("Сохранить запись", () -> {
            String label = MainActivity.value(name);
            if (label.isEmpty()) { name.setError("Введи название"); return; }
            Double quantity = MainActivity.number(MainActivity.value(amount));
            if (quantity == null || quantity <= 0) { amount.setError("Количество должно быть больше нуля"); return; }
            String raw = MainActivity.value(energy);
            Double entered = MainActivity.number(raw);
            double maximum = food ? 1000 : 100_000;
            if (!raw.isEmpty() && (entered == null || entered < 0 || entered > maximum)) {
                energy.setError("Введи калорийность от 0 до " + MainActivity.decimal(maximum));
                return;
            }
            double effective = entered == null ? 0 : food ? entered * quantity / 100 : entered;
            if (!Double.isFinite(effective)) { amount.setError("Уменьши количество"); return; }
            Double[] recorded = new Double[3];
            for (int i = 0; i < recorded.length; i++) {
                String text = MainActivity.value(macroFields[i]);
                if (text.isEmpty()) continue;
                recorded[i] = MainActivity.number(text);
                if (recorded[i] == null || recorded[i] < 0 || (food && recorded[i] > 100)) {
                    macroFields[i].setError(food ? "Введи от 0 до 100 г" : "Введи массу в граммах");
                    return;
                }
            }
            Nutrients values = new Nutrients(recorded[0], recorded[1], recorded[2]);
            NutritionEntry value = new NutritionEntry(existing ? original.id() : LocalStore.newId(), original.kind(),
                    date[0], time[0], label, quantity, unit[0], entered,
                    food && !meal[0].equals(MEALS[0]) ? meal[0] : "", MainActivity.value(note), original.source(), values);
            app.hideKeyboard();
            if (app.save(() -> store.saveNutrition(value))) {
                day = value.date();
                kind = value.kind();
                show();
            }
        });
    }

    private void editDateTime(LinearLayout screen, LocalDate[] date, LocalTime[] time) {
        LinearLayout row = ui.row();
        TextView dateButton = ui.button(MainActivity.dateYear(date[0]), Ui.Style.CARD, () -> {});
        dateButton.setOnClickListener(view -> app.datePicker(date[0], true, selected -> {
            date[0] = selected;
            dateButton.setText(MainActivity.dateYear(selected));
        }));
        ui.weight(row, dateButton, 2, 0);
        TextView timeButton = ui.button(TIME.format(time[0]), Ui.Style.CARD, () -> {});
        timeButton.setOnClickListener(view -> new TimePickerDialog(app, (picker, hour, minute) -> {
            time[0] = LocalTime.of(hour, minute);
            timeButton.setText(TIME.format(time[0]));
        }, time[0].getHour(), time[0].getMinute(), true).show());
        ui.weight(row, timeButton, 1, 6);
        ui.block(screen, row, 12);
    }

    private EditText field(LinearLayout screen, String label, String value, int inputType, int limit) {
        ui.block(screen, ui.note(label), 9);
        EditText field = ui.edit(value, label, inputType, limit);
        ui.block(screen, field, 3);
        return field;
    }

    private void pick(LinearLayout screen, String label, String[] selected, String[] choices, Runnable update) {
        ui.block(screen, ui.note(label), 8);
        TextView button = ui.button(app.getString(R.string.dropdown, selected[0]), Ui.Style.CARD, () -> {});
        button.setOnClickListener(view -> app.choices(label, choices, index -> {
            selected[0] = choices[index];
            button.setText(app.getString(R.string.dropdown, selected[0]));
            update.run();
        }));
        ui.block(screen, button, 3);
    }

    private static String energyLabel(boolean food, String unit) {
        return food ? "Ккал на 100 " + unit + " (по желанию)" : "Ккал за указанный приём (по желанию)";
    }

    private static String macroBasis(boolean food, String unit) {
        return food ? "БЖУ в граммах на 100 " + unit + " (по желанию)" : "БЖУ в граммах за приём (по желанию)";
    }

    private static String decimal(Double value) { return value == null ? "" : exact(value); }

    private static String exact(double value) {
        return java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString().replace('.', ',');
    }

    static String kcal(double calories) { return MainActivity.decimal(calories) + " ккал"; }

    static String amount(NutritionEntry entry) {
        return exact(entry.amount()) + " " + entry.unit();
    }

    static String entryContext(NutritionEntry entry, boolean notes) {
        StringBuilder value = new StringBuilder(TIME.format(entry.time())).append(" · ").append(entry.name())
                .append(" · ").append(amount(entry));
        if (!entry.meal().isEmpty()) value.append(" · ").append(entry.meal());
        value.append(" · ").append(entry.energy() == null ? "ккал не указаны" : kcal(entry.calories()));
        if (entry.nutrients().known()) value.append(" · ").append(entry.portionNutrients().label());
        if (notes && !entry.note().isEmpty()) value.append("\nЗаметка ").append(entry.note());
        return value.toString();
    }

    void close() {
        closed = true;
        worker.shutdownNow();
    }
}
