package com.air4life.gymapp;

import static com.air4life.gymapp.LocalStore.array;
import static com.air4life.gymapp.LocalStore.copy;
import static com.air4life.gymapp.LocalStore.json;
import static com.air4life.gymapp.LocalStore.rows;
import static com.air4life.gymapp.LocalStore.set;
import static com.air4life.gymapp.MainActivity.DECIMAL;
import static com.air4life.gymapp.MainActivity.NOTES;
import static com.air4life.gymapp.MainActivity.NUMBER;
import static com.air4life.gymapp.MainActivity.WORDS;

import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.VideoView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

final class TrainingScreens {
    private static final String[] DAYS = {"Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"};

    private final MainActivity app;
    private final Ui ui;
    private final LocalStore store;
    private final ExerciseCatalog catalog;
    private final CardioScreens cardio;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LocalDate week = LocalStore.monday(LocalDate.now());
    private int day = LocalDate.now().getDayOfWeek().getValue() - 1;
    private Session session;
    private Session pending;
    private final Runnable savePending = this::flush;

    TrainingScreens(MainActivity app) {
        this.app = app;
        ui = app.ui;
        store = app.store;
        catalog = app.catalog;
        cardio = new CardioScreens(app);
    }

    void today() {
        app.keepScreenOn(false);
        LocalDate today = LocalDate.now();
        LinearLayout screen = app.screen("GymApp", "Сегодня", null, true);
        ui.block(screen, ui.note(MainActivity.capitalize(today.format(
                DateTimeFormatter.ofPattern("EEEE, d MMMM", MainActivity.RU)))), 3);
        JSONObject plan = store.plan(today);
        JSONObject active = store.draft(true);
        LinearLayout card = ui.card();
        if (active != null) {
            card.addView(ui.heading(active.optString("name", "Тренировка")));
            ui.block(card, ui.note("Тренировка в процессе"), 3);
            app.action(card, "Продолжить тренировку", Ui.Style.PRIMARY, 14, () -> start(true, null));
        } else if (plan != null) {
            card.addView(ui.heading(plan.optString("name")));
            ui.block(card, ui.note(summary(plan)), 3);
            app.action(card, "Начать тренировку", Ui.Style.PRIMARY, 14, () -> start(true, plan));
        } else {
            card.addView(ui.heading("План на сегодня"));
            ui.block(card, ui.note("Выбери тренировку, добавь её в план или начни с пустой записи."), 4);
            app.action(card, "Начать тренировку", Ui.Style.PRIMARY, 14, () -> start(true, null));
            app.action(card, "Открыть план", Ui.Style.QUIET, 4, () -> {
                week = LocalStore.monday(today);
                day = today.getDayOfWeek().getValue() - 1;
                app.selectTab(1);
            });
        }
        ui.block(screen, card, 20);
        if (active == null) {
            showCycleToday(screen);
            LocalDate missed = lastMissed(today);
            if (missed != null) {
                JSONObject missedPlan = store.plan(missed);
                LinearLayout missedCard = ui.card();
                missedCard.addView(ui.heading("Пропущенная тренировка"));
                ui.block(missedCard, ui.note(missedPlan.optString("name") + " · " + MainActivity.date(missed)), 4);
                if (plan == null) app.action(missedCard, "Перенести на сегодня", Ui.Style.OUTLINE, 6,
                        () -> movePlan(missed, today, this::today));
                else app.action(missedCard, "Перенести тренировку", Ui.Style.OUTLINE, 6,
                        () -> app.datePicker(today.plusDays(1), false, picked -> movePlan(missed, picked, this::today)));
                ui.block(screen, missedCard, 7);
            }
        }
        app.action(screen, store.draft(false) == null ? "Записать прошедшую" : "Продолжить запись прошедшей",
                Ui.Style.OUTLINE, 12, () -> start(false, null));
        ui.block(screen, ui.heading("Упражнения"), 22);
        if (plan != null) {
            for (JSONObject exercise : rows(array(plan, "exercises"))) {
                String id = exercise.optString("id");
                ui.block(screen, ui.item(catalog.name(id), targets(exercise), "›",
                        () -> exerciseDetail(catalog.get(id), null, this::today)), 7);
            }
        }
        app.action(screen, "Каталог упражнений", Ui.Style.CARD, 8, () -> catalog(null, this::today));
        app.action(screen, "Мой зал", Ui.Style.CARD, 7, app.gym::show);
        List<JSONObject> workouts = store.workouts();
        if (!workouts.isEmpty()) {
            JSONObject latest = workouts.get(0);
            ui.block(screen, ui.heading("Последняя тренировка"), 22);
            ui.block(screen, ui.item(latest.optString("name"), MainActivity.date(
                    LocalDate.parse(latest.optString("date"))), "›",
                    () -> app.progress.workout(latest.optString("id"), this::today)), 8);
            if (active == null) app.action(screen, "Повторить прошлую тренировку", Ui.Style.OUTLINE, 7,
                    () -> repeatWorkout(latest));
        }
        app.action(screen, "Резервная копия", Ui.Style.QUIET, 10, app.backup::show);
    }

    void showWeek(LocalDate date) {
        week = LocalStore.monday(date);
        day = 0;
        app.selectTab(1);
    }

    void plan() {
        app.keepScreenOn(false);
        LinearLayout screen = app.screen("", "План недели", null, true);
        LinearLayout switcher = ui.row();
        switcher.addView(ui.button("‹", Ui.Style.CARD, () -> {
            week = week.minusWeeks(1);
            plan();
        }), new LinearLayout.LayoutParams(ui.dp(48), -2));
        ui.weight(switcher, ui.button(weekLabel(week), Ui.Style.CARD,
                () -> app.datePicker(week, false, selected -> {
                    week = LocalStore.monday(selected);
                    day = selected.getDayOfWeek().getValue() - 1;
                    plan();
                })), 1, 6);
        TextView next = ui.button("›", Ui.Style.CARD, () -> {
            week = week.plusWeeks(1);
            plan();
        });
        LinearLayout.LayoutParams arrow = new LinearLayout.LayoutParams(ui.dp(48), -2);
        arrow.leftMargin = ui.dp(6);
        switcher.addView(next, arrow);
        switcher.getChildAt(0).setContentDescription("Предыдущая неделя");
        next.setContentDescription("Следующая неделя");
        ui.block(screen, switcher, 13);

        boolean hasPlans = false;
        for (int i = 0; i < 7; i++) hasPlans |= store.plan(week.plusDays(i)) != null;
        if (hasPlans) app.action(screen, "Копировать неделю", Ui.Style.OUTLINE, 10,
                () -> copyWeek(week, week.plusWeeks(1), false, 4));
        LinearLayout days = ui.row();
        for (int i = 0; i < 7; i++) {
            int selected = i;
            boolean planned = store.plan(week.plusDays(i)) != null;
            TextView chip = ui.chip(DAYS[i] + (planned ? "\n•" : ""), i == day, () -> {
                day = selected;
                plan();
            });
            chip.setContentDescription(MainActivity.date(week.plusDays(i)) + (planned ? ", есть план" : ""));
            ui.weight(days, chip, 1, i == 0 ? 0 : 4);
        }
        ui.block(screen, days, 15);
        LocalDate selected = week.plusDays(day);
        JSONObject planned = store.plan(selected);
        if (planned == null) {
            LinearLayout empty = ui.card();
            empty.addView(ui.heading("Свободный день"));
            app.action(empty, "Добавить тренировку", Ui.Style.PRIMARY, 10,
                    () -> planEditor(selected, json("name", "", "exercises", new JSONArray()), false));
            ui.block(screen, empty, 18);
        } else {
            LinearLayout card = ui.card();
            card.addView(ui.heading(planned.optString("name")));
            ui.block(card, ui.note(summary(planned)), 2);
            for (JSONObject entry : rows(array(planned, "exercises"))) {
                ui.block(card, ui.item(catalog.name(entry.optString("id")), targets(entry), "›",
                        () -> exerciseDetail(catalog.get(entry.optString("id")), null, this::plan)), 5);
            }
            for (JSONObject entry : rows(array(planned, "cardio"))) {
                CardioEntry value = CardioEntry.of(entry);
                ui.block(card, ui.item(value.type().label, value.details(), "", null), 5);
            }
            app.action(card, "Редактировать тренировку", Ui.Style.OUTLINE, 11,
                    () -> planEditor(selected, planned, true));
            app.action(card, "Перенести тренировку", Ui.Style.QUIET, 4,
                    () -> app.datePicker(selected.plusDays(1), false, destination -> movePlan(selected, destination, () -> {
                        week = LocalStore.monday(destination);
                        day = destination.getDayOfWeek().getValue() - 1;
                        plan();
                    })));
            ui.block(screen, card, 17);
        }
        app.action(screen, "Создать с ChatGPT", Ui.Style.CARD, 12,
                () -> app.coach.form(week, this::plan));
        app.action(screen, "Цикл тренировок", Ui.Style.CARD, 7, this::cycleScreen);
    }

    private LocalDate lastMissed(LocalDate today) {
        List<JSONObject> workouts = store.workouts();
        for (int offset = 1; offset <= 14; offset++) {
            LocalDate date = today.minusDays(offset);
            JSONObject plan = store.plan(date);
            if (plan == null) continue;
            String iso = date.toString();
            boolean done = workouts.stream().anyMatch(log -> iso.equals(log.optString("plannedDate"))
                    || (iso.equals(log.optString("date")) && plan.optString("name").equals(log.optString("name"))));
            if (!done) return date;
        }
        return null;
    }

    private void movePlan(LocalDate source, LocalDate destination, Runnable saved) {
        try {
            switch (store.movePlan(source, destination)) {
                case MOVED -> { saved.run(); app.message("Тренировка перенесена"); }
                case OCCUPIED -> app.alert("На этот день уже есть план", "Выбери другой день.");
                case MISSING -> app.alert("Тренировка не найдена", "Открой план и выбери тренировку заново.");
            }
        } catch (IOException error) {
            app.alert("Не удалось перенести тренировку", "Проверь свободное место и попробуй ещё раз.");
        }
    }

    private void cycleScreen() {
        LinearLayout screen = app.screen("", "Цикл тренировок", this::plan, false);
        JSONObject cycle = store.trainingCycle();
        if (cycle == null) ui.block(screen, ui.note("Возьми тренировки выбранной недели в порядке дат."), 7);
        else {
            JSONArray entries = array(cycle, "plans");
            int next = entries.length() == 0 ? 0 : Math.floorMod(cycle.optInt("next"), entries.length());
            for (int i = 0; i < entries.length(); i++) {
                JSONObject item = entries.optJSONObject(i);
                ui.block(screen, ui.item(cycleName(i, item), summary(item), i == next ? "Следующая" : "", null), 6);
            }
            app.action(screen, "Удалить цикл", Ui.Style.QUIET, 5, () ->
                    app.confirm("Удалить цикл тренировок?", "Календарь и выполненные тренировки останутся в дневнике.",
                            "Удалить", () -> { if (app.save(store::clearCycle)) cycleScreen(); }));
        }
        List<JSONObject> plans = store.plannedWeek(week);
        if (!plans.isEmpty()) app.action(screen, "Собрать из выбранной недели", Ui.Style.PRIMARY, 10, () -> {
            Runnable create = () -> { if (app.save(() -> store.saveCycle(plans))) cycleScreen(); };
            if (cycle == null) create.run();
            else app.confirm("Заменить цикл?", weekLabel(week), "Заменить", create);
        });
        else ui.block(screen, ui.note("Добавь тренировки в выбранную неделю, чтобы собрать цикл."), 7);
    }

    private void showCycleToday(LinearLayout screen) {
        JSONObject cycle = store.trainingCycle();
        if (cycle == null) return;
        JSONArray items = array(cycle, "plans");
        if (items.length() == 0) return;
        int next = Math.floorMod(cycle.optInt("next"), items.length());
        JSONObject session = items.optJSONObject(next);
        LinearLayout card = ui.card();
        card.addView(ui.heading("Цикл тренировок"));
        ui.block(card, ui.note(cycleName(next, session)), 4);
        app.action(card, "Начать по циклу", Ui.Style.OUTLINE, 7, () -> start(true, session, cycle));
        ui.block(screen, card, 7);
    }

    private static String cycleName(int position, JSONObject plan) {
        return (char) ('A' + position) + " · " + plan.optString("name");
    }

    private void copyWeek(LocalDate source, LocalDate destination, boolean multiple, int count) {
        LinearLayout screen = app.screen("", "Копировать неделю", this::plan, false);
        LinearLayout card = ui.card();
        card.addView(ui.note("Исходная неделя"));
        ui.block(card, ui.heading(weekLabel(source)), 3);
        ui.block(screen, card, 17);
        ui.block(screen, ui.heading("Куда скопировать"), 20);
        LinearLayout mode = ui.row();
        ui.weight(mode, ui.chip("На одну неделю", !multiple, () -> copyWeek(source, destination, false, count)), 1, 0);
        ui.weight(mode, ui.chip("На несколько", multiple, () -> copyWeek(source, destination, true, count)), 1, 6);
        ui.block(screen, mode, 10);
        ui.block(screen, ui.note("С какой недели"), 15);
        app.action(screen, weekLabel(destination), Ui.Style.CARD, 4,
                () -> app.datePicker(destination, false, chosen ->
                        copyWeek(source, LocalStore.monday(chosen), multiple, count)));
        int weeks = multiple ? count : 1;
        if (multiple) {
            ui.block(screen, ui.note("Сколько недель"), 12);
            app.action(screen, String.valueOf(count), Ui.Style.CARD, 4,
                    () -> numberDialog("Сколько недель", count, 1, 52,
                            amount -> copyWeek(source, destination, true, amount)));
        }
        ui.block(screen, ui.text(MainActivity.date(destination) + " — "
                + MainActivity.date(destination.plusWeeks(weeks).minusDays(1)), 19, Ui.TEXT, true), 18);
        ui.block(screen, ui.note("Занятые дни сохранятся."), 7);
        app.footer("Скопировать план", () -> {
            try {
                LocalStore.CopyResult result = store.copyWeek(source, destination, weeks);
                week = destination;
                plan();
                app.message("Добавлено тренировок: " + result.added() + ". Занятых дней: " + result.occupied() + ".");
            } catch (IOException e) {
                app.alert("Не удалось скопировать", "Проверь свободное место и попробуй ещё раз.");
            }
        });
    }

    private void planEditor(LocalDate date, JSONObject plan, boolean exists) {
        LinearLayout screen = app.screen(MainActivity.dateYear(date), "Тренировка", () ->
                app.confirm("Выйти из редактора?", "Изменения в плане ещё не сохранены.",
                        "Выйти", this::plan), false);
        EditText name = ui.edit(plan.optString("name"), "Название", WORDS, 80);
        ui.block(screen, name, 13);
        ui.watch(name, value -> set(plan, "name", value));
        JSONArray items = array(plan, "exercises");
        for (int i = 0; i < items.length(); i++) {
            int index = i;
            JSONObject item = items.optJSONObject(i);
            LinearLayout card = ui.card();
            card.addView(ui.heading(catalog.name(item.optString("id"))));
            ui.block(card, ui.note(targets(item)), 3);
            LinearLayout controls = ui.row();
            ui.weight(controls, ui.button("Настроить", Ui.Style.CARD,
                    () -> targetEditor(item, () -> planEditor(date, plan, exists))), 2, 0);
            if (index > 0) ui.weight(controls, ui.button("↑", Ui.Style.CARD, () -> {
                List<JSONObject> order = rows(items);
                java.util.Collections.swap(order, index, index - 1);
                set(plan, "exercises", new JSONArray(order));
                planEditor(date, plan, exists);
            }), 1, 5);
            ui.weight(controls, ui.button("Удалить", Ui.Style.QUIET, () -> {
                items.remove(index);
                planEditor(date, plan, exists);
            }), 1.5f, 5);
            ui.block(card, controls, 9);
            ui.block(screen, card, 10);
        }
        app.action(screen, "Добавить упражнение", Ui.Style.CARD, 12,
                () -> catalog(exercise -> {
                    JSONObject item = json("id", exercise.id(), "sets", 3, "reps", 8, "rest", 90);
                    items.put(item);
                    set(plan, "exercises", items);
                    planEditor(date, plan, exists);
                }, () -> planEditor(date, plan, exists)));
        cardio.block(screen, plan, false, () -> {}, () -> planEditor(date, plan, exists));
        if (exists) app.action(screen, "Удалить тренировку из плана", Ui.Style.QUIET, 8,
                () -> app.confirm("Удалить тренировку из плана?", MainActivity.dateYear(date),
                        "Удалить", () -> { if (app.save(() -> store.deletePlan(date))) plan(); }));
        app.footer("Сохранить план", () -> {
            String title = MainActivity.value(name);
            if (title.isEmpty() || (items.length() == 0 && array(plan, "cardio").length() == 0)) {
                app.message("Укажи название и добавь упражнение или кардио.");
                return;
            }
            set(plan, "name", title);
            app.hideKeyboard();
            if (app.save(() -> store.savePlan(date, plan))) plan();
        });
    }

    private void targetEditor(JSONObject item, Runnable complete) {
        LinearLayout body = ui.column();
        body.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0);
        EditText sets = labeled(body, "Подходы", item.optString("sets", "3"), NUMBER, 2);
        EditText reps = labeled(body, "Повторы от", item.optString("reps", "8"), NUMBER, 3);
        EditText upper = labeled(body, "Повторы до (для прогрессии)", item.optString("upperReps"), NUMBER, 3);
        EditText step = labeled(body, "Шаг прибавки, кг", item.optString("stepKg"), DECIMAL, 8);
        EditText weight = labeled(body, "Вес, кг (если задан)", item.optString("weight"), DECIMAL, 8);
        EditText rest = labeled(body, "Отдых, сек", item.optString("rest", "90"), NUMBER, 3);
        android.widget.ScrollView scroll = new android.widget.ScrollView(app);
        scroll.addView(body);
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(app)
                .setTitle(catalog.name(item.optString("id"))).setView(scroll)
                .setNegativeButton("Отмена", null).setPositiveButton("Готово", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(-1).setOnClickListener(view -> {
            Integer s = MainActivity.integer(MainActivity.value(sets));
            Integer r = MainActivity.integer(MainActivity.value(reps));
            Integer seconds = MainActivity.integer(MainActivity.value(rest));
            String kg = MainActivity.value(weight);
            Double w = MainActivity.number(kg);
            if (s == null || s < 1 || s > 30 || r == null || r < 1 || r > 300 || seconds == null
                    || seconds < 0 || seconds > 600 || (!kg.isEmpty() && (w == null || w < 0 || w > 1000))) {
                app.message("Подходы 1–30, повторы 1–300, вес 0–1000 кг, отдых 0–600 сек.");
                return;
            }
            String upperText = MainActivity.value(upper);
            String stepText = MainActivity.value(step);
            Integer max = MainActivity.integer(upperText);
            Double increment = MainActivity.number(stepText);
            if (!upperText.isEmpty() || !stepText.isEmpty()) {
                if (max == null || max < r || max > 300) { upper.setError("Не меньше нижней границы и до 300"); return; }
                if (increment == null || increment <= 0 || increment > 100) { step.setError("Укажи шаг больше 0 и до 100 кг"); return; }
            }
            set(item, "sets", s);
            set(item, "reps", r);
            set(item, "upperReps", max);
            set(item, "stepKg", increment);
            set(item, "rest", seconds);
            set(item, "weight", w);
            dialog.dismiss();
            complete.run();
        }));
        dialog.show();
    }

    private EditText labeled(LinearLayout parent, String label, String value, int type, int limit) {
        ui.block(parent, ui.note(label), 8);
        EditText entry = ui.edit(value, label, type, limit);
        ui.block(parent, entry, 3);
        return entry;
    }

    private void numberDialog(String label, int initial, int min, int max, Consumer<Integer> result) {
        LinearLayout body = ui.column();
        body.setPadding(ui.dp(22), 0, ui.dp(22), 0);
        EditText input = ui.edit(String.valueOf(initial), label, NUMBER, 3);
        ui.block(body, input, 10);
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(app).setTitle(label)
                .setView(body).setNegativeButton("Отмена", null).setPositiveButton("Готово", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(-1).setOnClickListener(view -> {
            Integer value = MainActivity.integer(MainActivity.value(input));
            if (value == null || value < min || value > max) input.setError("От " + min + " до " + max);
            else {
                dialog.dismiss();
                result.accept(value);
            }
        }));
        dialog.show();
    }

    private static final class CatalogFilters {
        String query = "";
        String muscle = "";
        String equipment = "";
    }

    void pickExercise(Consumer<ExerciseCatalog.Exercise> select, Runnable back) { catalog(select, back); }

    private void catalog(Consumer<ExerciseCatalog.Exercise> select, Runnable back) {
        catalog(select, back, new CatalogFilters());
    }

    private void catalog(Consumer<ExerciseCatalog.Exercise> select, Runnable back, CatalogFilters filter) {
        app.keepScreenOn(false);
        LinearLayout screen = app.screen("", "Каталог упражнений", back, false);
        EditText search = ui.edit(filter.query, "Поиск упражнения", WORDS, 80);
        ui.block(screen, search, 14);
        LinearLayout choices = ui.row();
        TextView muscles = ui.button(dropdown(filter.muscle, "Все мышцы"), Ui.Style.OUTLINE, () -> {});
        TextView equipment = ui.button(dropdown(filter.equipment, "Оборудование"), Ui.Style.OUTLINE, () -> {});
        ui.weight(choices, muscles, 1, 0);
        ui.weight(choices, equipment, 1, 6);
        ui.block(screen, choices, 8);
        app.action(screen, "Своё упражнение", Ui.Style.CARD, 8, () ->
                personalEditor(null, filter.query.trim(), exercise -> {
                    if (select != null) select.accept(exercise);
                    else exerciseDetail(exercise, null, () -> catalog(select, back, filter));
                }, () -> catalog(select, back, filter)));

        LinearLayout statusLine = ui.row();
        TextView status = ui.note("");
        ui.weight(statusLine, status, 1, 0);
        TextView sync = ui.button("↻", Ui.Style.QUIET, () -> {
            if (!catalog.hasConnection()) app.message("Для обновления каталога нужен интернет.");
            else catalog.refresh(true);
        });
        sync.setContentDescription("Обновить каталог");
        statusLine.addView(sync, new LinearLayout.LayoutParams(ui.dp(50), -2));
        ui.block(screen, statusLine, 4);

        LinearLayout results = ui.column();
        ui.block(screen, results, 2);
        Runnable render = () -> {
            if (screen != app.currentScreen()) return;
            String connection = switch (catalog.status()) {
                case READY -> "";
                case UPDATING -> " · Обновление…";
                case OFFLINE -> " · Офлайн";
                case UNAVAILABLE -> " · Обновление недоступно";
            };
            status.setText(app.getString(R.string.catalog_size, catalog.size(), connection));
            results.removeAllViews();
            List<ExerciseCatalog.Exercise> found = catalog.search(filter.query, filter.muscle, filter.equipment);
            for (ExerciseCatalog.Exercise exercise : found) {
                ui.block(results, ui.item(exercise.name(), exercise.details() + (exercise.personal() ? " · Своё" : ""), "›", () -> {
                    app.hideKeyboard();
                    exerciseDetail(exercise, select, () -> catalog(select, back, filter));
                }), 5);
            }
            if (found.isEmpty()) {
                ui.block(results, ui.note("Ничего не найдено. Измени параметры поиска."), 4);
            }
        };
        muscles.setOnClickListener(v -> {
            LinkedHashSet<String> groups = new LinkedHashSet<>();
            for (ExerciseCatalog.Exercise exercise : catalog.all()) groups.add(exercise.muscle());
            chooseFilter("Группа мышц", "Все мышцы", new ArrayList<>(groups), choice -> {
                filter.muscle = choice;
                muscles.setText(dropdown(choice, "Все мышцы"));
                render.run();
            });
        });
        equipment.setOnClickListener(v -> chooseFilter("Оборудование", "Всё оборудование",
                catalog.equipmentFilters(), choice -> {
                    filter.equipment = choice;
                    equipment.setText(dropdown(choice, "Оборудование"));
                    render.run();
                }));
        ui.watch(search, query -> {
            filter.query = query;
            render.run();
        });
        catalog.observeChanges(render);
        catalog.refresh(false);
        render.run();
    }

    private String dropdown(String selection, String defaultLabel) {
        return app.getString(R.string.dropdown, selection.isEmpty() ? defaultLabel : selection);
    }

    private void chooseFilter(String title, String all, List<String> values, Consumer<String> selected) {
        String[] choices = new String[values.size() + 1];
        choices[0] = all;
        for (int i = 0; i < values.size(); i++) choices[i + 1] = values.get(i);
        app.choices(title, choices, index -> selected.accept(index == 0 ? "" : choices[index]));
    }

    private void personalEditor(ExerciseCatalog.Exercise existing, String initialName,
                                Consumer<ExerciseCatalog.Exercise> saved, Runnable back) {
        LinearLayout screen = app.screen("", existing == null ? "Своё упражнение" : "Редактировать упражнение",
                back, false);
        EditText name = labeled(screen, "Название упражнения", existing == null ? initialName : existing.name(),
                WORDS, 120);
        EditText equipment = labeled(screen, "Название тренажёра или снаряда",
                existing == null ? "" : existing.equipment(), WORDS, 90);
        String[] muscle = {existing == null ? "Другое" : existing.muscle()};
        String[] group = {existing == null ? ExerciseCatalog.MACHINES : existing.equipmentGroup()};
        personalChoice(screen, "Группа мышц", muscle,
                new String[] {"Ноги", "Ягодицы", "Спина", "Грудь", "Плечи", "Руки", "Корпус", "Всё тело", "Другое"});
        personalChoice(screen, "Тип оборудования", group,
                new String[] {ExerciseCatalog.MACHINES, "Штанга", "Гантели", "Гири", "Вес тела", "Другое"});
        EditText description = labeled(screen, "Техника или настройки (по желанию)",
                existing == null ? "" : existing.description(), NOTES, 1500);
        app.footer("Сохранить упражнение", () -> {
            String title = MainActivity.value(name);
            String machine = MainActivity.value(equipment);
            if (title.isEmpty()) { name.setError("Введи название упражнения"); return; }
            if (machine.isEmpty() && group[0].equals(ExerciseCatalog.MACHINES)) {
                equipment.setError("Введи название тренажёра");
                return;
            }
            try {
                ExerciseCatalog.Exercise exercise = catalog.savePersonal(existing, title, muscle[0],
                        machine.isEmpty() ? group[0] : machine, group[0], MainActivity.value(description));
                app.hideKeyboard();
                saved.accept(exercise);
            } catch (IOException error) {
                app.alert("Не удалось сохранить", "Проверь свободное место и попробуй ещё раз.");
            }
        });
    }

    private void personalChoice(LinearLayout screen, String title, String[] value, String[] options) {
        ui.block(screen, ui.note(title), 8);
        TextView button = ui.button(dropdown(value[0], title), Ui.Style.CARD, () -> {});
        button.setOnClickListener(view -> app.choices(title, options, chosen -> {
            value[0] = options[chosen];
            button.setText(dropdown(value[0], title));
        }));
        ui.block(screen, button, 3);
    }

    private void exerciseDetail(ExerciseCatalog.Exercise exercise, Consumer<ExerciseCatalog.Exercise> select,
                                Runnable back) {
        if (exercise == null) {
            app.alert("Упражнение недоступно", "Этой записи нет в каталоге.");
            return;
        }
        LinearLayout screen = app.screen("Упражнение", exercise.name(), back, false);
        ui.block(screen, ui.note(exercise.details()), 4);
        showMachine(screen, exercise.id());
        if (exercise.personal()) {
            if (!exercise.description().isEmpty()) {
                ui.block(screen, ui.heading("Техника и заметки"), 18);
                ui.block(screen, ui.text(exercise.description(), 16, Ui.TEXT, false), 7);
            }
            app.action(screen, "Редактировать упражнение", Ui.Style.OUTLINE, 14, () ->
                    personalEditor(exercise, "", updated -> exerciseDetail(updated, select, back),
                            () -> exerciseDetail(exercise, select, back)));
            if (select != null) app.footer("Добавить упражнение", () -> select.accept(exercise));
            return;
        }
        FrameLayout preview = new FrameLayout(app);
        preview.setBackground(ui.background(Ui.SURFACE, 18, 0));
        preview.setClipToOutline(true);
        ImageView image = new ImageView(app);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.addView(image, new FrameLayout.LayoutParams(-1, -1));
        TextView play = ui.button("▶", Ui.Style.PRIMARY, () -> video(exercise,
                () -> exerciseDetail(exercise, select, back)));
        play.setContentDescription("Смотреть технику упражнения");
        preview.addView(play, new FrameLayout.LayoutParams(ui.dp(54), ui.dp(54), Gravity.CENTER));
        TextView duration = ui.note(catalog.duration(exercise));
        duration.setTextColor(Ui.TEXT);
        duration.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
        duration.setBackground(ui.background(Ui.BACKGROUND, 8, 0));
        FrameLayout.LayoutParams badge = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        badge.setMargins(0, 0, ui.dp(8), ui.dp(8));
        preview.addView(duration, badge);
        LinearLayout.LayoutParams box = new LinearLayout.LayoutParams(-1, ui.dp(222));
        box.topMargin = ui.dp(15);
        screen.addView(preview, box);
        catalog.loadPreview(exercise, drawable -> {
            if (screen == app.currentScreen()) image.setImageDrawable(drawable);
        });
        if (!exercise.bundled()) ui.block(screen, ui.note(catalog.offlineVideo(exercise)
                ? "Видео доступно офлайн" : "Для первого просмотра видео нужен интернет"), 6);
        ui.block(screen, ui.heading("Техника"), 18);
        ui.block(screen, ui.text(exercise.description(), 16, Ui.TEXT, false), 7);
        ui.block(screen, ui.note("Видео · " + exercise.sponsor()), 12);
        if (select != null) app.footer("Добавить упражнение", () -> select.accept(exercise));
    }

    private void video(ExerciseCatalog.Exercise exercise, Runnable back) {
        if (!catalog.offlineVideo(exercise) && !catalog.hasConnection()) {
            app.alert("Видео ещё не загружено", "Подключись к интернету, чтобы посмотреть ролик.");
            return;
        }
        LinearLayout loading = app.screen(exercise.name(), "", back, false);
        ui.block(loading, ui.note("Открываем видео…"), 12);
        catalog.loadVideo(exercise, file -> {
            if (loading == app.currentScreen()) playVideo(exercise, file, back);
        }, () -> {
            if (loading != app.currentScreen()) return;
            back.run();
            app.alert("Не удалось открыть видео", exercise.bundled()
                    ? "Открой упражнение и попробуй ещё раз."
                    : "Проверь подключение к интернету и попробуй ещё раз.");
        });
    }

    private void playVideo(ExerciseCatalog.Exercise exercise, File cached, Runnable back) {
        VideoView player = new VideoView(app);
        LinearLayout screen = app.screen(exercise.name(), "", () -> {
            player.stopPlayback();
            back.run();
        }, false);
        FrameLayout frame = new FrameLayout(app);
        frame.setBackgroundColor(Ui.SURFACE);
        frame.addView(player, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        screen.addView(frame, new LinearLayout.LayoutParams(-1, ui.dp(440)));
        MediaController controller = new MediaController(app);
        player.setMediaController(controller);
        player.setVideoURI(Uri.fromFile(cached));
        player.setOnErrorListener((video, what, extra) -> {
            app.alert("Не удалось запустить видео", "Открой упражнение и попробуй ещё раз.");
            return true;
        });
        player.start();
    }

    private void start(boolean live, JSONObject plan) { start(live, plan, null); }

    private void start(boolean live, JSONObject plan, JSONObject cycle) {
        flush();
        JSONObject draft = store.draft(live);
        if (draft == null) {
            draft = json("id", LocalStore.newId(), "name", "Тренировка", "date", LocalDate.now().toString(),
                    "startedAt", System.currentTimeMillis(), "exercises", new JSONArray(), "index", 0);
            if (cycle != null) {
                set(draft, "cycleId", cycle.optString("id"));
                set(draft, "cyclePosition", cycle.optInt("next"));
            } else if (live && plan != null) set(draft, "plannedDate", LocalDate.now().toString());
        }
        session = new Session(live, false, draft, () -> app.selectTab(0));
        if (plan != null && array(draft, "exercises").length() == 0 && array(draft, "cardio").length() == 0) useTemplate(session, plan);
        if (!persist(session)) return;
        sessionScreen();
    }

    void repeatWorkout(JSONObject workout) {
        flush();
        if (store.draft(true) != null) {
            app.confirm("Тренировка в процессе", "Можно продолжить текущую тренировку.",
                    "Продолжить", () -> start(true, null));
            return;
        }
        JSONArray exercises = new JSONArray();
        for (JSONObject previous : rows(array(workout, "exercises"))) {
            JSONArray sets = new JSONArray();
            for (JSONObject value : rows(array(previous, "sets"))) {
                sets.put(json("weight", value.optString("weight"), "reps", value.optString("reps"), "done", false));
            }
            if (sets.length() > 0) exercises.put(json("id", previous.optString("id"), "sets", sets,
                    "rest", previous.optInt("rest", 90), "upperReps", previous.opt("upperReps"),
                    "targetSets", previous.opt("targetSets"), "stepKg", previous.opt("stepKg")));
        }
        JSONObject draft = json("id", LocalStore.newId(), "name", workout.optString("name", "Тренировка"),
                "date", LocalDate.now().toString(), "startedAt", System.currentTimeMillis(),
                "exercises", exercises, "cardio", copyCardio(workout), "index", 0);
        session = new Session(true, false, draft, () -> app.selectTab(0));
        if (persist(session)) sessionScreen();
    }

    private void showMachine(LinearLayout screen, String exerciseId) {
        MachineProfile machine = store.machineFor(exerciseId);
        if (machine != null) ui.block(screen, ui.item(machine.name(), machine.settings(), "", null), 8);
    }

    private void replaceExercise(Session current, int index) {
        catalog(chosen -> {
            List<JSONObject> moves = rows(array(current.data, "exercises"));
            JSONObject original = moves.get(index);
            String oldId = original.optString("id");
            if (chosen.id().equals(oldId)) {
                sessionScreen();
                return;
            }
            JSONArray completed = new JSONArray();
            JSONArray pending = new JSONArray();
            JSONObject previous = store.previous(chosen.id(), current.date(), current.data.optString("id"));
            String weight = previous == null ? "0" : previous.optString("weight");
            for (JSONObject value : rows(array(original, "sets"))) {
                if (value.optBoolean("done")) completed.put(value);
                else pending.put(json("weight", weight, "reps", value.optString("reps"), "done", false));
            }
            if (pending.length() == 0) {
                pending.put(json("weight", weight, "reps", previous == null ? "" : previous.optString("reps"),
                        "done", false));
            }
            JSONObject replacement = json("id", chosen.id(), "sets", pending,
                    "rest", original.optInt("rest", 90), "replacedFrom", oldId);
            int target = index;
            if (completed.length() == 0) moves.set(index, replacement);
            else {
                set(original, "sets", completed);
                moves.add(++target, replacement);
            }
            set(current.data, "exercises", new JSONArray(moves));
            jump(current, target);
        }, this::sessionScreen);
    }

    void editCompleted(JSONObject value, Runnable back) {
        flush();
        session = new Session(false, true, copy(value), back);
        sessionScreen();
    }

    private void useTemplate(Session current, JSONObject template) {
        set(current.data, "name", template.optString("name", "Тренировка"));
        JSONArray exercises = new JSONArray();
        for (JSONObject row : rows(array(template, "exercises"))) {
            exercises.put(movement(current, row.optString("id"), row));
        }
        set(current.data, "exercises", exercises);
        set(current.data, "cardio", copyCardio(template));
        set(current.data, "index", 0);
        queue(current);
    }

    private static JSONArray copyCardio(JSONObject template) {
        JSONArray cardio = new JSONArray();
        for (JSONObject item : rows(array(template, "cardio"))) cardio.put(CardioEntry.of(item).withDone(false).json());
        return cardio;
    }

    private JSONObject movement(Session current, String id, JSONObject plan) {
        JSONArray sets = new JSONArray();
        int count = plan == null ? 1 : Math.max(1, Math.min(30, plan.optInt("sets", 3)));
        JSONObject previous = store.previous(id, current.date(), current.data.optString("id"));
        String weight = "";
        String reps = "";
        if (current.live) {
            weight = plan != null && plan.has("weight") ? MainActivity.decimal(plan.optDouble("weight"))
                    : previous != null ? previous.optString("weight") : "0";
            reps = plan != null ? plan.optString("reps", "8")
                    : previous != null ? previous.optString("reps") : "";
        }

        for (int set = 0; set < count; set++) sets.put(json("weight", weight, "reps", reps, "done", false));
        return json("id", id, "sets", sets, "rest", plan == null ? 90 : plan.optInt("rest", 90),
                "targetSets", count, "upperReps", plan == null ? null : plan.opt("upperReps"),
                "stepKg", plan == null ? null : plan.opt("stepKg"));
    }

    private void sessionScreen() {
        Session current = session;
        app.keepScreenOn(current.live);
        LinearLayout screen = app.screen(current.live ? "Тренировка" : "",
                current.live ? "" : "Запись тренировки", () -> leave(current), false);
        JSONArray exercises = array(current.data, "exercises");
        int index = Math.min(current.data.optInt("index"), Math.max(0, exercises.length() - 1));

        if (!current.live) {
            app.action(screen, MainActivity.dateYear(current.date()) + "  ▾", Ui.Style.CARD, 11,
                    () -> app.datePicker(current.date(), true, date -> {
                        set(current.data, "date", date.toString());
                        queue(current);
                        sessionScreen();
                    }));
        }
        if (!current.live || exercises.length() == 0) {
            EditText title = ui.edit(current.data.optString("name"), "Название", WORDS, 80);
            ui.block(screen, title, 9);
            ui.watch(title, name -> {
                set(current.data, "name", name);
                queue(current);
            });
            if (!current.editing && !store.templates().isEmpty()) {
                app.action(screen, "Выбрать из плана", Ui.Style.OUTLINE, 8, () -> chooseTemplate(current));
            }
        }

        if (current.live && exercises.length() > 0) {
            JSONObject row = exercises.optJSONObject(index);
            screen.addView(ui.title(catalog.name(row.optString("id"))));
            ui.block(screen, ui.note((index + 1) + " из " + exercises.length() + " упражнений"), 2);
            JSONObject previous = store.previous(row.optString("id"), current.date(), current.data.optString("id"));
            if (previous != null) ui.block(screen, ui.item("В прошлый раз",
                    MainActivity.decimal(previous.optDouble("weight")) + " кг × " + previous.optInt("reps"), "", null), 9);
            if (row.has("replacedFrom")) ui.block(screen,
                    ui.note("Вместо " + catalog.name(row.optString("replacedFrom"))), 4);
            showMachine(screen, row.optString("id"));
            showProgression(screen, current, row);
            movementCard(screen, current, row, index, true);
            app.action(screen, "Заменить упражнение", Ui.Style.OUTLINE, 8, () -> replaceExercise(current, index));
            timer(screen, current);
            LinearLayout navigation = ui.row();
            if (index > 0) ui.weight(navigation, ui.button("Предыдущее", Ui.Style.CARD,
                    () -> jump(current, index - 1)), 1, 0);
            ui.weight(navigation, ui.button("Все упражнения", Ui.Style.OUTLINE,
                    () -> jumpMenu(current)), 1, index > 0 ? 6 : 0);
            ui.block(screen, navigation, 10);
        } else {
            for (int i = 0; i < exercises.length(); i++) {
                movementCard(screen, current, exercises.optJSONObject(i), i, false);
            }
        }
        app.action(screen, "Добавить упражнение", Ui.Style.CARD, 10, () ->
                catalog(exercise -> {
                    exercises.put(movement(current, exercise.id(), null));
                    set(current.data, "exercises", exercises);
                    if (current.live) set(current.data, "index", exercises.length() - 1);
                    queue(current);
                    sessionScreen();
                }, this::sessionScreen));
        cardio.block(screen, current.data, current.live, () -> queue(current), this::sessionScreen);
        EditText comment = ui.edit(current.data.optString("comment"), "Комментарий к тренировке", NOTES, 1500);
        ui.block(screen, comment, 10);
        ui.watch(comment, value -> {
            set(current.data, "comment", value);
            queue(current);
        });
        if (!current.live) {
            EditText duration = labeled(screen, "Длительность всей тренировки, мин", current.data.optString("minutes"),
                    NUMBER, 3);
            ui.watch(duration, value -> {
                set(current.data, "minutes", value);
                queue(current);
            });
        }
        if (!current.editing) app.action(screen, "Меню тренировки", Ui.Style.QUIET, 6,
                () -> sessionMenu(current));
        if (current.live && index + 1 < exercises.length()) {
            app.footer("Следующее упражнение", () -> jump(current, index + 1));
        } else {
            app.footer(current.live ? "Завершить тренировку" : "Сохранить тренировку",
                    () -> finish(current, false));
        }
    }

    private void showProgression(LinearLayout screen, Session session, JSONObject movement) {
        if (movement.optInt("upperReps") < 1) return;
        Progression.Suggestion suggestion = Progression.suggest(movement, store.workouts(),
                session.date(), session.data.optString("id"));
        if (suggestion == null) return;
        List<JSONObject> pendingSets = rows(array(movement, "sets")).stream()
                .filter(set -> !set.optBoolean("done") && set.optDouble("weight", 0) < suggestion.next())
                .collect(java.util.stream.Collectors.toList());
        if (pendingSets.isEmpty()) return;
        LinearLayout card = ui.card();
        card.addView(ui.heading("Подсказка по весу"));
        ui.block(card, ui.note("В прошлый раз все подходы с " + MainActivity.decimal(suggestion.previous())
                + " кг достигли " + suggestion.reps() + " повторов."), 3);
        String proposed = java.math.BigDecimal.valueOf(suggestion.next()).stripTrailingZeros()
                .toPlainString().replace('.', ',');
        app.action(card, "Применить " + proposed + " кг", Ui.Style.OUTLINE, 6, () -> {
            for (JSONObject set : pendingSets) set(set, "weight", proposed);
            queue(session);
            sessionScreen();
        });
        ui.block(screen, card, 8);
    }

    private void movementCard(LinearLayout parent, Session current, JSONObject exercise, int index, boolean live) {
        LinearLayout card = ui.card();
        LinearLayout header = ui.row();
        ui.weight(header, ui.text(live ? "Подходы" : catalog.name(exercise.optString("id")), 17, Ui.TEXT, true), 1, 0);
        header.addView(ui.button("Техника", Ui.Style.QUIET,
                () -> exerciseDetail(catalog.get(exercise.optString("id")), null, this::sessionScreen)));
        card.addView(header);
        LinearLayout columns = ui.row();
        ui.weight(columns, ui.note("№"), 0.52f, 0);
        ui.weight(columns, ui.note("Кг"), 1, 3);
        ui.weight(columns, ui.note("Повторы"), 1.1f, 4);
        ui.weight(columns, ui.note(live ? "Готово" : "Убрать"), 0.73f, 3);
        ui.block(card, columns, 3);
        JSONArray sets = array(exercise, "sets");
        for (int i = 0; i < sets.length(); i++) {
            int position = i;
            JSONObject setData = sets.optJSONObject(i);
            LinearLayout line = ui.row();
            ui.weight(line, ui.text(String.valueOf(i + 1), 17, Ui.TEXT, true), 0.52f, 0);
            EditText weight = ui.edit(setData.optString("weight"), "Кг", DECIMAL, 8);
            EditText reps = ui.edit(setData.optString("reps"), "Повторы", NUMBER, 3);
            weight.setTextSize(16);
            reps.setTextSize(16);
            ui.weight(line, weight, 1, 3);
            ui.weight(line, reps, 1.1f, 4);
            ui.watch(weight, value -> { set(setData, "weight", value); queue(current); });
            ui.watch(reps, value -> { set(setData, "reps", value); queue(current); });
            if (live) {
                CheckBox complete = new CheckBox(app);
                complete.setButtonTintList(new ColorStateList(
                        new int[][] {{android.R.attr.state_checked}, {}}, new int[] {Ui.LIME, Ui.MUTED}));
                complete.setMinHeight(ui.dp(48));
                complete.setContentDescription("Подход " + (i + 1) + " выполнен");
                complete.setChecked(setData.optBoolean("done"));
                complete.setOnCheckedChangeListener((view, checked) -> {
                    if (checked && !validSet(setData)) {
                        complete.setChecked(false);
                        app.message("Укажи вес от 0 до 1000 кг и повторы от 1 до 300.");
                        return;
                    }
                    set(setData, "done", checked);
                    if (checked) {
                        RestTimer.arm(app, current.data.optString("id"), exercise.optInt("rest", 90));
                    }
                    queue(current);
                });
                ui.weight(line, complete, 0.73f, 3);
            } else {
                TextView remove = ui.button("×", Ui.Style.QUIET, () -> {
                    sets.remove(position);
                    queue(current);
                    sessionScreen();
                });
                remove.setContentDescription("Удалить подход " + (i + 1));
                ui.weight(line, remove, 0.73f, 3);
            }
            ui.block(card, line, 5);
        }
        app.action(card, "Добавить подход", Ui.Style.CARD, 10, () -> {
            if (sets.length() >= 30) {
                app.message("Можно сохранить до 30 подходов на упражнение.");
                return;
            }
            JSONObject last = sets.optJSONObject(sets.length() - 1);
            sets.put(json("weight", last == null ? "" : last.optString("weight"),
                    "reps", live && last != null ? last.optString("reps") : "", "done", false));
            set(exercise, "sets", sets);
            queue(current);
            sessionScreen();
        });
        app.action(card, exercise.optString("comment").isEmpty() ? "Комментарий к упражнению" : "Изменить комментарий",
                Ui.Style.QUIET, 3, () -> exerciseNote(current, exercise));
        if (!live) app.action(card, "Убрать упражнение", Ui.Style.QUIET, 2, () ->
                app.confirm("Убрать упражнение?", catalog.name(exercise.optString("id")), "Убрать", () -> {
                    array(current.data, "exercises").remove(index);
                    queue(current);
                    sessionScreen();
                }));
        ui.block(parent, card, 11);
    }

    private void exerciseNote(Session current, JSONObject exercise) {
        LinearLayout fields = ui.column();
        fields.setPadding(ui.dp(18), 0, ui.dp(18), 0);
        EditText comment = labeled(fields, "Комментарий", exercise.optString("comment"), NOTES, 800);
        EditText rir = labeled(fields, "Повторения в запасе, 0–10 (необязательно)", exercise.optString("rir"), NUMBER, 2);
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(app)
                .setTitle(catalog.name(exercise.optString("id"))).setView(fields)
                .setNegativeButton("Отмена", null).setPositiveButton("Готово", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(-1).setOnClickListener(view -> {
            String value = MainActivity.value(rir);
            Integer reps = MainActivity.integer(value);
            if (!value.isEmpty() && (reps == null || reps < 0 || reps > 10)) {
                rir.setError("От 0 до 10");
                return;
            }
            set(exercise, "rir", reps);
            set(exercise, "comment", MainActivity.value(comment));
            queue(current);
            dialog.dismiss();
            sessionScreen();
        }));
        dialog.show();
    }

    private void timer(LinearLayout parent, Session current) {
        String workout = current.data.optString("id");
        if (current.data.has("restEnds") || current.data.has("restPaused")) {
            RestTimer.migrate(app, workout, current.data.optLong("restEnds"), current.data.optLong("restPaused"));
            current.data.remove("restEnds");
            current.data.remove("restPaused");
            queue(current);
        }
        LinearLayout card = ui.card();
        card.addView(ui.note("Отдых"));
        TextView clock = ui.title("00:00");
        clock.setTextColor(Ui.LIME);
        ui.block(card, clock, 3);
        LinearLayout actions = ui.row();
        TextView control = ui.button("Старт", Ui.Style.CARD, () -> {
            if (RestTimer.toggle(app, workout)) RestTimer.sync(app);
            else {
                int index = current.data.optInt("index");
                JSONObject move = array(current.data, "exercises").optJSONObject(index);
                RestTimer.arm(app, workout, move.optInt("rest", 90));
            }
        });
        ui.weight(actions, control, 2, 0);
        ui.weight(actions, ui.button("+15 сек", Ui.Style.OUTLINE, () -> {
            RestTimer.add15(app, workout);
            RestTimer.sync(app);
        }), 1, 6);
        ui.block(card, actions, 6);
        if (!RestTimer.notifications(app)) app.action(card, "Включить уведомления таймера", Ui.Style.QUIET, 4, () -> {
            if (android.os.Build.VERSION.SDK_INT >= 33 && app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                app.requestPermissions(new String[] {android.Manifest.permission.POST_NOTIFICATIONS}, RestTimer.PERMISSION);
            } else {
                app.startActivity(new android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, app.getPackageName()));
            }
        });
        ui.block(parent, card, 8);
        Runnable tick = new Runnable() {
            @Override public void run() {
                if (!card.isAttachedToWindow()) return;
                if (!RestTimer.notifications(app)) RestTimer.finishIfDue(app, workout);
                RestTimer.State state = RestTimer.state(app, workout);
                long seconds = (state.remaining() + 999) / 1000;
                String value = String.format(java.util.Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
                if (!value.contentEquals(clock.getText())) clock.setText(value);
                String label = state.pausedNow() ? "Продолжить" : seconds > 0 ? "Пауза" : "Старт";
                if (!label.contentEquals(control.getText())) control.setText(label);
                handler.postDelayed(this, 250);
            }
        };
        card.post(tick);
    }

    private void chooseTemplate(Session current) {
        List<JSONObject> templates = store.templates();
        app.choices("Тренировка из плана", templates.stream().map(value -> value.optString("name"))
                .toArray(String[]::new), selected -> {
            Runnable apply = () -> {
                useTemplate(current, templates.get(selected));
                sessionScreen();
            };
            if (array(current.data, "exercises").length() > 0) app.confirm("Заменить упражнения?",
                    "Упражнения и введённые подходы в этой записи будут заменены шаблоном.", "Заменить", apply);
            else apply.run();
        });
    }

    private void jumpMenu(Session current) {
        List<JSONObject> moves = rows(array(current.data, "exercises"));
        app.choices("Упражнения",
                moves.stream().map(value -> catalog.name(value.optString("id"))).toArray(String[]::new),
                index -> jump(current, index));
    }

    private void jump(Session current, int index) {
        set(current.data, "index", index);
        queue(current);
        sessionScreen();
    }

    private void sessionMenu(Session current) {
        if (current.live) {
            app.choices("Тренировка", new String[] {"Завершить тренировку", "Сохранить и выйти", "Удалить черновик"},
                    index -> {
                        if (index == 0) finish(current, false);
                        if (index == 1) leave(current);
                        if (index == 2) discard(current);
                    });
        } else {
            app.choices("Запись тренировки", new String[] {"Сохранить черновик и выйти", "Удалить черновик"},
                    index -> { if (index == 0) leave(current); else discard(current); });
        }
    }

    private void leave(Session current) {
        if (current.editing) {
            app.confirm("Выйти из редактора?", "Изменения в тренировке ещё не сохранены.",
                    "Выйти", current.back);
            return;
        }
        flush();
        app.hideKeyboard();
        app.keepScreenOn(false);
        current.back.run();
    }

    private void discard(Session current) {
        app.confirm("Удалить черновик?", "Введённые подходы будут удалены.", "Удалить", () -> {
            handler.removeCallbacks(savePending);
            pending = null;
            if (app.save(() -> store.saveDraft(current.live, null))) {
                if (current.live) RestTimer.cancel(app);
                app.keepScreenOn(false);
                current.back.run();
            }
        });
    }

    private void finish(Session current, boolean confirmed) {
        JSONArray performed = new JSONArray();
        int unchecked = 0;
        for (JSONObject exercise : rows(array(current.data, "exercises"))) {
            JSONArray sets = new JSONArray();
            for (JSONObject value : rows(array(exercise, "sets"))) {
                if (current.live && !value.optBoolean("done")) {
                    unchecked++;
                    continue;
                }
                if (value.optString("weight").trim().isEmpty() && value.optString("reps").trim().isEmpty()) continue;
                if (!validSet(value)) {
                    app.alert("Проверь подходы", catalog.name(exercise.optString("id"))
                            + ". Укажи вес от 0 до 1000 кг и число повторов от 1 до 300.");
                    return;
                }
                sets.put(json("weight", MainActivity.number(value.optString("weight")),
                        "reps", MainActivity.integer(value.optString("reps")), "done", true));
            }
            if (sets.length() > 0) {
                JSONObject saved = copy(exercise);
                set(saved, "sets", sets);
                performed.put(saved);
            }
        }
        JSONArray cardioPerformed = new JSONArray();
        double cardioMinutes = 0;
        for (JSONObject item : rows(array(current.data, "cardio"))) {
            CardioEntry entry = CardioEntry.of(item);
            if (current.live && !entry.done()) { unchecked++; continue; }
            cardioPerformed.put(entry.withDone(true).json());
            cardioMinutes += entry.minutes();
        }
        if (performed.length() == 0 && cardioPerformed.length() == 0) {
            app.message(current.live ? "Отметь выполненный подход или кардио." : "Запиши хотя бы один подход или кардио.");
            return;
        }
        if (unchecked > 0 && !confirmed) {
            app.confirm("Завершить тренировку?", "В историю попадут отмеченные подходы и кардио. Пропущено: " + unchecked + ".",
                    "Завершить", () -> finish(current, true));
            return;
        }
        String name = current.data.optString("name").trim();
        if (name.isEmpty()) {
            app.message("Введи название тренировки.");
            return;
        }
        String duration = current.data.optString("minutes");
        Integer manual = MainActivity.integer(duration);
        if (!current.live && !duration.trim().isEmpty() && (manual == null || manual < 0 || manual > 999)) {
            app.message("Укажи длительность от 0 до 999 минут.");
            return;
        }
        int minutes = current.live
                ? (int) Math.min(999, Math.max(0, (System.currentTimeMillis()
                    - current.data.optLong("startedAt", System.currentTimeMillis())) / 60_000))
                : manual == null ? 0 : manual;
        String id = current.data.optString("id");
        if (performed.length() == 0) minutes = (int) Math.ceil(cardioMinutes);
        JSONObject workout = json("id", id, "date", current.date().toString(), "name", name,
                "minutes", minutes, "savedAt", System.currentTimeMillis(),
                "comment", current.data.optString("comment").trim(), "exercises", performed, "cardio", cardioPerformed,
                "plannedDate", current.data.opt("plannedDate"), "cycleId", current.data.opt("cycleId"),
                "cyclePosition", current.data.opt("cyclePosition"));
        if (app.save(() -> store.finish(workout, current.live, current.editing))) {
            if (current.live) RestTimer.cancel(app);
            handler.removeCallbacks(savePending);
            pending = null;
            app.hideKeyboard();
            app.keepScreenOn(false);
            if (current.editing) current.back.run();
            else app.progress.workout(id, current.back, "Тренировка сохранена");
        }
    }

    private static boolean validSet(JSONObject value) {
        Double weight = MainActivity.number(value.optString("weight"));
        Integer reps = MainActivity.integer(value.optString("reps"));
        return weight != null && weight >= 0 && weight <= 1000 && reps != null && reps >= 1 && reps <= 300;
    }

    private void queue(Session value) {
        if (value.editing) return;
        pending = value;
        handler.removeCallbacks(savePending);
        handler.postDelayed(savePending, 330);
    }

    void flush() {
        handler.removeCallbacks(savePending);
        if (pending == null) return;
        Session value = pending;
        pending = null;
        persist(value);
    }

    private boolean persist(Session value) {
        return app.save(() -> store.saveDraft(value.live, value.data));
    }

    private static String weekLabel(LocalDate start) {
        LocalDate end = start.plusDays(6);
        String first = start.getMonth().equals(end.getMonth()) ? String.valueOf(start.getDayOfMonth())
                : MainActivity.date(start);
        return first + "–" + MainActivity.date(end);
    }

    private static String summary(JSONObject plan) {
        return (array(plan, "exercises").length() + array(plan, "cardio").length()) + " упр."
                + (plan.optInt("minutes") > 0 ? " · " + plan.optInt("minutes") + " мин" : "");
    }

    private static String targets(JSONObject planned) {
        String label = planned.optInt("sets", 3) + " × " + planned.optInt("reps", 8);
        if (planned.has("upperReps")) label += "–" + planned.optInt("upperReps");
        return planned.has("weight") ? label + " · " + MainActivity.decimal(planned.optDouble("weight")) + " кг" : label;
    }

    private record Session(boolean live, boolean editing, JSONObject data, Runnable back) {
        LocalDate date() { return LocalDate.parse(data.optString("date")); }
    }
}
