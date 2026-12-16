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

    Appearance.Animations animations = Appearance.Animations.SYSTEM;
    private static final String ANIMATION_KEY = "motionMode";
    private final java.util.Set<Panel> panels = new java.util.HashSet<>();

    void chooseAppearance(Runnable refresh) {
        Appearance.Mode[] options = Appearance.Mode.values();
        String[] names = new String[options.length + 1];
        for (int i = 0; i < options.length; i++) names[i] = options[i].label;
        names[options.length] = "动画设置　·　" + animations.label;
        choices(
                "外观与动画",
                names,
                appearance.selected.ordinal(),
                options.length,
                i -> {
                    if (i == options.length) {
                        animationMenu(refresh);
                        return;
                    }
                    if (options[i] == appearance.selected) return;
                    getPreferences(MODE_PRIVATE)
                            .edit()
                            .putString(MODE_KEY, options[i].name())
                            .apply();
                    refresh.run();
                });
    }

    private void animationMenu(Runnable refresh) {
        Appearance.Animations[] options = Appearance.Animations.values();
        String[] names = new String[options.length + 1];
        for (int i = 0; i < options.length; i++) names[i] = options[i].label;
        names[options.length] = "播放示例";
        boolean active = android.animation.ValueAnimator.areAnimatorsEnabled();
        choices(
                "动画设置",
                names,
                animations.ordinal(),
                options.length,
                i -> {
                    if (i < options.length) {
                        animations = options[i];
                        getPreferences(MODE_PRIVATE)
                                .edit()
                                .putString(ANIMATION_KEY, animations.name())
                                .apply();
                        refresh.run();
                    }
                    animationPreview();
                },
                "系统报告的属性动画状态为" + (active ? "开启" : "关闭") + "。若切换没有过渡，可选兼容动画。仅影响轻聊。",
                null);
    }

    private void animationPreview() {
        LinearLayout box = col();
        pad(box, 18, 16);
        box.setBackground(shape(card, 22, true));
        Dialog d =
                surface(
                        Gravity.CENTER,
                        dp(Math.max(1, Math.min(width() - 32, 360))),
                        WRAP_CONTENT,
                        box);
        center(box, bold(animations.label, 18, ink));
        gap(box, 16);
        FrameLayout track = new FrameLayout(this);
        track.setBackground(shape(soft, 18, false));
        View dot = new View(this);
        dot.setBackground(shape(accent, 14, false));
        track.addView(
                dot,
                new FrameLayout.LayoutParams(
                        dp(28), dp(28), Gravity.CENTER_VERTICAL | Gravity.START));
        box.addView(track, MATCH_PARENT, dp(36));
        gap(box, 10);
        center(
                box,
                label(Motion.enabled(dot) ? "圆点应在 1 秒内移动到另一端。" : "当前动画已关闭，圆点会直接到达另一端。", 14, muted));
        Runnable play =
                () ->
                        Motion.play(
                                dot,
                                1000,
                                t -> dot.setTranslationX((track.getWidth() - dot.getWidth()) * t));
        full(box, link("重播", play));
        full(box, link("完成", d::dismiss));
        d.show();
        track.postDelayed(
                () -> {
                    if (d.isShowing()) play.run();
                },
                250);
    }

    private void matchSystemBars(Window window) {
        View decor = window.getDecorView();
        if (Build.VERSION.SDK_INT >= 29) decor.setForceDarkAllowed(false);
        int flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        decor.setSystemUiVisibility(dark ? 0 : flags);
        if (Build.VERSION.SDK_INT >= 30 && window.getInsetsController() != null) {
            int light =
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            window.getInsetsController().setSystemBarsAppearance(dark ? 0 : light, light);
        }
    }

    private void prepareOverlay(Window window) {
        matchSystemBars(window);
        // The system dim layer can outlive the panel's exit animation. Keep the
        // underlying chat at full brightness, even while the dialog has focus.
        window.setDimAmount(0f);
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
    }

    void theme() {
        animations =
                Appearance.Animations.read(
                        getPreferences(MODE_PRIVATE).getString(ANIMATION_KEY, ""));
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
        matchSystemBars(getWindow());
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

    Drawable glyph(int resource, int color, int size) {
        Drawable icon = getDrawable(resource).mutate();
        icon.setTint(color);
        icon.setBounds(0, 0, dp(size), dp(size));
        return icon;
    }

    RippleDrawable press(int fill, int radius, boolean border) {
        return new RippleDrawable(
                ColorStateList.valueOf(0x28888888),
                shape(fill, radius, border),
                shape(ink, radius, false));
    }

    ImageButton icon(int resource, String name, int color, int fill, Runnable click) {
        ImageButton button = new ImageButton(this);
        button.setContentDescription(name);
        button.setTooltipText(name);
        button.setImageResource(resource);
        button.setImageTintList(ColorStateList.valueOf(color));
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setBackground(press(fill, 28, false));
        pad(button, 10, 10);
        button.setOnClickListener(v -> click.run());
        Motion.pressable(button, .92f);
        button.setLayoutParams(
                new LinearLayout.LayoutParams(
                        dp(Appearance.ICON_BUTTON), dp(Appearance.ICON_BUTTON)));
        return button;
    }

    TextView menuItem(int resource, String text, Runnable click) {
        TextView item = action(text, ink, 0, click);
        item.setTypeface(Typeface.DEFAULT);
        item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        item.setMinHeight(dp(48));
        item.setCompoundDrawablesRelative(glyph(resource, muted, 20), null, null, null);
        item.setCompoundDrawablePadding(dp(13));
        item.setMaxLines(2);
        item.setBackground(press(0, 12, false));
        return item;
    }

    // Animate the actual view inside the window. No window manager resource lookup.
    final class Panel extends Dialog {
        final View content;
        final int enter, exit;
        final PanelExit state = new PanelExit();
        final Runnable finishClose = () -> closeNow(true);

        Panel(int gravity, View content) {
            super(
                    Ui.this,
                    Ui.this.dark
                            ? android.R.style.Theme_Material_Dialog_NoActionBar
                            : android.R.style.Theme_Material_Light_Dialog_NoActionBar);
            this.content = content;
            boolean bottom = (gravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.BOTTOM;
            enter =
                    bottom
                            ? R.anim.sheet_in
                            : gravity == Gravity.CENTER ? R.anim.popup_in : R.anim.drawer_in;
            exit =
                    bottom
                            ? R.anim.sheet_out
                            : gravity == Gravity.CENTER ? R.anim.popup_out : R.anim.drawer_out;
        }

        @Override
        public void show() {
            super.show();
            panels.add(this);
            if (Motion.enabled(content))
                content.startAnimation(
                        android.view.animation.AnimationUtils.loadAnimation(Ui.this, enter));
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            return state.closing() || super.dispatchTouchEvent(event);
        }

        @Override
        public void dismiss() {
            closeThen(null);
        }

        void closeThen(Runnable action) {
            if (!state.begin(action)) return;
            if (!isShowing()
                    || !content.isShown()
                    || !Motion.enabled(content)
                    || isFinishing()
                    || isDestroyed()) {
                closeNow(true);
                return;
            }
            android.view.animation.Animation out =
                    android.view.animation.AnimationUtils.loadAnimation(Ui.this, exit);
            out.setFillAfter(true);
            // AnimationSet hasn't propagated its duration to its children before
            // the first frame. Its duration hint can be zero even for a long exit.
            out.setAnimationListener(
                    new android.view.animation.Animation.AnimationListener() {
                        public void onAnimationStart(android.view.animation.Animation a) {}

                        public void onAnimationRepeat(android.view.animation.Animation a) {}

                        public void onAnimationEnd(android.view.animation.Animation a) {
                            if (state.closing()) content.post(finishClose);
                        }
                    });
            content.startAnimation(out);
            // Only a fallback for windows which stop receiving draw callbacks.
            content.postDelayed(finishClose, Math.max(1000L, out.getDuration() * 4));
        }

        void closeNow(boolean commit) {
            if (!panels.remove(this)) return;
            content.removeCallbacks(finishClose);
            content.clearAnimation();
            super.dismiss();
            state.finish(commit && !isFinishing() && !isDestroyed());
        }
    }

    void closePanels() {
        for (Panel p : new java.util.ArrayList<>(panels)) p.closeNow(false);
    }

    Panel surface(int gravity, int width, int height, View content) {
        Panel d = new Panel(gravity, content);
        Window w = d.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.setGravity(gravity);
        w.setWindowAnimations(0);
        w.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                        | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        d.setCanceledOnTouchOutside(true);
        d.setContentView(content);
        prepareOverlay(w);
        w.setLayout(width, height);
        return d;
    }

    void choices(
            String title,
            String[] names,
            int selected,
            int separate,
            java.util.function.IntConsumer choose) {
        choices(title, names, selected, separate, choose, null, null);
    }

    void choices(
            String title,
            String[] names,
            int selected,
            int separate,
            java.util.function.IntConsumer choose,
            String hint,
            String[] details) {
        LinearLayout panel = col();
        pad(panel, 12, 10);
        panel.setBackground(shape(card, 24, true));
        Panel d =
                surface(
                        Gravity.CENTER,
                        dp(Math.max(1, Math.min(width() - 36, 390))),
                        WRAP_CONTENT,
                        panel);
        LinearLayout header = row();
        gap(header, 10);
        flex(header, bold(title, 18, ink));
        header.addView(icon(R.drawable.ic_close, "关闭", muted, 0, d::dismiss));
        full(panel, header);
        if (hint != null) {
            TextView desc = label(hint, 13, muted);
            pad(desc, 10, 6);
            full(panel, desc);
        }
        gap(panel, 4);
        ScrollView viewport = new ScrollView(this);
        LinearLayout options = col();
        viewport.addView(options);
        panel.addView(viewport, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f));
        View current = null;
        for (int index = 0; index < names.length; index++) {
            final int i = index;
            boolean chosen = i == selected;
            if (i == separate) {
                gap(options, 5);
                divider(options);
                gap(options, 5);
            }
            LinearLayout option = row();
            option.setGravity(Gravity.CENTER_VERTICAL);
            option.setBackground(press(chosen ? tint : 0, 14, false));
            option.setMinimumHeight(dp(48));
            pad(option, 12, 9);
            LinearLayout text = col();
            full(text, chosen ? bold(names[i], 15, accent) : label(names[i], 15, ink));
            if (details != null && details[i] != null) {
                gap(text, 3);
                full(text, label(details[i], 13, muted));
            }
            flex(option, text);
            if (chosen) {
                current = option;
                gap(option, 8);
                option.addView(bold("✓", 17, accent));
            }
            option.setSelected(chosen);
            option.setFocusable(true);
            option.setOnClickListener(v -> d.closeThen(() -> choose.accept(i)));
            Motion.pressable(option, .98f);
            full(options, option);
        }
        d.show();
        View selectedRow = current;
        if (selectedRow != null)
            viewport.post(
                    () -> {
                        if (selectedRow.getBottom() > viewport.getHeight())
                            viewport.scrollTo(0, selectedRow.getTop() - viewport.getHeight() / 3);
                    });
    }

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
        t.setBackground(press(fill, 22, false));
        t.setOnClickListener(v -> click.run());
        Motion.pressable(t, .98f);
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
                                : AlertDialog.THEME_DEVICE_DEFAULT_LIGHT) {
            @Override
            public AlertDialog create() {
                AlertDialog dialog = super.create();
                prepareOverlay(dialog.getWindow());
                dialog.getWindow()
                        .setWindowAnimations(
                                Motion.enabled(root) ? android.R.style.Animation_Dialog : 0);
                return dialog;
            }
        }.setTitle(name);
    }

    HorizontalScrollView sideways(View v) {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.addView(v);
        return scroll;
    }
}
