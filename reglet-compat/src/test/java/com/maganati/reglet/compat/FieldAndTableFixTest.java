package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.ColumnBreak;
import com.maganati.reglet.DocumentDefaults;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ImageWrap;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.LineSpacing;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageCountField;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphBorders;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableOfContents;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TableRowHeightRule;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.internal.TableLayout;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * Port of FieldAndTableFixChecks: field runs take the paragraph format in DOCX; tables without borders, widths into the
 * margin, widths above 100 percent, closing paragraphs, header distance, the paragraph mark, auto-fit columns and row heights.
 */
class FieldAndTableFixTest {
    private static final XNamespace W = XNamespace.get("http://schemas.openxmlformats.org/wordprocessingml/2006/main");
    private static final XNamespace TABLE = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:table:1.0");
    private static final XNamespace STYLE = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:style:1.0");
    private static final XNamespace FO = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0");
    private static final Pattern PIECE = Pattern.compile("Tf\\s*(-?[\\d.]+) (-?[\\d.]+) Td\\s*\\(([^)]*)\\) Tj");

    private static PortableDocument document(Section section) {
        return new PortableDocument(new DocumentMetadata(), List.of(section));
    }

    private static TableBlock table(String... texts) {
        return new TableBlock(List.of(new TableRow(java.util.Arrays.stream(texts).map(text -> new TableCell(new Paragraph(new TextRun(text)))).toList())));
    }

    private static XDocument part(PortableDocument document, Predicate<String> name) {
        byte[] docx = Packages.write(document, DocumentFormat.DOCX);
        String found = Packages.names(docx).stream().filter(name).reduce((a, b) -> {
            throw new IllegalStateException("more than one part");
        }).orElseThrow();
        return XDocument.parse(Packages.readText(docx, found), true);
    }

    private static XDocument body(PortableDocument document) {
        return part(document, name -> name.equals("word/document.xml"));
    }

    private static XDocument odtContent(PortableDocument document) {
        return XDocument.parse(Packages.readText(Packages.write(document, DocumentFormat.ODT), "content.xml"), true);
    }

    private static String attribute(XElement element, XName name) {
        return element == null ? null : element.attributeValue(name);
    }

    private static <T> T single(List<T> items) {
        assertEquals(1, items.size());
        return items.get(0);
    }

    private static Map<String, Double> pieces(PortableDocument document, int group) {
        String page = PdfStreams.decompressPages(Packages.write(document, DocumentFormat.PDF)).get(0);
        Map<String, Double> result = new HashMap<>();
        Matcher matcher = PIECE.matcher(page);
        while (matcher.find()) {
            result.putIfAbsent(matcher.group(3), Double.parseDouble(matcher.group(group)));
        }
        return result;
    }

    /** The baseline of every text piece on the first page. */
    private static Map<String, Double> baselines(PortableDocument document) {
        return pieces(document, 2);
    }

    /** The x position of every text piece on the first page. */
    private static Map<String, Double> xPositions(PortableDocument document) {
        return pieces(document, 1);
    }

    private static void near(double expected, double actual, String message) {
        assertEquals(expected, actual, 0.01, message);
    }

    @Test
    void fieldRunsTakeTheParagraphFormat() {
        Paragraph footer = new Paragraph(List.<Inline>of(new TextRun("Page "), new PageNumberField(), new TextRun(" of "), new PageCountField()))
                .withStyle(ParagraphStyle.DEFAULT.withFontFamily("Arial").withFontSize(Length.fromPoints(8)).withBold(true));
        XDocument xml = part(document(new Section(new Paragraph(new TextRun("Body"))).withFooter(new HeaderFooter(footer))), name -> name.startsWith("word/footer"));
        List<XElement> fieldRuns = xml.root().descendants(W.name("r")).stream()
                .filter(run -> run.element(W.name("fldChar")) != null || run.element(W.name("instrText")) != null).toList();
        assertEquals(6, fieldRuns.size(), "Two fields of three runs each.");
        assertTrue(fieldRuns.stream().allMatch(run -> {
            XElement rPr = run.element(W.name("rPr"));
            return rPr != null && "Arial".equals(attribute(rPr.element(W.name("rFonts")), W.name("ascii")))
                    && "16".equals(attribute(rPr.element(W.name("sz")), W.name("val"))) && rPr.element(W.name("b")) != null;
        }), "Every run of a field carries the paragraph's font, size and bold.");
        XDocument plain = body(document(new Section(new Paragraph(new PageNumberField()))));
        assertTrue(plain.root().descendants(W.name("rPr")).isEmpty(), "A field in an unformatted paragraph writes no run properties.");
    }

    @Test
    void tableWithoutBorders() {
        XElement grid = single(body(document(new Section(table("A", "B")))).root().descendants(W.name("tblBorders")));
        assertTrue(grid.elements().stream().allMatch(side -> "single".equals(side.attributeValue(W.name("val")))), "Null keeps the default grid.");

        TableBlock none = new TableBlock(List.of(new TableRow(new TableCell(new Paragraph(new TextRun("A")))))).withBorder(ParagraphBorder.NONE);
        List<XElement> sides = single(body(document(new Section(none))).root().descendants(W.name("tblBorders"))).elements();
        assertTrue(sides.size() == 6 && sides.stream().allMatch(side -> "nil".equals(side.attributeValue(W.name("val")))), "DOCX: NONE clears all six sides.");

        XDocument content = odtContent(document(new Section(none)));
        String cellStyle = single(content.root().descendants(TABLE.name("table-cell"))).attributeValue(TABLE.name("style-name"));
        XElement properties = single(content.root().descendants(STYLE.name("style")).stream().filter(element -> cellStyle.equals(element.attributeValue(STYLE.name("name")))).toList())
                .element(STYLE.name("table-cell-properties"));
        assertTrue(List.of("top", "left", "bottom", "right").stream().allMatch(side -> "none".equals(properties.attributeValue(FO.name("border-" + side)))),
                "ODT: the cells of a table without borders have none.");
    }

    @Test
    void widthsReachIntoTheLeftMargin() {
        // A4 with 72 pt margins: 451.28 pt of text; the table starts 20 pt into the left margin and is 20 pt wider.
        TableBlock table = table("A", "B").withColumnWidths(List.of(Length.fromPoints(200), Length.fromPoints(271.28))).withLeftIndent(Length.fromPoints(-20));
        List<Long> grid = body(document(new Section(table))).root().descendants(W.name("gridCol")).stream().map(column -> Long.parseLong(column.attributeValue(W.name("w")))).toList();
        assertEquals(List.of(4000L, 5426L), grid, "The widths are kept, not shrunk.");
        TableBlock wider = table.withLeftIndent(Length.fromPoints(-10));
        long shrunk = body(document(new Section(wider))).root().descendants(W.name("gridCol")).stream().mapToLong(column -> Long.parseLong(column.attributeValue(W.name("w")))).sum();
        assertTrue(Math.abs(shrunk - 9226) <= 1, "Past the margin room the table shrinks to text plus indent (" + shrunk + ").");
    }

    @Test
    void widthPercentAboveHundred() {
        assertThrows(IllegalArgumentException.class, () -> new TableBlock(List.of()).withWidthPercent(600.5));
        TableBlock table = table("A", "B").withWidthPercent(120.0);
        XElement width = single(body(document(new Section(table))).root().descendants(W.name("tblW")));
        assertTrue("6000".equals(width.attributeValue(W.name("w"))) && "pct".equals(width.attributeValue(W.name("type"))), "DOCX: 120 % as 6000 fiftieths.");
        TableBlock read = (TableBlock) single(Packages.read(Packages.write(document(new Section(table)), DocumentFormat.DOCX), DocumentFormat.DOCX).sections().get(0).blocks()
                .stream().filter(TableBlock.class::isInstance).toList());
        assertEquals(120.0, read.widthPercent());
    }

    @Test
    void footerEndingWithTableGetsAParagraphWithoutHeight() {
        Section section = new Section(new Paragraph(new TextRun("Body"))).withFooter(new HeaderFooter(table("A", "B")));
        List<XElement> elements = part(document(section), name -> name.startsWith("word/footer")).root().elements();
        XElement last = elements.get(elements.size() - 1);
        XElement pPr = last.element(W.name("pPr"));
        XElement spacing = pPr == null ? null : pPr.element(W.name("spacing"));
        assertTrue(last.name().equals(W.name("p")) && "0".equals(attribute(spacing, W.name("before"))) && "0".equals(attribute(spacing, W.name("after")))
                && "1".equals(attribute(spacing, W.name("line"))) && "exact".equals(attribute(spacing, W.name("lineRule"))), "The closing paragraph after the table has no height.");
    }

    @Test
    void headerStartsAtItsDistance() {
        Function<Double, Map<String, Double>> page = distance -> baselines(document(new Section(new Paragraph(new TextRun("BODY")))
                .withMargins(new PageMargins(Length.fromPoints(72))).withHeaderDistance(Length.fromPoints(distance))
                .withHeader(new HeaderFooter(new Paragraph(new TextRun("HDR"))))));
        Map<String, Double> near = page.apply(36.0);
        Map<String, Double> far = page.apply(100.0);
        near(64, near.get("HDR") - far.get("HDR"), "The header moves down by the extra distance.");
        assertTrue(far.get("BODY") < far.get("HDR") - 10 && far.get("BODY") < 841.89 - 100, "The body starts below the header (" + far.get("BODY") + ").");
        assertTrue(near.get("BODY") > far.get("BODY"), "A header within the margin leaves the body at the margin.");
    }

    private static double gap(Paragraph middle) {
        Map<String, Double> lines = baselines(document(new Section(List.<Block>of(new Paragraph(new TextRun("TOP")), middle, new Paragraph(new TextRun("END"))))));
        return lines.get("TOP") - lines.get("END");
    }

    @Test
    void paragraphMarkSetsTheHeight() {
        double plain = gap(new Paragraph(List.of()));
        near(plain, gap(new Paragraph(new TextRun("").withFontSize(Length.fromPoints(40)))), "An empty run does not size an empty paragraph; its mark does.");
        double bigMark = gap(new Paragraph(List.of()).withStyle(ParagraphStyle.DEFAULT.withMarkFontSize(Length.fromPoints(30))));
        assertTrue(bigMark > plain + 15, "A 30 pt mark makes the empty paragraph taller (" + bigMark + " / " + plain + ").");
        TextRun smallText = new TextRun("small").withFontSize(Length.fromPoints(6));
        // Word: a line with text takes its height from its runs, the mark only sizes an empty paragraph.
        near(gap(new Paragraph(smallText)), gap(new Paragraph(smallText).withStyle(ParagraphStyle.DEFAULT.withMarkFontSize(Length.fromPoints(30)))),
                "The mark does not raise a line with text.");

        ParagraphStyle markStyle = ParagraphStyle.DEFAULT.withMarkFontSize(Length.fromPoints(30)).withMarkFontFamily("Arial");
        XElement markProperties = single(body(document(new Section(new Paragraph(List.of()).withStyle(markStyle)))).root().descendants(W.name("pPr"))).element(W.name("rPr"));
        assertTrue(markProperties != null && "60".equals(attribute(markProperties.element(W.name("sz")), W.name("val")))
                && "Arial".equals(attribute(markProperties.element(W.name("rFonts")), W.name("ascii"))), "DOCX: the mark is written as w:pPr/w:rPr.");
        Paragraph read = (Paragraph) Packages.read(Packages.write(document(new Section(new Paragraph(new TextRun("M")).withStyle(markStyle))), DocumentFormat.DOCX), DocumentFormat.DOCX)
                .sections().get(0).blocks().get(0);
        assertTrue(Length.fromPoints(30).equals(read.style().markFontSize()) && "Arial".equals(read.style().markFontFamily()), "DOCX: the mark is read back.");

        XElement sized = single(body(document(new Section(new Paragraph(List.of()).withStyle(ParagraphStyle.DEFAULT.withFontSize(Length.fromPoints(8))))))
                .root().descendants(W.name("pPr"))).element(W.name("rPr"));
        assertEquals("16", sized == null ? null : attribute(sized.element(W.name("sz")), W.name("val")), "DOCX: without its own font the mark takes the paragraph's.");
    }

    private static void same(double[] actual, double... expected) {
        assertArrayEquals(expected, actual, 1e-9);
    }

    @Test
    void autoFitDistribution() {
        same(TableLayout.autoFitWidths(new double[] {10, 20}, new double[] {30, 40}, 100, false), 30, 40);
        same(TableLayout.autoFitWidths(new double[] {10, 20}, new double[] {30, 40}, 140, true), 60, 80);
        same(TableLayout.autoFitWidths(new double[] {10, 20}, new double[] {30, 120}, 70, false), 10 + (20 / 3.0), 20 + (100 / 3.0));
        same(TableLayout.autoFitWidths(new double[] {60, 40}, new double[] {80, 90}, 50, false), 30, 20);
        same(TableLayout.autoFitWidths(new double[] {0, 0}, new double[] {0, 0}, 50, false), 25, 25);
    }

    private static TableBlock sheet(boolean autoFit, Double percent) {
        return new TableBlock(List.of(new TableRow(new TableCell(new Paragraph(new TextRun("ID"))), new TableCell(new Paragraph(new TextRun("A long description of the article"))),
                new TableCell(new Paragraph(new TextRun("END")))))).withAutoFit(autoFit).withWidthPercent(percent);
    }

    @Test
    void autoFitTable() throws IOException {
        double equal = xPositions(document(new Section(sheet(false, null)))).get("END");
        double fitted = xPositions(document(new Section(sheet(true, null)))).get("END");
        assertTrue(xPositions(document(new Section(sheet(true, null)))).get("A") < xPositions(document(new Section(sheet(false, null)))).get("A") - 50, "The short first column gets narrow.");
        assertTrue(fitted < equal, "The table is only as wide as its content (" + fitted + " / " + equal + ").");
        assertTrue(xPositions(document(new Section(sheet(true, 100.0)))).get("END") > fitted, "With a width percent the table fills it.");

        XDocument body = body(document(new Section(sheet(true, null))));
        assertTrue("autofit".equals(single(body.root().descendants(W.name("tblLayout"))).attributeValue(W.name("type")))
                && body.root().descendants(W.name("tcW")).stream().allMatch(width -> "auto".equals(width.attributeValue(W.name("type")))), "DOCX: automatic layout and cell widths.");
        TableBlock read = (TableBlock) single(Packages.read(Packages.write(document(new Section(sheet(true, null))), DocumentFormat.DOCX), DocumentFormat.DOCX).sections().get(0).blocks()
                .stream().filter(TableBlock.class::isInstance).toList());
        assertTrue(read.autoFit() && read.columnWidths() == null, "DOCX: AutoFit is read back.");
        assertTrue(write(document(new Section(sheet(true, null))), DocumentFormat.ODT).warnings().stream().anyMatch(warning -> warning.message().contains("AutoFit")), "ODT reports AutoFit.");
    }

    private static WriteResult write(PortableDocument document, DocumentFormat format) {
        try {
            return DocumentWriter.write(document, new ByteArrayOutputStream(), format);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /**
     * The last line of a paragraph beside a square-wrapped picture starts at the margin once the picture has ended, also
     * when it holds a single word placed right after a wrap (it fell back to the indent of the paragraph's start).
     */
    @Test
    void lastLineBelowAPictureStartsAtTheMargin() {
        byte[] png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");
        ImageBlock picture = new ImageBlock(png, ImageMediaType.PNG).withWidth(Length.fromPoints(100)).withHeight(Length.fromPoints(40)).withWrap(ImageWrap.SQUARE);
        Pattern words = Pattern.compile("Tf\\s*(-?[\\d.]+) (-?[\\d.]+) Td\\s*\\((w\\d+)\\) Tj");
        for (int count = 30; count <= 60; count++) {
            String text = IntStream.range(0, count).mapToObj(index -> "w" + index).collect(Collectors.joining(" "));
            String content = PdfStreams.decompressPages(Packages.write(document(new Section(List.<Block>of(picture, new Paragraph(new TextRun(text))))), DocumentFormat.PDF)).get(0);
            // The picture's bottom edge from its placement matrix "100 0 0 40 x y cm".
            Matcher placement = Pattern.compile("100 0 0 40 [\\d.]+ ([\\d.]+) cm").matcher(content);
            assertTrue(placement.find());
            double bottom = Double.parseDouble(placement.group(1));
            Map<String, Double> lineStarts = new java.util.LinkedHashMap<>();
            Matcher matcher = words.matcher(content);
            while (matcher.find()) {
                lineStarts.putIfAbsent(matcher.group(2), Double.parseDouble(matcher.group(1)));
            }
            for (Map.Entry<String, Double> line : lineStarts.entrySet()) {
                double y = Double.parseDouble(line.getKey());
                if (y + 12 < bottom) {
                    near(72, line.getValue(), count + " words: the line at " + y + " below the picture (bottom " + bottom + ") starts at the margin.");
                }
            }
        }
    }

    /** A table without rows shows in no format; every writer says so once. */
    @Test
    void emptyTableIsReported() {
        PortableDocument document = document(new Section(List.<Block>of(new Paragraph(new TextRun("Annex")), new TableBlock(List.of()), new TableBlock(List.of()))));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT, DocumentFormat.PDF, DocumentFormat.HTML)) {
            long warnings = write(document, format).warnings().stream().filter(warning -> warning.message().contains("table without rows")).count();
            assertEquals(1, warnings, format + " reports an empty table once.");
        }
        assertFalse(write(document(new Section(table("A"))), DocumentFormat.DOCX).warnings().stream().anyMatch(warning -> warning.message().contains("table without rows")));
    }

    private static double pitch(TableRowHeightRule rule, ParagraphBorder border) {
        ParagraphStyle bold = ParagraphStyle.DEFAULT.withFontFamily("Arial").withFontSize(Length.fromPoints(10));
        List<TableRow> rows = List.of("ROWA", "ROWB").stream().map(text -> new TableRow(new TableCell(new Paragraph(new TextRun(text).withBold(true)).withStyle(bold))
                .withPaddingHorizontal(Length.fromPoints(5.4)).withPaddingVertical(Length.fromPoints(1.2))).withHeight(Length.fromPoints(15)).withHeightRule(rule)).toList();
        Map<String, Double> lines = baselines(document(new Section(new TableBlock(rows).withBorder(border == null ? ParagraphBorder.NONE : border))));
        return lines.get("ROWA") - lines.get("ROWB");
    }

    @Test
    void minimumRowHeightLeavesThePaddingOnTop() throws IOException {
        // Word: an at-least height of 15 pt for a 10 pt line, plus 1.2 pt of cell padding above and below.
        near(17.4, pitch(TableRowHeightRule.AT_LEAST, null), "A minimum row height is for the content.");
        near(15, pitch(TableRowHeightRule.EXACTLY, null), "An exact row height includes the padding.");
        near(17.9, pitch(TableRowHeightRule.AT_LEAST, new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(0.5), null)), "The border above the row comes on top as well.");

        // ODT: min-row-height is the whole row, so the padding and the 0.5 pt grid above go into it, and in the table's last
        // row the grid below too (LibreOffice draws it inside the row); they come off again when read.
        record Case(TableRowHeightRule rule, String attribute, double written) {}
        for (Case test : List.of(new Case(TableRowHeightRule.AT_LEAST, "min-row-height", 18.4), new Case(TableRowHeightRule.EXACTLY, "row-height", 15.0))) {
            TableBlock padded = new TableBlock(List.of(new TableRow(new TableCell(new Paragraph(new TextRun("R"))).withPaddingVertical(Length.fromPoints(1.2))
                    .withPaddingHorizontal(Length.fromPoints(5.4))).withHeight(Length.fromPoints(15)).withHeightRule(test.rule())));
            byte[] odt = Packages.write(document(new Section(padded)), DocumentFormat.ODT);
            String value = single(XDocument.parse(Packages.readText(odt, "content.xml"), true).root().descendants(STYLE.name("table-row-properties")).stream()
                    .map(element -> element.attributeValue(STYLE.name(test.attribute()))).filter(text -> text != null).toList());
            near(test.written(), Double.parseDouble(value.replaceAll("[pt]+$", "")), "ODT: " + test.rule() + " writes " + test.attribute() + " (" + value + ").");
            TableRow row = ((TableBlock) Packages.read(odt, DocumentFormat.ODT).sections().get(0).blocks().stream().filter(TableBlock.class::isInstance).findFirst().orElseThrow()).rows().get(0);
            assertTrue(Length.fromPoints(15).equals(row.height()) && row.heightRule() == test.rule(), "ODT: " + test.rule() + " 15 pt is read back (" + row.height() + ").");
        }
    }

    private static Map<String, Double> materialLines(boolean fixedLayout) {
        ParagraphStyle bold = ParagraphStyle.DEFAULT.withFontFamily("Arial").withFontSize(Length.fromPoints(9));
        Function<String, TableCell> cell = text -> new TableCell(new Paragraph(new TextRun(text).withBold(true)).withStyle(bold)).withPaddingHorizontal(Length.fromPoints(1.2));
        TableBlock table = new TableBlock(List.of(new TableRow(cell.apply("Material Group"), cell.apply("Description"), cell.apply("Amount")))).withWidthPercent(100.0)
                .withColumnWidths(List.of(Length.fromPoints(33.35), Length.fromPoints(300), Length.fromPoints(118.25))).withFixedColumnWidths(fixedLayout);
        return baselines(document(new Section(table)));
    }

    @Test
    void columnWidensToItsLongestWord() {
        // "Material" in Arial 9 pt bold is 34 pt wide, the column leaves 30.95 pt.
        Map<String, Double> auto = materialLines(false);
        assertTrue(auto.containsKey("Material") && auto.containsKey("Group") && auto.get("Material") > auto.get("Group"),
                "Automatic layout: the column widens and breaks between the words (" + auto.keySet() + ").");
        Map<String, Double> fixed = materialLines(true);
        assertFalse(fixed.containsKey("Material"), "Fixed layout: the word breaks inside (" + fixed.keySet() + ").");
    }

    private record PdfPages(int pages, Map<String, Integer> pageOf) {}

    /** The PDF pages of a document and, per text, the page it is on. */
    private static PdfPages pages(PortableDocument document) {
        byte[] pdf = Packages.write(document, DocumentFormat.PDF);
        List<String> pages = PdfStreams.decompressPages(pdf);
        Map<String, Integer> pageOf = new HashMap<>();
        Pattern shown = Pattern.compile("\\(([^)]*)\\) Tj");
        for (int index = 0; index < pages.size(); index++) {
            Matcher matcher = shown.matcher(pages.get(index));
            while (matcher.find()) {
                pageOf.putIfAbsent(matcher.group(1), index + 1);
            }
        }
        // An empty page has no content stream, so the page objects are counted.
        Matcher objects = Pattern.compile("/Type\\s*/Page(?!s)").matcher(new String(pdf, StandardCharsets.ISO_8859_1));
        int count = 0;
        while (objects.find()) {
            count++;
        }
        return new PdfPages(count, pageOf);
    }

    /** A page 60 pt high inside 36 pt margins, for three exact 20 pt rows and {@code extra} points more. */
    private static Section exactRows(double extra, ParagraphBorder border, Block... after) {
        List<TableRow> rows = List.of("R1", "R2", "R3").stream().map(text -> new TableRow(new TableCell(text)).withHeight(Length.fromPoints(20))
                .withHeightRule(TableRowHeightRule.EXACTLY)).toList();
        List<Block> blocks = new ArrayList<>();
        blocks.add(new TableBlock(rows).withBorder(border));
        blocks.addAll(List.of(after));
        return new Section(blocks).withPageSize(new PageSize(Length.fromPoints(300), Length.fromPoints(72 + 60 + extra))).withMargins(new PageMargins(Length.fromPoints(36)));
    }

    @Test
    void bottomBorderCountsWhenARowFits() {
        // The rows fill 60 pt and leave 0.3 pt: a 0.625 pt bottom border no longer fits, a 0.25 pt one does (as in Word).
        PdfPages thick = pages(document(exactRows(0.3, new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(0.625), null), new Paragraph(new TextRun("END")))));
        assertTrue(thick.pageOf().get("R2") == 1 && thick.pageOf().get("R3") == 2, "The bottom border counts when a row fits (R3 on page " + thick.pageOf().get("R3") + ").");
        PdfPages thin = pages(document(exactRows(0.3, new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(0.25), null), new Paragraph(new TextRun("END")))));
        assertEquals(1, thin.pageOf().get("R3"), "A thinner bottom border fits.");
    }

    /** The distance between the baselines of the second and third row (the first has no border above it). */
    private static double rowPitch(Function<String, TableRow> row, ParagraphBorder tableBorder, DocumentDefaults defaults) {
        PortableDocument document = document(new Section(new TableBlock(List.of(row.apply("ROWA"), row.apply("ROWB"), row.apply("ROWC"))).withBorder(tableBorder)));
        Map<String, Double> lines = baselines(defaults == null ? document : document.withDefaults(defaults));
        return lines.get("ROWB") - lines.get("ROWC");
    }

    private static ParagraphBorders bottom() {
        return new ParagraphBorders().withBottom(new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(0.625), null));
    }

    @Test
    void cellBorderStaysInsideAMinimumRow() {
        // Word: no grid, every cell with only its own 0.625 pt bottom border, rows of at least 34.5 pt with 1.2 pt of
        // padding above and below: 36.9 pt, the border is drawn inside the row.
        Function<String, TableRow> row = text -> new TableRow(new TableCell(text).withPaddingVertical(Length.fromPoints(1.2)).withPaddingHorizontal(Length.fromPoints(5.4))
                .withBorders(bottom())).withHeight(Length.fromPoints(34.5)).withHeightRule(TableRowHeightRule.AT_LEAST);
        near(36.9, rowPitch(row, ParagraphBorder.NONE, null), "A cell's own border stays inside a minimum row.");
        near(37.4, rowPitch(row, new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(0.5), null), null), "The table's grid above the row comes on top.");
    }

    @Test
    void cellBorderStaysInsideAnAutomaticRow() {
        // Word: no grid, rows without a height, cells with their own 0.625 pt bottom border, 1.2 pt of padding and an
        // Arial 9 pt line: the border is drawn inside the row.
        DocumentDefaults arial = DocumentDefaults.DEFAULT.withFontFamily("Arial").withFontSize(Length.fromPoints(9));
        Function<ParagraphBorders, Function<String, TableRow>> row = borders -> text -> new TableRow(new TableCell(text).withPaddingVertical(Length.fromPoints(1.2))
                .withPaddingHorizontal(Length.fromPoints(5.4)).withBorders(borders));
        near(rowPitch(row.apply(null), ParagraphBorder.NONE, arial), rowPitch(row.apply(bottom()), ParagraphBorder.NONE, arial), "A cell's own border stays inside an automatic row.");
    }

    private static Paragraph address() {
        ParagraphStyle style = ParagraphStyle.DEFAULT.withFontFamily("Arial").withLineSpacing(LineSpacing.exactly(Length.fromPoints(21)));
        return new Paragraph(List.<Inline>of(new TextRun("LINEA\n").withFontSize(Length.fromPoints(6)), new TextRun("LINEB\nLINEC").withFontSize(Length.fromPoints(10)))).withStyle(style);
    }

    @Test
    void exactLinesShareTheirBaseline() {
        // Word: exactly 21 pt, lines of 6 pt and 10 pt Arial: the baselines are 21 pt apart and 16.8 pt below the top of
        // each line, whatever the size.
        PageMargins margins = new PageMargins(Length.fromPoints(50));
        Map<String, Double> page = baselines(document(new Section(address()).withMargins(margins)));
        double top = PageSize.A4.height().points() - 50;
        near(16.8, top - page.get("LINEA"), "The 6 pt line's baseline lies 16.8 pt below the top.");
        near(21, page.get("LINEA") - page.get("LINEB"), "The baselines are 21 pt apart.");
        near(21, page.get("LINEB") - page.get("LINEC"), "The baselines are 21 pt apart.");
        Map<String, Double> cell = baselines(document(new Section(new TableBlock(List.of(new TableRow(new TableCell(address()))))).withMargins(margins)));
        near(21, cell.get("LINEA") - cell.get("LINEB"), "In a cell as well.");
    }

    @Test
    void pageCarriesOnlyItsOwnImages() {
        PortableDocument document = document(new Section(List.<Block>of(new ImageBlock(TestImages.rgbPng(1, 1, 10, 0, 0), ImageMediaType.PNG), new PageBreak(),
                new ImageBlock(TestImages.rgbPng(1, 1, 200, 0, 0), ImageMediaType.PNG), new PageBreak(), new Paragraph(new TextRun("none")))));
        String pdf = new String(Packages.write(document, DocumentFormat.PDF), StandardCharsets.ISO_8859_1);
        Matcher pages = Pattern.compile("/Type /Page /Parent.*?/MediaBox", Pattern.DOTALL).matcher(pdf);
        List<Integer> images = new ArrayList<>();
        while (pages.find()) {
            Matcher names = Pattern.compile("/Im\\d+").matcher(pages.group());
            int count = 0;
            while (names.find()) {
                count++;
            }
            images.add(count);
        }
        assertEquals(List.of(1, 1, 0), images, "Each page names only the images it draws.");
    }

    private static Map<String, Double> atLeastLines(LineSpacing spacing, boolean inCell) {
        Paragraph paragraph = new Paragraph(new TextRun("LINEA\nLINEB").withBold(true)).withStyle(ParagraphStyle.DEFAULT.withLineSpacing(spacing).withSpaceBefore(Length.ZERO));
        Block block = inCell ? new TableBlock(List.of(new TableRow(new TableCell(paragraph)))) : paragraph;
        return baselines(document(new Section(block).withMargins(new PageMargins(Length.fromPoints(50)))));
    }

    @Test
    void minimumLineHeightAddsRoomAboveTheText() {
        // Word: a line of at least 30 pt with smaller text puts the extra room above the text; the baseline sits at the
        // foot of the line, and the lines are 30 pt apart.
        for (boolean inCell : new boolean[] {false, true}) {
            Map<String, Double> plain = atLeastLines(null, inCell);
            double natural = plain.get("LINEA") - plain.get("LINEB");
            Map<String, Double> atLeast = atLeastLines(LineSpacing.atLeast(Length.fromPoints(30)), inCell);
            near(30 - natural, plain.get("LINEA") - atLeast.get("LINEA"), "In a cell " + inCell + ": the first baseline moves down by the extra room.");
            near(30, atLeast.get("LINEA") - atLeast.get("LINEB"), "In a cell " + inCell + ": the lines are 30 pt apart.");
        }
    }

    @Test
    void rowLineHeightComesFromTheRuns() {
        // Word: document Arial 10 pt, a cell paragraph without a size of its own holding one 9 pt run: the row is as high
        // as the 9 pt line plus 2.4 pt of padding, not as the 10 pt mark.
        DocumentDefaults arial = DocumentDefaults.DEFAULT.withFontFamily("Arial").withFontSize(Length.fromPoints(10));
        Function<Double, Function<String, TableRow>> row = size -> text -> new TableRow(new TableCell(new Paragraph(new TextRun(text).withFontSize(Length.fromPoints(size))))
                .withPaddingVertical(Length.fromPoints(1.2)).withPaddingHorizontal(Length.fromPoints(5.4)));
        double nine = rowPitch(row.apply(9.0), ParagraphBorder.NONE, arial) - 2.4;
        double ten = rowPitch(row.apply(10.0), ParagraphBorder.NONE, arial) - 2.4;
        near(ten * 0.9, nine, "A 9 pt line is 9/10 of a 10 pt one beside a 10 pt mark.");
    }

    private static double rightTop(double before) {
        return baselines(document(new Section(List.<Block>of(new Paragraph(new TextRun("LEFT")), new ColumnBreak(),
                new Paragraph(new TextRun("RIGHT")).withStyle(ParagraphStyle.DEFAULT.withSpaceBefore(Length.fromPoints(before))))).withTextColumns(2))).get("RIGHT");
    }

    @Test
    void spaceBeforeStaysAfterAColumnBreak() {
        // Word keeps the space before after a hard break, also a column break; only the flow drops it.
        near(6, rightTop(0) - rightTop(6), "The space before stays after a column break.");
    }

    @Test
    void auditFindings() {
        // DOCX: only the inner lines cleared is not a table without borders.
        byte[] pkg = Packages.write(document(new Section(table("A"))), DocumentFormat.DOCX);
        XDocument body = XDocument.parse(Packages.readText(pkg, "word/document.xml"), true);
        single(body.root().descendants(W.name("tblBorders"))).replaceNodes(new XElement(W.name("insideH"), new XAttribute(W.name("val"), "nil")),
                new XElement(W.name("insideV"), new XAttribute(W.name("val"), "nil")));
        pkg = Packages.replacePart(pkg, "word/document.xml", body.toString());
        TableBlock innerOnly = (TableBlock) Packages.read(pkg, DocumentFormat.DOCX).sections().get(0).blocks().get(0);
        assertNotEquals(ParagraphBorder.NONE, innerOnly.border(), "DOCX: inner lines cleared alone keep the outer border.");

        // DOCX: a table of contents is written as paragraphs, so a body ending with one needs no closing paragraph.
        List<Block> toc = Packages.read(Packages.write(document(new Section(List.<Block>of(new Heading(HeadingLevel.LEVEL1, new TextRun("T")), new TableOfContents()))),
                DocumentFormat.DOCX), DocumentFormat.DOCX).sections().get(0).blocks();
        assertFalse(toc.get(toc.size() - 1) instanceof Paragraph last && last.inlines().isEmpty(), "DOCX: no empty paragraph after a closing index.");

        // ODT: repeated rows at the end of a table; only the last one takes the border below off.
        byte[] odt = Packages.write(document(new Section(new TableBlock(List.of(new TableRow(new TableCell("R")).withHeight(Length.fromPoints(15))
                .withHeightRule(TableRowHeightRule.AT_LEAST))))), DocumentFormat.ODT);
        XDocument content = XDocument.parse(Packages.readText(odt, "content.xml"), true);
        single(content.root().descendants(TABLE.name("table-row"))).setAttributeValue(TABLE.name("number-rows-repeated"), "3");
        odt = Packages.replacePart(odt, "content.xml", content.toString());
        List<Double> heights = ((TableBlock) Packages.read(odt, DocumentFormat.ODT).sections().get(0).blocks().get(0)).rows().stream()
                .map(row -> row.height() == null ? null : row.height().points()).toList();
        assertEquals(List.of(15.5, 15.5, 15.0), heights, "ODT: only the last repeated row loses the border below.");
    }

    @Test
    void otherColumnsGiveEqualShares() {
        // Word takes the room for a widened column in equal parts from every other column, whatever its width.
        double[] even = TableLayout.widenToMinimums(new double[] {40, 100, 200, 60}, new double[] {50, 0, 0, 0});
        assertTrue(Math.abs(even[1] - (100 - (10 / 3.0))) < 1e-9 && Math.abs(even[2] - (200 - (10 / 3.0))) < 1e-9 && even[0] == 50, java.util.Arrays.toString(even));
        // A column that reaches its own minimum stops giving, the others give the rest.
        double[] capped = TableLayout.widenToMinimums(new double[] {40, 100, 200, 61}, new double[] {70, 99, 0, 60});
        assertArrayEquals(new double[] {70, 99, 172, 60}, capped);
        assertEquals(401, java.util.Arrays.stream(capped).sum(), 1e-9, "The table keeps its width.");
    }

    @Test
    void tableAtTheEndGetsAClosingParagraph() {
        // DOCX: a body that ends with a table gets an empty paragraph one twip high, which reads back as nothing.
        Section section = new Section(table("A"));
        List<XElement> elements = body(document(section)).root().element(W.name("body")).elements();
        XElement closing = elements.get(elements.size() - 2);
        XElement pPr = closing.element(W.name("pPr"));
        XElement spacing = pPr == null ? null : pPr.element(W.name("spacing"));
        assertTrue(closing.name().equals(W.name("p")) && elements.get(elements.size() - 3).name().equals(W.name("tbl"))
                && "1".equals(attribute(spacing, W.name("line"))) && "exact".equals(attribute(spacing, W.name("lineRule"))),
                "DOCX: a closing paragraph without height follows the table at the end of the body.");
        List<Block> read = Packages.read(Packages.write(document(section), DocumentFormat.DOCX), DocumentFormat.DOCX).sections().get(0).blocks();
        assertTrue(read.size() == 1 && read.get(0) instanceof TableBlock, "DOCX: the closing paragraph is not read as a block.");

        List<XElement> afterParagraph = body(document(new Section(List.<Block>of(table("A"), new Paragraph(new TextRun("P")))))).root().element(W.name("body")).elements();
        assertFalse(afterParagraph.get(afterParagraph.size() - 2).elements(W.name("r")).isEmpty(), "DOCX: a body ending with a paragraph gets none.");

        // PDF: a table that fills the page to its end leaves the closing paragraph on a new page, as Word does.
        assertEquals(2, pages(document(exactRows(0, ParagraphBorder.NONE))).pages(), "PDF: the closing paragraph after a full page starts a page.");
        assertEquals(1, pages(document(exactRows(0.1, ParagraphBorder.NONE))).pages(), "PDF: with room left it stays on the page.");
    }
}
