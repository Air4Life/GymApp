package com.air4life.gymapp;

import android.widget.EditText;
import android.widget.LinearLayout;

final class GymScreens {
    private final MainActivity app;
    private final Ui ui;
    private final LocalStore store;

    GymScreens(MainActivity app) { this.app = app; ui = app.ui; store = app.store; }

    void show() {
        LinearLayout screen = app.screen("", "Мой зал", app.training::today, false);
        app.action(screen, "Добавить тренажёр", Ui.Style.PRIMARY, 13, () -> edit(null));
        for (MachineProfile machine : store.machines()) {
            String count = store.linkedExercises(machine.id()).size() + " упр.";
            ui.block(screen, ui.item(machine.name(), machine.settings(), count, () -> detail(machine.id())), 8);
        }
    }

    void detail(String id) {
        MachineProfile machine = store.machine(id);
        if (machine == null) { show(); return; }
        LinearLayout screen = app.screen("Мой зал", machine.name(), this::show, false);
        if (!machine.settings().isEmpty()) ui.block(screen, ui.note(machine.settings()), 7);
        app.action(screen, "Редактировать настройки", Ui.Style.CARD, 12, () -> edit(machine));
        app.action(screen, "Привязать упражнение", Ui.Style.OUTLINE, 8, () -> app.training.pickExercise(exercise -> {
            Runnable link = () -> {
                if (app.save(() -> store.linkMachine(exercise.id(), machine.id()))) detail(id);
            };
            MachineProfile current = store.machineFor(exercise.id());
            if (current != null && !current.id().equals(id)) {
                app.confirm("Сменить тренажёр?", exercise.name() + " сейчас связано с " + current.name() + ".",
                        "Сменить", link);
            } else link.run();
        }, () -> detail(id)));
        ui.block(screen, ui.heading("Упражнения"), 17);
        for (String exercise : store.linkedExercises(id)) {
            String name = app.catalog.name(exercise);
            ui.block(screen, ui.item(name, "Связано с тренажёром", "›", () ->
                    app.confirm("Убрать связь?", name, "Убрать", () -> {
                        if (app.save(() -> store.linkMachine(exercise, null))) detail(id);
                    })), 6);
        }
        app.action(screen, "Удалить тренажёр", Ui.Style.QUIET, 8, () ->
                app.confirm("Удалить тренажёр?", "Настройки и связи тренажёра будут удалены.",
                        "Удалить", () -> { if (app.save(() -> store.deleteMachine(id))) show(); }));
    }

    private void edit(MachineProfile existing) {
        boolean adding = existing == null;
        LinearLayout screen = app.screen("", adding ? "Добавить тренажёр" : "Настройки тренажёра",
                adding ? this::show : () -> detail(existing.id()), false);
        EditText name = field(screen, "Название тренажёра", adding ? "" : existing.name(), MainActivity.WORDS, 90);
        EditText seat = field(screen, "Сиденье", adding ? "" : existing.seat(), MainActivity.WORDS, 60);
        EditText stops = field(screen, "Упоры", adding ? "" : existing.stops(), MainActivity.WORDS, 60);
        EditText note = field(screen, "Другие настройки", adding ? "" : existing.note(), MainActivity.NOTES, 400);
        app.footer("Сохранить тренажёр", () -> {
            String title = MainActivity.value(name);
            if (title.isEmpty()) { name.setError("Введи название тренажёра"); return; }
            MachineProfile machine = new MachineProfile(adding ? LocalStore.newId() : existing.id(),
                    title, MainActivity.value(seat), MainActivity.value(stops), MainActivity.value(note));
            app.hideKeyboard();
            if (app.save(() -> store.saveMachine(machine))) detail(machine.id());
        });
    }

    private EditText field(LinearLayout screen, String label, String initial, int input, int limit) {
        ui.block(screen, ui.note(label), 10);
        EditText field = ui.edit(initial, label, input, limit);
        ui.block(screen, field, 3);
        return field;
    }
}
