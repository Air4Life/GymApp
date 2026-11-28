package com.air4life.gymapp;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.Consumer;

final class Ui {
    static final int BACKGROUND = Color.rgb(16, 19, 24);
    static final int SURFACE = Color.rgb(27, 32, 40);
    static final int RAISED = Color.rgb(34, 40, 50);
    static final int LINE = Color.rgb(64, 73, 88);
    static final int TEXT = Color.rgb(246, 248, 252);
    static final int MUTED = Color.rgb(180, 190, 205);
    static final int LIME = Color.rgb(216, 248, 107);
    static final int ERROR = Color.rgb(255, 174, 167);

    enum Style { PRIMARY, OUTLINE, CARD, QUIET }

    private final android.content.Context context;
    Ui(android.content.Context context) { this.context = context; }

    int dp(float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    LinearLayout column() {
        LinearLayout view = new LinearLayout(context);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    LinearLayout row() {
        LinearLayout view = new LinearLayout(context);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    GradientDrawable background(int color, float radius, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        if (stroke != 0) drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    void ripple(View view, int background, int stroke, float radius) {
        int press = background == LIME ? 0x33000000 : 0x26FFFFFF;
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(press),
                background(background, radius, stroke), background(Color.WHITE, radius, 0)));
    }

    TextView text(CharSequence value, float size, int color, boolean bold) {
        TextView label = new TextView(context);
        label.setText(value);
        label.setTextSize(size);
        label.setTextColor(color);
        if (bold) label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setLineSpacing(dp(2), 1);
        return label;
    }

    TextView title(CharSequence value) { return text(value, 32, TEXT, true); }
    TextView heading(CharSequence value) { return text(value, 21, TEXT, true); }
    TextView note(CharSequence value) { return text(value, 14, MUTED, false); }

    LinearLayout card() {
        LinearLayout card = column();
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(background(SURFACE, 18, 0));
        return card;
    }

    TextView button(String label, Style style, Runnable action) {
        int ink = style == Style.PRIMARY ? BACKGROUND : style == Style.QUIET ? LIME : TEXT;
        int fill = style == Style.PRIMARY ? LIME : style == Style.CARD ? RAISED : Color.TRANSPARENT;
        int border = style == Style.OUTLINE ? LINE : 0;
        TextView button = text(label, 15, ink, true);
        button.setMinHeight(dp(50));
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(12), dp(8), dp(12), dp(8));
        button.setAccessibilityDelegate(BUTTON_ROLE);
        ripple(button, fill, border, 14);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    TextView chip(String label, boolean selected, Runnable action) {
        TextView chip = button(label, selected ? Style.PRIMARY : Style.CARD, action);
        chip.setMinHeight(dp(48));
        chip.setPadding(dp(4), dp(4), dp(4), dp(4));
        chip.setSelected(selected);
        return chip;
    }

    void block(LinearLayout parent, View view, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(top);
        parent.addView(view, params);
    }

    void weight(LinearLayout row, View view, float weight, int gap) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        params.leftMargin = dp(gap);
        row.addView(view, params);
    }

    void divider(LinearLayout parent) {
        View line = new View(context);
        line.setBackgroundColor(0xFF333A46);
        parent.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
    }

    EditText edit(String value, String hint, int inputType, int maxLength) {
        EditText edit = new EditText(context);
        edit.setText(value);
        edit.setHint(hint);
        edit.setContentDescription(hint);
        edit.setTextColor(TEXT);
        edit.setHintTextColor(MUTED);
        edit.setTextSize(16);
        edit.setSingleLine((inputType & android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE) == 0);
        edit.setInputType(inputType);
        edit.setFilters(new InputFilter[] {new InputFilter.LengthFilter(maxLength)});
        edit.setSelectAllOnFocus(true);
        edit.setMinHeight(dp(50));
        edit.setPadding(dp(12), dp(9), dp(12), dp(9));
        edit.setBackground(background(RAISED, 12, LINE));
        return edit;
    }

    void watch(EditText field, Consumer<String> action) {
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable value) { action.accept(value.toString()); }
        });
    }

    LinearLayout item(String title, String subtitle, String end, Runnable action) {
        LinearLayout item = row();
        item.setPadding(dp(12), dp(8), dp(12), dp(8));
        item.setMinimumHeight(dp(52));
        LinearLayout labels = column();
        labels.addView(text(title, 16, TEXT, true));
        if (!subtitle.isEmpty()) labels.addView(note(subtitle));
        weight(item, labels, 1, 0);
        if (!end.isEmpty()) item.addView(text(end, 15, MUTED, false));
        if (action != null) {
            ripple(item, SURFACE, 0, 12);
            item.setOnClickListener(v -> action.run());
            item.setAccessibilityDelegate(BUTTON_ROLE);
        }
        return item;
    }

    LinearLayout tab(int index, String label, boolean selected, Runnable action) {
        int color = selected ? LIME : MUTED;
        LinearLayout tab = column();
        tab.setGravity(Gravity.CENTER);
        tab.setMinimumHeight(dp(62));
        tab.setPadding(dp(3), dp(5), dp(3), dp(4));
        tab.addView(new TabIcon(index, color), new LinearLayout.LayoutParams(dp(23), dp(23)));
        TextView text = text(label, 12, color, selected);
        text.setGravity(Gravity.CENTER);
        tab.addView(text);
        tab.setSelected(selected);
        tab.setContentDescription(label);
        tab.setAccessibilityDelegate(BUTTON_ROLE);
        ripple(tab, selected ? 0xFF252C25 : SURFACE, 0, 16);
        tab.setOnClickListener(v -> action.run());
        return tab;
    }

    private static final View.AccessibilityDelegate BUTTON_ROLE = new View.AccessibilityDelegate() {
        @Override public void onInitializeAccessibilityNodeInfo(View host,
                    android.view.accessibility.AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(host, info);
            info.setClassName("android.widget.Button");
        }
    };

    private final class TabIcon extends View {
        private final int index;
        private final Path shoulders = new Path();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        TabIcon(int index, int color) {
            super(context);
            this.index = index;
            paint.setColor(color);
            paint.setStrokeWidth(1.75f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStyle(Paint.Style.STROKE);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas canvas) {
            canvas.save();
            canvas.scale(getWidth() / 24f, getHeight() / 24f);
            switch (index) {
                case 0 -> {
                    canvas.drawRoundRect(3, 5, 21, 22, 3, 3, paint);
                    canvas.drawLine(8, 3, 8, 8, paint);
                    canvas.drawLine(16, 3, 16, 8, paint);
                    canvas.drawLine(4, 11, 20, 11, paint);
                }
                case 1 -> {
                    canvas.drawRoundRect(4, 4, 20, 22, 3, 3, paint);
                    canvas.drawRoundRect(8, 2, 16, 7, 2, 2, paint);
                    canvas.drawLine(8, 12, 16, 12, paint);
                    canvas.drawLine(8, 17, 16, 17, paint);
                }
                case 2 -> {
                    canvas.drawLine(4, 21, 4, 15, paint);
                    canvas.drawLine(9, 21, 9, 11, paint);
                    canvas.drawLine(14, 21, 14, 13, paint);
                    canvas.drawLine(19, 21, 19, 4, paint);
                }
                case 3 -> {
                    canvas.drawLine(6, 3, 6, 9, paint);
                    canvas.drawLine(10, 3, 10, 9, paint);
                    canvas.drawLine(2, 3, 2, 9, paint);
                    canvas.drawRoundRect(2, 7, 10, 13, 3, 3, paint);
                    canvas.drawLine(6, 13, 6, 22, paint);
                    canvas.drawOval(15, 3, 22, 13, paint);
                    canvas.drawLine(18.5f, 13, 18.5f, 22, paint);
                }
                default -> {
                    canvas.drawCircle(12, 7, 4, paint);
                    shoulders.rewind();
                    shoulders.moveTo(4, 21);
                    shoulders.cubicTo(4, 13, 20, 13, 20, 21);
                    shoulders.close();
                    canvas.drawPath(shoulders, paint);
                }
            }
            canvas.restore();
        }
    }
}
