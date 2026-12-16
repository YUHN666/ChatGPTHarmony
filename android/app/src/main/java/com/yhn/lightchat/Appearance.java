package com.yhn.lightchat;

/** Device-local appearance and geometry in dp. Independent of account and conversation state. */
final class Appearance {
    enum Animations {
        SYSTEM("跟随系统"),
        COMPAT("兼容动画"),
        OFF("关闭动画");
        final String label;

        Animations(String label) {
            this.label = label;
        }

        static Animations read(String value) {
            for (Animations a : values()) if (a.name().equals(value)) return a;
            return SYSTEM;
        }

        boolean enabled(boolean system) {
            return this == COMPAT || (this == SYSTEM && system);
        }
    }

    enum Mode {
        SYSTEM("跟随系统"),
        LIGHT("浅色"),
        DARK("深色"),
        MIDNIGHT("深夜模式");
        final String label;

        Mode(String label) {
            this.label = label;
        }

        static Mode read(String stored) {
            for (Mode mode : values()) if (mode.name().equals(stored)) return mode;
            return SYSTEM;
        }

        Mode resolve(boolean systemDark) {
            return this == SYSTEM ? (systemDark ? DARK : LIGHT) : this;
        }
    }

    static final int SIDEBAR = 262, INSET = 8, TOOLBAR_EDGE = 8, ICON_BUTTON = 48;

    // Keep an upward swipe distinct from approaching the bottom from above.
    static boolean followsLatest(boolean following, int before, int after, int gap, int tolerance) {
        if (gap <= 0) return true;
        if (after < before) return false;
        return following || (after > before && gap <= tolerance);
    }

    final int mainWidth, gutter, actionWidth, promptWidth;
    final boolean wide, compact;
    final Mode selected, resolved;
    final int bg, card, tint, soft, ink, muted, accent, onAccent, line, warning;

    int modeWidth() {
        int room = mainWidth - 2 * (gutter + INSET + ICON_BUTTON) - 12;
        return Math.max(44, Math.min(150, room / 2));
    }

    static String shortCount(long n) {
        if (n < 1000) return Long.toString(n);
        long tenths = n / 100 + (n % 100 >= 50 ? 1 : 0);
        return (tenths / 10) + (tenths % 10 == 0 ? "" : "." + tenths % 10) + "k";
    }

    Appearance(int width, float fontScale, Mode selected, boolean systemDark) {
        this.selected = selected;
        resolved = selected.resolve(systemDark);
        wide = width >= 850;
        mainWidth = width - (wide ? SIDEBAR : 0);
        gutter = Math.max(16, (mainWidth - 760) / 2);
        int inner = mainWidth - 2 * (gutter + INSET);
        compact = inner < 336 * fontScale;
        actionWidth = compact ? (inner < 280 ? 52 : 64) : 76;
        promptWidth = Math.max(1, Math.min(420, mainWidth - 2 * gutter));

        if (resolved == Mode.MIDNIGHT) {
            bg = 0xff030606;
            card = 0xff101617;
            tint = 0xff152e28;
            soft = 0xff0a100f;
            ink = 0xffc4cfcc;
            muted = 0xff90a49e;
            accent = 0xff7ac2a9;
            onAccent = 0xff04251d;
            line = 0xff25332f;
            warning = 0xffefa18b;
        } else {
            boolean dark = resolved == Mode.DARK;
            bg = dark ? 0xff131918 : 0xfffafbf9;
            card = dark ? 0xff202826 : 0xffffffff;
            tint = dark ? 0xff203e37 : 0xffe1f3eb;
            soft = dark ? 0xff1a2220 : 0xfff0f3f1;
            ink = dark ? 0xffedf4f1 : 0xff182c28;
            muted = dark ? 0xffa6bcb5 : 0xff596e67;
            accent = dark ? 0xff8addc1 : 0xff096657;
            onAccent = dark ? 0xff082e26 : 0xffffffff;
            line = dark ? 0xff32413c : 0xffdce5e0;
            warning = dark ? 0xffffab92 : 0xffa8442a;
        }
    }
}
