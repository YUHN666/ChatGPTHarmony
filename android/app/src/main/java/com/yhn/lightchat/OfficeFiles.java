package com.yhn.lightchat;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.*;
import java.util.*;
import java.util.zip.*;

final class OfficeFiles {
    private static final String REL =
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String SHEET = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String XML =
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>";

    static String escape(String text) {
        return text.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\uFFFE\\uFFFF]", "")
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static void part(ZipOutputStream zip, String name, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(XML.getBytes(UTF_8));
        zip.write(text.getBytes(UTF_8));
        zip.closeEntry();
    }

    private static String rel(int i, String type, String path) {
        return "<Relationship Id=\"rId"
                + i
                + "\" Type=\""
                + REL
                + "/"
                + type
                + "\" Target=\""
                + path
                + "\"/>";
    }

    private static String rels(String list) {
        return "<Relationships"
                + " xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + list
                + "</Relationships>";
    }

    private static String type(String path, String type) {
        return "<Override PartName=\"/"
                + path
                + "\" ContentType=\"application/vnd.openxmlformats-officedocument."
                + type
                + "+xml\"/>";
    }

    private static void root(ZipOutputStream zip, String main, String overrides)
            throws IOException {
        part(zip, "_rels/.rels", rels(rel(1, "officeDocument", main)));
        part(
                zip,
                "[Content_Types].xml",
                "<Types"
                    + " xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default"
                    + " Extension=\"rels\""
                    + " ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default"
                    + " Extension=\"xml\" ContentType=\"application/xml\"/>"
                        + overrides
                        + "</Types>");
    }

    static void csv(OutputStream out, SheetData s) throws IOException {
        out.write("\ufeff".getBytes(UTF_8));
        for (List<String> row : s.rows) out.write(SheetData.csvRow(row, true).getBytes(UTF_8));
    }

    static void xlsx(OutputStream out, List<SheetData> sheets) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            StringBuilder wb =
                    new StringBuilder(
                            "<workbook xmlns=\"" + SHEET + "\" xmlns:r=\"" + REL + "\"><sheets>");
            StringBuilder relations = new StringBuilder(),
                    types = new StringBuilder(type("xl/workbook.xml", "spreadsheetml.sheet.main"));
            Set<String> names = new HashSet<>();
            int id = 0;
            for (SheetData sheet : sheets) {
                id++;
                String name = sheet.name.replaceAll("[\\\\/:*?\\[\\]']", " ").trim();
                if (name.isEmpty()) name = "表格";
                name = name.substring(0, Math.min(name.length(), 31));
                if (!names.add(name.toLowerCase(Locale.ROOT))) {
                    name = "Sheet" + id;
                    while (!names.add(name.toLowerCase(Locale.ROOT))) name += "_";
                }
                wb.append("<sheet name=\"")
                        .append(escape(name))
                        .append("\" sheetId=\"")
                        .append(id)
                        .append("\" r:id=\"rId")
                        .append(id)
                        .append("\"/>");
                String path = "worksheets/sheet" + id + ".xml";
                relations.append(rel(id, "worksheet", path));
                types.append(type("xl/" + path, "spreadsheetml.worksheet"));
                worksheet(zip, "xl/" + path, sheet);
            }
            relations.append(rel(id + 1, "styles", "styles.xml"));
            types.append(type("xl/styles.xml", "spreadsheetml.styles"));
            part(zip, "xl/workbook.xml", wb.append("</sheets></workbook>").toString());
            part(zip, "xl/_rels/workbook.xml.rels", rels(relations.toString()));
            part(
                    zip,
                    "xl/styles.xml",
                    "<styleSheet xmlns=\""
                            + SHEET
                            + "\"><fonts count=\"2\"><font><sz val=\"11\"/><name"
                            + " val=\"Calibri\"/></font><font><b/><color rgb=\"FFFFFFFF\"/><sz"
                            + " val=\"11\"/><name val=\"Calibri\"/></font></fonts><fills"
                            + " count=\"3\"><fill><patternFill"
                            + " patternType=\"none\"/></fill><fill><patternFill"
                            + " patternType=\"gray125\"/></fill><fill><patternFill"
                            + " patternType=\"solid\"><fgColor rgb=\"FF10695E\"/><bgColor"
                            + " indexed=\"64\"/></patternFill></fill></fills><borders"
                            + " count=\"1\"><border/></borders><cellStyleXfs count=\"1\"><xf"
                            + " numFmtId=\"0\" fontId=\"0\" fillId=\"0\""
                            + " borderId=\"0\"/></cellStyleXfs><cellXfs count=\"3\"><xf xfId=\"0\""
                            + " fontId=\"0\" fillId=\"0\" borderId=\"0\" numFmtId=\"0\"/><xf"
                            + " xfId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"0\" numFmtId=\"0\""
                            + " applyFont=\"1\" applyFill=\"1\"/><xf xfId=\"0\" fontId=\"0\""
                            + " fillId=\"0\" borderId=\"0\" numFmtId=\"10\""
                            + " applyNumberFormat=\"1\"/></cellXfs><cellStyles"
                            + " count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\""
                            + " builtinId=\"0\"/></cellStyles></styleSheet>");
            root(zip, "xl/workbook.xml", types.toString());
        }
    }

    private static void worksheet(ZipOutputStream zip, String path, SheetData sheet)
            throws IOException {
        zip.putNextEntry(new ZipEntry(path));
        Writer writer = new BufferedWriter(new OutputStreamWriter(zip, UTF_8));
        writer.write(
                XML
                        + "<worksheet xmlns=\""
                        + SHEET
                        + "\"><sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\""
                        + " topLeftCell=\"A2\" activePane=\"bottomLeft\""
                        + " state=\"frozen\"/></sheetView></sheetViews><cols>");
        for (int c = 0; c < sheet.width; c++) {
            int width = 12;
            for (int r = 0; r < Math.min(sheet.rows.size(), 150); r++) {
                String v = sheet.at(r, c);
                int n = 3;
                for (int j = 0; j < v.length() && n < 50; j++) n += v.charAt(j) > 127 ? 2 : 1;
                width = Math.max(width, n);
            }
            writer.write(
                    "<col min=\""
                            + (c + 1)
                            + "\" max=\""
                            + (c + 1)
                            + "\" width=\""
                            + width
                            + "\" customWidth=\"1\"/>");
        }
        writer.write("</cols><sheetData>");
        for (int r = 0; r < sheet.rows.size(); r++) {
            writer.write(
                    "<row r=\""
                            + (r + 1)
                            + "\""
                            + (r == 0 ? " ht=\"25\" customHeight=\"1\"" : "")
                            + ">");
            for (int c = 0; c < sheet.rows.get(r).size(); c++) {
                String v = sheet.at(r, c);
                if (v.isEmpty() && r != 0) continue;
                String ref = SheetData.column(c) + (r + 1);
                double number = SheetData.number(v);
                boolean numeric =
                        Double.isFinite(number)
                                && (v.length() <= 15 || v.matches(".*[.eE].*"))
                                && !v.matches("0\\d.*")
                                && !sheet.textCells.get(r * SheetData.COLS + c);
                if (numeric) {
                    boolean pct = v.endsWith("%") || v.endsWith("％");
                    writer.write(
                            "<c r=\""
                                    + ref
                                    + "\" s=\""
                                    + (r == 0 ? 1 : pct ? 2 : 0)
                                    + "\"><v>"
                                    + java.math.BigDecimal.valueOf(number)
                                            .stripTrailingZeros()
                                            .toString()
                                    + "</v></c>");
                } else
                    writer.write(
                            "<c r=\""
                                    + ref
                                    + "\" s=\""
                                    + (r == 0 ? 1 : 0)
                                    + "\" t=\"inlineStr\"><is><t xml:space=\"preserve\">"
                                    + escape(v)
                                    + "</t></is></c>");
            }
            writer.write("</row>");
        }
        writer.write("</sheetData>");
        if (sheet.width > 0)
            writer.write(
                    "<autoFilter ref=\"A1:"
                            + SheetData.column(sheet.width - 1)
                            + sheet.rows.size()
                            + "\"/>");
        writer.write("</worksheet>");
        writer.flush();
        zip.closeEntry();
    }

    static String plain(String line) {
        return line.replaceFirst("^#{1,6}\\s+", "").replace("**", "").replaceFirst("^[-*] ", "• ");
    }

    private static void paragraph(
            StringBuilder doc, String text, int size, String color, boolean bold) {
        doc.append(
                "<w:p><w:pPr><w:spacing w:after=\"110\""
                        + " w:before=\"70\"/></w:pPr><w:r><w:rPr><w:rFonts w:ascii=\"Calibri\""
                        + " w:eastAsia=\"Microsoft YaHei\"/>");
        if (bold) doc.append("<w:b/>");
        doc.append("<w:color w:val=\"")
                .append(color)
                .append("\"/><w:sz w:val=\"")
                .append(size)
                .append("\"/></w:rPr><w:t xml:space=\"preserve\">")
                .append(escape(text))
                .append("</w:t></w:r></w:p>");
    }

    static void docx(OutputStream out, String body) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            root(
                    zip,
                    "word/document.xml",
                    type("word/document.xml", "wordprocessingml.document.main"));
            StringBuilder doc =
                    new StringBuilder(
                            "<w:document"
                                + " xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>");
            String[] lines = body.split("\n");
            boolean code = false;
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i];
                if (line.startsWith("```") || line.startsWith("~~~")) {
                    code = !code;
                    continue;
                }
                if (!code
                        && line.contains("|")
                        && i + 1 < lines.length
                        && Markdown.separator(lines[i + 1], SheetData.COLS)
                        && Markdown.cells(line, SheetData.COLS).length > 0) {
                    int count = Markdown.cells(line, SheetData.COLS).length;
                    doc.append(
                            "<w:tbl><w:tblPr><w:tblW w:w=\"5000\""
                                    + " w:type=\"pct\"/></w:tblPr><w:tblGrid>");
                    for (int c = 0; c < count; c++)
                        doc.append("<w:gridCol w:w=\"").append(9000 / count).append("\"/>");
                    doc.append("</w:tblGrid>");
                    int n = 0;
                    while (i < lines.length && lines[i].contains("|")) {
                        if (n == 1) {
                            i++;
                            n++;
                            continue;
                        }
                        String[] cells = Markdown.cells(lines[i++], SheetData.COLS);
                        doc.append("<w:tr>");
                        for (int c = 0; c < count; c++) {
                            doc.append("<w:tc><w:tcPr><w:shd w:fill=\"")
                                    .append(n == 0 ? "10695E" : n % 2 == 0 ? "E7F3F0" : "F4F9F8")
                                    .append("\"/></w:tcPr>");
                            paragraph(
                                    doc,
                                    c < cells.length ? plain(cells[c].trim()) : "",
                                    20,
                                    n == 0 ? "FFFFFF" : "18332E",
                                    n == 0);
                            doc.append("</w:tc>");
                        }
                        doc.append("</w:tr>");
                        n++;
                    }
                    i--;
                    doc.append("</w:tbl><w:p/>");
                    continue;
                }
                boolean heading = !code && line.matches("^#{1,6}\\s+.*");
                paragraph(
                        doc,
                        code ? line : plain(line),
                        heading ? 32 : 22,
                        heading ? "10695E" : "18332E",
                        heading);
            }
            doc.append(
                    "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1200\""
                            + " w:bottom=\"1200\" w:left=\"1200\""
                            + " w:right=\"1200\"/></w:sectPr></w:body></w:document>");
            part(zip, "word/document.xml", doc.toString());
        }
    }
}
