package com.yhn.lightchat;

import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;

import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.zip.*;

import javax.xml.parsers.SAXParserFactory;

/**
 * Reads values from visible OOXML worksheets. Never resolves external parts or evaluates formulas.
 */
final class WorkbookReader {
    private final Map<String, byte[]> files = new HashMap<>();
    private final List<String> shared = new ArrayList<>();
    private final List<Integer> formats = new ArrayList<>();
    private final Map<Integer, Integer> custom = new HashMap<>();
    private boolean date1904;

    private static SheetData.Error bad() {
        return new SheetData.Error("无法读取工作簿，请另存为未加密的标准 XLSX 文件。");
    }

    static boolean accepts(String name) {
        return name.toLowerCase(Locale.ROOT).matches(".*\\.(xlsx|xlsm|csv|tsv|xls)");
    }

    static List<SheetData> parse(String name, byte[] raw) throws IOException {
        String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        if (ext.equals("xls")) throw new SheetData.Error("旧版 XLS 请先另存为 XLSX 或 CSV 再导入。");
        if (ext.equals("csv") || ext.equals("tsv"))
            return Collections.singletonList(SheetData.csv(name, raw));
        try {
            return new WorkbookReader().read(raw);
        } catch (SheetData.Error e) {
            throw e;
        } catch (SAXException e) {
            if (e.getException() instanceof SheetData.Error)
                throw (SheetData.Error) e.getException();
            throw bad();
        } catch (Exception e) {
            throw bad();
        }
    }

    private List<SheetData> read(byte[] raw) throws Exception {
        int total = 0, count = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(raw))) {
            byte[] buf = new byte[16384];
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (++count > 2048) throw bad();
                String key = entry.getName();
                boolean keep =
                        key.matches(
                                "xl/(workbook\\.xml|_rels/workbook\\.xml\\.rels|sharedStrings\\.xml|styles\\.xml|worksheets/[^/]+\\.xml)");
                ByteArrayOutputStream part = new ByteArrayOutputStream();
                for (int n; (n = zip.read(buf)) != -1; ) {
                    total += n;
                    if (total > 24 * 1024 * 1024)
                        throw new SheetData.Error("工作簿解压后超过 24 MiB，请拆分或去掉嵌入图片。");
                    if (keep) part.write(buf, 0, n);
                }
                if (keep && files.put(key, part.toByteArray()) != null) throw bad();
            }
        }
        Map<String, String> targets = new HashMap<>();
        xml(
                "xl/_rels/workbook.xml.rels",
                new Reader() {
                    void start(String tag, Attributes a) {
                        if (tag.equals("Relationship")
                                && attr(a, "Type").endsWith("/worksheet")
                                && !"External".equals(attr(a, "TargetMode"))) {
                            String path = attr(a, "Target");
                            targets.put(
                                    attr(a, "Id"),
                                    path.startsWith("/") ? path.substring(1) : "xl/" + path);
                        }
                    }
                });
        Map<String, String> sheets = new LinkedHashMap<>();
        xml(
                "xl/workbook.xml",
                new Reader() {
                    void start(String tag, Attributes a) {
                        if (tag.equals("workbookPr"))
                            date1904 = Arrays.asList("1", "true").contains(attr(a, "date1904"));
                        if (tag.equals("sheet")
                                && !attr(a, "state").toLowerCase(Locale.ROOT).contains("hidden")) {
                            String target = targets.get(attr(a, "id"));
                            if (target != null) sheets.put(attr(a, "name"), target);
                        }
                    }
                });
        if (sheets.size() > 32) throw new SheetData.Error("最多读取 32 张可见工作表，请拆分文件。");
        if (files.containsKey("xl/sharedStrings.xml"))
            xml(
                    "xl/sharedStrings.xml",
                    new Reader() {
                        void start(String tag, Attributes a) {
                            if (tag.equals("si")) value.setLength(0);
                        }

                        void end(String tag) throws IOException {
                            if (tag.equals("si")) {
                                if (shared.size() >= SheetData.CELLS) throw bad();
                                shared.add(value.toString());
                            }
                        }
                    });
        if (files.containsKey("xl/styles.xml"))
            xml(
                    "xl/styles.xml",
                    new Reader() {
                        boolean xf;

                        void start(String tag, Attributes a) {
                            if (tag.equals("numFmt")) {
                                String pattern =
                                        attr(a, "formatCode")
                                                .toLowerCase(Locale.ROOT)
                                                .replaceAll("\"[^\"]*\"", "")
                                                .replaceAll("\\[[^\\]]*\\]", "");
                                boolean date =
                                        pattern.contains("yy")
                                                || pattern.contains("dd")
                                                || pattern.contains("m/d");
                                boolean time = pattern.contains("h:") || pattern.contains(":ss");
                                custom.put(
                                        integer(a, "numFmtId", 0),
                                        date
                                                ? (time ? 22 : 14)
                                                : time ? 20 : pattern.contains("%") ? 9 : 0);
                            }
                            if (tag.equals("cellXfs")) xf = true;
                            if (xf && tag.equals("xf")) formats.add(integer(a, "numFmtId", 0));
                        }

                        void end(String tag) {
                            if (tag.equals("cellXfs")) xf = false;
                        }
                    });
        List<SheetData> result = new ArrayList<>();
        int cells = 0, chars = 0;
        for (Map.Entry<String, String> entry : sheets.entrySet()) {
            SheetData s = new SheetData(entry.getKey());
            xml(entry.getValue(), new SheetReader(s));
            if (s.width == 0 || s.chars == 0) continue;
            cells += s.width * s.rows.size();
            chars += s.chars;
            if (cells > SheetData.CELLS || chars > SheetData.TEXT)
                throw new SheetData.Error("工作簿内容过多，请拆分后再导入。");
            result.add(s);
        }
        if (result.isEmpty()) throw new SheetData.Error("没有可读取的可见工作表");
        return result;
    }

    private static int integer(Attributes a, String key, int fallback) {
        String s = attr(a, key);
        return s.isEmpty() ? fallback : Integer.parseInt(s);
    }

    private static String attr(Attributes a, String key) {
        for (int i = 0; i < a.getLength(); i++)
            if (key.equals(a.getLocalName(i))) return a.getValue(i);
        return "";
    }

    private void xml(String path, Reader handler) throws Exception {
        byte[] raw = files.remove(path);
        if (raw == null) throw bad();
        String text =
                new String(
                        raw,
                        raw.length > 1 && (raw[0] == -1 || raw[0] == -2)
                                ? StandardCharsets.UTF_16
                                : StandardCharsets.UTF_8);
        if (text.contains("<!DOCTYPE") || text.contains("<!ENTITY") || text.indexOf('\0') >= 0)
            throw bad();
        SAXParserFactory factory = SAXParserFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.newSAXParser()
                .parse(
                        new InputSource(
                                new StringReader(
                                        text.startsWith("\ufeff") ? text.substring(1) : text)),
                        handler);
    }

    private static class Reader extends DefaultHandler {
        final StringBuilder value = new StringBuilder(), formula = new StringBuilder();
        int depth;
        boolean reading, expression, phonetic;

        void start(String tag, Attributes attrs) throws IOException {}

        void end(String tag) throws IOException {}

        public InputSource resolveEntity(String pub, String sys) throws SAXException {
            throw new SAXException();
        }

        public void startElement(String uri, String tag, String q, Attributes a)
                throws SAXException {
            if (++depth > 64) throw new SAXException();
            if (tag.equals("rPh")) phonetic = true;
            if (tag.equals("t") || tag.equals("v")) reading = true;
            if (tag.equals("f")) expression = true;
            try {
                start(tag, a);
            } catch (IOException e) {
                throw new SAXException(e);
            }
        }

        public void characters(char[] c, int start, int n) throws SAXException {
            if (reading && !phonetic) value.append(c, start, n);
            if (expression) formula.append(c, start, n);
            if (value.length() > 32767 || formula.length() > 32767) throw new SAXException();
        }

        public void endElement(String uri, String tag, String q) throws SAXException {
            depth--;
            if (tag.equals("rPh")) phonetic = false;
            if (tag.equals("t") || tag.equals("v")) reading = false;
            if (tag.equals("f")) expression = false;
            try {
                end(tag);
            } catch (IOException e) {
                throw new SAXException(e);
            }
        }
    }

    private final class SheetReader extends Reader {
        final SheetData sheet;
        List<String> row;
        String type;
        int col, style;
        boolean hasFormula;

        SheetReader(SheetData s) {
            sheet = s;
        }

        void start(String tag, Attributes a) throws IOException {
            if (tag.equals("row")) {
                int index = integer(a, "r", sheet.rows.size() + 1) - 1;
                if (index < sheet.rows.size() || index >= SheetData.ROWS)
                    throw new SheetData.Error("工作表超过行数限制，请先去掉多余的空白行。");
                while (sheet.rows.size() < index) sheet.add(Collections.emptyList());
                row = new ArrayList<>();
            }
            if (tag.equals("c") && row != null) {
                String ref = attr(a, "r");
                col = 0;
                for (int k = 0; k < ref.length() && Character.isLetter(ref.charAt(k)); k++) {
                    col = col * 26 + Character.toUpperCase(ref.charAt(k)) - 'A' + 1;
                    if (col > 16384) throw bad();
                }
                col = col == 0 ? row.size() : col - 1;
                type = attr(a, "t");
                style = integer(a, "s", 0);
                value.setLength(0);
                formula.setLength(0);
                hasFormula = false;
            }
            if (tag.equals("f")) hasFormula = true;
        }

        void end(String tag) throws IOException {
            if (row == null) return;
            if (tag.equals("c")) {
                String s = value.toString();
                if (s.isEmpty() && hasFormula) {
                    s = formula.length() == 0 ? "[无缓存结果]" : "=" + formula;
                    sheet.uncached++;
                } else if (!s.isEmpty()) {
                    if (type.equals("s")) s = shared.get(Integer.parseInt(s));
                    else if (type.equals("b")) s = s.equals("1") ? "TRUE" : "FALSE";
                    else if (type.isEmpty() || type.equals("n")) s = format(s, style);
                }
                if (s.isEmpty()) return;
                if (col >= SheetData.COLS) throw new SheetData.Error("工作表超过 128 列，请拆分后导入。");
                if (col < row.size()) throw bad();
                while (row.size() < col) row.add("");
                if (type.equals("s") || type.equals("inlineStr") || type.equals("str"))
                    sheet.textCells.set(sheet.rows.size() * SheetData.COLS + col);
                row.add(s);
            } else if (tag.equals("row")) {
                sheet.add(row);
                row = null;
            }
        }
    }

    private String format(String s, int style) {
        if (style < 0 || style >= formats.size() || s.length() > 64) return s;
        int f = formats.get(style);
        f = custom.getOrDefault(f, f);
        if (f == 9 || f == 10) {
            BigDecimal n = new BigDecimal(s);
            return Math.abs((long) n.scale()) < 400
                    ? n.movePointRight(2).stripTrailingZeros().toPlainString() + "%"
                    : s;
        }
        if (f >= 14 && f <= 22 || f >= 45 && f <= 47) {
            double v = Double.parseDouble(s);
            if (v < 0 || v > 2958465) return s;
            long seconds = Math.round(v * 86400);
            long days = seconds / 86400;
            String time = LocalTime.ofSecondOfDay(seconds % 86400).toString();
            if (f >= 18 && f <= 21 || f >= 45) return time;
            String date =
                    (!date1904 && days == 60)
                            ? "1900-02-29"
                            : (date1904 ? LocalDate.of(1904, 1, 1) : LocalDate.of(1899, 12, 31))
                                    .plusDays(!date1904 && days > 60 ? days - 1 : days)
                                    .toString();
            return f == 22 ? date + " " + time : date;
        }
        return s;
    }
}
