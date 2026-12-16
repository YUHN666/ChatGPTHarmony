package com.yhn.lightchat;

/** Device-local appearance and geometry in dp. Independent of account and conversation state. */
final class Appearance {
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

    static final int SIDEBAR = 262, INSET = 9, TOOLBAR_EDGE = 12;
    final int mainWidth, gutter, actionWidth, promptWidth;
    final boolean wide, compact;
    final Mode selected, resolved;
    final int bg, card, tint, soft, ink, muted, accent, onAccent, line, warning;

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
            bg = dark ? 0xff111a19 : 0xfff8fbf9;
            card = dark ? 0xff1a2725 : 0xffffffff;
            tint = dark ? 0xff20443e : 0xffdff3ea;
            soft = dark ? 0xff15211f : 0xffeef5f1;
            ink = dark ? 0xffedf6f1 : 0xff162e2a;
            muted = dark ? 0xffaac3bb : 0xff526d65;
            accent = dark ? 0xff8ce3c8 : 0xff086758;
            onAccent = dark ? 0xff063526 : 0xffffffff;
            line = dark ? 0xff324540 : 0xffd9e7e1;
            warning = dark ? 0xffffab92 : 0xffa8442a;
        }
    }
}
