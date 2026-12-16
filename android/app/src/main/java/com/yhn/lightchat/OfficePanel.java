package com.yhn.lightchat;

import static android.view.ViewGroup.LayoutParams.*;

import static java.nio.charset.StandardCharsets.UTF_8;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;

import java.io.*;
import java.util.*;

final class OfficePanel {
    private final MainActivity ui;
    private static final int SAVE = 401;

    interface Write {
        void to(OutputStream out) throws Exception;
    }

    interface Select {
        void tab(int index);
    }

    private Write pending;
    private String account;

    OfficePanel(MainActivity ui) {
        this.ui = ui;
    }

    void save(String ext, String mime, Write writer) {
        if (ui.busy() || pending != null) return;
        Intent intent =
                new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(mime)
                        .putExtra(
                                Intent.EXTRA_TITLE,
                                "轻聊-"
                                        + new java.text.SimpleDateFormat(
                                                        "yyyyMMdd-HHmmss", Locale.ROOT)
                                                .format(new Date())
                                        + "."
                                        + ext);
        pending = writer;
        account = ui.libraryId();
        try {
            ui.startActivityForResult(intent, SAVE);
        } catch (Exception e) {
            pending = null;
            ui.say("无法打开系统保存窗口，请检查文件管理器。");
        }
    }

    boolean result(int request, int status, Intent data) {
        if (request != SAVE) return false;
        Write writer = pending;
        pending = null;
        if (status != Activity.RESULT_OK) return true;
        Uri uri = data == null ? null : data.getData();
        if (writer == null
                || uri == null
                || ui.library == null
                || !ui.libraryId().equals(account)
                || ui.task != null) {
            ui.say("未写入文件，请重新导出。");
            return true;
        }
        ui.job(
                "生成文件",
                t -> {
                    try {
                        SyncFiles.validate(uri);
                        t.check();
                        try (OutputStream out =
                                ui.getContentResolver().openOutputStream(uri, "wt")) {
                            if (out == null) throw new IOException();
                            writer.to(out);
                        }
                        return () -> {
                            ui.draw();
                            ui.say("已保存到所选位置");
                        };
                    } catch (Exception e) {
                        throw new Api.Problem("导出未完成，请检查目标位置、剩余空间和写入权限。");
                    }
                });
        return true;
    }

    private void workbook(List<SheetData> sheets) {
        save(
                "xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                out -> OfficeFiles.xlsx(out, sheets));
    }

    private void exports(String body, List<SheetData> tables) {
        String[] items = {
            "Word 文档  ·  DOCX",
            "PDF 文档",
            "Markdown  ·  MD",
            "纯文本  ·  TXT",
            "Excel 工作簿  ·  XLSX",
            "选择表格 / 导出 CSV"
        };
        ui.dialog("导出此条回答")
                .setItems(
                        Arrays.copyOf(items, tables.isEmpty() ? 4 : 6),
                        (d, i) -> {
                            switch (i) {
                                case 0:
                                    save(
                                            "docx",
                                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                            out -> OfficeFiles.docx(out, body));
                                    break;
                                case 1:
                                    save("pdf", "application/pdf", out -> pdf(out, body));
                                    break;
                                case 2:
                                    save(
                                            "md",
                                            "text/markdown",
                                            out -> out.write(body.getBytes(UTF_8)));
                                    break;
                                case 3:
                                    save(
                                            "txt",
                                            "text/plain",
                                            out -> out.write(body.getBytes(UTF_8)));
                                    break;
                                case 4:
                                    workbook(tables);
                                    break;
                                case 5:
                                    show(tables, 0, null);
                                    break;
                            }
                        })
                .show();
    }

    void actions(LinearLayout p, String text, String linked) {
        LinearLayout row = ui.row();
        row.addView(
                ui.link(
                        "导出文件",
                        () -> {
                            if (ui.busy()) return;
                            try {
                                exports(linked, SheetData.tables(text));
                            } catch (SheetData.Error e) {
                                ui.say(e.getMessage());
                                exports(linked, Collections.emptyList());
                            }
                        }));
        if (text.contains("|") && text.contains("--")) {
            row.addView(
                    ui.link(
                            "表格与绘图",
                            () -> {
                                if (ui.busy()) return;
                                try {
                                    List<SheetData> tables = SheetData.tables(text);
                                    if (tables.isEmpty()) {
                                        ui.say("请让模型把数据整理成带表头的 Markdown 表格");
                                        return;
                                    }
                                    show(tables, 0, null);
                                } catch (SheetData.Error e) {
                                    ui.say(e.getMessage());
                                }
                            }));
        }
        for (int i = 0; i < row.getChildCount(); i++) {
            TextView item = (TextView) row.getChildAt(i);
            item.setCompoundDrawablesRelative(
                    ui.glyph(i == 0 ? R.drawable.ic_download : R.drawable.ic_chart, ui.muted, 17),
                    null,
                    null,
                    null);
            item.setCompoundDrawablePadding(ui.dp(6));
            item.setTypeface(android.graphics.Typeface.DEFAULT);
            item.setTextColor(ui.muted);
            item.setTextSize(13);
            ui.pad(item, 8, 6);
        }
        ui.full(p, ui.sideways(row));
    }

    void show(List<SheetData> book, int start, Select choose) {
        if (ui.busy()) return;
        new Preview(book, start, choose).open();
    }

    private final class Preview {
        final List<SheetData> book;
        final Select choose;
        int tab, x, y, offset;
        DataPlot.Kind kind = DataPlot.Kind.LINE;
        final LinearLayout content = ui.col();
        final ScrollView scroller = new ScrollView(ui);
        AlertDialog dialog;

        Preview(List<SheetData> book, int start, Select choose) {
            this.book = book;
            this.choose = choose;
            tab = start;
        }

        void open() {
            ui.pad(content, 18, 10);
            scroller.addView(content);
            AlertDialog.Builder b =
                    ui.dialog("表格与绘图").setView(scroller).setNegativeButton("关闭", null);
            if (choose != null) b.setPositiveButton("使用此表", (d, i) -> choose.tab(tab));
            dialog = b.create();
            select(tab);
            dialog.show();
        }

        void select(int which) {
            tab = which;
            offset = 0;
            SheetData s = book.get(tab);
            s.analyze();
            x = s.width > 1 ? 0 : -1;
            y = -1;
            for (int col : s.columns.keySet())
                if (col != x) {
                    y = col;
                    break;
                }
            if (y < 0 && !s.columns.isEmpty()) {
                x = -1;
                y = s.columns.keySet().iterator().next();
            }
            refresh();
            scroller.scrollTo(0, 0);
        }

        void pickSheet() {
            String[] names = new String[book.size()];
            for (int i = 0; i < names.length; i++) names[i] = book.get(i).name;
            ui.dialog("切换工作表")
                    .setSingleChoiceItems(
                            names,
                            tab,
                            (d, i) -> {
                                d.dismiss();
                                select(i);
                            })
                    .show();
        }

        void axis(boolean horizontal) {
            SheetData s = book.get(tab);
            List<Integer> ids = new ArrayList<>();
            if (horizontal) {
                ids.add(-1);
                for (int c = 0; c < s.width; c++) ids.add(c);
            } else ids.addAll(s.columns.keySet());
            String[] names = new String[ids.size()];
            for (int i = 0; i < ids.size(); i++) {
                int c = ids.get(i);
                names[i] = c < 0 ? "序号" : SheetData.column(c) + " · " + s.header(c);
            }
            ui.dialog(horizontal ? "横轴 / 分类" : "数值列")
                    .setSingleChoiceItems(
                            names,
                            ids.indexOf(horizontal ? x : y),
                            (d, i) -> {
                                d.dismiss();
                                if (horizontal) x = ids.get(i);
                                else y = ids.get(i);
                                refresh();
                            })
                    .show();
        }

        void choice() {
            DataPlot.Kind[] types = DataPlot.Kind.values();
            String[] labels = new String[types.length];
            for (int i = 0; i < types.length; i++) labels[i] = types[i].label;
            ui.dialog("图表类型")
                    .setSingleChoiceItems(
                            labels,
                            kind.ordinal(),
                            (d, i) -> {
                                d.dismiss();
                                kind = types[i];
                                refresh();
                            })
                    .show();
        }

        void export() {
            SheetData s = book.get(tab);
            ui.dialog("保存数据")
                    .setItems(
                            new String[] {"当前工作表 · XLSX", "当前工作表 · CSV", "全部可见工作表 · XLSX"},
                            (d, i) -> {
                                if (i == 1) save("csv", "text/csv", out -> OfficeFiles.csv(out, s));
                                else workbook(i == 0 ? Collections.singletonList(s) : book);
                            })
                    .show();
        }

        void refresh() {
            if (content.isLaidOut()) Motion.changed(scroller);
            content.removeAllViews();
            SheetData s = book.get(tab);
            if (book.size() > 1)
                ui.full(
                        content,
                        ui.action(
                                (tab + 1) + "/" + book.size() + " · " + s.name + "  ▾",
                                ui.accent,
                                ui.tint,
                                this::pickSheet));
            else ui.full(content, ui.bold(s.name, 16, ui.ink));
            ui.gap(content, 8);
            ui.full(
                    content,
                    ui.label(s.rows.size() + " 行 × " + s.width + " 列 · 首行作为表头", 13, ui.muted));
            if (choose != null) {
                ui.full(content, ui.label("点「使用此表」选择发送内容。关闭会保留原先选中的表。", 13, ui.muted));
                if (s.uncached > 0)
                    ui.full(
                            content,
                            ui.label(s.uncached + " 个公式没有缓存结果，未计算。", 13, ui.appearance.warning));
                ui.full(
                        content,
                        ui.link(
                                "查看将发送的文本",
                                () ->
                                        ui.dialog("仅发送选中表的统计和明细")
                                                .setMessage(s.excerpt())
                                                .setPositiveButton("关闭", null)
                                                .show()));
            }
            if (y >= 0) {
                LinearLayout axes = ui.row();
                ui.flex(
                        axes,
                        ui.action(
                                "横轴 · " + (x < 0 ? "序号" : s.header(x)),
                                ui.accent,
                                ui.soft,
                                () -> axis(true)));
                ui.gap(axes, 6);
                ui.flex(
                        axes,
                        ui.action("数值 · " + s.header(y), ui.accent, ui.soft, () -> axis(false)));
                ui.full(content, axes);
                ui.gap(content, 8);
                DataPlot plot = new DataPlot(s, x, y, kind);
                if (plot.issue.isEmpty()) {
                    ui.full(content, new ChartView(ui, plot));
                    if (plot.skipped > 0)
                        ui.full(
                                content,
                                ui.label("图中已跳过 " + plot.skipped + " 行空值或非数值。", 13, ui.muted));
                } else ui.full(content, ui.label(plot.issue, 14, ui.appearance.warning));
                LinearLayout chart = ui.row();
                ui.flex(chart, ui.action(kind.label + "  ▾", ui.accent, ui.tint, this::choice));
                if (plot.issue.isEmpty()) {
                    ui.gap(chart, 6);
                    ui.flex(
                            chart,
                            ui.primary(
                                    "保存 PNG",
                                    () ->
                                            save(
                                                    "png",
                                                    "image/png",
                                                    out -> ChartView.png(plot, out))));
                }
                ui.full(content, chart);
                ui.gap(content, 10);
                ui.full(content, ui.label(s.columns.get(y).report(), 14, ui.ink));
                ui.full(content, ui.label("按整列统计，百分比换算为小数。", 12, ui.muted));
            } else ui.full(content, ui.label("没有找到可绘制的数值列。", 14, ui.muted));
            ui.full(content, ui.link("导出 Excel / CSV", this::export));
            ui.divider(content);
            ui.gap(content, 10);
            LinearLayout preview = ui.col();
            ui.full(content, preview);
            grid(preview, s);
        }

        void grid(LinearLayout panel, SheetData s) {
            panel.removeAllViews();
            int last = Math.min(s.rows.size(), offset + 11);
            TableLayout grid = new TableLayout(ui);
            for (int r = offset; r < last; r++) {
                int actual = r == offset ? 0 : r;
                TableRow line = new TableRow(ui);
                line.setBackgroundColor(
                        actual == 0 ? ui.tint : actual % 2 == 0 ? ui.soft : ui.card);
                for (int c = 0; c < s.width; c++) {
                    String value = s.at(actual, c);
                    TextView cell =
                            ui.label(
                                    value.length() > 90 ? value.substring(0, 90) + "…" : value,
                                    13,
                                    actual == 0 ? ui.accent : ui.ink);
                    cell.setMaxWidth(ui.dp(175));
                    cell.setMaxLines(2);
                    cell.setEllipsize(TextUtils.TruncateAt.END);
                    ui.pad(cell, 9, 7);
                    if (!value.isEmpty())
                        cell.setOnClickListener(
                                v ->
                                        ui.dialog("单元格")
                                                .setMessage(value)
                                                .setPositiveButton("关闭", null)
                                                .setNeutralButton("复制", (d, i) -> ui.copy(value))
                                                .show());
                    line.addView(cell);
                }
                grid.addView(line);
            }
            ui.full(panel, ui.sideways(grid));
            if (s.rows.size() > 11) {
                LinearLayout nav = ui.row();
                TextView prev =
                        ui.link(
                                "上一页",
                                () -> {
                                    offset -= 10;
                                    grid(panel, s);
                                    Motion.enter(panel, -8);
                                });
                TextView next =
                        ui.link(
                                "下一页",
                                () -> {
                                    offset += 10;
                                    grid(panel, s);
                                    Motion.enter(panel, 8);
                                });
                prev.setEnabled(offset > 0);
                next.setEnabled(last < s.rows.size());
                prev.setAlpha(prev.isEnabled() ? 1f : .4f);
                next.setAlpha(next.isEnabled() ? 1f : .4f);
                nav.addView(prev);
                TextView page =
                        ui.label(
                                (offset / 10 + 1) + " / " + ((s.rows.size() + 8) / 10),
                                13,
                                ui.muted);
                page.setGravity(Gravity.CENTER);
                ui.flex(nav, page);
                nav.addView(next);
                ui.full(panel, nav);
            }
        }
    }

    static void pdf(OutputStream out, String body) throws IOException {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        PdfDocument doc = new PdfDocument();
        try {
            PdfDocument.Page page = null;
            int y = 0, num = 0;
            boolean code = false;
            try {
                for (String line : body.split("\n", -1)) {
                    if (line.startsWith("```") || line.startsWith("~~~")) {
                        code = !code;
                        continue;
                    }
                    boolean heading = !code && line.matches("^#{1,6}\\s+.*");
                    String text = code ? line : OfficeFiles.plain(line);
                    int pos = 0;
                    do {
                        if (page == null || y > 781) {
                            if (page != null) {
                                doc.finishPage(page);
                                page = null;
                            }
                            if (++num > 400) throw new IOException("size");
                            page =
                                    doc.startPage(
                                            new PdfDocument.PageInfo.Builder(595, 842, num)
                                                    .create());
                            y = 60;
                            paint.setColor(0xff557269);
                            paint.setTextSize(10);
                            paint.setTypeface(Typeface.DEFAULT);
                            page.getCanvas().drawText("轻聊     /     " + num, 46, 810, paint);
                        }
                        paint.setTextSize(heading ? 17 : code ? 10 : 12);
                        paint.setTypeface(
                                heading
                                        ? Typeface.DEFAULT_BOLD
                                        : code ? Typeface.MONOSPACE : Typeface.DEFAULT);
                        paint.setColor(heading ? 0xff10695e : 0xff152f2b);
                        int count =
                                paint.breakText(
                                        text,
                                        pos,
                                        Math.min(text.length(), pos + 256),
                                        true,
                                        501,
                                        null);
                        int end = Math.min(text.length(), pos + Math.max(count, 1));
                        if (end < text.length() && Character.isLowSurrogate(text.charAt(end)))
                            end++;
                        page.getCanvas().drawText(text, pos, end, 46, y, paint);
                        pos = end;
                        y += heading ? 26 : 18;
                    } while (pos < text.length());
                    y += 4;
                }
            } finally {
                if (page != null) doc.finishPage(page);
            }
            doc.writeTo(out);
        } finally {
            doc.close();
        }
    }
}
