package com.maganati.reglet.xlsx;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.CellBorderLine;
import com.maganati.reglet.CellBorderStyle;
import com.maganati.reglet.CellBorders;
import com.maganati.reglet.CellFont;
import com.maganati.reglet.CellHorizontalAlignment;
import com.maganati.reglet.CellStyle;
import com.maganati.reglet.CellVerticalAlignment;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageOrientation;
import com.maganati.reglet.RichText;
import com.maganati.reglet.RichTextRun;
import com.maganati.reglet.SheetPageSetup;
import com.maganati.reglet.SheetPaperSize;
import com.maganati.reglet.Workbook;
import com.maganati.reglet.Worksheet;
import com.maganati.reglet.WorksheetImage;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.xlsx.internal.XlsxConstants;
import com.maganati.reglet.xlsx.internal.XlsxFormula;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

/** Ported from WorkbookChecks (the number formats are covered by CellFormatterTest in core). */
class XlsxTest {
    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAIAAAABCAYAAAD0In+KAAAAEUlEQVR4nGP4z8DwHwQZGBgAJPIF+08CpZgAAAAASUVORK5CYII=");

    private static Workbook sample() {
        Workbook workbook = new Workbook();
        Worksheet sheet = workbook.addWorksheet("Calc 'A' 1");
        sheet.cell("A1").setValue("Item");
        sheet.cell("B1").setValue(" padded ");
        sheet.cell(2, 1).setValue(2);
        sheet.cell(2, 2).setValue(new java.math.BigDecimal("12.5"));
        sheet.cell("C2").setFormula("=PRODUCT(A2,B2)");
        sheet.cell("C3").setFormula("SUM(C2:C2)");
        sheet.cell("A4").setValue(LocalDateTime.of(2026, 11, 24, 0, 0));
        sheet.cell("B4").setValue(true);
        sheet.cell("A5").setValue(new RichText(new RichTextRun("Terms: ", new CellFont().withBold(true)), new RichTextRun("apply")));
        sheet.cell("A6").setValue(19.0);
        sheet.cell("A6").setStyle(new CellStyle().withNumberFormat("#,##0.00\\ [$%-1]_);"));
        sheet.cell("B6").setValue("text");
        sheet.cell("B6").setStyle(new CellStyle().withNumberFormat("@"));
        sheet.setStyle("A1:B1", style -> style
                .withFont(new CellFont().withName("Arial").withSize(12.0).withBold(true).withColor(Color.fromHex("FF0000")))
                .withFill(Color.fromHex("D9D9D9"))
                .withHorizontalAlignment(CellHorizontalAlignment.CENTER)
                .withVerticalAlignment(CellVerticalAlignment.TOP)
                .withWrapText(true)
                .withIndent(2));
        sheet.setOutsideBorder("A1:B2", new CellBorderLine(CellBorderStyle.THICK, Color.fromHex("0000FF")));
        sheet.cell("C3").setStyle(sheet.cell("C3").style().withBorder(new CellBorders().withTop(new CellBorderLine(CellBorderStyle.MEDIUM))));
        sheet.merge("A8:C8");
        sheet.columnWidths().put(1, 40.0);
        sheet.rowHeights().put(8, 40.0);
        sheet.rowHeights().put(20, 12.0);
        sheet.images().add(new WorksheetImage(PNG, 10, 2).withWidthPixels(80).withHeightPixels(40).withAlternativeText("Logo"));
        sheet.setPageSetup(new SheetPageSetup()
                .withOrientation(PageOrientation.LANDSCAPE)
                .withPaperSize(SheetPaperSize.LETTER)
                .withFitToPagesWide(1)
                .withFitToPagesTall(0)
                .withMargins(new PageMargins(Length.fromInches(0.5)))
                .withPrintArea("C10:A1")
                .withRepeatRows(new SheetPageSetup.Rows(1, 2)));
        workbook.addWorksheet("Second").cell("A1").setValue("x");
        return workbook;
    }

    private static byte[] write(Workbook workbook, WriteResult[] result) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult written = new XlsxWorkbookWriter().write(workbook, buffer);
        if (result != null) {
            result[0] = written;
        }
        return buffer.toByteArray();
    }

    /** The entries of a package in their order, as text (PNG as base64). */
    private static Map<String, String> parts(byte[] bytes) throws IOException {
        Map<String, String> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                byte[] content = zip.readAllBytes();
                parts.put(entry.getName(), entry.getName().endsWith(".png")
                        ? Base64.getEncoder().encodeToString(content) : new String(content, StandardCharsets.UTF_8));
            }
        }
        return parts;
    }

    @Test
    void writesTheSamePackageAsDotNet() throws IOException {
        Map<String, String> expected = new LinkedHashMap<>();
        try (InputStream input = XlsxTest.class.getResourceAsStream("/parity/xlsx-sample.txt")) {
            String text = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            for (String block : text.split("(?m)^=== ")) {
                if (!block.isEmpty()) {
                    int newline = block.indexOf('\n');
                    expected.put(block.substring(0, newline), block.substring(newline + 1, block.length() - 1));
                }
            }
        }
        Map<String, String> actual = parts(write(sample(), null));
        assertEquals(List.copyOf(expected.keySet()), List.copyOf(actual.keySet()), "entries and their order");
        for (String name : expected.keySet()) {
            assertEquals(expected.get(name), actual.get(name), name);
        }
    }

    @Test
    void writesAndReadsWorkbook() throws IOException {
        WriteResult[] result = new WriteResult[1];
        byte[] bytes = write(sample(), result);
        assertFalse(result[0].hasWarnings(), "a clean workbook writes without warnings");

        Workbook read = new XlsxWorkbookReader().read(new ByteArrayInputStream(bytes));
        assertEquals(List.of("Calc 'A' 1", "Second"), read.worksheets().stream().map(Worksheet::name).toList());
        Worksheet first = read.worksheets().get(0);
        assertEquals("Item", first.cell("A1").value());
        assertEquals(" padded ", first.cell("B1").value());
        assertEquals(2.0, first.cell("A2").value());
        assertEquals(12.5, first.cell("B2").value());
        assertEquals("PRODUCT(A2,B2)", first.cell("C2").formula());
        assertNull(first.cell("C2").value());
        assertEquals(LocalDateTime.of(2026, 11, 24, 0, 0), first.cell("A4").value());
        assertEquals("m/d/yyyy", first.cell("A4").style().numberFormat());
        assertEquals(true, first.cell("B4").value());
        RichText rich = assertInstanceOf(RichText.class, first.cell("A5").value());
        assertEquals("Terms: ", rich.runs().get(0).text());
        assertTrue(rich.runs().get(0).font().bold());
        assertEquals("apply", rich.runs().get(1).text());
        assertNull(rich.runs().get(1).font());

        CellStyle header = first.cell("A1").style();
        assertEquals(new CellFont().withName("Arial").withSize(12.0).withBold(true).withColor(Color.fromHex("FF0000")), header.font());
        assertEquals(Color.fromHex("D9D9D9"), header.fill());
        assertEquals(CellHorizontalAlignment.CENTER, header.horizontalAlignment());
        assertEquals(CellVerticalAlignment.TOP, header.verticalAlignment());
        assertTrue(header.wrapText() && header.indent() == 2);
        assertEquals(new CellBorderLine(CellBorderStyle.THICK, Color.fromHex("0000FF")), header.border().top());
        assertNotNull(header.border().left());
        assertNull(header.border().right());
        CellBorders b2 = first.cell("B2").style().border();
        assertTrue(b2.right() != null && b2.bottom() != null && b2.top() == null, "the outside border reaches the edge cells only");
        assertEquals(CellBorderStyle.MEDIUM, first.cell("C3").style().border().top().style());
        assertEquals("A8:C8", first.mergedRanges().get(0).toString());
        assertEquals(1, first.mergedRanges().size());
        assertEquals(40.0, first.columnWidths().get(1));
        assertEquals(40.0, first.rowHeights().get(8));

        SheetPageSetup setup = first.pageSetup();
        assertEquals(PageOrientation.LANDSCAPE, setup.orientation());
        assertEquals(SheetPaperSize.LETTER, setup.paperSize());
        assertEquals(1, setup.fitToPagesWide());
        assertEquals(0, setup.fitToPagesTall());
        assertEquals("A1:C10", setup.printArea());
        assertEquals(new SheetPageSetup.Rows(1, 2), setup.repeatRows());
        assertEquals(36, setup.margins().left().points(), 0.01);

        Locale us = Locale.US;
        assertEquals("19.00 % ", first.cell("A6").formattedText(us));
        assertEquals("11/24/2026", first.cell("A4").formattedText(us));
        assertEquals("12.5", first.cell("B2").formattedText(us));
        assertEquals("text", first.cell("B6").formattedText(us));
        assertEquals("Terms: apply", first.cell("A5").formattedText(us));
    }

    @Test
    void writesDeterministically() throws IOException {
        assertArrayEquals(write(sample(), null), write(sample(), null));

        Workbook workbook = new Workbook();
        Worksheet sheet = workbook.addWorksheet("M");
        sheet.merge("A1:B1");
        sheet.cell("B1").setValue("hidden");
        WriteResult[] result = new WriteResult[1];
        write(workbook, result);
        assertTrue(result[0].warnings().stream().anyMatch(warning -> warning.message().contains("B1")), "a value hidden by a merge is reported");
        assertThrows(DocumentValidationException.class, () -> write(new Workbook(), null));
        assertThrows(IllegalArgumentException.class, () -> sheet.merge("B1:C1"));
    }

    @Test
    void rejectsBrokenInput() {
        assertThrows(DocumentValidationException.class, () -> new XlsxWorkbookReader().read(new ByteArrayInputStream(new byte[] {1, 2, 3})));
    }

    private static byte[] zip(Map<String, String> parts, Map<String, byte[]> binary) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
            for (var part : parts.entrySet()) {
                zip.putNextEntry(new ZipEntry(part.getKey()));
                zip.write(part.getValue().getBytes(StandardCharsets.UTF_8));
            }
            for (var part : binary.entrySet()) {
                zip.putNextEntry(new ZipEntry(part.getKey()));
                zip.write(part.getValue());
            }
        }
        return buffer.toByteArray();
    }

    private static final String MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String PKG = "http://schemas.openxmlformats.org/package/2006/relationships";
    private static final String A = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String XDR = "http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing";

    /** A package as Excel saves it: theme and indexed colours with tint, a shared formula and a two-cell picture. */
    @Test
    void readsExcelFeatures() throws IOException {
        Map<String, String> parts = new LinkedHashMap<>();
        parts.put("xl/workbook.xml", "<workbook xmlns=\"" + MAIN + "\" xmlns:r=\"" + REL + "\"><sheets><sheet name=\"S\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
        parts.put("xl/_rels/workbook.xml.rels", "<Relationships xmlns=\"" + PKG + "\">"
                + "<Relationship Id=\"rId1\" Type=\"" + REL + "/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"" + REL + "/styles\" Target=\"styles.xml\"/>"
                + "<Relationship Id=\"rId3\" Type=\"" + REL + "/theme\" Target=\"theme/theme1.xml\"/></Relationships>");
        parts.put("xl/theme/theme1.xml", "<a:theme xmlns:a=\"" + A + "\"><a:themeElements><a:clrScheme name=\"Office\">"
                + "<a:dk1><a:sysClr val=\"windowText\" lastClr=\"000000\"/></a:dk1><a:lt1><a:sysClr val=\"window\" lastClr=\"FFFFFF\"/></a:lt1>"
                + "<a:dk2><a:srgbClr val=\"44546A\"/></a:dk2><a:lt2><a:srgbClr val=\"E7E6E6\"/></a:lt2><a:accent1><a:srgbClr val=\"4472C4\"/></a:accent1>"
                + "</a:clrScheme></a:themeElements></a:theme>");
        parts.put("xl/styles.xml", "<styleSheet xmlns=\"" + MAIN + "\">"
                + "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><color theme=\"4\"/><name val=\"Calibri\"/></font></fonts>"
                + "<fills count=\"3\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill>"
                + "<fill><patternFill patternType=\"solid\"><fgColor theme=\"0\" tint=\"-0.249977111117893\"/></patternFill></fill></fills>"
                + "<borders count=\"2\"><border/><border><bottom style=\"thin\"><color indexed=\"10\"/></bottom></border></borders>"
                + "<cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/><xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"1\"/></cellXfs></styleSheet>");
        parts.put("xl/worksheets/sheet1.xml", "<worksheet xmlns=\"" + MAIN + "\" xmlns:r=\"" + REL + "\"><sheetData>"
                + "<row r=\"1\"><c r=\"A1\" s=\"1\"><v>1</v></c><c r=\"B1\"><v>2</v></c><c r=\"C1\"><f t=\"shared\" ref=\"C1:C3\" si=\"0\">A1*B1+$A$1+SUM(A1:B1)&amp;\"A1\"</f><v>5</v></c></row>"
                + "<row r=\"2\"><c r=\"C2\"><f t=\"shared\" si=\"0\"/><v>7</v></c></row>"
                + "<row r=\"3\"><c r=\"C3\"><f t=\"shared\" si=\"0\"/></c><c r=\"D3\"><f t=\"shared\" si=\"0\"/></c></row>"
                + "</sheetData><drawing r:id=\"rId1\"/></worksheet>");
        parts.put("xl/worksheets/_rels/sheet1.xml.rels", "<Relationships xmlns=\"" + PKG + "\"><Relationship Id=\"rId1\" Type=\"" + REL + "/drawing\" Target=\"../drawings/drawing1.xml\"/></Relationships>");
        parts.put("xl/drawings/drawing1.xml", "<xdr:wsDr xmlns:xdr=\"" + XDR + "\" xmlns:a=\"" + A + "\" xmlns:r=\"" + REL + "\"><xdr:twoCellAnchor>"
                + "<xdr:from><xdr:col>3</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>4</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:from>"
                + "<xdr:to><xdr:col>5</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>8</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:to>"
                + "<xdr:pic><xdr:nvPicPr><xdr:cNvPr id=\"2\" name=\"Picture 1\" descr=\"Chart\"/><xdr:cNvPicPr/></xdr:nvPicPr>"
                + "<xdr:blipFill><a:blip r:embed=\"rId1\"/></xdr:blipFill><xdr:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"952500\" cy=\"476250\"/></a:xfrm></xdr:spPr></xdr:pic>"
                + "<xdr:clientData/></xdr:twoCellAnchor></xdr:wsDr>");
        parts.put("xl/drawings/_rels/drawing1.xml.rels", "<Relationships xmlns=\"" + PKG + "\"><Relationship Id=\"rId1\" Type=\"" + REL + "/image\" Target=\"../media/image1.png\"/></Relationships>");

        Worksheet sheet = new XlsxWorkbookReader().read(new ByteArrayInputStream(zip(parts, Map.of("xl/media/image1.png", PNG)))).worksheets().get(0);
        CellStyle style = sheet.cell("A1").style();
        assertEquals(Color.fromHex("4472C4"), style.font().color(), "a theme font colour (accent 1)");
        assertTrue(style.font().bold());
        assertEquals(Color.fromHex("BFBFBF"), style.fill(), "Background 1 darker 25 %");
        assertEquals(Color.fromHex("FF0000"), style.border().bottom().color(), "indexed 10 = red");
        assertEquals("A1*B1+$A$1+SUM(A1:B1)&\"A1\"", sheet.cell("C1").formula());
        assertEquals("A2*B2+$A$1+SUM(A2:B2)&\"A1\"", sheet.cell("C2").formula());
        assertEquals(7.0, sheet.cell("C2").value());
        assertEquals("B3*C3+$A$1+SUM(B3:C3)&\"A1\"", sheet.cell("D3").formula());
        assertEquals(1, sheet.images().size());
        WorksheetImage picture = sheet.images().get(0);
        assertTrue(picture.row() == 5 && picture.column() == 4);
        assertEquals(100, picture.widthPixels());
        assertEquals(50, picture.heightPixels());
        assertEquals("Chart", picture.alternativeText());
        assertArrayEquals(PNG, picture.rawData());

        Workbook written = new Workbook();
        written.addWorksheet("I").images().add(new WorksheetImage(PNG, 3, 2).withWidthPixels(40));
        WorksheetImage reread = new XlsxWorkbookReader().read(new ByteArrayInputStream(write(written, null))).worksheets().get(0).images().get(0);
        assertTrue(reread.row() == 3 && reread.column() == 2);
        assertEquals(40, reread.widthPixels());
        assertEquals(1, reread.heightPixels());

        assertEquals("'My Sheet'!A2+Sheet2!B$2+#REF!", XlsxFormula.shift("'My Sheet'!A1+Sheet2!B$2+A1048576", 1, 0));
        assertEquals("SUM(B:B)+SUM($B:D)+SUM(2:4)+SUM($2:$2)+SUM(Sheet2!E:E)+LOG10(B2)",
                XlsxFormula.shift("SUM(A:A)+SUM($B:C)+SUM(1:3)+SUM($2:$2)+SUM(Sheet2!D:D)+LOG10(A1)", 1, 1));
        assertEquals("SUM(#REF!)", XlsxFormula.shift("SUM(XFD:XFD)", 0, 1));
        // Audit 6, nit: structured references with nested brackets and ' escapes are left alone.
        assertEquals("SUM(Table1[[#This Row],[Q']A1]])+A2", XlsxFormula.shift("SUM(Table1[[#This Row],[Q']A1]])+A1", 1, 0));
        // Audit 6, F5: a name with a non-ASCII letter is one name, not a name and a reference.
        assertEquals("Umsätze2024*A2+GrößeA1", XlsxFormula.shift("Umsätze2024*A1+GrößeA1", 1, 0));
        assertEquals("ÄXOR(1,0)", XlsxFormula.toFile("ÄXOR(1,0)"), "a name ending in a function name is no call of it");
        String future = XlsxFormula.toFile("CONCAT(\"IFS(\",'T.DIST(x'!A1)&concat(A1)+SUM(FILTER(A1:A3,A1:A3>0))+_xlfn.XLOOKUP(1,A:A,B:B)+MY.IFS(1)+SUM(A1)");
        assertEquals("_xlfn.CONCAT(\"IFS(\",'T.DIST(x'!A1)&_xlfn.concat(A1)+SUM(_xlfn._xlws.FILTER(A1:A3,A1:A3>0))+_xlfn.XLOOKUP(1,A:A,B:B)+MY.IFS(1)+SUM(A1)", future,
                "newer functions get _xlfn. once (FILTER also _xlws.), strings, sheet names and other names stay");
        assertEquals("CONCAT(\"IFS(\",'T.DIST(x'!A1)&concat(A1)+SUM(FILTER(A1:A3,A1:A3>0))+XLOOKUP(1,A:A,B:B)+MY.IFS(1)+SUM(A1)", XlsxFormula.fromFile(future),
                "the reader removes the prefixes again");
    }

    /** Names and texts beyond Excel's limits are kept on reading; many merges stay fast. */
    @Test
    void readsForeignWorkbooksTolerantly() throws IOException {
        String longName = "n".repeat(40);
        String longText = "t".repeat(40_000);
        StringBuilder merges = new StringBuilder();
        for (int row = 1; row <= 20_000; row++) {
            merges.append("<mergeCell ref=\"A").append(row).append(":B").append(row).append("\"/>");
        }
        Map<String, String> parts = new LinkedHashMap<>();
        parts.put("xl/workbook.xml", "<workbook xmlns=\"" + MAIN + "\" xmlns:r=\"" + REL + "\"><sheets><sheet name=\"" + longName + "\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
        parts.put("xl/_rels/workbook.xml.rels", "<Relationships xmlns=\"" + PKG + "\"><Relationship Id=\"rId1\" Type=\"" + REL + "/worksheet\" Target=\"worksheets/sheet1.xml\"/></Relationships>");
        parts.put("xl/worksheets/sheet1.xml", "<worksheet xmlns=\"" + MAIN + "\"><sheetData><row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>" + longText
                + "</t></is></c></row></sheetData><mergeCells>" + merges + "</mergeCells></worksheet>");

        long start = System.nanoTime();
        Workbook workbook = new XlsxWorkbookReader().read(new ByteArrayInputStream(zip(parts, Map.of())));
        assertTrue(System.nanoTime() - start < 10_000_000_000L, "20,000 merges read in bounded time");
        Worksheet sheet = workbook.worksheets().get(0);
        assertEquals(longName, sheet.name());
        assertEquals(40_000, ((String) sheet.cell("A1").value()).length());
        assertEquals(10_000, sheet.mergedRanges().size());
        assertThrows(DocumentValidationException.class, () -> write(workbook, null), "writing a name Excel refuses is an error");

        // Whole-row and whole-column merges (LibreOffice saves a merge of the whole sheet as 1:1048576) and hidden rows.
        parts.put("xl/workbook.xml", "<workbook xmlns=\"" + MAIN + "\" xmlns:r=\"" + REL + "\"><sheets><sheet name=\"S\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
        Worksheet lines = sheetOf(parts, "<row r=\"1\"><c r=\"A1\"><v>1</v></c></row><row r=\"7\" hidden=\"true\" ht=\"13.8\"/><row r=\"8\" hidden=\"1\" customHeight=\"1\" ht=\"20\"/>",
                "<mergeCell ref=\"1:2\"/><mergeCell ref=\"$5:$5\"/><mergeCell ref=\"1:1048576\"/>");
        assertEquals("[A1:XFD2, A5:XFD5]", lines.mergedRanges().toString(), "whole-row merges");
        assertEquals("[D1:E1048576, G1:G1048576]", sheetOf(parts, "", "<mergeCell ref=\"$D:$E\"/><mergeCell ref=\"G:G\"/>").mergedRanges().toString(), "whole-column merges");
        assertEquals("[A1:XFD1048576]", sheetOf(parts, "", "<mergeCell ref=\"1:1048576\"/>").mergedRanges().toString(), "a merge of the whole sheet");
        assertEquals(0.0, lines.rowHeights().get(7), "hidden rows read as height 0");
        assertEquals(0.0, lines.rowHeights().get(8));

        // A height of 0 is written as a hidden row, which LibreOffice and Excel hide (ht=0 alone LibreOffice ignores).
        Workbook hiddenRow = new Workbook();
        Worksheet hiddenSheet = hiddenRow.addWorksheet("S");
        hiddenSheet.cell("A1").setValue(1d);
        hiddenSheet.rowHeights().put(2, 0.0);
        byte[] hiddenBytes = write(hiddenRow, null);
        assertTrue(parts(hiddenBytes).get("xl/worksheets/sheet1.xml").contains("<row r=\"2\" ht=\"0\" customHeight=\"1\" hidden=\"1\""), "a row of height 0 is hidden");
        assertEquals(0.0, new XlsxWorkbookReader().read(new ByteArrayInputStream(hiddenBytes)).worksheets().get(0).rowHeights().get(2), "and reads back as 0");
    }

    private static Worksheet sheetOf(Map<String, String> parts, String sheetData, String mergeCells) throws IOException {
        parts.put("xl/worksheets/sheet1.xml", "<worksheet xmlns=\"" + MAIN + "\"><sheetData>" + sheetData + "</sheetData><mergeCells>" + mergeCells + "</mergeCells></worksheet>");
        return new XlsxWorkbookReader().read(new ByteArrayInputStream(zip(parts, Map.of()))).worksheets().get(0);
    }

    @Test
    void widthsAndIndentsAsExcelShowsThem() throws IOException {
        double[][] cases = {{8.43, 9.140625, 8.43}, {40.0, 40.7109375, 40.0}, {10.5, 11.2109375, 10.43}, {0.0, 0.0, 0.0}, {1.0, 1.7109375, 1.0}};
        for (double[] item : cases) {
            assertEquals(item[1], XlsxConstants.storedWidth(item[0]));
            assertEquals(item[2], XlsxConstants.displayedWidth(item[1]));
        }

        Workbook workbook = new Workbook();
        Worksheet sheet = workbook.addWorksheet("S");
        sheet.cell("A1").setValue("indented");
        sheet.cell("A1").setStyle(new CellStyle().withIndent(2));
        sheet.cell("A2").setValue("right");
        sheet.cell("A2").setStyle(new CellStyle().withIndent(1).withHorizontalAlignment(CellHorizontalAlignment.RIGHT));
        String styles = parts(write(workbook, null)).get("xl/styles.xml");
        assertTrue(styles.contains("<alignment horizontal=\"left\" indent=\"2\" />"));
        assertTrue(styles.contains("<alignment horizontal=\"right\" indent=\"1\" />"));
    }

    @Test
    void checksSheetNames() {
        Workbook workbook = new Workbook();
        for (String name : List.of("", "x".repeat(32), "a[b", "a]b", "a:b", "a*b", "a?b", "a/b", "a\\b", "'quoted", "quoted'")) {
            assertFalse(Workbook.isValidSheetName(name), name);
            assertThrows(IllegalArgumentException.class, () -> workbook.addWorksheet(name), name);
        }
        assertTrue(Workbook.isValidSheetName("x".repeat(31)) && Workbook.isValidSheetName("Room 1.02 (East)"));
        workbook.addWorksheet("Costs");
        assertThrows(IllegalArgumentException.class, () -> workbook.addWorksheet("COSTS"));
        assertEquals("Costs", workbook.worksheet("costs").name());
    }

    @Test
    void evaluatesFormulas() throws IOException {
        Workbook workbook = new Workbook();
        Worksheet sheet = workbook.addWorksheet("Calc");
        Worksheet other = workbook.addWorksheet("Other sheet");
        other.cell("A1").setValue(10);
        sheet.cell("B2").setValue(4);
        sheet.cell("C2").setValue(89.9);
        sheet.cell("D2").setFormula("PRODUCT(B2,C2)");
        sheet.cell("B3").setValue(2);
        sheet.cell("C3").setValue("5");
        sheet.cell("D3").setFormula("B3*C3");
        sheet.cell("D4").setValue("a note");
        sheet.cell("D5").setFormula("SUM(D2:D4)");
        sheet.cell("D6").setFormula("=D5*(1-10%)+'Other sheet'!$A$1");
        sheet.cell("D7").setFormula("SUM(D2, D3, Calc!D4, 1.5e1) - PRODUCT(B2:B3)");
        sheet.cell("A1").setValue(java.time.LocalDate.of(2026, 11, 24));
        sheet.cell("A2").setFormula("A1+7");

        double d6 = (((4 * 89.9) + 10) * 0.9) + 10;
        assertEquals(4 * 89.9, sheet.cell("D2").evaluate(), 1e-9);
        assertEquals(10, sheet.cell("D3").evaluate(), 1e-9);
        assertEquals((4 * 89.9) + 10, sheet.cell("D5").evaluate(), 1e-9);
        assertEquals(d6, sheet.cell("D6").evaluate(), 1e-9);
        assertEquals((4 * 89.9) + 10 + 15 - 8, sheet.cell("D7").evaluate(), 1e-9);
        assertEquals(89.9, sheet.cell("C2").evaluate(), 1e-9);
        assertEquals(0, sheet.cell("Z99").evaluate(), 1e-9);
        assertEquals(java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.of(1899, 12, 30), java.time.LocalDate.of(2026, 12, 1)),
                sheet.cell("A2").evaluate(), 1e-9);

        var cell = sheet.cell("H1");
        Map<String, Double> values = new LinkedHashMap<>();
        values.put("2+3*4", 14.0); values.put("(2+3)*4", 20.0); values.put("-2^2", 4.0); values.put("2^3^2", 64.0);
        values.put("10/4", 2.5); values.put("+5", 5.0); values.put("50%", 0.5); values.put("SUM()", 0.0);
        values.put("PRODUCT(Z1:Z9)", 0.0); values.put("sum(B2:B3)", 6.0); values.put("SUM(D4)", 0.0);
        values.forEach((formula, expected) -> {
            cell.setFormula(formula);
            assertEquals(expected, cell.evaluate(), 1e-9, formula);
        });

        sheet.cell("E1").setFormula("E2+1");
        sheet.cell("E2").setFormula("E1+1");
        Map<String, String> errors = new LinkedHashMap<>();
        errors.put("1/0", "#DIV/0!"); errors.put("D4*2", "#VALUE!"); errors.put("AVERAGE(B2:B3)", "AVERAGE is not supported");
        errors.put("A:A", "not a cell reference"); errors.put("B2:B3", "outside SUM"); errors.put("E1", "circular");
        errors.put("\"x\"", "text in a formula"); errors.put("(1+2", "not closed"); errors.put("1+", "ends too early");
        errors.put("Nope!A1", "no sheet 'Nope'"); errors.put("1 2", "unexpected"); errors.put("(".repeat(300) + "1" + ")".repeat(300), "nested deeper");
        errors.forEach((formula, expected) -> {
            cell.setFormula(formula);
            String message = assertThrows(com.maganati.reglet.FormulaException.class, cell::evaluate, formula).getMessage();
            assertTrue(message.contains(expected), formula + ": " + message);
        });

        // A chain of formula cells deeper than the limit stops with a message instead of exhausting the stack.
        Worksheet chain = workbook.addWorksheet("Chain");
        chain.cell(1, 1).setValue(1);
        for (int row = 2; row <= 600; row++) {
            chain.cell(row, 1).setFormula("A" + (row - 1) + "+1");
        }
        assertThrows(com.maganati.reglet.FormulaException.class, () -> chain.cell(600, 1).evaluate());
        assertEquals(400, chain.cell(400, 1).evaluate());

        // Cells that share their inputs are calculated once each: 60 doubling rows would be 2^60 steps otherwise.
        Worksheet diamond = workbook.addWorksheet("Diamond");
        diamond.cell(1, 1).setValue(1);
        for (int row = 2; row <= 60; row++) {
            diamond.cell(row, 1).setFormula("A" + (row - 1) + "+A" + (row - 1));
        }
        long start = System.nanoTime();
        assertEquals(Math.pow(2, 59), diamond.cell(60, 1).evaluate());
        assertTrue(System.nanoTime() - start < 1_000_000_000L);

        Workbook read = new XlsxWorkbookReader().read(new ByteArrayInputStream(write(workbook, new WriteResult[1])));
        assertEquals(d6, read.worksheet("Calc").cell("D6").evaluate(), 1e-9);
    }
}
