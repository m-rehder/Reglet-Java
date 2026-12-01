package com.maganati.reglet.ods;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.maganati.reglet.CellBorderLine;
import com.maganati.reglet.CellBorderStyle;
import com.maganati.reglet.CellBorders;
import com.maganati.reglet.CellFont;
import com.maganati.reglet.CellHorizontalAlignment;
import com.maganati.reglet.CellRange;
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
import com.maganati.reglet.UnsupportedContentBehavior;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.validation.ValidationReport;
import com.maganati.reglet.Workbook;
import com.maganati.reglet.Worksheet;
import com.maganati.reglet.WorksheetCell;
import com.maganati.reglet.WorksheetImage;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.internal.CellFormatter;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XNode;
import com.maganati.reglet.internal.xml.XText;
import com.maganati.reglet.internal.xml.XmlParser;
import com.maganati.reglet.validation.DocumentValidator;
import com.maganati.reglet.xlsx.XlsxWorkbookReader;
import com.maganati.reglet.xlsx.XlsxWorkbookWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

/**
 * Port of OdsChecks (ADR-0047): values, rich text, styles, merged ranges and geometry; the ODF schema; formulas and
 * number formats; images and page setup; the reader. With {@code REGLET_SOFFICE} LibreOffice opens the files.
 */
class OdsTest {
    private static final XNamespace OFFICE = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:office:1.0");
    private static final XNamespace STYLE = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:style:1.0");
    private static final XNamespace TEXT = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:text:1.0");
    private static final XNamespace TABLE = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:table:1.0");
    private static final XNamespace FO = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0");
    private static final XNamespace SVG = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0");
    private static final XNamespace DRAW = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:drawing:1.0");
    private static final XNamespace XLINK = XNamespace.get("http://www.w3.org/1999/xlink");
    private static final Locale GERMAN = Locale.GERMANY;

    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAIAAAABCAYAAAD0In+KAAAAEUlEQVR4nGP4z8DwHwQZGBgAJPIF+08CpZgAAAAASUVORK5CYII=");

    /** Formulas of the sample's second sheet and the value LibreOffice calculates for each. */
    private static final String[][] FORMULAS = {
        {"B1", "A1*2"}, {"C1", "SUM(A1:B1)"}, {"D1", "'Costs 2026'!A2+1"}, {"E1", "IF(A1>0,\"pos\",\"neg\")"},
        {"F1", "CONCAT(\"a\",\"b\")"}, {"G1", "AND(TRUE,NOT(FALSE))"}, {"H1", "ROUND(2.345,2)"},
        {"I1", "_xlfn.TEXTJOIN(\"-\",TRUE,\"x\",\"y\")"}, {"J1", "SUM($A$1:B1)*(1+1)"},
    };

    private static final Object[] FORMULA_VALUES = {2.0, 3.0, 13.5, "pos", "ab", true, 2.35, "x-y", 6.0};

    /** Format codes and values: the code read back from its ODF styles shows every value as the original does. */
    private static final String[] FORMAT_CODES = {
        "0", "0.00", "#,##0", "#,##0.00", "#,##0.00;[Red]-#,##0.00", "#,##0.00;(#,##0.00);\"-\"", "0%", "0.0%", "0.00E+00",
        "# ?/?", "?/?", "# ?/8", "000-00-0000", "#,##0,", "[$€-407] #,##0.00", "#,##0.00 [$€-407]",
        "[>=100]\"big \"0;[<0]\"neg \"0;\"small \"0", "d.m.yyyy", "dd.mm.yyyy hh:mm", "dddd, d. mmmm yyyy", "mmm yy",
        "h:mm AM/PM", "[h]:mm:ss", "mm:ss.0", "@", "\"Nr. \"@", "General", "0.0#", "#.00", "0.00\" kg\"", "yyyy-mm-dd",
        // Audit 6, F1–F4 and F8.
        "0 ?/16", "# ?/100", "[$-409]#,##0.00", "0 %", "0.00%\" off\"", "(###) ###-####", "[<=9999999]###-####;(###) ###-####", "[Red][h]:mm",
    };

    private static final double[] FORMAT_VALUES = {1234.567, -1234.567, 0, 0.125, 45000.75, 1.5, 123456789};

    private static Workbook sample() {
        Workbook workbook = new Workbook();
        Worksheet sheet = workbook.addWorksheet("Costs 2026");
        sheet.cell("A1").setValue("Item");
        sheet.cell("B1").setValue("  two  spaces\tand a tab");
        sheet.cell("C1").setValue("line 1\nline 2");
        sheet.cell("A2").setValue(12.5);
        sheet.cell("B2").setValue(LocalDate.of(2026, 11, 30));
        sheet.cell("C2").setValue(LocalDateTime.of(2026, 11, 30, 14, 5, 0));
        sheet.cell("D2").setValue(true);
        sheet.cell("E2").setValue(new RichText(new RichTextRun("bold "),
                new RichTextRun("red", new CellFont().withBold(true).withColor(Color.fromHex("C00000")).withName("Liberation Serif"))));
        sheet.cell("A1").setStyle(new CellStyle()
                .withFont(new CellFont().withBold(true).withSize(14.0))
                .withFill(Color.fromHex("DDEEFF"))
                .withBorder(CellBorders.all(new CellBorderLine(CellBorderStyle.MEDIUM, Color.fromHex("336699"))))
                .withHorizontalAlignment(CellHorizontalAlignment.CENTER)
                .withVerticalAlignment(CellVerticalAlignment.TOP)
                .withWrapText(true));
        sheet.cell("A3").setStyle(new CellStyle().withIndent(2));
        sheet.cell("A3").setValue("indented");
        sheet.cell("F6").setValue("far");
        sheet.merge("A5:C5");
        sheet.cell("A5").setValue("merged");
        sheet.columnWidths().put(1, 20.0);
        sheet.columnWidths().put(2, 20.0);
        sheet.rowHeights().put(1, 30.0);
        Worksheet second = workbook.addWorksheet("Second");
        second.cell("A1").setValue(1);
        for (String[] formula : FORMULAS) {
            second.cell(formula[0]).setFormula(formula[1]);
        }

        return workbook;
    }

    private static byte[] write(Workbook workbook) throws IOException {
        return write(workbook, null, null);
    }

    private static byte[] write(Workbook workbook, OdsWriteOptions options, WriteResult[] result) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        WriteResult written = new OdsWorkbookWriter().write(workbook, output, options);
        if (result != null) {
            result[0] = written;
        }
        return output.toByteArray();
    }

    private static List<WriteWarning> warnings(Workbook workbook) throws IOException {
        WriteResult[] result = new WriteResult[1];
        write(workbook, null, result);
        return result[0].warnings();
    }

    private static Map<String, byte[]> entries(byte[] bytes) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                entries.put(entry.getName(), zip.readAllBytes());
            }
        }
        return entries;
    }

    private static String text(byte[] bytes, String name) throws IOException {
        return new String(entries(bytes).get(name), StandardCharsets.UTF_8);
    }

    private static XElement part(byte[] bytes, String name) throws IOException {
        return XmlParser.parse(entries(bytes).get(name), false, true).root();
    }

    private static ValidationReport validate(byte[] bytes) throws IOException {
        return new DocumentValidator().validate(new ByteArrayInputStream(bytes));
    }

    private static Workbook read(byte[] bytes) throws IOException {
        return new OdsWorkbookReader().read(new ByteArrayInputStream(bytes));
    }

    private static String attr(XElement element, XNamespace ns, String name) {
        return element.attributeValue(ns.name(name));
    }

    /** The cells of a row with repeated cells expanded. */
    private static List<XElement> cells(XElement row) {
        List<XElement> cells = new ArrayList<>();
        for (XElement cell : row.elements()) {
            String repeated = attr(cell, TABLE, "number-columns-repeated");
            for (int index = 0; index < (repeated == null ? 1 : Integer.parseInt(repeated)); index++) {
                cells.add(cell);
            }
        }
        return cells;
    }

    private static Map<String, XElement> stylesByName(XElement content) {
        Map<String, XElement> styles = new HashMap<>();
        for (XElement style : content.descendants(STYLE.name("style"))) {
            styles.put(attr(style, STYLE, "name"), style);
        }
        return styles;
    }

    @Test
    void writesValidPackage() throws IOException {
        WriteResult[] result = new WriteResult[1];
        byte[] bytes = write(sample(), null, result);
        assertTrue(result[0].warnings().isEmpty(), "no warnings: " + result[0].warnings());
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry first = zip.getNextEntry();
            assertEquals("mimetype", first.getName());
            assertEquals(ZipEntry.STORED, first.getMethod(), "mimetype first and stored");
        }

        ValidationReport report = validate(bytes);
        assertEquals("ODS", report.format());
        assertTrue(report.isValid(), "valid ODF 1.3: " + report.issues());
    }

    @Test
    void writesCellsAndStyles() throws IOException {
        XElement content = part(write(sample()), "content.xml");
        XElement sheet = content.descendants(TABLE.name("table")).get(0);
        assertEquals("Costs 2026", attr(sheet, TABLE, "name"));
        List<XElement> rows = sheet.elements(TABLE.name("table-row"));
        java.util.function.BiFunction<Integer, Integer, XElement> cell = (row, column) -> cells(rows.get(row - 1)).get(column - 1);

        List<String> nodes = new ArrayList<>();
        for (XNode node : cell.apply(1, 2).element(TEXT.name("p")).nodes()) {
            nodes.add(node instanceof XElement e ? e.name().localName() + Objects.toString(attr(e, TEXT, "c"), "") : ((XText) node).value());
        }
        assertEquals(List.of("s2", "two ", "s", "spaces", "tab", "and a tab"), nodes, "spaces and tabs as text:s and text:tab");
        assertEquals(List.of("line 1", "line 2"), cell.apply(1, 3).elements(TEXT.name("p")).stream().map(XElement::value).toList(), "a line break is a new paragraph");
        assertEquals("float", attr(cell.apply(2, 1), OFFICE, "value-type"));
        assertEquals("12.5", attr(cell.apply(2, 1), OFFICE, "value"));
        assertEquals("2026-11-30", attr(cell.apply(2, 2), OFFICE, "date-value"));
        assertEquals("2026-11-30T14:05:00", attr(cell.apply(2, 3), OFFICE, "date-value"));
        assertEquals("true", attr(cell.apply(2, 4), OFFICE, "boolean-value"));
        List<XElement> spans = cell.apply(2, 5).descendants(TEXT.name("span"));
        assertEquals(1, spans.size());
        assertEquals("red", spans.get(0).value());
        assertEquals("bold red", cell.apply(2, 5).value(), "rich text run in a span");

        Map<String, XElement> styles = stylesByName(content);
        XElement header = styles.get(attr(cell.apply(1, 1), TABLE, "style-name"));
        XElement cellProperties = header.element(STYLE.name("table-cell-properties"));
        assertEquals("#ddeeff", attr(cellProperties, FO, "background-color"));
        assertEquals("1.75pt solid #336699", attr(cellProperties, FO, "border-top"));
        assertEquals("top", attr(cellProperties, STYLE, "vertical-align"));
        assertEquals("wrap", attr(cellProperties, FO, "wrap-option"));
        assertEquals("center", attr(header.element(STYLE.name("paragraph-properties")), FO, "text-align"));
        XElement font = header.element(STYLE.name("text-properties"));
        assertEquals("bold", attr(font, FO, "font-weight"));
        assertEquals("14pt", attr(font, FO, "font-size"));
        XElement indented = styles.get(attr(cell.apply(3, 1), TABLE, "style-name")).element(STYLE.name("paragraph-properties"));
        assertEquals("start", attr(indented, FO, "text-align"), "an indented General cell is left aligned");
        assertEquals("31.5pt", attr(indented, FO, "margin-left"));
        XElement runStyle = styles.get(attr(spans.get(0), TEXT, "style-name")).element(STYLE.name("text-properties"));
        assertEquals("#c00000", attr(runStyle, FO, "color"));
        assertEquals("Liberation Serif", attr(runStyle, STYLE, "font-name"));
        assertTrue(content.descendants(STYLE.name("font-face")).stream().anyMatch(face -> "Liberation Serif".equals(attr(face, STYLE, "name"))), "used fonts are declared");
    }

    @Test
    void writesGeometry() throws IOException {
        XElement content = part(write(sample()), "content.xml");
        XElement sheet = content.descendants(TABLE.name("table")).get(0);
        List<XElement> columns = sheet.elements(TABLE.name("table-column"));
        assertEquals(2, columns.size());
        assertEquals("2", attr(columns.get(0), TABLE, "number-columns-repeated"));
        assertEquals("4", attr(columns.get(1), TABLE, "number-columns-repeated"), "equal columns share one element (A:B wide, C:F default)");
        Map<String, XElement> styles = stylesByName(content);
        assertEquals("114.946pt", attr(styles.get(attr(columns.get(0), TABLE, "style-name")).element(STYLE.name("table-column-properties")), STYLE, "column-width"),
                "20 digits: stored width 20.7109 × 5.55 pt, as LibreOffice reads Excel's widths");
        List<XElement> rows = sheet.elements(TABLE.name("table-row"));
        assertEquals("30pt", attr(styles.get(attr(rows.get(0), TABLE, "style-name")).element(STYLE.name("table-row-properties")), STYLE, "row-height"));
        assertNull(attr(rows.get(3), TABLE, "number-rows-repeated"));
        assertEquals(6, rows.size(), "rows 1-6, no empty run left");

        List<XElement> merged = cells(rows.get(4));
        assertEquals("3", attr(merged.get(0), TABLE, "number-columns-spanned"));
        assertEquals(TABLE.name("covered-table-cell"), merged.get(1).name());
        assertEquals(TABLE.name("covered-table-cell"), merged.get(2).name(), "merged range with covered cells");
        List<XElement> far = cells(rows.get(5));
        assertEquals(6, far.size());
        assertEquals("far", far.get(5).value(), "a far cell is reached with repeated empty cells");

        Workbook empty = new Workbook();
        empty.addWorksheet("Empty");
        XElement emptyContent = part(write(empty), "content.xml");
        assertEquals(1, emptyContent.descendants(TABLE.name("table-row")).size());
        assertEquals(1, emptyContent.descendants(TABLE.name("table-cell")).size(), "an empty sheet has one row and cell");
        assertTrue(validate(write(empty)).isValid(), "an empty sheet is valid");
    }

    @Test
    void reportsLaterSteps() throws IOException {
        Workbook workbook = new Workbook();
        Worksheet sheet = workbook.addWorksheet("Later");
        sheet.cell("A1").setValue(2);
        sheet.cell("A2").setFormula("Total*2");
        sheet.cell("A3").setStyle(new CellStyle().withNumberFormat("##0.0E+0"));
        sheet.cell("A3").setValue(12345);
        List<String> messages = warnings(workbook).stream().map(WriteWarning::message).toList();
        assertEquals(2, messages.size(), messages.toString());
        assertTrue(messages.stream().anyMatch(message -> message.contains("'Later'!A2 uses the name 'Total'")), messages.toString());
        assertTrue(messages.stream().anyMatch(message -> message.contains("\"##0.0E+0\" uses engineering notation")), messages.toString());

        assertThrows(UnsupportedFeatureException.class, () -> write(workbook, new OdsWriteOptions().withUnsupportedContent(UnsupportedContentBehavior.FAIL), null));
        assertThrows(DocumentValidationException.class, () -> write(new Workbook()), "an empty workbook is refused");
    }

    @Test
    void translatesFormulas() {
        String[][] cases = {
            {"A1*2", "of:=[.A1]*2"},
            {"SUM($A$1:B$2,7)", "of:=SUM([.$A$1:.B$2];7)"},
            {"'My sheet'!A1+Data!B2:C3", "of:=['My sheet'.A1]+['Data'.B2:.C3]"},
            {"'It''s'!A1", "of:=['It''s'.A1]"},
            {"SUM(A:C)+SUM(2:3)", "of:=SUM([.A:.C])+SUM([.2:.3])"},
            {"IF(A1>=1,\"a,b\"\"c\",FALSE)", "of:=IF([.A1]>=1;\"a,b\"\"c\";FALSE())"},
            {"LOG10(100)+(1+2)*3", "of:=LOG10(100)+(1+2)*3"},
            {"_xlfn.CONCAT(\"a\",T.DIST(1,5,TRUE))", "of:=COM.MICROSOFT.CONCAT(\"a\";COM.MICROSOFT.T.DIST(1;5;TRUE()))"},
            {"IFERROR(1/0,#N/A)&\"x\"", "of:=IFERROR(1/0;#N/A)&\"x\""},
            {"-A1%^2<>1.5E+3", "of:=-[.A1]%^2<>1.5E+3"},
            {"FORMULATEXT(A1)&SKEW.P(1,2)", "of:=FORMULA([.A1])&SKEWP(1;2)"},
            {"F.DIST(1,2,3,TRUE)+FDIST(1,2,3)+NORMSDIST(1)", "of:=FDIST(1;2;3;TRUE())+LEGACY.FDIST(1;2;3)+LEGACY.NORMSDIST(1)"},
            {"CEILING(1.5,1)+HSTACK(1)", "of:=COM.MICROSOFT.CEILING(1.5;1)+COM.MICROSOFT.HSTACK(1)"},
        };
        for (String[] item : cases) {
            OdsFormula.Result translated = OdsFormula.toOpenFormula(item[0]);
            assertEquals(item[1], translated.formula(), item[0] + ": " + translated.problem());
            OdsFormula.Result back = OdsFormula.toExcel(item[1]);
            assertEquals(item[0].replace("_xlfn.", ""), back.formula(), item[1] + ": " + back.problem());
        }

        String[][] refused = {
            {"Total*2", "the name 'Total'"}, {"SUM((A1,B1))", "union"}, {"{1,2}", "array"}, {"Table1[Col]", "name"},
            {"[Book.xlsx]Sheet!A1", "structured"}, {"SUM(A1", "unbalanced"}, {"\"open", "unterminated"},
            {"", "empty"}, {" ", "empty"}, {"IF(A1;1;2)", "semicolon"}, {"SUM(A1#)", "spill"}, {"XFE1+1", "the name 'XFE1'"}, {"A1048577", "the name"},
        };
        for (String[] item : refused) {
            OdsFormula.Result result = OdsFormula.toOpenFormula(item[0]);
            assertNull(result.formula(), item[0]);
            assertTrue(result.problem().contains(item[1]), item[0] + " is refused for " + item[1] + ": " + result.problem());
        }

        assertNull(OdsFormula.toExcel("of:=[$'Other'.A1:.B2]+['x'.A1:'y'.B2]").formula(), "a 3-D reference is refused");
        assertEquals("'A1'!A1", OdsFormula.toExcel("of:=['A1'.A1]").formula(), "a sheet named like a cell stays quoted");
        assertEquals("REGEXTEST(\"a\",\"b\")", OdsFormula.toExcel("of:=_xlfn.regextest(\"a\";\"b\")").formula(), "a function LibreOffice keeps with Excel's prefix");
        // Audit 6, F6: ODF's own CEILING and FLOOR are Excel's CEILING.MATH and FLOOR.MATH (as LibreOffice saves them).
        assertEquals("CEILING.MATH(2.3)+FLOOR.MATH(-2.5,2)+CEILING(1,1)", OdsFormula.toExcel("of:=CEILING(2.3)+FLOOR(-2.5;2)+COM.MICROSOFT.CEILING(1;1)").formula());
        // Audit 6, F7: references to other files and to deleted sheets are not made local.
        assertNull(OdsFormula.toExcel("of:=['file:///x.ods'#$Sheet1.A1]").formula(), "a reference to another file is not translated");
        assertNull(OdsFormula.toExcel("of:=[$#REF!.A1]").formula(), "a reference to a deleted sheet is not translated");
        assertEquals("'a#b'!A1", OdsFormula.toExcel("of:=['a#b'.A1]").formula(), "a sheet name with # in quotes stays");
        // Audit 6, nits: beyond the sheet, sheets named like R1C1 cells or booleans, and a sheet only on an area's second part.
        assertNull(OdsFormula.toExcel("of:=[.XFE1]").formula(), "a column beyond XFD is no cell");
        assertEquals("'R1C1'!A1+'TRUE'!B2+'RC'!C3", OdsFormula.toExcel("of:=['R1C1'.A1]+['TRUE'.B2]+['RC'.C3]").formula());
        assertNull(OdsFormula.toExcel("of:=[.A1:$Sheet1.B2]").formula(), "a sheet only on the second part is not translated");
        assertEquals("Sheet1!A1:B2", OdsFormula.toExcel("of:=[$Sheet1.A1:.B2]").formula(), "a sheet only on the first part is the area's sheet");
        assertEquals("Other!A1:B2", OdsFormula.toExcel("of:=[$'Other'.A1:.B2]").formula(), "an absolute sheet and a repeated area part");
    }

    /** The code of the main data style read back. */
    private static String readBack(OdsNumberFormat.Result result) {
        Map<String, XElement> byName = new HashMap<>();
        for (XElement style : result.styles()) {
            byName.put(style.attributeValue(STYLE.name("name")), style);
        }
        return OdsNumberFormat.toExcel(result.styles().get(result.styles().size() - 1), byName::get);
    }

    private static XElement mainStyle(String code) {
        List<XElement> styles = OdsNumberFormat.toDataStyles(code, "N9").styles();
        return styles.get(styles.size() - 1);
    }

    @Test
    void translatesNumberFormats() {
        for (String code : FORMAT_CODES) {
            OdsNumberFormat.Result result = OdsNumberFormat.toDataStyles(code, "N9");
            assertNotNull(result.styles(), code + ": " + result.problem());
            assertNull(result.problem(), code);
            String back = readBack(result);
            assertNotNull(back, code + " reads back");
            for (double value : FORMAT_VALUES) {
                Object input = code.contains("@") ? "text" : value;
                assertEquals(CellFormatter.format(input, code, GERMAN), CellFormatter.format(input, back, GERMAN), code + " → " + back + ": " + value);
            }
        }

        // Audit 6: the code read back is the original (or the same code in other words).
        String[][] same = {
            {"0 ?/16", "0 ?/16"}, {"# ?/100", "# ?/100"}, {"[$-409]#,##0.00", "#,##0.00"}, {"0 %", "0 %"}, {"0.00%\" off\"", "0.00%\" off\""},
            {"(###) ###-####", "(#) ###-####"}, {"##-##", "#-##"}, {"[Red][h]:mm", "[Red][h]:mm"},
        };
        for (String[] item : same) {
            OdsNumberFormat.Result result = OdsNumberFormat.toDataStyles(item[0], "N9");
            assertEquals(item[1], result.styles() == null ? result.problem() : readBack(result), item[0]);
        }

        assertEquals("number-style", mainStyle("[$-409]#,##0.00").name().localName(), "a locale tag alone is no currency");

        // Audit 6, nits: tags and slashes in quotes are text; a trailing point stays; what ODF cannot show is reported.
        assertNull(mainStyle("\"[Red]\"0").element(STYLE.name("text-properties")), "a colour in quotes is text");
        assertEquals("number-style", mainStyle("\"[$X-407]\"0.00").name().localName(), "a currency tag in quotes is text");
        for (String code : new String[] {"0\\/0", "#\"/\"#"}) {
            OdsNumberFormat.Result result = OdsNumberFormat.toDataStyles(code, "N9");
            assertNotNull(result.styles(), code + ": " + result.problem());
            assertNull(result.problem(), code);
            String back = readBack(result);
            for (double value : FORMAT_VALUES) {
                assertEquals(CellFormatter.format(value, code, GERMAN), CellFormatter.format(value, back, GERMAN), code + " → " + back + ": " + value);
            }
        }

        assertEquals("123/4", CellFormatter.format(1234.0, "0\\/0", GERMAN), "an escaped slash is no fraction");
        String[][] problems = {
            {"00.00.00", "second decimal point"}, {"0.", "decimal point without decimals"}, {"0/0", "padded with zeros"}, {"# 0/00", "padded with zeros"},
            {"##0.0E+0", "engineering"}, {"[Color12]0", "indexed colour"}, {"0;-0;0;@", "text section"},
        };
        for (String[] item : problems) {
            String problem = OdsNumberFormat.toDataStyles(item[0], "N9").problem();
            assertTrue(problem != null && problem.contains(item[1]), item[0] + " reports " + item[1] + ": " + problem);
        }
    }

    private static Workbook pages() {
        Workbook workbook = new Workbook();
        Worksheet sheet = workbook.addWorksheet("My Sheet");
        for (int row = 1; row <= 5; row++) {
            sheet.cell(row, 1).setValue(row);
        }

        sheet.images().add(new WorksheetImage(PNG, 2, 3).withWidthPixels(80).withHeightPixels(40).withAlternativeText("Logo"));
        sheet.images().add(new WorksheetImage(PNG, 7, 1));
        sheet.setPageSetup(sheet.pageSetup()
                .withOrientation(PageOrientation.LANDSCAPE)
                .withPaperSize(SheetPaperSize.LETTER)
                .withFitToPagesWide(1)
                .withFitToPagesTall(0)
                .withMargins(new PageMargins(Length.fromCentimeters(1), Length.fromCentimeters(2), Length.fromCentimeters(3), Length.fromCentimeters(4)))
                .withPrintArea("A1:D20")
                .withRepeatRows(new SheetPageSetup.Rows(2, 3)));
        workbook.addWorksheet("Plain").cell("A1").setValue("x");
        return workbook;
    }

    @Test
    void writesImagesAndPageSetup() throws IOException {
        WriteResult[] result = new WriteResult[1];
        byte[] bytes = write(pages(), null, result);
        assertTrue(result[0].warnings().isEmpty(), "no warnings: " + result[0].warnings());
        ValidationReport report = validate(bytes);
        assertTrue(report.isValid(), "valid ODF 1.3: " + report.issues());

        XElement content = part(bytes, "content.xml");
        XElement table = content.descendants(TABLE.name("table")).get(0);
        assertEquals("'My Sheet'.A1:'My Sheet'.D20", attr(table, TABLE, "print-ranges"));
        XElement header = table.element(TABLE.name("table-header-rows"));
        assertNotNull(header);
        assertEquals(2, header.elements(TABLE.name("table-row")).size());
        assertEquals("2", attr(header.elements(TABLE.name("table-row")).get(0).elements().get(0), OFFICE, "value"), "rows 2-3 repeated");
        List<XElement> frames = content.descendants(DRAW.name("frame"));
        assertEquals(2, frames.size());
        assertEquals("60pt", attr(frames.get(0), SVG, "width"));
        assertEquals("Logo", frames.get(0).element(SVG.name("desc")).value());
        assertEquals("Pictures/image1.png", attr(frames.get(1).element(DRAW.name("image")), XLINK, "href"), "frames (equal data share one picture)");
        assertTrue(entries(bytes).containsKey("Pictures/image1.png") && text(bytes, "META-INF/manifest.xml").contains("Pictures/image1.png"), "picture and manifest");

        List<XElement> layouts = part(bytes, "styles.xml").descendants(STYLE.name("page-layout-properties"));
        assertEquals(2, layouts.size(), "a layout per distinct page setup");
        assertEquals("792pt", attr(layouts.get(0), FO, "page-width"));
        assertEquals("landscape", attr(layouts.get(0), STYLE, "print-orientation"));
        assertEquals("1", attr(layouts.get(0), STYLE, "scale-to-X"));
        assertNull(attr(layouts.get(0), STYLE, "scale-to-Y"));
        assertEquals("113.386pt", attr(layouts.get(0), FO, "margin-left"), "Letter landscape, one page wide, margins");
        assertEquals("595.276pt", attr(layouts.get(1), FO, "page-width"));
        assertEquals("54pt", attr(layouts.get(1), FO, "margin-top"), "A4 with Excel's margins");
    }

    /** Two workbooks hold the same: cells (value, formula, style), merges, widths, heights, images and page setup. */
    private static void requireSame(Workbook expected, Workbook actual, String what) {
        assertEquals(expected.worksheets().stream().map(Worksheet::name).toList(), actual.worksheets().stream().map(Worksheet::name).toList(), what + ": sheet names");
        for (Worksheet sheet : expected.worksheets()) {
            Worksheet other = actual.worksheet(sheet.name());
            for (WorksheetCell cell : sheet.cells()) {
                WorksheetCell read = other.cell(cell.row(), cell.column());
                String where = what + ": '" + sheet.name() + "'!" + cell.reference();
                if (cell.formula() == null) {
                    assertNull(read.formula(), where);
                    if (cell.value() instanceof RichText rich) {
                        RichText back = assertInstanceOf(RichText.class, read.value(), where);
                        assertEquals(rich.toString(), back.toString(), where);
                        assertEquals(rich.runs().stream().map(run -> run.font() != null ? run.font() : CellFont.DEFAULT).toList(),
                                back.runs().stream().map(run -> run.font() != null ? run.font() : CellFont.DEFAULT).toList(), where + " fonts");
                    } else {
                        assertEquals(cell.value(), read.value(), where + " value");
                    }
                } else {
                    assertEquals(cell.formula().replace("_xlfn.", ""), read.formula(), where + " formula");
                }

                CellStyle style = cell.style().withNumberFormat(null);
                if (style.indent() > 0 && style.horizontalAlignment() == CellHorizontalAlignment.GENERAL) {
                    style = style.withHorizontalAlignment(CellHorizontalAlignment.LEFT);
                }

                assertEquals(style, read.style().withNumberFormat(null), where + " style");
                if (cell.formula() == null) {
                    assertEquals(cell.formattedText(GERMAN), read.formattedText(GERMAN), where + " shows (" + read.style().numberFormat() + ", expected " + cell.style().numberFormat() + ")");
                }
            }

            assertEquals(sheet.mergedRanges(), other.mergedRanges(), what + ": merges of '" + sheet.name() + "'");
            sheet.columnWidths().forEach((column, width) ->
                    assertTrue(other.columnWidths().containsKey(column) && Math.abs(other.columnWidths().get(column) - width) < 0.02, what + ": widths " + other.columnWidths()));
            sheet.rowHeights().forEach((row, height) ->
                    assertTrue(other.rowHeights().containsKey(row) && Math.abs(other.rowHeights().get(row) - height) < 0.01, what + ": heights " + other.rowHeights()));
            assertEquals(sheet.images().size(), other.images().size(), what + ": images of '" + sheet.name() + "'");
            for (int index = 0; index < sheet.images().size(); index++) {
                WorksheetImage first = sheet.images().get(index);
                WorksheetImage second = other.images().get(index);
                assertEquals(first.row(), second.row());
                assertEquals(first.column(), second.column());
                assertEquals(first.alternativeText(), second.alternativeText());
                assertEquals(first.widthPixels() != null ? first.widthPixels() : Integer.valueOf(first.info().pixelWidth()), second.widthPixels());
                assertTrue(java.util.Arrays.equals(first.rawData(), second.rawData()), what + ": image data");
            }
            SheetPageSetup setup = other.pageSetup();
            SheetPageSetup original = sheet.pageSetup();
            assertEquals(original.orientation(), setup.orientation(), what);
            assertEquals(original.paperSize(), setup.paperSize(), what);
            assertEquals(original.printArea(), setup.printArea(), what);
            assertEquals(original.repeatRows(), setup.repeatRows(), what);
            boolean fit = original.fitToPagesWide() != null || original.fitToPagesTall() != null;
            assertEquals(fit ? (original.fitToPagesWide() != null ? original.fitToPagesWide() : 1) : null, setup.fitToPagesWide(), what);
            assertEquals(fit ? (original.fitToPagesTall() != null ? original.fitToPagesTall() : 1) : null, setup.fitToPagesTall(), what);
            assertTrue(Math.abs(setup.margins().left().points() - original.margins().left().points()) < 0.01, what + ": margins");
        }
    }

    private static Workbook everything() {
        Workbook workbook = sample();
        Worksheet formats = workbook.addWorksheet("Formats");
        for (int row = 0; row < FORMAT_CODES.length; row++) {
            for (int column = 0; column < 3; column++) {
                WorksheetCell cell = formats.cell(row + 1, column + 1);
                cell.setValue(FORMAT_CODES[row].contains("@") ? "text" : FORMAT_VALUES[column]);
                cell.setStyle(new CellStyle().withNumberFormat(FORMAT_CODES[row]));
            }
        }

        Worksheet source = pages().worksheet("My Sheet");
        Worksheet page = workbook.addWorksheet("My Sheet");
        for (WorksheetCell cell : source.cells()) {
            page.cell(cell.row(), cell.column()).setValue(cell.value());
        }

        page.images().addAll(source.images());
        page.setPageSetup(source.pageSetup());
        return workbook;
    }

    @Test
    void readsWhatItWrites() throws IOException {
        Workbook workbook = everything();
        requireSame(workbook, read(write(workbook)), "round trip");
    }

    /** An ODS package of this {@code content.xml}. */
    private static byte[] packageOf(String content) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
            zip.putNextEntry(new ZipEntry("mimetype"));
            zip.write("application/vnd.oasis.opendocument.spreadsheet".getBytes(StandardCharsets.US_ASCII));
            zip.putNextEntry(new ZipEntry("content.xml"));
            zip.write(content.getBytes(StandardCharsets.UTF_8));
        }
        return buffer.toByteArray();
    }

    /** An ODS package with one table "T" of these rows (and columns) and these automatic styles. */
    private static byte[] sheet(String rows, String styles) throws IOException {
        return packageOf("""
                <office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0" xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0" xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0" xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0" xmlns:number="urn:oasis:names:tc:opendocument:xmlns:datastyle:1.0" xmlns:of="urn:oasis:names:tc:opendocument:xmlns:of:1.2">
                <office:automatic-styles>%s</office:automatic-styles>
                <office:body><office:spreadsheet><table:table table:name="T">%s</table:table></office:spreadsheet></office:body></office:document-content>
                """.formatted(styles, rows));
    }

    private static byte[] sheet(String rows) throws IOException {
        return sheet(rows, "");
    }

    @Test
    void readsTolerantly() throws IOException {
        // Rows and cells repeated to the sheet's end (as LibreOffice writes them) are not expanded into cells.
        String content = """
                <office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0" xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0" xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0" xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0" xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0">
                <office:automatic-styles><style:style style:name="ce1" style:family="table-cell"><style:table-cell-properties fo:background-color="#ff0000"/></style:style></office:automatic-styles>
                <office:body><office:spreadsheet><table:table table:name="T"><table:table-column table:number-columns-repeated="16384"/>
                <table:table-row><table:table-cell office:value-type="float" office:value="1"/><table:table-cell table:number-columns-repeated="16383"/></table:table-row>
                <table:table-row table:number-rows-repeated="3"><table:table-cell office:value-type="string"><text:p>  a <text:span>b</text:span>  c<text:s text:c="2"/>d</text:p><text:p>x</text:p></table:table-cell><table:table-cell table:style-name="ce1" table:number-columns-repeated="16383"/></table:table-row>
                <table:table-row table:number-rows-repeated="1048572"><table:table-cell table:number-columns-repeated="16384"/></table:table-row>
                </table:table></office:spreadsheet></office:body></office:document-content>
                """;
        Worksheet sheet = read(packageOf(content)).worksheet("T");
        assertEquals(4, sheet.cells().stream().filter(cell -> cell.value() != null).count(), "values");
        assertEquals(1.0, sheet.cell("A1").value());
        assertEquals("a b c  d\nx", sheet.cell("A2").value(), "whitespace");
        assertEquals("a b c  d\nx", sheet.cell("A4").value(), "repeated rows");
        assertTrue(sheet.cells().stream().noneMatch(cell -> cell.column() > 1), "a styled cell repeated to the sheet's end is not expanded");

        assertThrows(DocumentValidationException.class, () -> read(new byte[] {1, 2, 3}));
    }

    private static void refused(byte[] file, String what) {
        long start = System.nanoTime();
        assertThrows(DocumentValidationException.class, () -> read(file), what);
        assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(5), what + ": too slow");
    }

    private static Worksheet bounded(byte[] file, String what) throws IOException {
        long start = System.nanoTime();
        Workbook read = read(file);
        assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(5), what + ": too slow");
        return read.worksheet("T");
    }

    /** Small hostile files (audit 6, R1–R4) are refused or read within bounds, quickly and with little memory. */
    @Test
    void resistsHostileFiles() throws IOException {
        // R1: a content row repeated to the sheet's end, each with a value repeated to the last column (1.7e10 cells).
        refused(sheet("<table:table-row table:number-rows-repeated=\"1048576\"><table:table-cell office:value-type=\"float\" office:value=\"1\" table:number-columns-repeated=\"16384\"/></table:table-row>"),
                "repeated rows and cells");
        // A formatted column A, as LibreOffice writes it: one row with a styled cell repeated to the sheet's end.
        Worksheet column = bounded(sheet("""
                <table:table-row><table:table-cell office:value-type="float" office:value="1"/></table:table-row>
                <table:table-row table:number-rows-repeated="1048575"><table:table-cell table:style-name="ce1"/><table:table-cell table:number-columns-repeated="16383"/></table:table-row>
                """, "<style:style style:name=\"ce1\" style:family=\"table-cell\"><style:table-cell-properties xmlns:fo=\"urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0\" fo:background-color=\"#ff0000\"/></style:style>"),
                "a formatted column");
        assertEquals(1.0, column.cell("A1").value());
        assertEquals(1, column.cells().size(), "a styled row repeated to the sheet's end is not expanded");
        // R1: repeat counts that would overflow the row and column counters do not wrap around to row 1.
        Worksheet wrapped = bounded(sheet("""
                <table:table-column table:number-columns-repeated="2147483647"/><table:table-column table:number-columns-repeated="2147483647"/>
                <table:table-row><table:table-cell office:value-type="string"><text:p>first</text:p></table:table-cell></table:table-row>
                <table:table-row table:number-rows-repeated="2147483647"><table:table-cell/></table:table-row>
                <table:table-row table:number-rows-repeated="2147483647"><table:table-cell/></table:table-row>
                <table:table-row><table:table-cell office:value-type="string"><text:p>OVERWRITTEN</text:p></table:table-cell></table:table-row>
                """), "overflowing repeat counts");
        assertEquals("first", wrapped.cell("A1").value(), "the row counter does not wrap");
        assertEquals(1, wrapped.cells().size());
        // R2: a digit count of a billion in a number style.
        Worksheet digits = bounded(sheet("<table:table-row><table:table-cell table:style-name=\"ce1\" office:value-type=\"float\" office:value=\"1\"/></table:table-row>",
                "<number:number-style style:name=\"N1\"><number:number number:min-integer-digits=\"1000000000\" number:decimal-places=\"1000000000\" number:grouping=\"true\"/></number:number-style><style:style style:name=\"ce1\" style:family=\"table-cell\" style:data-style-name=\"N1\"/>"),
                "a billion digits");
        assertTrue(digits.cell("A1").style().numberFormat() != null && digits.cell("A1").style().numberFormat().length() < 200, "digit counts are bounded");
        // R3: spaces of 400 × 10 million characters in one cell.
        refused(sheet("<table:table-row><table:table-cell office:value-type=\"string\"><text:p>" + "<text:s text:c=\"10000000\"/>".repeat(400) + "</text:p></table:table-cell></table:table-row>"),
                "4 billion spaces");
        // Audit 6, nits: NaN and infinities drop the value, not the file (as for XLSX); lengths that overflow are no lengths.
        Worksheet odd = bounded(sheet("""
                <table:table-column table:style-name="co1"/>
                <table:table-row><table:table-cell office:value-type="float" office:value="NaN"/><table:table-cell office:value-type="float" office:value="1e999"/><table:table-cell office:value-type="float" office:value="2"/></table:table-row>
                """, "<style:style style:name=\"co1\" style:family=\"table-column\"><style:table-column-properties style:column-width=\"1e308cm\"/></style:style>"),
                "odd numbers");
        assertNull(odd.cell("A1").value());
        assertNull(odd.cell("B1").value());
        assertEquals(2.0, odd.cell("C1").value(), "NaN and infinity are no values, the others stay");
        Double oddWidth = odd.columnWidths().get(1);
        assertTrue(oddWidth == null || (Double.isFinite(oddWidth) && oddWidth <= 255), "an overflowing width is no width: " + oddWidth);

        // R4: a formula with 200 000 _xlfn. prefixes.
        Worksheet prefixes = bounded(sheet("<table:table-row><table:table-cell table:formula=\"of:=" + "_xlfn.".repeat(200_000) + "SUM(1)\" office:value-type=\"float\" office:value=\"1\"/></table:table-row>"),
                "200 000 prefixes");
        assertEquals("SUM(1)", prefixes.cell("A1").formula());
    }

    private static void valid(byte[] bytes, String what) throws IOException {
        ValidationReport report = validate(bytes);
        assertTrue(report.isValid(), what + ": " + report.issues().stream().limit(3).toList());
    }

    /** Audit 6, W1–W3: geometry is checked as for XLSX, one image may be placed twice, large merges stay small. */
    @Test
    void writesEdgeCases() throws IOException {
        // W1: widths and heights outside what Excel and LibreOffice accept are refused, as by the XLSX writer.
        Map<String, Consumer<Worksheet>> changes = new LinkedHashMap<>();
        changes.put("width -3", sheet -> sheet.columnWidths().put(1, -3.0));
        changes.put("width NaN", sheet -> sheet.columnWidths().put(1, Double.NaN));
        changes.put("width 256", sheet -> sheet.columnWidths().put(1, 256.0));
        changes.put("column 0", sheet -> sheet.columnWidths().put(0, 10.0));
        changes.put("column 16385", sheet -> sheet.columnWidths().put(16385, 10.0));
        changes.put("height -5", sheet -> sheet.rowHeights().put(1, -5.0));
        changes.put("height NaN", sheet -> sheet.rowHeights().put(1, Double.NaN));
        changes.put("height 410", sheet -> sheet.rowHeights().put(1, 410.0));
        changes.put("row 0", sheet -> sheet.rowHeights().put(0, 10.0));
        changes.put("row 1048577", sheet -> sheet.rowHeights().put(1_048_577, 10.0));
        for (Map.Entry<String, Consumer<Worksheet>> change : changes.entrySet()) {
            Workbook workbook = new Workbook();
            change.getValue().accept(workbook.addWorksheet("S"));
            assertThrows(DocumentValidationException.class, () -> write(workbook), change.getKey());
        }

        // W1: a height of 0 hides the row, as in Excel; ODF needs a positive height, so the row is collapsed.
        Workbook hidden = new Workbook();
        Worksheet hiddenSheet = hidden.addWorksheet("S");
        hiddenSheet.cell("A1").setValue(1d);
        hiddenSheet.cell("A3").setValue(3d);
        hiddenSheet.rowHeights().put(2, 0.0);
        hiddenSheet.columnWidths().put(2, 0.0);
        byte[] hiddenBytes = write(hidden);
        valid(hiddenBytes, "a hidden row");
        assertEquals(0.0, read(hiddenBytes).worksheet("S").rowHeights().get(2), "a hidden row reads back with height 0");

        // Audit 6, nit: a font name with an apostrophe stays one CSS string.
        Workbook apostrophe = new Workbook();
        apostrophe.addWorksheet("S").cell("A1").setStyle(new CellStyle().withFont(new CellFont().withName("Jane's Hand")));
        apostrophe.worksheet("S").cell("A1").setValue("x");
        byte[] apostropheBytes = write(apostrophe);
        valid(apostropheBytes, "a font name with an apostrophe");
        assertTrue(text(apostropheBytes, "content.xml").contains("svg:font-family=\"&quot;Jane's Hand&quot;\""), "quoted font family");
        assertEquals("Jane's Hand", read(apostropheBytes).worksheet("S").cell("A1").style().font().name(), "the font name reads back");

        // W2: the same image object on two sheets and twice on one sheet.
        WorksheetImage logo = new WorksheetImage(PNG, 2, 2);
        Workbook shared = new Workbook();
        shared.addWorksheet("A").images().add(logo);
        Worksheet second = shared.addWorksheet("B");
        second.images().add(logo);
        second.images().add(logo);
        byte[] sharedBytes = write(shared);
        valid(sharedBytes, "one image object placed three times");
        assertEquals(1, entries(sharedBytes).keySet().stream().filter(name -> name.startsWith("Pictures/")).count(), "the picture is stored once");
        List<String> names = part(sharedBytes, "content.xml").descendants(DRAW.name("frame")).stream().map(frame -> attr(frame, DRAW, "name")).toList();
        assertEquals(3, names.size());
        assertEquals(3, names.stream().distinct().count(), "three frames with their own names: " + names);
        assertEquals(2, read(sharedBytes).worksheet("B").images().size(), "both placements read back");

        // W3: merges up to the whole sheet are written as repeated covered cells and rows.
        for (String area : new String[] {"A1:XFD2000", "A1:XFD1048576", "B2:C3"}) {
            Workbook merged = new Workbook();
            Worksheet sheet = merged.addWorksheet("M");
            sheet.cell("A1").setValue("top");
            sheet.cell("D5").setValue(5d);
            sheet.merge(area);
            long start = System.nanoTime();
            byte[] bytes = write(merged);
            assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(2) && bytes.length < 20_000, area + ": " + bytes.length + " bytes");
            valid(bytes, area);
            Worksheet back = read(bytes).worksheet("M");
            assertEquals(List.of(CellRange.parse(area)), back.mergedRanges(), area + " reads back");
            assertEquals("top", back.cell("A1").value());
        }
    }

    @Test
    void writesDeterministically() throws IOException {
        assertTrue(java.util.Arrays.equals(write(sample()), write(sample())), "the same workbook gives the same bytes");
    }

    // --- LibreOffice (REGLET_SOFFICE) ---

    /** Converts a file with LibreOffice into the work directory and returns the converted file. */
    private static Path convert(String soffice, Path work, Path source, String target) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(soffice, "--headless", "-env:UserInstallation=file://" + work + "/profile", "--convert-to", target,
                "--outdir", work.toString(), source.toString()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroyForcibly();
        }
        String name = source.getFileName().toString();
        return work.resolve(name.substring(0, name.lastIndexOf('.') + 1) + target);
    }

    private static Workbook readXlsx(Path path) throws IOException {
        try (InputStream input = Files.newInputStream(path)) {
            return new XlsxWorkbookReader().read(input);
        }
    }

    /** LibreOffice opens the ODS and saves it as XLSX; the values come back. */
    @Test
    void opensInLibreOffice() throws Exception {
        String soffice = System.getenv("REGLET_SOFFICE");
        assumeTrue(soffice != null && !soffice.isEmpty(), "REGLET_SOFFICE is not set");
        Path work = Files.createTempDirectory("reglet-ods-");
        try {
            Path source = work.resolve("sample.ods");
            Files.write(source, write(sample()));
            Workbook back = readXlsx(convert(soffice, work, source, "xlsx"));
            Worksheet sheet = back.worksheet("Costs 2026");
            assertEquals("Item", sheet.cell("A1").value());
            assertEquals("  two  spaces\tand a tab", String.valueOf(sheet.cell("B1").value()));
            assertEquals("line 1\nline 2", String.valueOf(sheet.cell("C1").value()));
            assertEquals(12.5, sheet.cell("A2").value());
            assertEquals(true, sheet.cell("D2").value());
            assertEquals(LocalDateTime.of(2026, 11, 30, 0, 0), sheet.cell("B2").value());
            assertEquals("bold red", String.valueOf(sheet.cell("E2").value()));
            assertTrue(sheet.cell("A1").style().font().bold());
            assertEquals(Color.fromHex("DDEEFF"), sheet.cell("A1").style().fill());
            assertTrue(sheet.mergedRanges().stream().anyMatch(range -> range.toString().equals("A5:C5")));
            assertTrue(Math.abs(sheet.columnWidths().get(1) - 20) < 0.5 && Math.abs(sheet.rowHeights().get(1) - 30) < 0.5, "geometry");
            assertEquals(1.0, back.worksheet("Second").cell("A1").value());
            showsFormatsAsLibreOfficeReadsThem(soffice, work);
            keepsImagesAndPageSetupInLibreOffice(soffice, work);
            readsLibreOfficeFiles(soffice, work);
            for (int index = 0; index < FORMULAS.length; index++) {
                WorksheetCell cell = back.worksheet("Second").cell(FORMULAS[index][0]);
                assertNotNull(cell.formula(), FORMULAS[index][1]);
                assertEquals(FORMULA_VALUES[index], cell.value(), "LibreOffice calculates " + FORMULAS[index][1]);
            }
        } finally {
            try (Stream<Path> files = Files.walk(work)) {
                files.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
            }
        }
    }

    /** Every format code on every value: LibreOffice saves the ODF styles as XLSX codes that show each value as the original does. */
    private static void showsFormatsAsLibreOfficeReadsThem(String soffice, Path work) throws Exception {
        Workbook workbook = new Workbook();
        Worksheet sheet = workbook.addWorksheet("Formats");
        for (int row = 0; row < FORMAT_CODES.length; row++) {
            for (int column = 0; column < FORMAT_VALUES.length; column++) {
                WorksheetCell cell = sheet.cell(row + 1, column + 1);
                cell.setValue(FORMAT_CODES[row].contains("@") ? "text" : FORMAT_VALUES[column]);
                cell.setStyle(new CellStyle().withNumberFormat(FORMAT_CODES[row]));
            }
        }

        Path source = work.resolve("formats.ods");
        Files.write(source, write(workbook));
        Worksheet back = readXlsx(convert(soffice, work, source, "xlsx")).worksheet("Formats");
        List<String> mismatches = new ArrayList<>();
        for (int row = 0; row < FORMAT_CODES.length; row++) {
            for (int column = 0; column < FORMAT_VALUES.length; column++) {
                WorksheetCell original = sheet.cell(row + 1, column + 1);
                WorksheetCell read = back.cell(row + 1, column + 1);
                String expected = original.formattedText(GERMAN);
                // Saving XLSX, LibreOffice writes a date's '.' as Excel's '/' (the reader's date separator).
                String readCode = CellFormatter.isDateFormat(FORMAT_CODES[row]) && FORMAT_CODES[row].contains(".") && read.style().numberFormat() != null
                        ? read.style().numberFormat().replace('/', '.')
                        : read.style().numberFormat();
                String actual = CellFormatter.format(original.value(), readCode, GERMAN);
                if (!expected.equals(actual)) {
                    mismatches.add(FORMAT_CODES[row] + " (LibreOffice: " + read.style().numberFormat() + ") on " + original.value() + ": '" + actual + "', expected '" + expected + "'");
                }
            }
        }

        assertTrue(mismatches.isEmpty(), "LibreOffice shows formats differently:\n" + String.join("\n", mismatches));
    }

    /** LibreOffice reads images and the page setup and saves them back as XLSX. */
    private static void keepsImagesAndPageSetupInLibreOffice(String soffice, Path work) throws Exception {
        Path source = work.resolve("pages.ods");
        Files.write(source, write(pages()));
        Worksheet sheet = readXlsx(convert(soffice, work, source, "xlsx")).worksheet("My Sheet");
        SheetPageSetup setup = sheet.pageSetup();
        assertEquals(PageOrientation.LANDSCAPE, setup.orientation());
        assertEquals(SheetPaperSize.LETTER, setup.paperSize());
        assertEquals(1, setup.fitToPagesWide());
        assertEquals(0, setup.fitToPagesTall());
        assertTrue(Math.abs(setup.margins().left().points() - Length.fromCentimeters(4).points()) < 0.5
                && Math.abs(setup.margins().top().points() - Length.fromCentimeters(1).points()) < 0.5, "margins");
        assertEquals("A1:D20", setup.printArea());
        assertEquals(new SheetPageSetup.Rows(2, 3), setup.repeatRows());
        WorksheetImage image = sheet.images().stream().filter(item -> item.row() == 2 && item.column() == 3).findFirst().orElse(null);
        assertEquals(2, sheet.images().size());
        assertNotNull(image);
        assertEquals("Logo", image.alternativeText());
        assertTrue(Math.abs((image.widthPixels() != null ? image.widthPixels() : 0) - 80) <= 1, "image width");
    }

    /** LibreOffice saves the XLSX of the sample as ODS in its own way; the reader gets the same workbook back. */
    private static void readsLibreOfficeFiles(String soffice, Path work) throws Exception {
        Workbook workbook = everything();
        Path source = work.resolve("everything.xlsx");
        try (var file = Files.newOutputStream(source)) {
            new XlsxWorkbookWriter().write(workbook, file);
        }

        Workbook read = read(Files.readAllBytes(convert(soffice, work, source, "ods")));
        Worksheet second = read.worksheet("Second");
        for (int index = 0; index < FORMULAS.length; index++) {
            WorksheetCell cell = second.cell(FORMULAS[index][0]);
            assertNotNull(cell.formula(), "LibreOffice's ODS: " + FORMULAS[index][1]);
            assertEquals(FORMULA_VALUES[index], cell.value(), "LibreOffice's ODS: " + FORMULAS[index][1] + " reads as " + cell.formula());
        }

        Worksheet costs = read.worksheet("Costs 2026");
        assertEquals("  two  spaces\tand a tab", String.valueOf(costs.cell("B1").value()));
        assertEquals("line 1\nline 2", String.valueOf(costs.cell("C1").value()));
        RichText rich = assertInstanceOf(RichText.class, costs.cell("E2").value());
        assertEquals(2, rich.runs().size());
        assertTrue(rich.runs().get(1).font() != null && rich.runs().get(1).font().bold(), "LibreOffice's rich text");
        assertEquals(Color.fromHex("DDEEFF"), costs.cell("A1").style().fill());
        assertTrue(costs.cell("A1").style().font().bold());
        assertTrue(costs.mergedRanges().stream().anyMatch(range -> range.toString().equals("A5:C5")));
        assertTrue(Math.abs(costs.columnWidths().get(1) - 20) < 0.5 && Math.abs(costs.rowHeights().get(1) - 30) < 0.5, "LibreOffice's geometry: " + costs.columnWidths());
        Worksheet formats = read.worksheet("Formats");
        List<String> mismatches = new ArrayList<>();
        for (int row = 0; row < FORMAT_CODES.length; row++) {
            WorksheetCell original = workbook.worksheet("Formats").cell(row + 1, 1);
            WorksheetCell cell = formats.cell(row + 1, 1);
            if (!original.formattedText(GERMAN).equals(cell.formattedText(GERMAN))) {
                mismatches.add(FORMAT_CODES[row] + " reads as " + cell.style().numberFormat() + ": '" + cell.formattedText(GERMAN) + "', expected '" + original.formattedText(GERMAN) + "'");
            }
        }

        assertTrue(mismatches.isEmpty(), "LibreOffice's number formats:\n" + String.join("\n", mismatches));
        Worksheet page = read.worksheet("My Sheet");
        assertEquals(2, page.images().size());
        assertEquals("Logo", page.images().get(0).alternativeText());
        assertEquals(PageOrientation.LANDSCAPE, page.pageSetup().orientation());
        assertEquals("A1:D20", page.pageSetup().printArea());
        assertEquals(new SheetPageSetup.Rows(2, 3), page.pageSetup().repeatRows());
        assertEquals(1, page.pageSetup().fitToPagesWide());
        assertFalse(page.images().isEmpty());
    }
}
