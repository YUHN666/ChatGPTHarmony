package com.yhn.lightchat;

import java.io.*;
import java.math.*;
import java.nio.charset.*;
import java.util.*;
import java.util.regex.*;

/** Values only. Row zero supplies labels for charts, not for CSV or workbook round trips. */
final class SheetData {
    static final int ROWS = 10000, COLS = 128, CELLS = 150000, TEXT = 2000000;
    final String name;
    final ArrayList<List<String>> rows = new ArrayList<>();
    final BitSet textCells = new BitSet();
    int width, chars, uncached;

    SheetData(String name) {
        this.name = name;
    }

    static final class Error extends IOException {
        Error(String message) {
            super(message);
        }
    }

    void add(List<String> values) throws Error {
        int columns = Math.max(width, values.size());
        if (columns > COLS || rows.size() >= ROWS || columns * (rows.size() + 1) > CELLS)
            throw new Error("表格太大，请拆分至 10,000 行、128 列和 15 万个单元格以内。");
        for (String s : values) {
            chars += s.length();
            if (s.length() > 32767 || chars > TEXT) throw new Error("表格文字过长，请缩短单元格内容或拆分工作表。");
        }
        width = columns;
        rows.add(values);
    }

    String at(int row, int column) {
        List<String> r = rows.get(row);
        return column < 0 || column >= r.size() ? "" : r.get(column);
    }

    String header(int col) {
        String s = at(0, col).trim().replace('\n', ' ');
        return s.isEmpty() ? "列 " + column(col) : s.substring(0, Math.min(60, s.length()));
    }

    static String column(int i) {
        String out = "";
        for (int n = i + 1; n > 0; n = (n - 1) / 26) out = (char) ('A' + (n - 1) % 26) + out;
        return out;
    }

    static String fmt(double v) {
        if (!Double.isFinite(v)) return "—";
        BigDecimal n =
                BigDecimal.valueOf(v)
                        .round(new MathContext(8, RoundingMode.HALF_UP))
                        .stripTrailingZeros();
        return Math.abs(v) >= 1e10 || v != 0 && Math.abs(v) < 1e-5
                ? n.toString()
                : n.toPlainString();
    }

    private static final Pattern NUM =
            Pattern.compile(
                    "[+-]?(?:(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?");

    static double number(String original) {
        String s = original.trim().replace('−', '-').replace('－', '-').replace('＋', '+');
        if (s.isEmpty() || s.length() > 80) return Double.NaN;
        boolean pct = s.endsWith("%") || s.endsWith("％");
        if (pct) s = s.substring(0, s.length() - 1).trim();
        if (!NUM.matcher(s).matches()) return Double.NaN;
        double v = Double.parseDouble(s.replace(",", "")) / (pct ? 100 : 1);
        return Math.abs(v) <= 1e100 ? v : Double.NaN;
    }

    static final class Stats {
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY, sum;
        int n;

        void accept(double v) {
            if (!Double.isFinite(v)) return;
            n++;
            min = Math.min(min, v);
            max = Math.max(max, v);
            sum += v;
        }

        String report() {
            return "有效 "
                    + n
                    + " 项    合计 "
                    + fmt(sum)
                    + "    均值 "
                    + fmt(sum / n)
                    + "\n最小 "
                    + fmt(min)
                    + "    最大 "
                    + fmt(max);
        }
    }

    final Map<Integer, Stats> columns = new LinkedHashMap<>();

    void analyze() {
        if (!columns.isEmpty()) return;
        for (int c = 0; c < width; c++) {
            Stats stats = new Stats();
            for (int r = 1; r < rows.size(); r++) stats.accept(number(at(r, c)));
            if (stats.n > 0) columns.put(c, stats);
        }
    }

    // Only complete records are sent. Local statistics use all rows, even for long sheets.
    String excerpt() {
        analyze();
        StringBuilder stats = new StringBuilder();
        for (Map.Entry<Integer, Stats> e : columns.entrySet()) {
            if (stats.length() > 3700) {
                stats.append("数值列过多，仅展示前面各列的统计。\n");
                break;
            }
            stats.append(column(e.getKey()))
                    .append(" ")
                    .append(header(e.getKey()))
                    .append(" ")
                    .append(e.getValue().report())
                    .append("\n");
        }
        StringBuilder data = new StringBuilder();
        int n = 0;
        for (List<String> row : rows) {
            String line = csvRow(row, false);
            if (data.length() + line.length() > 32000) break;
            data.append(line);
            n++;
        }
        return "工作表「"
                + name
                + "」共 "
                + rows.size()
                + " 行 × "
                + width
                + " 列，首行作表头。\n"
                + (uncached == 0 ? "" : "有 " + uncached + " 个公式没有缓存结果，保留公式文本。\n")
                + "全表数值统计（忽略空值及非数字，百分比换算为小数）\n"
                + stats
                + "CSV 数据，包含前 "
                + n
                + " 行"
                + (n < rows.size() ? "，已截取，未附上其余行的明细" : "")
                + "\n"
                + data;
    }

    static String csvRow(List<String> row, boolean safe) {
        StringJoiner line = new StringJoiner(",", "", "\r\n");
        for (String value : row) {
            String s = value.trim();
            if (safe
                    && !s.isEmpty()
                    && "=+-@＝＋－＠".indexOf(s.charAt(0)) >= 0
                    && !Double.isFinite(number(s))) value = "'" + value;
            line.add("\"" + value.replace("\"", "\"\"") + "\"");
        }
        return line.toString();
    }

    static SheetData csv(String name, byte[] raw) throws IOException {
        Charset encoding = StandardCharsets.UTF_8;
        if (raw.length >= 2 && ((raw[0] == -1 && raw[1] == -2) || (raw[0] == -2 && raw[1] == -1)))
            encoding = StandardCharsets.UTF_16;
        String s;
        try {
            s = encoding.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString();
        } catch (CharacterCodingException ex) {
            s = new String(raw, "GB18030");
        }
        if (s.startsWith("\ufeff")) s = s.substring(1);
        char sep = name.toLowerCase(Locale.ROOT).endsWith(".tsv") ? '\t' : ',';
        SheetData sheet = new SheetData(name);
        List<String> row = new ArrayList<>();
        StringBuilder value = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (quoted) {
                if (ch != '"') value.append(ch);
                else if (i + 1 < s.length() && s.charAt(i + 1) == '"') {
                    value.append('"');
                    i++;
                } else quoted = false;
            } else if (ch == '"' && value.length() == 0) quoted = true;
            else if (ch == sep || ch == '\r' || ch == '\n') {
                if (row.size() >= COLS) throw new Error("表格超过 128 列");
                row.add(value.toString());
                value.setLength(0);
                if (ch != sep) {
                    sheet.add(row);
                    row = new ArrayList<>();
                    if (ch == '\r' && i + 1 < s.length() && s.charAt(i + 1) == '\n') i++;
                }
            } else value.append(ch);
            if (value.length() > 32767) throw new Error("单元格超过 32,767 字符");
        }
        if (quoted) throw new Error("CSV 引号不匹配，请检查文件");
        if (value.length() > 0 || !row.isEmpty() || s.endsWith("\"\"")) {
            row.add(value.toString());
            sheet.add(row);
        }
        if (sheet.rows.isEmpty()) throw new Error("表格为空");
        return sheet;
    }

    static List<SheetData> tables(String answer) throws Error {
        List<SheetData> result = new ArrayList<>();
        String[] lines = answer.split("\n");
        String fence = "";
        for (int i = 0; i + 1 < lines.length; i++) {
            String line = lines[i].trim();
            if (!fence.isEmpty()) {
                if (line.startsWith(fence)) fence = "";
                continue;
            }
            if (line.startsWith("```") || line.startsWith("~~~")) {
                fence = line.substring(0, 3);
                continue;
            }
            if (!line.contains("|") || !Markdown.separator(lines[i + 1], COLS)) continue;
            SheetData table = new SheetData("表格 " + (result.size() + 1));
            table.add(markdownRow(line));
            i++;
            while (i + 1 < lines.length && lines[i + 1].contains("|"))
                table.add(markdownRow(lines[++i]));
            result.add(table);
            if (result.size() > 32) throw new Error("表格数量过多，请分段生成");
        }
        return result;
    }

    private static List<String> markdownRow(String line) throws Error {
        String[] cells = Markdown.cells(line, COLS);
        if (cells.length > COLS || cells.length == 0) throw new Error("回复表格列数过多，请拆分后再导出。");
        for (int i = 0; i < cells.length; i++) {
            String s = cells[i].trim();
            if (s.length() >= 4 && s.startsWith("**") && s.endsWith("**"))
                s = s.substring(2, s.length() - 2);
            cells[i] = s.replace("<br>", "\n").replace("<br/>", "\n");
        }
        return Arrays.asList(cells);
    }
}
