package com.yhn.lightchat;

import static android.view.ViewGroup.LayoutParams.*;

import android.app.*;
import android.content.*;
import android.content.res.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;

abstract class Ui extends Activity {
    int bg, card, tint, soft, ink, muted, accent, onAccent, line;
    LinearLayout root;
    boolean wide, dark;
    Appearance appearance;
    private static final String MODE_KEY = "appearance";

    int dp(int n) {
        return Math.round(getResources().getDisplayMetrics().density * n);
    }

    int width() {
        return getResources().getConfiguration().screenWidthDp;
    }

    int gutter() {
        return appearance.gutter;
    }

    void chooseAppearance(Runnable refresh) {
        Appearance.Mode[] options = Appearance.Mode.values();
        String[] names = new String[options.length];
        for (int i = 0; i < options.length; i++) names[i] = options[i].label;
        dialog("外观")
                .setSingleChoiceItems(
                        names,
                        appearance.selected.ordinal(),
                        (d, i) -> {
                            d.dismiss();
                            if (options[i] == appearance.selected) return;
                            getPreferences(MODE_PRIVATE)
                                    .edit()
                                    .putString(MODE_KEY, options[i].name())
                                    .apply();
                            refresh.run();
                        })
                .setNegativeButton("取消", null)
                .show();
    }

    void theme() {
        Configuration c = getResources().getConfiguration();
        Appearance.Mode saved =
                Appearance.Mode.read(getPreferences(MODE_PRIVATE).getString(MODE_KEY, ""));
        boolean systemDark =
                (c.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        appearance = new Appearance(width(), c.fontScale, saved, systemDark);
        wide = appearance.wide;
        dark = appearance.resolved != Appearance.Mode.LIGHT;
        bg = appearance.bg;
        card = appearance.card;
        tint = appearance.tint;
        soft = appearance.soft;
        ink = appearance.ink;
        muted = appearance.muted;
        accent = appearance.accent;
        onAccent = appearance.onAccent;
        line = appearance.line;
        getWindow().setBackgroundDrawable(new ColorDrawable(bg));
        View decor = getWindow().getDecorView();
        if (Build.VERSION.SDK_INT >= 29) decor.setForceDarkAllowed(false);
        int flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        decor.setSystemUiVisibility(dark ? 0 : flags);
        if (Build.VERSION.SDK_INT >= 30 && getWindow().getInsetsController() != null) {
            int light =
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            getWindow().getInsetsController().setSystemBarsAppearance(dark ? 0 : light, light);
        }
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);
        root = col();
        root.setBackgroundColor(bg);
        if (Build.VERSION.SDK_INT >= 35) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener(
                    (v, insets) -> {
                        Insets i =
                                insets.getInsets(
                                        WindowInsets.Type.systemBars()
                                                | WindowInsets.Type.ime()
                                                | WindowInsets.Type.displayCutout());
                        v.setPadding(i.left, i.top, i.right, i.bottom);
                        return insets;
                    });
        }
        setContentView(root);
    }

    void pad(View v, int h, int y) {
        v.setPadding(dp(h), dp(y), dp(h), dp(y));
    }

    GradientDrawable shape(int color, int radius, boolean border) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        if (border) g.setStroke(dp(1), line);
        return g;
    }

    LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setBaselineAligned(false);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    LinearLayout col() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    void full(LinearLayout p, View v) {
        p.addView(v, MATCH_PARENT, WRAP_CONTENT);
    }

    void flex(LinearLayout p, View v) {
        boolean vertical = p.getOrientation() == LinearLayout.VERTICAL;
        p.addView(
                v,
                new LinearLayout.LayoutParams(
                        vertical ? MATCH_PARENT : 0, vertical ? 0 : WRAP_CONTENT, 1));
    }

    void gap(LinearLayout l, int n) {
        l.addView(new Space(this), dp(n), dp(n));
    }

    void divider(LinearLayout parent) {
        View rule = new View(this);
        rule.setBackgroundColor(line);
        parent.addView(rule, MATCH_PARENT, dp(1));
    }

    TextView label(CharSequence text, int size, int color) {
        TextView t = new TextView(this);
        t.setTextColor(color);
        t.setTextSize(size);
        t.setText(text);
        t.setLineSpacing(0, 1.15f);
        t.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        return t;
    }

    TextView bold(CharSequence s, int size, int color) {
        TextView t = label(s, size, color);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    void center(LinearLayout parent, TextView text) {
        text.setGravity(Gravity.CENTER);
        full(parent, text);
    }

    // Equal toolbar slots keep the model centered even when the menu icon hugs the edge.
    void slot(LinearLayout row, TextView button) {
        pad(button, 0, 5);
        row.addView(button, dp(appearance.actionWidth), WRAP_CONTENT);
    }

    TextView action(String s, int color, int fill, Runnable click) {
        TextView t = bold(s, 15, color);
        t.setGravity(Gravity.CENTER);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setMinHeight(dp(44));
        t.setMinWidth(dp(44));
        pad(t, 12, 6);
        t.setBackground(
                new RippleDrawable(
                        ColorStateList.valueOf(0x28888888),
                        shape(fill, 22, false),
                        shape(ink, 22, false)));
        t.setOnClickListener(v -> click.run());
        t.setFocusable(true);
        return t;
    }

    TextView link(String text, Runnable click) {
        return action(text, accent, 0, click);
    }

    TextView primary(String text, Runnable click) {
        return action(text, onAccent, accent, click);
    }

    void say(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    void copy(String text) {
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("轻聊", text));
        if (Build.VERSION.SDK_INT < 33) say("已复制");
    }

    AlertDialog.Builder dialog(String name) {
        return new AlertDialog.Builder(
                        this,
                        appearance.resolved == Appearance.Mode.MIDNIGHT
                                ? R.style.NightDialog
                                : dark
                                        ? AlertDialog.THEME_DEVICE_DEFAULT_DARK
                                        : AlertDialog.THEME_DEVICE_DEFAULT_LIGHT)
                .setTitle(name);
    }

    HorizontalScrollView sideways(View v) {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.addView(v);
        return scroll;
    }
}
