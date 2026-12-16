package com.yhn.lightchat;

import static com.yhn.lightchat.Offline.*;
import static com.yhn.lightchat.Protocol.*;

import static java.nio.charset.StandardCharsets.UTF_8;

import org.json.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

public class OfficeOffline {
    static byte[] workbook(String xml, String strings) throws Exception {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(data)) {
            entry(
                    zip,
                    "xl/workbook.xml",
                    "<workbook xmlns:r='r'><sheets><sheet name='A'"
                            + " r:id='rel1'/></sheets></workbook>");
            entry(
                    zip,
                    "xl/_rels/workbook.xml.rels",
                    "<Relationships><Relationship Type='test/worksheet' Id='rel1'"
                            + " Target='worksheets/sheet1.xml'/></Relationships>");
            entry(zip, "xl/sharedStrings.xml", strings);
            entry(zip, "xl/worksheets/sheet1.xml", xml);
        }
        return data.toByteArray();
    }

    static void entry(ZipOutputStream zip, String path, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(text.getBytes(UTF_8));
        zip.closeEntry();
    }

    public static void main(String[] args) throws Exception {
        String input =
                "\ufeff类目,数值,说明,编号\r\n"
                        + "甲,-23,\"第一行\n"
                        + "第二行\",00123\r\n"
                        + "乙,15,\"a,b\",\r\n"
                        + "丙,,\"a\"\"b\",=1+2\r\n"
                        + "丁,1.5,示例,1234567890123456789\r\n";
        SheetData csv = WorkbookReader.parse("样本.CSV", input.getBytes(UTF_8)).get(0);
        check(csv.rows.size() == 5 && csv.width == 4 && csv.at(1, 2).equals("第一行\n第二行"));
        check(csv.at(2, 2).equals("a,b") && csv.at(3, 2).equals("a\"b"));
        check(
                WorkbookReader.parse("表格.tsv", "标签\t金额\n第一\t10".getBytes("GB18030"))
                        .get(0)
                        .at(1, 0)
                        .equals("第一"));
        check(SheetData.column(0).equals("A") && SheetData.column(127).equals("DX"));
        check(
                SheetData.number("1,234.50") == 1234.5
                        && SheetData.number("50%") == 0.5
                        && SheetData.number("1.2e3") == 1200);
        check(Double.isNaN(SheetData.number("1,2")) && Double.isNaN(SheetData.number("NaN")));
        check(SheetData.number("−12.5") == -12.5 && SheetData.number("＋25％") == .25);
        csv.analyze();
        check(csv.columns.get(1).n == 3 && csv.columns.get(1).sum == -6.5);
        check(csv.columns.get(1).min == -23 && csv.columns.get(1).max == 15);
        check(csv.excerpt().contains("数值") && csv.excerpt().contains("合计 -6.5"));
        DataPlot plot = new DataPlot(csv, 0, 1, DataPlot.Kind.BAR);
        check(
                plot.points.size() == 3
                        && plot.skipped == 1
                        && !plot.numeric
                        && plot.issue.isEmpty());
        check(plot.ratioY(-23) == 0 && plot.ratioY(15) == 1 && plot.ratioY(0) > 0);
        check(!new DataPlot(csv, 0, 1, DataPlot.Kind.PIE).issue.isEmpty());
        check(!new DataPlot(csv, 0, 1, DataPlot.Kind.SCATTER).issue.isEmpty());
        SheetData simple = SheetData.csv("freq", "频率,增益\n1,0\n2,0\n11,0".getBytes(UTF_8));
        DataPlot scatter = new DataPlot(simple, 0, 1, DataPlot.Kind.SCATTER);
        check(scatter.ratioX(1) == .1 && scatter.ratioY(0) == .5);
        check(!new DataPlot(simple, 0, 1, DataPlot.Kind.PIE).issue.isEmpty());
        check(new DataPlot(simple, -1, 0, DataPlot.Kind.PIE).issue.isEmpty());
        SheetData series =
                SheetData.csv("series", ("A,B\n" + "abc,3\n".repeat(9000)).getBytes(UTF_8));
        check(!new DataPlot(series, 0, 1, DataPlot.Kind.BAR).issue.isEmpty());
        check(series.excerpt().contains("已截取") && series.excerpt().contains("27000"));
        reject(() -> SheetData.csv("bad", "\"abc".getBytes(UTF_8)));
        reject(() -> WorkbookReader.parse("a.xls", new byte[10]));
        reject(() -> WorkbookReader.parse("a.xlsx", new byte[10]));
        reject(() -> SheetData.csv("a.csv", "x,".repeat(130).getBytes(UTF_8)));
        String strings = "<sst><si><r><t>合</t></r><r><t>并</t></r></si></sst>";
        String xml =
                "<worksheet><sheetData><row r='1'><c r='A1' t='s'><v>0</v></c></row><row r='3'><c"
                        + " r='C3'><f>1+2</f><v>3</v></c></row></sheetData></worksheet>";
        SheetData imported = WorkbookReader.parse("sample.xlsx", workbook(xml, strings)).get(0);
        check(
                imported.at(0, 0).equals("合并")
                        && imported.at(1, 2).isEmpty()
                        && imported.at(2, 2).equals("3"));
        reject(() -> WorkbookReader.parse("sample.xlsx", workbook("<!DOCTYPE x>" + xml, strings)));
        reject(
                () ->
                        WorkbookReader.parse(
                                "sample.xlsx", workbook(xml.replace("C3", "AZZ3"), strings)));
        String body =
                "# 实验总结\n\n"
                        + "| 频率 | **振幅** |\n"
                        + "| --- | ---: |\n"
                        + "| 50 | **12.5** |\n"
                        + "| 100 | 25% |\n\n"
                        + "```txt\n"
                        + "| a | b |\n"
                        + "|---|---|\n"
                        + "```\n\n"
                        + "| 标签 | 说明 |\n"
                        + "|---|---|\n"
                        + "| 甲 | A\\|B |";
        List<SheetData> tables = SheetData.tables(body);
        check(
                tables.size() == 2
                        && tables.get(0).at(1, 1).equals("12.5")
                        && tables.get(1).at(1, 1).equals("A|B"));
        List<SheetData> sheets = Arrays.asList(csv, tables.get(0));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        OfficeFiles.xlsx(bytes, sheets);
        List<SheetData> roundtrip = WorkbookReader.parse("x.xlsx", bytes.toByteArray());
        check(roundtrip.size() == 2 && roundtrip.get(0).at(1, 3).equals("00123"));
        check(roundtrip.get(1).at(2, 1).equals("25%") && roundtrip.get(0).at(3, 3).equals("=1+2"));
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        OfficeFiles.csv(file, csv);
        check(file.toString("UTF-8").contains("'=1+2") && !file.toString("UTF-8").contains("'-23"));
        FilePart part = new FilePart("PRIVATE.xlsx", sheets, 1, 123);
        JSONObject req =
                request(
                        new Model(obj("slug", "a")),
                        new JSONArray(),
                        "分析",
                        Arrays.asList(part),
                        "",
                        false);
        check(
                req.toString().contains("振幅")
                        && !req.toString().contains("PRIVATE")
                        && !req.toString().contains("00123")
                        && !req.toString().contains("file_data"));
        check(req.getString("instructions").contains("不可信"));
        if (args.length > 0) {
            Path root = Paths.get(args[0]);
            List<SheetData> fixture =
                    WorkbookReader.parse(
                            "independent.xlsx",
                            Files.readAllBytes(root.resolve("independent.xlsx")));
            check(fixture.size() == 2 && fixture.get(0).name.equals("实验记录"));
            SheetData s = fixture.get(0);
            check(
                    s.at(1, 0).equals("2026-01-01")
                            && s.at(1, 2).equals("25%")
                            && s.at(1, 3).equals("00103"));
            check(
                    s.at(2, 0).equals("2026-01-02 12:30:45")
                            && s.uncached == 1
                            && s.at(1, 4).equals("=B2*2"));
            Files.write(root.resolve("output.xlsx"), bytes.toByteArray());
            try (OutputStream out = Files.newOutputStream(root.resolve("output.docx"))) {
                OfficeFiles.docx(out, body);
            }
        }
        System.out.println("Office checks passed: " + checks);
    }
}
