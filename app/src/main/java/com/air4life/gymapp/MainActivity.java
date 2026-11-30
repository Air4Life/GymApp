package com.air4life.gymapp;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
    static final Locale RU = Locale.forLanguageTag("ru");
    static final int NUMBER = InputType.TYPE_CLASS_NUMBER;
    static final int DECIMAL = NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL;
    static final int WORDS = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
    static final int NOTES = WORDS | InputType.TYPE_TEXT_FLAG_MULTI_LINE;
    static final String[] TABS = {"Сегодня", "План", "Прогресс", "Питание", "Тренер"};

    Ui ui;
    LocalStore store;
    ExerciseCatalog catalog;
    TrainingScreens training;
    ProgressScreens progress;
    CoachScreens coach;
    NutritionScreens nutrition;
    BackupScreens backup;
    GymScreens gym;
    EnergyScreens energy;
    LinearLayout content;
    private LinearLayout root;
    private ScrollView scroll;
    private Runnable back;
    private int tab;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setNavigationBarContrastEnforced(false);
        ui = new Ui(this);
        try {
            store = new LocalStore(this);
            catalog = new ExerciseCatalog(this, store);
        } catch (IOException e) {
            LinearLayout failure = ui.card();
            failure.addView(ui.heading("Не удалось открыть GymApp"));
            failure.addView(ui.note(e.getMessage()));
            setContentView(failure);
            return;
        }
        training = new TrainingScreens(this);
        progress = new ProgressScreens(this);
        nutrition = new NutritionScreens(this);
        nutrition.restoreNavigation(saved);
        coach = new CoachScreens(this);
        backup = new BackupScreens(this);
        gym = new GymScreens(this);
        energy = new EnergyScreens(this);
        selectTab(saved == null ? 0 : saved.getInt("tab", 0));
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putInt("tab", tab);
        if (nutrition != null) nutrition.saveNavigation(out);
        super.onSaveInstanceState(out);
    }

    @Override protected void onStart() {
        super.onStart();
        if (catalog != null) catalog.start();
    }

    @Override protected void onStop() {
        if (catalog != null) catalog.stop();
        if (training != null) training.flush();
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (coach != null) coach.close();
        if (nutrition != null) nutrition.close();
        if (backup != null) backup.close();
        if (catalog != null) catalog.close();
        if (training != null) training.flush();
        super.onDestroy();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (backup != null && (requestCode == BackupScreens.EXPORT || requestCode == BackupScreens.IMPORT)) {
            backup.onFile(requestCode, resultCode, data);
        } else if (nutrition != null && requestCode == NutritionScreens.BARCODE) {
            nutrition.scanResult(resultCode, data);
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(requestCode, permissions, grants);
        if (requestCode == RestTimer.PERMISSION && grants.length > 0
                && grants[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) RestTimer.sync(this);
    }

    void selectTab(int index) {
        tab = index;
        switch (index) {
            case 0 -> training.today();
            case 1 -> training.plan();
            case 2 -> progress.show();
            case 3 -> nutrition.show();
            case 4 -> coach.show();
            default -> throw new IllegalArgumentException("tab");
        }
    }

    @Override public void onBackPressed() {
        if (back != null) back.run();
        else if (tab != 0 && training != null) selectTab(0);
        else super.onBackPressed();
    }

    LinearLayout screen(String bar, String title, Runnable onBack, boolean navigation) {
        if (catalog != null) catalog.observeChanges(() -> {});
        back = onBack;
        root = ui.column();
        root.setBackgroundColor(Ui.BACKGROUND);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            int keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom;
            view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, keyboard));
            return WindowInsets.CONSUMED;
        });

        if (!bar.isEmpty() || onBack != null) {
            LinearLayout header = ui.row();
            header.setPadding(ui.dp(14), 0, ui.dp(14), 0);
            if (onBack != null) {
                TextView arrow = ui.button("‹", Ui.Style.QUIET, onBack);
                arrow.setTextSize(29);
                arrow.setContentDescription("Назад");
                header.addView(arrow, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
            }
            if (!bar.isEmpty()) {
                TextView label = ui.text(bar, 20, Ui.TEXT, true);
                label.setPadding(ui.dp(6), 0, 0, 0);
                header.addView(label, new LinearLayout.LayoutParams(-1, ui.dp(48)));
                label.setGravity(Gravity.CENTER_VERTICAL);
            }
            root.addView(header);
        }

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        content = ui.column();
        content.setFocusableInTouchMode(true);
        content.setPadding(ui.dp(18), ui.dp(12), ui.dp(18), ui.dp(20));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        if (!title.isEmpty()) content.addView(ui.title(title));

        if (navigation) {
            LinearLayout nav = ui.row();
            nav.setBackgroundColor(Ui.SURFACE);
            nav.setPadding(ui.dp(8), ui.dp(5), ui.dp(8), ui.dp(4));
            for (int i = 0; i < TABS.length; i++) {
                int target = i;
                ui.weight(nav, ui.tab(i, TABS[i], i == tab, () -> selectTab(target)), 1, i == 0 ? 0 : 3);
            }
            root.addView(nav);
        }

        setContentView(root);
        root.requestApplyInsets();
        content.requestFocus();
        return content;
    }

    LinearLayout currentScreen() { return content; }

    void footer(String label, Runnable action) {
        LinearLayout footer = ui.column();
        footer.setBackgroundColor(Ui.BACKGROUND);
        footer.setPadding(ui.dp(18), ui.dp(6), ui.dp(18), ui.dp(9));
        footer.addView(ui.button(label, Ui.Style.PRIMARY, action));
        root.addView(footer);
    }

    void action(LinearLayout parent, String label, Ui.Style style, int top, Runnable action) {
        ui.block(parent, ui.button(label, style, action), top);
    }

    void message(String text) {
        if (!isFinishing() && !isDestroyed()) Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    void alert(String title, String body) {
        if (isFinishing() || isDestroyed()) return;
        new AlertDialog.Builder(this).setTitle(title).setMessage(body)
                .setPositiveButton("ОК", null).show();
    }

    void confirm(String title, String body, String action, Runnable callback) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(body)
                .setNegativeButton("Отмена", null)
                .setPositiveButton(action, (d, which) -> callback.run()).show();
    }

    void datePicker(LocalDate initial, boolean past, Consumer<LocalDate> result) {
        DatePickerDialog dialog = new DatePickerDialog(this, (view, year, month, day) ->
                result.accept(LocalDate.of(year, month + 1, day)),
                initial.getYear(), initial.getMonthValue() - 1, initial.getDayOfMonth());
        if (past) dialog.getDatePicker().setMaxDate(System.currentTimeMillis());
        dialog.show();
    }

    void choices(String title, String[] options, java.util.function.IntConsumer result) {
        new AlertDialog.Builder(this).setTitle(title)
                .setItems(options, (dialog, index) -> result.accept(index))
                .setNegativeButton("Отмена", null).show();
    }

    void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus != null) {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(focus.getWindowToken(), 0);
            focus.clearFocus();
        }
    }

    void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
        } catch (android.content.ActivityNotFoundException e) {
            alert("Браузер недоступен", "Установи браузер и попробуй ещё раз.");
        }
    }

    static String date(LocalDate date) {
        return date.format(DateTimeFormatter.ofPattern("d MMMM", RU));
    }

    static String dateYear(LocalDate date) {
        return date.format(DateTimeFormatter.ofPattern("d MMMM yyyy", RU));
    }

    static String capitalize(String value) {
        return value.isEmpty() ? value : value.substring(0, 1).toUpperCase(RU) + value.substring(1);
    }

    static String decimal(double value) {
        java.text.DecimalFormat format = new java.text.DecimalFormat("0.##",
                java.text.DecimalFormatSymbols.getInstance(RU));
        return format.format(value);
    }

    static Double number(String input) {
        try {
            double value = Double.parseDouble(input.trim().replace(',', '.'));
            return Double.isFinite(value) ? value : null;
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    static Integer integer(String input) {
        try {
            return Integer.valueOf(input.trim());
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    static String value(EditText field) { return field.getText().toString().trim(); }

    void keepScreenOn(boolean active) {
        if (active) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @FunctionalInterface interface Save { void run() throws IOException; }

    boolean save(Save action) {
        try {
            action.run();
            return true;
        } catch (IOException e) {
            alert("Не удалось сохранить", "Проверь свободное место и попробуй ещё раз.");
            return false;
        }
    }
}
