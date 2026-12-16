package com.yhn.lightchat;

import java.util.*;

final class DataPlot {
    enum Kind {
        LINE("折线图"),
        BAR("柱状图"),
        SCATTER("散点图"),
        PIE("饼图");
        final String label;

        Kind(String s) {
            label = s;
        }
    }

    static final class Point {
        final String label;
        final double x, y;

        Point(String label, double x, double y) {
            this.label = label;
            this.x = x;
            this.y = y;
        }
    }

    final Kind kind;
    final String xName, yName;
    final List<Point> points = new ArrayList<>();
    final SheetData.Stats xs = new SheetData.Stats(), ys = new SheetData.Stats();
    boolean numeric;
    int skipped;
    String issue = "";

    DataPlot(SheetData t, int x, int y, Kind kind) {
        this.kind = kind;
        xName = x < 0 ? "序号" : t.header(x);
        yName = t.header(y);
        numeric = kind == Kind.SCATTER || kind == Kind.LINE;
        for (int i = 1; i < t.rows.size(); i++) {
            String label = x < 0 ? Integer.toString(i) : t.at(i, x);
            double a = SheetData.number(label), b = SheetData.number(t.at(i, y));
            if (!Double.isFinite(b) || kind == Kind.SCATTER && !Double.isFinite(a)) {
                skipped++;
                continue;
            }
            if (!Double.isFinite(a)) numeric = false;
            xs.accept(a);
            ys.accept(b);
            points.add(new Point(label.isEmpty() ? Integer.toString(i) : label, a, b));
        }
        if (points.isEmpty()) issue = kind == Kind.SCATTER ? "散点图需要两列数值，请更换横轴。" : "没有数值可绘制";
        else if (kind == Kind.PIE && (ys.min < 0 || ys.sum <= 0)) issue = "饼图要求数值非负且合计大于零。";
        else if (kind == Kind.PIE && points.size() > 8) issue = "饼图最多显示 8 项，请切换图形。";
        else if (kind == Kind.BAR && points.size() > 60) issue = "柱状图最多显示 60 项，请切换至折线图或散点图。";
    }

    double low() {
        return kind == Kind.BAR ? Math.min(0, ys.min) : ys.min;
    }

    double high() {
        return kind == Kind.BAR ? Math.max(0, ys.max) : ys.max;
    }

    double ratioX(int i) {
        return numeric
                ? (xs.max == xs.min ? .5 : (points.get(i).x - xs.min) / (xs.max - xs.min))
                : (i + .5) / points.size();
    }

    double ratioY(double v) {
        return high() == low() ? .5 : (v - low()) / (high() - low());
    }
}
