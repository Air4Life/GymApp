package com.air4life.gymapp;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

final class EnergyScreens {
    private static final int SPENT = 0xFF83C8FF;
    private static final int EXERCISE = 0xFF3866C5;
    private final MainActivity app;
    private final Ui ui;
    private final LocalStore store;

    EnergyScreens(MainActivity app) { this.app = app; ui = app.ui; store = app.store; }

    void show(LocalDate date, Runnable back) {
        LinearLayout screen = app.screen("", "Энергобаланс", back, false);
        selector(screen, date, back);
        List<JSONObject> measurements = store.measurements();
        List<JSONObject> workouts = store.workouts();
        List<NutritionEntry> foods = store.nutrition();
        JSONObject profile = store.energyProfile();
        List<EnergyModel.Day> week = new ArrayList<>();
        for (int i = 6; i >= 0; i--) week.add(EnergyModel.day(workouts, foods, measurements, profile, date.minusDays(i)));
        EnergyModel.Day day = week.get(6);

        double scale = Math.max(value(day.intake()), value(day.expenditure()));
        LinearLayout comparison = ui.card();
        comparison.addView(ui.heading("Калории за день"));
        chartRow(comparison, "Получено по дневнику", day.intake(), scale, Ui.LIME, 0);
        chartRow(comparison, "Расход за полный день", day.expenditure(), scale, SPENT, value(day.exercise()));
        if (day.exercise() != null && day.exercise() > 0 && day.expenditure() != null) {
            ui.block(comparison, ui.note("Тёмно-синий участок — записанные тренировки."), 5);
        }
        if (day.intake() != null && day.expenditure() != null) {
            double difference = day.intake() - day.expenditure();
            ui.block(comparison, ui.text("Разница по записям " + signed(difference), 18, Ui.TEXT, true), 11);
        }
        if (day.intake() == null) ui.block(comparison, ui.note("За день пока нет продуктов с указанной калорийностью."), 5);
        if (day.uncountedFood() > 0) ui.block(comparison,
                ui.note(app.getString(R.string.uncounted_entries, day.uncountedFood())), 5);
        ui.block(screen, comparison, 12);

        LinearLayout detail = ui.card();
        detail.addView(ui.heading("Из чего складывается расход"));
        ui.block(detail, ui.item("Обычная активность", "", kcal(day.baseline()), null), 4);
        ui.block(detail, ui.item("Записанные тренировки", "", day.workoutCount() == 0 ? "—" : kcal(day.exercise()), null), 4);
        if (day.uncountedWorkouts() > 0) {
            ui.block(detail, ui.note("Оценка тренировок неполная. Проверь вес и длительность записей."), 4);
        }
        ui.block(detail, ui.note("Расход — ориентир. По дневнику питания видны только внесённые продукты."), 7);
        app.action(detail, profile == null ? "Заполнить профиль" : "Настроить профиль", Ui.Style.OUTLINE, 7,
                () -> profile(date, () -> show(date, back)));
        if (day.baseline() == null) ui.block(detail,
                ui.note("Для оценки нужны пол, дата рождения, рост и вес. Расчёт рассчитан на взрослых."), 4);
        ui.block(screen, detail, 9);
        week(screen, week, date, back);
    }

    private void selector(LinearLayout screen, LocalDate date, Runnable back) {
        LinearLayout row = ui.row();
        TextView prev = ui.button("‹", Ui.Style.CARD, () -> show(date.minusDays(1), back));
        prev.setContentDescription("Предыдущий день");
        row.addView(prev, new LinearLayout.LayoutParams(ui.dp(48), -2));
        ui.weight(row, ui.button(MainActivity.dateYear(date), Ui.Style.CARD,
                () -> app.datePicker(date, true, picked -> show(picked, back))), 1, 6);
        if (date.isBefore(LocalDate.now())) {
            TextView next = ui.button("›", Ui.Style.CARD, () -> show(date.plusDays(1), back));
            next.setContentDescription("Следующий день");
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ui.dp(48), -2);
            params.leftMargin = ui.dp(6);
            row.addView(next, params);
        }
        ui.block(screen, row, 11);
    }

    private void chartRow(LinearLayout panel, String label, Double amount, double max, int color, double exercise) {
        LinearLayout line = ui.row();
        ui.weight(line, ui.note(label), 1, 0);
        line.addView(ui.text(kcal(amount), 17, color, true));
        ui.block(panel, line, 9);
        Bar bar = new Bar(amount, max, color, exercise);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, ui.dp(12));
        params.topMargin = ui.dp(5);
        panel.addView(bar, params);
    }

    private void week(LinearLayout screen, List<EnergyModel.Day> week, LocalDate selected, Runnable back) {
        double max = 0;
        for (EnergyModel.Day day : week) max = Math.max(max, Math.max(value(day.intake()), value(day.expenditure())));
        LinearLayout card = ui.card();
        card.addView(ui.heading("Последние 7 дней"));
        ui.block(card, ui.note("Зелёный — записанная еда. Голубой — оценка расхода."), 4);
        for (EnergyModel.Day day : week) {
            LinearLayout bars = ui.column();
            bars.addView(new Bar(day.intake(), max, Ui.LIME, 0), new LinearLayout.LayoutParams(-1, ui.dp(7)));
            LinearLayout.LayoutParams lower = new LinearLayout.LayoutParams(-1, ui.dp(7));
            lower.topMargin = ui.dp(4);
            bars.addView(new Bar(day.expenditure(), max, SPENT, value(day.exercise())), lower);
            LinearLayout row = ui.row();
            TextView label = ui.text(MainActivity.date(day.date()), 14,
                    selected.equals(day.date()) ? Ui.LIME : Ui.TEXT, true);
            row.addView(label, new LinearLayout.LayoutParams(ui.dp(93), -2));
            ui.weight(row, bars, 1, 6);
            row.setMinimumHeight(ui.dp(46));
            row.setContentDescription(MainActivity.date(day.date()) + ". Получено " + kcal(day.intake())
                    + ". Расход " + kcal(day.expenditure()));
            ui.ripple(row, Ui.SURFACE, 0, 10);
            row.setOnClickListener(v -> show(day.date(), back));
            ui.block(card, row, 2);
        }
        ui.block(screen, card, 12);
    }

    private void profile(LocalDate date, Runnable back) {
        JSONObject old = store.energyProfile();
        JSONObject saved = old == null ? new JSONObject() : old;
        LinearLayout screen = app.screen("", "Профиль для расчёта", back, false);
        String[] sex = {saved.optString("sex")};
        TextView sexButton = ui.button(sexLabel(sex[0]), Ui.Style.CARD, () -> {});
        ui.block(screen, ui.note("Пол для расчёта"), 12);
        ui.block(screen, sexButton, 3);
        sexButton.setOnClickListener(v -> app.choices("Пол для расчёта", new String[] {"Мужской", "Женский"}, index -> {
            sex[0] = index == 0 ? "male" : "female";
            sexButton.setText(sexLabel(sex[0]));
        }));
        LocalDate[] birth = {saved.has("birthDate") ? LocalDate.parse(saved.optString("birthDate")) : null};
        TextView birthButton = ui.button(birth[0] == null ? "Указать дату рождения" : MainActivity.dateYear(birth[0]),
                Ui.Style.CARD, () -> {});
        ui.block(screen, birthButton, 11);
        birthButton.setOnClickListener(v -> app.datePicker(birth[0] == null ? LocalDate.now().minusYears(30) : birth[0],
                true, picked -> {
                    birth[0] = picked;
                    birthButton.setText(MainActivity.dateYear(picked));
                }));
        int[] activity = {Math.max(0, Math.min(EnergyModel.ACTIVITY.length - 1, saved.optInt("activity")))};
        TextView activityButton = ui.button(EnergyModel.ACTIVITY[activity[0]], Ui.Style.CARD, () -> {});
        ui.block(screen, ui.note("Активность вне тренировок"), 10);
        ui.block(screen, activityButton, 3);
        activityButton.setOnClickListener(v -> app.choices("Активность вне тренировок", EnergyModel.ACTIVITY, index -> {
            activity[0] = index;
            activityButton.setText(EnergyModel.ACTIVITY[index]);
        }));
        EditText weight = field(screen, "Вес, кг", saved.optString("weight"));
        EditText height = field(screen, "Рост, см", saved.optString("height"));
        ui.block(screen, ui.note("Вес и рост из профиля используются, если на выбранную дату нет замеров."), 5);
        app.footer("Сохранить профиль", () -> {
            if (sex[0].isEmpty() || birth[0] == null) { app.message("Укажи пол и дату рождения."); return; }
            if (birth[0].plusYears(18).isAfter(LocalDate.now())) {
                app.message("Эта формула предназначена для людей от 18 лет.");
                return;
            }
            String kg = MainActivity.value(weight);
            String cm = MainActivity.value(height);
            Double w = MainActivity.number(kg);
            Double h = MainActivity.number(cm);
            if (!kg.isEmpty() && (w == null || w < 20 || w > 500)) { weight.setError("Укажи вес в кг"); return; }
            if (!cm.isEmpty() && (h == null || h < 70 || h > 260)) { height.setError("Укажи рост в см"); return; }
            JSONObject profile = LocalStore.json("sex", sex[0], "birthDate", birth[0].toString(),
                    "activity", activity[0], "weight", w, "height", h);
            app.hideKeyboard();
            if (app.save(() -> store.saveEnergyProfile(profile))) back.run();
        });
    }

    private EditText field(LinearLayout screen, String label, String initial) {
        ui.block(screen, ui.note(label), 9);
        EditText view = ui.edit(initial, label, MainActivity.DECIMAL, 7);
        ui.block(screen, view, 3);
        return view;
    }

    private static String sexLabel(String sex) {
        return sex.equals("male") ? "Мужской" : sex.equals("female") ? "Женский" : "Выбрать пол";
    }

    static String kcal(Double amount) { return amount == null ? "—" : Math.round(amount) + " ккал"; }

    private static String signed(double amount) {
        long value = Math.round(amount);
        return (value > 0 ? "+" : "") + value + " ккал";
    }

    private static double value(Double amount) { return amount == null ? 0 : amount; }

    private final class Bar extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Double amount;
        private final double max;
        private final int color;
        private final double exercise;

        Bar(Double amount, double max, int color, double exercise) {
            super(app);
            this.amount = amount;
            this.max = Math.max(1, max);
            this.color = color;
            this.exercise = exercise;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas canvas) {
            float h = getHeight();
            paint.setColor(Ui.RAISED);
            canvas.drawRoundRect(0, 0, getWidth(), h, h / 2, h / 2, paint);
            if (amount == null || amount <= 0) return;
            float width = (float) (getWidth() * amount / max);
            paint.setColor(color);
            canvas.drawRoundRect(0, 0, width, h, h / 2, h / 2, paint);
            if (exercise > 0) {
                float start = Math.max(0, width - (float) (getWidth() * exercise / max));
                paint.setColor(EXERCISE);
                canvas.drawRoundRect(start, 0, width, h, h / 2, h / 2, paint);
            }
        }
    }
}
