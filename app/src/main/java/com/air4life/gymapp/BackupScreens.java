package com.air4life.gymapp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;

import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.LocalDate;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

final class BackupScreens {
    static final int EXPORT = 4101;
    static final int IMPORT = 4102;

    private final MainActivity app;
    private final Ui ui;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private boolean closed;

    BackupScreens(MainActivity app) { this.app = app; ui = app.ui; }

    void show() {
        LinearLayout screen = app.screen("", "Резервная копия", app.training::today, false);
        ui.block(screen, ui.note("Сохрани планы, тренировки, замеры, питание, добавки, свои упражнения,"
                + " шаблоны и тренажёры одним файлом. При экспорте можно защитить копию паролем."), 10);
        app.action(screen, "Экспортировать копию", Ui.Style.PRIMARY, 15, () -> {
            Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                    .putExtra(Intent.EXTRA_TITLE, "GymApp-" + LocalDate.now() + ".json");
            launch(create, EXPORT);
        });
        app.action(screen, "Восстановить из файла", Ui.Style.OUTLINE, 8, () -> launch(
                new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("*/*"), IMPORT));
        ui.block(screen, ui.note("Храни пароль отдельно от копии. Восстановление заменяет данные дневника."), 12);
    }

    private void launch(Intent request, int code) {
        try {
            app.startActivityForResult(request, code);
        } catch (android.content.ActivityNotFoundException absent) {
            app.alert("Файлы недоступны", "Для выбора файла нужен системный проводник Android.");
        }
    }

    void onFile(int requestCode, int result, Intent data) {
        if (result != Activity.RESULT_OK || data == null || data.getData() == null) return;
        Uri file = data.getData();
        show();
        if (requestCode == EXPORT) {
            password("Защитить копию", true, secret -> {
                app.training.flush();
                JSONObject journal = app.store.snapshot();
                LocalStore.set(journal, "archivedCatalog", app.catalog.catalogForBackup());
                background("Сохраняем копию…", () -> {
                    byte[] bytes = JournalBackup.encode(journal, secret);
                    try (OutputStream output = app.getContentResolver().openOutputStream(file, "wt")) {
                        if (output == null) throw new IOException("Не удалось открыть файл для записи.");
                        output.write(bytes);
                    }
                    return true;
                }, saved -> app.message("Копия сохранена"));
            });
        } else {
            background("Читаем копию…", () -> {
                try (InputStream input = app.getContentResolver().openInputStream(file)) {
                    if (input == null) throw new IOException("Не удалось открыть файл.");
                    return JournalBackup.read(input);
                }
            }, archive -> {
                if (archive.optBoolean("encrypted")) password("Пароль от копии", false, value -> restore(archive, value));
                else restore(archive, new char[0]);
            });
        }
    }

    private void restore(JSONObject archive, char[] secret) {
        background("Проверяем копию…", () -> JournalBackup.decode(archive, secret), journal ->
                app.confirm("Восстановить дневник?", count(journal, "workouts") + " трен. · "
                        + count(journal, "nutrition") + " записей питания и приёма. Текущий дневник будет заменён.",
                        "Восстановить", () -> {
                            app.training.flush();
                            if (app.save(() -> app.store.restore(journal))) {
                                RestTimer.cancel(app);
                                app.catalog.reloadPrivateEntries();
                                app.selectTab(0);
                                app.message("Дневник восстановлен");
                            }
                        }));
    }

    private static int count(JSONObject row, String section) {
        JSONObject values = row.optJSONObject(section);
        return values == null ? 0 : values.length();
    }

    private void password(String title, boolean optional, Consumer<char[]> result) {
        LinearLayout layout = ui.column();
        layout.setPadding(ui.dp(20), ui.dp(10), ui.dp(20), 0);
        EditText entry = ui.edit("", optional ? "Пароль (по желанию)" : "Пароль",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, 256);
        entry.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        layout.addView(entry);
        new AlertDialog.Builder(app).setTitle(title).setView(layout).setNegativeButton("Отмена", null)
                .setPositiveButton(optional ? "Сохранить файл" : "Открыть", (dialog, which) -> {
                    char[] value = new char[entry.length()];
                    entry.getText().getChars(0, value.length, value, 0);
                    entry.getText().clear();
                    result.accept(value);
                }).show();
    }

    @FunctionalInterface private interface Operation<T> { T run() throws IOException; }

    private <T> void background(String status, Operation<T> action, Consumer<T> result) {
        AlertDialog busy = new AlertDialog.Builder(app).setMessage(status).setCancelable(false).show();
        worker.execute(() -> {
            try {
                T value = action.run();
                app.runOnUiThread(() -> {
                    if (closed) return;
                    busy.dismiss();
                    result.accept(value);
                });
            } catch (IOException | SecurityException error) {
                app.runOnUiThread(() -> {
                    if (closed) return;
                    busy.dismiss();
                    app.alert("Не удалось обработать копию", error instanceof IOException
                            ? error.getMessage() : "Проверь доступ к выбранному файлу.");
                });
            }
        });
    }

    void close() {
        closed = true;
        worker.shutdownNow();
    }
}
