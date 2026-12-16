package com.yhn.lightchat;

import android.graphics.*;
import android.text.*;
import android.text.style.*;
import android.view.*;
import android.widget.*;

import java.util.regex.*;

final class Rich {
    final Ui ui;

    Rich(Ui ui) {
        this.ui = ui;
    }

    static final Pattern INLINE =
            Pattern.compile(
                    "`([^`\\n"
                            + "]+)`|\\*\\*(.+?)\\*\\*|\\\\\\((.+?)\\\\\\)|\\$([^$\\n"
                            + "]+)\\$|\\[([^\\]]+)\\]\\((https?://[^\\s)]+)\\)");
    static final Pattern HEAD = Pattern.compile("^(#{1,6})\\s+(.+)$");
    static final Pattern BULLET = Pattern.compile("^[-+*]\\s+");

    static void mark(SpannableStringBuilder b, Object span, int start, int end) {
        if (end > start) b.setSpan(span, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    static CharSequence math(String raw) {
        Formula eq = new Formula(raw);
        SpannableStringBuilder b = new SpannableStringBuilder(eq.text.toString());
        for (Formula.Script s : eq.scripts) {
            mark(b, s.up ? new SuperscriptSpan() : new SubscriptSpan(), s.from, s.to);
            mark(b, new RelativeSizeSpan(.78f), s.from, s.to);
        }
        return b;
    }

    CharSequence inline(String raw, boolean nested) {
        if (raw.length() > 32000) return raw;
        SpannableStringBuilder b = new SpannableStringBuilder();
        Matcher m = INLINE.matcher(raw);
        int from = 0;
        while (m.find()) {
            b.append(raw, from, m.start());
            int a = b.length();
            from = m.end();
            if (m.group(1) != null) {
                b.append(m.group(1));
                mark(b, new TypefaceSpan("monospace"), a, b.length());
                mark(b, new BackgroundColorSpan(ui.tint), a, b.length());
            } else if (m.group(2) != null) {
                b.append(nested ? m.group(2) : inline(m.group(2), true));
                mark(b, new StyleSpan(Typeface.BOLD), a, b.length());
            } else if (m.group(5) != null) {
                String url = m.group(6);
                if (!WebSearch.link(url)) {
                    b.append(m.group());
                    continue;
                }
                b.append(m.group(5));
                mark(
                        b,
                        new ClickableSpan() {
                            public void onClick(View v) {
                                openLink(url);
                            }

                            public void updateDrawState(TextPaint p) {
                                p.setColor(ui.accent);
                                p.setUnderlineText(true);
                            }
                        },
                        a,
                        b.length());
            } else b.append(math(m.group(3) != null ? m.group(3) : m.group(4)));
        }
        b.append(raw, from, raw.length());
        return b;
    }

    void openLink(String url) {
        if (!WebSearch.link(url)) return;
        ui.dialog("打开外部链接？")
                .setMessage(url)
                .setNegativeButton("取消", null)
                .setNeutralButton("复制链接", (d, i) -> ui.copy(url))
                .setPositiveButton(
                        "打开",
                        (d, i) -> {
                            try {
                                ui.startActivity(
                                        new android.content.Intent(
                                                        android.content.Intent.ACTION_VIEW,
                                                        android.net.Uri.parse(url))
                                                .addCategory(
                                                        android.content.Intent.CATEGORY_BROWSABLE));
                            } catch (Exception e) {
                                ui.say("无法打开链接，请复制后在浏览器中打开");
                            }
                        })
                .show();
    }

    TextView selectable(CharSequence s, int size) {
        TextView t = ui.label(s, size, ui.ink);
        t.setTextIsSelectable(true);
        if (s instanceof Spanned
                && ((Spanned) s).getSpans(0, s.length(), ClickableSpan.class).length > 0)
            t.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        t.setLineSpacing(ui.dp(3), 1.2f);
        return t;
    }

    /** One renderer per reply. Retain committed views, horizontal scroll and selection. */
    final class Reply implements Markdown.Sink {
        final Markdown parser = new Markdown();
        final LinearLayout parent;
        LinearLayout active;
        Markdown.Kind current;
        TextView text, caption;
        TableLayout table;
        String[] rows;
        String previous;
        int received;

        Reply(LinearLayout parent) {
            this.parent = parent;
        }

        void update(String snapshot) {
            if (snapshot.length() == received) return;
            received = snapshot.length();
            parser.update(snapshot, false, this);
        }

        public void show(Markdown.Kind kind, String title, String value, boolean sealed) {
            if (current != kind) {
                if (active != null) parent.removeView(active);
                current = kind;
                active = ui.col();
                ui.full(parent, active);
                previous = null;
                switch (kind) {
                    case CODE:
                    case MATH:
                        createBox(kind == Markdown.Kind.MATH, title);
                        break;
                    case TABLE:
                        rows = new String[0];
                        table = new TableLayout(ui);
                        table.setStretchAllColumns(true);
                        android.widget.HorizontalScrollView viewport = ui.sideways(table);
                        viewport.setFillViewport(true);
                        viewport.setBackground(ui.shape(ui.card, 12, false));
                        viewport.setClipToOutline(true);
                        ui.full(active, viewport);
                        ui.gap(active, 12);
                        break;
                    case WAIT:
                        text = ui.label(value, 14, ui.muted);
                        ui.pad(text, 12, 10);
                        text.setBackground(ui.shape(ui.soft, 12, false));
                        ui.full(active, text);
                        ui.gap(active, 10);
                        break;
                    case PLAIN:
                        text = selectable("", 16);
                        ui.full(active, text);
                        break;
                    default:
                        break;
                }
            }
            if (caption != null && !title.contentEquals(caption.getText())) caption.setText(title);
            if (!value.equals(previous) || (kind == Markdown.Kind.TABLE && sealed)) {
                switch (kind) {
                    case TEXT:
                        active.removeAllViews();
                        if (!value.isEmpty()) paragraph(active, value);
                        break;
                    case TABLE:
                        updateRows(value, sealed);
                        break;
                    case CODE:
                    case PLAIN:
                        if (previous != null && value.startsWith(previous))
                            text.append(value, previous.length(), value.length());
                        else text.setText(value, TextView.BufferType.EDITABLE);
                        if (kind == Markdown.Kind.CODE) text.setTag(value);
                        break;
                    case MATH:
                        text.setText(math(value));
                        text.setTag(value);
                        break;
                    default:
                        break;
                }
                previous = value;
            }
            if (sealed) {
                active = null;
                current = null;
                caption = null;
                table = null;
                rows = null;
                text = null;
                previous = null;
            }
        }

        void createBox(boolean formula, String title) {
            LinearLayout wrap = ui.col();
            wrap.setBackground(ui.shape(formula ? ui.card : ui.soft, 14, true));
            ui.pad(wrap, 12, 4);
            LinearLayout bar = ui.row();
            caption = ui.bold("", 13, ui.muted);
            ui.flex(bar, caption);
            TextView content = selectable("", formula ? 18 : 14);
            text = content;
            if (!formula
                    && ui instanceof MainActivity
                    && title.trim().matches("(?i)(py|python(?:3(?:\\.\\d+)?)?)(?:\\s+.*)?")) {
                bar.addView(
                        ui.link(
                                "运行",
                                () -> ((MainActivity) ui).openPython((String) content.getTag())));
            }
            bar.addView(
                    ui.icon(
                            R.drawable.ic_copy,
                            formula ? "复制公式" : "复制代码",
                            ui.muted,
                            0,
                            () -> ui.copy((String) content.getTag())));
            ui.full(wrap, bar);
            ui.divider(wrap);
            if (!formula) content.setTypeface(Typeface.MONOSPACE);
            ui.pad(content, 0, 9);
            ui.full(wrap, ui.sideways(content));
            ui.full(active, wrap);
            ui.gap(active, 10);
        }

        void updateRows(String source, boolean sealed) {
            String[] next = source.split("\n", -1);
            int same = 0;
            while (same < rows.length && same < next.length && rows[same].equals(next[same]))
                same++;
            // The previously incomplete final row can now have closing markup.
            if (same > 0 && same == rows.length) same--;
            if (same < rows.length) table.removeViews(same, rows.length - same);
            for (int index = same; index < next.length; index++) {
                TableRow row = new TableRow(ui);
                row.setBackgroundColor(index == 0 ? ui.tint : index % 2 == 1 ? ui.card : ui.soft);
                String[] parts = Markdown.cells(next[index]);
                for (int col = 0; col < parts.length; col++) {
                    String content = parts[col].trim();
                    if (!sealed
                            && index == next.length - 1
                            && col == parts.length - 1
                            && !next[index].endsWith("|")) content = Markdown.preview(content);
                    TextView cell = selectable(inline(content, false), 14);
                    cell.setMaxWidth(
                            ui.dp(Math.min(260, Math.max(140, ui.appearance.mainWidth / 2))));
                    if (index == 0) cell.setTypeface(Typeface.DEFAULT_BOLD);
                    ui.pad(cell, 12, 9);
                    row.addView(cell);
                }
                table.addView(row);
            }
            rows = next;
        }
    }

    void block(LinearLayout p, String raw) {
        Reply reply = new Reply(p);
        reply.parser.update(raw, true, reply);
    }

    void paragraph(LinearLayout p, String line) {
        if (line.matches("(-{3,}|\\*{3,})")) {
            ui.divider(p);
            ui.gap(p, 12);
            return;
        }
        Matcher h = HEAD.matcher(line);
        boolean heading = h.matches(), quote = line.startsWith("> ");
        if (heading) ui.gap(p, 5);
        String content =
                heading
                        ? h.group(2)
                        : quote ? line.substring(2) : BULLET.matcher(line).replaceFirst("•  ");
        TextView t =
                selectable(
                        inline(content, false), heading ? h.group(1).length() < 3 ? 21 : 18 : 16);
        if (heading) t.setTypeface(Typeface.DEFAULT_BOLD);
        if (quote) {
            t.setTextColor(ui.muted);
            t.setBackground(ui.shape(ui.soft, 10, false));
            ui.pad(t, 12, 7);
        }
        ui.full(p, t);
        ui.gap(p, 9);
    }
}
