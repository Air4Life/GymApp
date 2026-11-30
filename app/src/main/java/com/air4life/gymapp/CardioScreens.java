package com.air4life.gymapp;

import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.function.Consumer;

final class CardioScreens {
    static final String[] EFFORT = {"Легко", "Умеренно", "Интенсивно"};

    private final MainActivity app;
    private final Ui ui;

    CardioScreens(MainActivity app) { this.app = app; ui = app.ui; }

    void block(LinearLayout screen, JSONObject parent, boolean live, Runnable keep, Runnable back) {
        JSONArray cardio = LocalStore.array(parent, "cardio");
        if (cardio.length() > 0) ui.block(screen, ui.heading("Кардио"), 14);
        for (int i = 0; i < cardio.length(); i++) {
            int position = i;
            CardioEntry entry = CardioEntry.of(cardio.optJSONObject(i));
            LinearLayout card = ui.card();
            card.addView(ui.item(entry.type().label, entry.details(), "›", () -> edit(entry, updated -> {
                writeAt(cardio, position, updated);
                keep.run();
                back.run();
            }, () -> {
                cardio.remove(position);
                keep.run();
                back.run();
            }, back)));
            if (live) {
                CheckBox complete = new CheckBox(app);
                complete.setText("Кардио выполнено");
                complete.setTextColor(Ui.TEXT);
                complete.setMinHeight(ui.dp(44));
                complete.setChecked(entry.done());
                complete.setOnCheckedChangeListener((view, checked) -> {
                    writeAt(cardio, position, entry.withDone(checked));
                    keep.run();
                });
                ui.block(card, complete, 2);
            }
            ui.block(screen, card, 6);
        }
        app.action(screen, "Добавить кардио", Ui.Style.CARD, 8, () -> choose(entry -> {
            cardio.put(entry.json());
            LocalStore.set(parent, "cardio", cardio);
            keep.run();
            back.run();
        }, back));
    }

    private static void writeAt(JSONArray rows, int index, CardioEntry entry) {
        try { rows.put(index, entry.json()); }
        catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); }
    }

    private void choose(Consumer<CardioEntry> save, Runnable back) {
        CardioEntry.Type[] types = CardioEntry.Type.values();
        String[] labels = new String[types.length];
        for (int i = 0; i < types.length; i++) labels[i] = types[i].label;
        app.choices("Добавить кардио", labels, selected -> {
            CardioEntry.Type type = types[selected];
            edit(new CardioEntry(type, 15, type == CardioEntry.Type.TREADMILL_RUN ? 8 : 5, 0, 1, false),
                    save, null, back);
        });
    }

    private void edit(CardioEntry entry, Consumer<CardioEntry> save, Runnable remove, Runnable back) {
        LinearLayout screen = app.screen("Кардио", entry.type().label, back, false);
        EditText minutes = field(screen, "Время, мин", entry.minutes(), MainActivity.DECIMAL);
        EditText speed = null;
        EditText incline = null;
        if (entry.type().treadmill()) {
            speed = field(screen, "Скорость, км/ч", entry.speed(), MainActivity.DECIMAL);
            incline = field(screen, "Наклон, %", entry.incline(),
                    MainActivity.DECIMAL | android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);
        }
        int[] effort = {entry.clampedEffort()};
        ui.block(screen, ui.note(entry.type().treadmill() ? "Интенсивность для оценки вне диапазона формулы"
                : "Интенсивность"), 10);
        TextView level = ui.button(app.getString(R.string.dropdown, EFFORT[effort[0]]), Ui.Style.CARD, () -> {});
        ui.block(screen, level, 3);
        level.setOnClickListener(view -> app.choices("Интенсивность", EFFORT, selection -> {
            effort[0] = selection;
            level.setText(app.getString(R.string.dropdown, EFFORT[selection]));
        }));
        if (remove != null) app.action(screen, "Удалить кардио", Ui.Style.QUIET, 12, () ->
                app.confirm("Удалить кардио?", entry.type().label, "Удалить", remove));
        EditText speedField = speed;
        EditText inclineField = incline;
        app.footer("Сохранить кардио", () -> {
            Double duration = MainActivity.number(MainActivity.value(minutes));
            if (duration == null || duration <= 0 || duration > 600) { minutes.setError("Введи время от 0 до 600 мин"); return; }
            double speedValue = 0;
            double inclineValue = 0;
            if (speedField != null) {
                Double value = MainActivity.number(MainActivity.value(speedField));
                Double grade = MainActivity.number(MainActivity.value(inclineField));
                if (value == null || value <= 0 || value > 35) { speedField.setError("Скорость больше 0 и до 35 км/ч"); return; }
                if (grade == null || grade < -10 || grade > 40) { inclineField.setError("Наклон от −10 до 40%"); return; }
                speedValue = value;
                inclineValue = grade;
            }
            app.hideKeyboard();
            save.accept(new CardioEntry(entry.type(), duration, speedValue, inclineValue, effort[0], entry.done()));
        });
    }

    private EditText field(LinearLayout screen, String label, double value, int input) {
        ui.block(screen, ui.note(label), 10);
        EditText field = ui.edit(MainActivity.decimal(value), label, input, 8);
        ui.block(screen, field, 3);
        return field;
    }
}
