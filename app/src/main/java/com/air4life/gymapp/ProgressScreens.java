package com.air4life.gymapp;

import static com.air4life.gymapp.LocalStore.array;
import static com.air4life.gymapp.LocalStore.json;
import static com.air4life.gymapp.LocalStore.rows;
import static com.air4life.gymapp.LocalStore.set;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.widget.EditText;
import android.widget.LinearLayout;

import org.json.JSONObject;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

final class ProgressScreens {
    private record Metric(String id, String label, String unit, double min, double max) {}

    private static final List<Metric> METRICS = List.of(
            new Metric("weight", "Вес", "кг", 20, 600),
            new Metric("height", "Рост", "см", 50, 270),
            new Metric("waist", "Талия", "см", 15, 350),
            new Metric("chest", "Грудь", "см", 15, 350),
            new Metric("hips", "Бёдра", "см", 15, 350),
            new Metric("arm", "Плечо", "см", 10, 150),
            new Metric("thigh", "Бедро", "см", 10, 180)
    );
    private record Point(LocalDate date, double value) {}

    private final MainActivity app;
    private final Ui ui;
    private final LocalStore store;
    private boolean body;
    private Metric metric = METRICS.get(0);

    ProgressScreens(MainActivity app) {
        this.app = app;
        ui = app.ui;
        store = app.store;
    }

    void show() {
        app.keepScreenOn(false);
        LinearLayout screen = app.screen("", "Прогресс", null, true);
        LinearLayout options = ui.row();
        ui.weight(options, ui.chip("Тренировки", !body, () -> { body = false; show(); }), 1, 0);
        ui.weight(options, ui.chip("Тело", body, () -> { body = true; show(); }), 1, 5);
        ui.block(screen, options, 14);
        app.action(screen, "Сравнить недели", Ui.Style.OUTLINE, 10,
                () -> new WeeklyComparison(app).open(this::show));
        if (body) body(screen); else history(screen);
    }

    private void history(LinearLayout screen) {
        List<JSONObject> workouts = store.workouts();
        ui.block(screen, ui.heading("История тренировок"), 20);
        if (workouts.isEmpty()) {
            ui.block(screen, ui.note("Здесь появятся выполненные тренировки и результаты по упражнениям."), 7);
            app.action(screen, "Записать тренировку", Ui.Style.OUTLINE, 12, () -> app.selectTab(0));
            return;
        }
        app.action(screen, "Прогресс по упражнениям", Ui.Style.CARD, 9, this::chooseExercise);
        for (JSONObject workout : workouts) {
            ui.block(screen, ui.item(workout.optString("name"), MainActivity.dateYear(date(workout))
                    + " · " + setCount(workout) + " подх.", "›",
                    () -> workout(workout.optString("id"), this::show)), 8);
        }
    }

    private void chooseExercise() {
        LinkedHashSet<String> used = new LinkedHashSet<>();
        for (JSONObject workout : store.workouts()) {
            for (JSONObject exercise : rows(array(workout, "exercises"))) used.add(exercise.optString("id"));
        }
        List<String> ids = new ArrayList<>(used);
        app.choices("Прогресс по упражнению", ids.stream().map(app.catalog::name).toArray(String[]::new),
                index -> exerciseProgress(ids.get(index)));
    }

    private void exerciseProgress(String id) {
        LinearLayout screen = app.screen("Прогресс по упражнению", app.catalog.name(id), this::show, false);
        List<JSONObject> sessions = store.workouts();
        List<Point> points = new ArrayList<>();
        List<String> details = new ArrayList<>();
        for (JSONObject workout : sessions) {
            List<JSONObject> sets = new ArrayList<>();
            for (JSONObject exercise : rows(array(workout, "exercises"))) {
                if (id.equals(exercise.optString("id"))) sets.addAll(rows(array(exercise, "sets")));
            }
            if (sets.isEmpty()) continue;
            double best = sets.stream().mapToDouble(set -> set.optDouble("weight", 0)).max().orElse(0);
            points.add(new Point(date(workout), best));
            details.add(MainActivity.dateYear(date(workout)) + " · " + describeSets(sets));
        }
        LinearLayout chart = ui.card();
        chart.addView(ui.heading("Максимальный рабочий вес, кг"));
        Collections.reverse(points);
        addChart(chart, points, "кг");
        ui.block(screen, chart, 14);
        ui.block(screen, ui.heading("Подходы по датам"), 19);
        for (String row : details) ui.block(screen, ui.item(row, "", "", null), 6);
    }

    private void body(LinearLayout screen) {
        List<JSONObject> measurements = store.measurements();
        LinearLayout chart = ui.card();
        LinearLayout header = ui.row();
        ui.weight(header, ui.heading(metric.label()), 1, 0);
        header.addView(ui.button("Показатель  ▾", Ui.Style.QUIET, () ->
                app.choices("Показатель", METRICS.stream().map(Metric::label).toArray(String[]::new), index -> {
                    metric = METRICS.get(index);
                    show();
                })));
        chart.addView(header);
        List<Point> points = new ArrayList<>();
        for (JSONObject entry : measurements) {
            double value = entry.optDouble(metric.id());
            if (Double.isFinite(value)) points.add(new Point(date(entry), value));
        }
        if (points.isEmpty()) ui.block(chart, ui.note("Добавь замер, чтобы увидеть динамику."), 5);
        else {
            chart.addView(ui.title(MainActivity.decimal(points.get(0).value()) + " " + metric.unit()));
            Collections.reverse(points);
            addChart(chart, points, metric.unit());
        }
        ui.block(screen, chart, 13);
        LinearLayout metrics = ui.card();
        metrics.addView(ui.heading("Замеры"));
        for (Metric value : METRICS) {
            for (JSONObject entry : measurements) {
                if (!entry.has(value.id())) continue;
                String mostRecent = MainActivity.decimal(entry.optDouble(value.id())) + " " + value.unit();
                ui.block(metrics, ui.item(value.label(), "", mostRecent, () -> {
                    metric = value;
                    show();
                }), 4);
                break;
            }
        }
        if (measurements.isEmpty()) ui.block(metrics, ui.note("Вес, рост и обхваты."), 6);
        app.action(metrics, "Добавить замер", Ui.Style.PRIMARY, 12, () -> measurement(null, LocalDate.now()));
        if (!measurements.isEmpty()) app.action(metrics, "Анализ с ChatGPT", Ui.Style.OUTLINE, 9,
                () -> app.coach.analysis("body", "Анализ замеров", LocalDate.now(), null, this::show));
        ui.block(screen, metrics, 12);
        showAnalysis(screen, "body");
        if (!measurements.isEmpty()) ui.block(screen, ui.heading("История замеров"), 18);
        for (JSONObject entry : measurements) {
            ui.block(screen, ui.item(MainActivity.dateYear(date(entry)), describeMeasurement(entry), "›",
                    () -> measurement(entry, date(entry))), 7);
        }
    }

    private void measurement(JSONObject saved, LocalDate date) {
        JSONObject draft = saved == null ? json("id", LocalStore.newId()) : LocalStore.copy(saved);
        showMeasurement(draft, date, saved != null);
    }

    private void showMeasurement(JSONObject draft, LocalDate day, boolean existing) {
        LinearLayout screen = app.screen("", existing ? "Замер" : "Добавить замер", this::show, false);
        app.action(screen, MainActivity.dateYear(day) + "  ▾", Ui.Style.CARD, 12,
                () -> app.datePicker(day, true, selected -> showMeasurement(draft, selected, existing)));
        Map<Metric, EditText> fields = new LinkedHashMap<>();
        for (Metric metric : METRICS) {
            String label = metric.label() + ", " + metric.unit();
            ui.block(screen, ui.note(label), 10);
            EditText edit = ui.edit(draft.optString(metric.id()), label, MainActivity.DECIMAL, 7);
            ui.watch(edit, input -> set(draft, metric.id(), input));
            ui.block(screen, edit, 3);
            fields.put(metric, edit);
        }
        if (existing) app.action(screen, "Удалить замер", Ui.Style.QUIET, 10, () ->
                app.confirm("Удалить замер?", MainActivity.dateYear(day), "Удалить", () -> {
                    if (app.save(() -> store.deleteMeasurement(draft.optString("id")))) show();
                }));
        app.footer("Сохранить замер", () -> {
            JSONObject value = json("id", draft.optString("id"), "date", day.toString(),
                    "savedAt", System.currentTimeMillis());
            int count = 0;
            for (Map.Entry<Metric, EditText> field : fields.entrySet()) {
                String input = MainActivity.value(field.getValue());
                if (input.isEmpty()) continue;
                Metric metric = field.getKey();
                Double reading = MainActivity.number(input);
                if (reading == null || reading < metric.min() || reading > metric.max()) {
                    field.getValue().setError("От " + metric.min() + " до " + metric.max() + " " + metric.unit());
                    field.getValue().requestFocus();
                    return;
                }
                set(value, metric.id(), reading);
                count++;
            }
            if (count == 0) { app.message("Укажи хотя бы один замер."); return; }
            app.hideKeyboard();
            if (app.save(() -> store.saveMeasurement(value))) show();
        });
    }

    void workout(String id, Runnable back) { workout(id, back, ""); }

    void workout(String id, Runnable back, String status) {
        JSONObject workout = store.workout(id);
        if (workout == null) { back.run(); return; }
        LinearLayout screen = app.screen(status, workout.optString("name"), back, false);
        ui.block(screen, ui.note(MainActivity.dateYear(date(workout))), 3);
        LinearLayout totals = ui.row();
        ui.weight(totals, stat(workout.optInt("minutes") == 0 ? "—" : workout.optString("minutes"), "мин"), 1, 0);
        ui.weight(totals, stat(String.valueOf(setCount(workout)), "подходов"), 1, 6);
        ui.weight(totals, stat(String.valueOf(array(workout, "exercises").length() + array(workout, "cardio").length()), "упражнений"), 1, 6);
        ui.block(screen, totals, 17);
        EnergyModel.Workout energy = workoutEnergy(workout);
        String summary = energy.calories() == null ? "Добавь вес и длительность для оценки"
                : "≈ " + EnergyScreens.kcal(energy.calories()) + (energy.partial() ? " · неполная оценка" : "");
        ui.block(screen, ui.item("Активные калории", summary, "", null), 7);
        Runnable refresh = () -> workout(id, back);
        app.action(screen, "Анализ с ChatGPT", Ui.Style.OUTLINE, 13,
                () -> app.coach.analysis("workout:" + id, "Анализ тренировки", date(workout), workout, refresh));
        showAnalysis(screen, "workout:" + id);
        app.action(screen, "Повторить тренировку", Ui.Style.CARD, 8, () -> app.training.repeatWorkout(workout));
        ui.block(screen, ui.heading("Упражнения"), 17);
        for (JSONObject exercise : rows(array(workout, "exercises"))) {
            LinearLayout card = ui.card();
            card.addView(ui.heading(app.catalog.name(exercise.optString("id"))));
            if (exercise.has("replacedFrom")) ui.block(card,
                    ui.note("Вместо " + app.catalog.name(exercise.optString("replacedFrom"))), 3);
            ui.block(card, ui.note(describeSets(rows(array(exercise, "sets")))), 3);
            if (exercise.has("rir")) ui.block(card, ui.note("Повторений в запасе: " + exercise.optInt("rir")), 3);
            String comment = exercise.optString("comment");
            if (!comment.isEmpty()) ui.block(card, ui.note(comment), 3);
            ui.block(screen, card, 8);
        }
        for (JSONObject row : rows(array(workout, "cardio"))) {
            CardioEntry cardio = CardioEntry.of(row);
            ui.block(screen, ui.item(cardio.type().label, cardio.details(), "", null), 6);
        }
        if (!workout.optString("comment").isEmpty()) {
            ui.block(screen, ui.heading("Комментарий"), 16);
            ui.block(screen, ui.note(workout.optString("comment")), 4);
        }
        app.action(screen, "Редактировать запись", Ui.Style.CARD, 12,
                () -> app.training.editCompleted(workout, refresh));
        app.action(screen, "Удалить запись", Ui.Style.QUIET, 5, () ->
                app.confirm("Удалить тренировку?", workout.optString("name"), "Удалить", () -> {
                    if (app.save(() -> store.deleteWorkout(id))) back.run();
                }));
    }

    private EnergyModel.Workout workoutEnergy(JSONObject workout) {
        EnergyModel.Body body = EnergyModel.body(store.measurements(), store.energyProfile(), date(workout));
        return EnergyModel.workout(workout, body.weight());
    }

    private LinearLayout stat(String number, String label) {
        LinearLayout stat = ui.card();
        stat.setGravity(android.view.Gravity.CENTER);
        stat.setPadding(ui.dp(5), ui.dp(10), ui.dp(5), ui.dp(10));
        stat.addView(ui.heading(number));
        stat.addView(ui.note(label));
        return stat;
    }

    private void showAnalysis(LinearLayout screen, String key) {
        JSONObject analysis = store.analysis(key);
        if (analysis == null) return;
        LinearLayout card = ui.card();
        card.addView(ui.heading("Выводы ChatGPT"));
        ui.block(card, ui.note(analysis.optString("period")), 3);
        ui.block(card, ui.text(analysis.optString("result"), 16, Ui.TEXT, false), 8);
        ui.block(screen, card, 10);
    }

    String measurementContext(JSONObject entry) {
        return MainActivity.dateYear(date(entry)) + " — " + describeMeasurement(entry);
    }

    String workoutContext(JSONObject workout, boolean comments) {
        StringBuilder text = new StringBuilder(MainActivity.dateYear(date(workout)))
                .append(" — ").append(workout.optString("name")).append('\n');
        if (workout.optInt("minutes") > 0) text.append(workout.optInt("minutes")).append(" мин\n");
        for (JSONObject move : rows(array(workout, "exercises"))) {
            text.append(app.catalog.name(move.optString("id"))).append(": ")
                    .append(describeSets(rows(array(move, "sets"))));
            if (move.has("rir")) text.append("; повторений в запасе: ").append(move.optInt("rir"));
            if (comments && !move.optString("comment").isEmpty()) text.append("; заметка: ").append(move.optString("comment"));
            text.append('\n');
        }
        for (JSONObject row : rows(array(workout, "cardio"))) {
            CardioEntry cardio = CardioEntry.of(row);
            text.append(cardio.type().label).append(" · ").append(cardio.details()).append('\n');
        }
        EnergyModel.Workout energy = workoutEnergy(workout);
        if (energy.calories() != null) {
            text.append("Активные калории по оценке ").append(EnergyScreens.kcal(energy.calories()));
            if (energy.partial()) text.append(" · неполная оценка");
            text.append('\n');
        }
        if (comments && !workout.optString("comment").isEmpty()) text.append("Заметка: ").append(workout.optString("comment"));
        return text.toString().trim();
    }

    private static String describeMeasurement(JSONObject measurement) {
        List<String> readings = new ArrayList<>();
        for (Metric metric : METRICS) {
            if (measurement.has(metric.id())) readings.add(metric.label() + " "
                    + MainActivity.decimal(measurement.optDouble(metric.id())) + " " + metric.unit());
        }
        return String.join(" · ", readings);
    }

    private static int setCount(JSONObject workout) {
        int count = 0;
        for (JSONObject move : rows(array(workout, "exercises"))) count += array(move, "sets").length();
        return count;
    }

    private static String describeSets(List<JSONObject> sets) {
        List<String> labels = new ArrayList<>();
        for (JSONObject set : sets) {
            labels.add(MainActivity.decimal(set.optDouble("weight")) + " кг × " + set.optInt("reps"));
        }
        return String.join(" · ", labels);
    }

    static LocalDate date(JSONObject data) { return LocalDate.parse(data.optString("date")); }

    private void addChart(LinearLayout parent, List<Point> points, String unit) {
        List<Point> visible = points.subList(Math.max(0, points.size() - 12), points.size());
        Chart chart = new Chart(app, visible, unit);
        LinearLayout.LayoutParams placement = new LinearLayout.LayoutParams(-1, ui.dp(150));
        placement.topMargin = ui.dp(7);
        parent.addView(chart, placement);
    }

    private static final class Chart extends android.view.View {
        private static final DateTimeFormatter LABEL = DateTimeFormatter.ofPattern("d MMM", MainActivity.RU);
        private final List<Point> points;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final float scale;

        Chart(Context context, List<Point> points, String unit) {
            super(context);
            this.points = points;
            scale = context.getResources().getDisplayMetrics().density;
            Point last = points.get(points.size() - 1);
            setContentDescription("График. Последнее значение " + MainActivity.decimal(last.value()) + " "
                    + unit + ", " + MainActivity.date(last.date()));
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.save();
            canvas.scale(scale, scale);
            float left = 50, right = getWidth() / scale - 10;
            float top = 12, bottom = getHeight() / scale - 28;
            if (right <= left || bottom <= top) { canvas.restore(); return; }
            double low = points.stream().mapToDouble(Point::value).min().orElse(0);
            double high = points.stream().mapToDouble(Point::value).max().orElse(low);
            double pad = Math.max(0.5, (high - low) * 0.15);
            double min = Math.max(0, low - pad), max = high + pad;
            paint.setTextSize(11);
            paint.setStrokeWidth(1);
            for (int line = 0; line <= 2; line++) {
                float y = top + line * (bottom - top) / 2;
                paint.setColor(Ui.LINE);
                canvas.drawLine(left, y, right, y, paint);
                paint.setColor(Ui.MUTED);
                paint.setTextAlign(Paint.Align.RIGHT);
                canvas.drawText(MainActivity.decimal(max - line * (max - min) / 2), left - 6, y + 4, paint);
            }
            path.rewind();
            for (int i = 0; i < points.size(); i++) {
                Point point = points.get(i);
                float x = points.size() == 1 ? (left + right) / 2 : left + i * (right - left) / (points.size() - 1);
                float y = bottom - (float) ((point.value() - min) / (max - min) * (bottom - top));
                if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
                paint.setColor(Ui.LIME);
                canvas.drawCircle(x, y, 3.5f, paint);
                if (i == 0 || i == points.size() - 1) {
                    paint.setColor(Ui.MUTED);
                    paint.setTextAlign(points.size() == 1 ? Paint.Align.CENTER
                            : i == 0 ? Paint.Align.LEFT : Paint.Align.RIGHT);
                    canvas.drawText(LABEL.format(point.date()), x, bottom + 18, paint);
                }
            }
            paint.setColor(Ui.LIME);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.5f);
            canvas.drawPath(path, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.restore();
        }
    }
}
