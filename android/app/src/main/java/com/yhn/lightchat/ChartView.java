package com.yhn.lightchat;

import android.graphics.*;
import android.view.View;

import java.io.*;
import java.util.Locale;

final class ChartView extends View {
    final DataPlot plot;
    final MainActivity ui;
    private static final int[] PIE = {
        0xff10796e,
        0xff4276b8,
        0xffd18c31,
        0xff9063bb,
        0xffd26669,
        0xff49aaa2,
        0xff748c42,
        0xff62778a
    };

    ChartView(MainActivity ui, DataPlot plot) {
        super(ui);
        this.ui = ui;
        this.plot = plot;
        setContentDescription(
                plot.kind.label
                        + "，"
                        + plot.xName
                        + "，"
                        + plot.yName
                        + "，"
                        + plot.points.size()
                        + " 项。"
                        + plot.ys.report());
    }

    @Override
    protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        setMeasuredDimension(width, width * 2 / 3);
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        drawPlot(c, plot, getWidth(), ui.card, ui.ink, ui.muted, ui.line, ui.accent);
    }

    static void png(DataPlot p, OutputStream out) throws IOException {
        Bitmap bmp = Bitmap.createBitmap(1800, 1200, Bitmap.Config.ARGB_8888);
        try {
            drawPlot(
                    new Canvas(bmp),
                    p,
                    1800,
                    Color.WHITE,
                    0xff163533,
                    0xff48645e,
                    0xffd9e7e4,
                    0xff08786b);
            if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException();
        } finally {
            bmp.recycle();
        }
    }

    private static String fit(String s, Paint p, float width) {
        String label = s.replace('\n', ' ').trim();
        if (p.measureText(label) <= width) return label;
        return label.substring(0, p.breakText(label, true, width - p.measureText("…"), null)) + "…";
    }

    private static String tick(double d) {
        if (d == 0) return "0";
        if (Math.abs(d) >= 1e5 || Math.abs(d) < .001) return String.format(Locale.ROOT, "%.2g", d);
        return new java.math.BigDecimal(SheetData.fmt(d))
                .round(new java.math.MathContext(4))
                .stripTrailingZeros()
                .toPlainString();
    }

    static void drawPlot(
            Canvas c, DataPlot d, int width, int bg, int ink, int muted, int grid, int accent) {
        c.save();
        float scale = width / 900f;
        c.scale(scale, scale);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        c.drawColor(bg);
        p.setColor(ink);
        p.setTextSize(40);
        p.setFakeBoldText(true);
        c.drawText(fit(d.yName, p, 625), 25, 58, p);
        p.setTextAlign(Paint.Align.RIGHT);
        p.setTextSize(29);
        p.setColor(accent);
        c.drawText(d.kind.label + " · " + d.points.size() + " 项", 872, 55, p);
        p.setFakeBoldText(false);
        p.setTextSize(28);
        int n = d.points.size();
        if (d.kind == DataPlot.Kind.PIE) {
            RectF ring = new RectF(32, 122, 442, 532);
            float angle = -90;
            for (int i = 0; i < n; i++) {
                DataPlot.Point point = d.points.get(i);
                float percent = (float) (point.y / d.ys.sum * 100);
                p.setColor(PIE[i]);
                c.drawArc(ring, angle, percent * 3.6f, true, p);
                angle += percent * 3.6f;
                float y = 330 + (i - (n - 1) * .5f) * 56;
                c.drawCircle(489, y - 10, 12, p);
                p.setColor(ink);
                p.setTextAlign(Paint.Align.LEFT);
                c.drawText(fit(point.label, p, 212), 515, y, p);
                p.setTextAlign(Paint.Align.RIGHT);
                c.drawText(String.format(Locale.ROOT, "%.1f%%", percent), 875, y, p);
            }
            p.setColor(bg);
            c.drawCircle(237, 327, 110, p);
            p.setTextAlign(Paint.Align.CENTER);
            p.setColor(muted);
            c.drawText("合计", 237, 310, p);
            p.setColor(ink);
            p.setTextSize(33);
            c.drawText(tick(d.ys.sum), 237, 358, p);
            c.restore();
            return;
        }

        final float left = 157, top = 112, w = 696, h = 342;
        for (int i = 0; i <= 4; i++) {
            if (d.high() == d.low() && i != 2) continue;
            float y = top + h * (1 - i / 4f);
            p.setStrokeWidth(2);
            p.setColor(grid);
            c.drawLine(left, y, left + w, y, p);
            p.setColor(muted);
            p.setTextAlign(Paint.Align.RIGHT);
            String label = tick(d.low() + (d.high() - d.low()) * i / 4);
            p.setTextSize(27);
            if (p.measureText(label) > 130) p.setTextSize(22);
            c.drawText(label, left - 15, y + 9, p);
        }
        p.setTextSize(28);
        p.setTextAlign(Paint.Align.CENTER);
        if (d.low() < 0 && d.high() > 0) {
            float zero = top + h * (float) (1 - d.ratioY(0));
            c.drawLine(left, zero, left + w, zero, p);
        }
        int ticks = d.numeric ? (d.xs.max == d.xs.min ? 1 : 4) : Math.min(n, 4);
        for (int i = 0; i < ticks; i++) {
            double f = ticks == 1 ? .5 : (double) i / (ticks - 1);
            int k = (int) Math.round(f * (n - 1));
            String label =
                    d.numeric ? tick(d.xs.min + f * (d.xs.max - d.xs.min)) : d.points.get(k).label;
            float x = left + w * (float) (d.numeric ? f : d.ratioX(k));
            c.drawText(fit(label, p, 164), Math.min(x, 810), 509, p);
        }
        c.drawText(fit(d.xName, p, 680), left + w / 2, 574, p);
        p.setColor(accent);
        p.setStrokeWidth(n > 500 ? 2 : 5);
        p.setStrokeCap(Paint.Cap.ROUND);
        float lastX = 0, lastY = 0;
        for (int i = 0; i < n; i++) {
            float x = left + w * (float) d.ratioX(i),
                    y = top + h * (float) (1 - d.ratioY(d.points.get(i).y));
            if (d.kind == DataPlot.Kind.BAR) {
                float half = Math.min(60, w / n * .34f), zero = top + h * (float) (1 - d.ratioY(0));
                c.drawRect(x - half, Math.min(y, zero), x + half, Math.max(y, zero), p);
            } else {
                if (i > 0 && d.kind == DataPlot.Kind.LINE) c.drawLine(lastX, lastY, x, y, p);
                if (d.kind == DataPlot.Kind.SCATTER || n < 60)
                    c.drawCircle(x, y, n > 300 ? 3 : 7, p);
            }
            lastX = x;
            lastY = y;
        }
        c.restore();
    }
}
