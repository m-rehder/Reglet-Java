package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.CharacterStyle;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentSearch;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.ListNumberFormat;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphBorders;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableCellVerticalAlignment;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TableRowHeightRule;
import com.maganati.reglet.TextMatch;
import com.maganati.reglet.TextQuery;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Ports of TableFormattingChecks (Y01–Y04) and SearchChecks (AH). */
class TableFormattingAndSearchTest {
    // --- TableFormattingChecks -----------------------------------------------------------------------------------

    private static PortableDocument decorated() {
        TableBlock table = new TableBlock(List.of(
                new TableRow(new TableCell("Header A").withColumnSpan(2), new TableCell("Header B")).withHeader(true),
                new TableRow(new TableCell("Value").withVerticalAlignment(TableCellVerticalAlignment.CENTER).withBackground(Color.fromHex("EEEEEE")).withPadding(Length.fromPoints(4))
                        .withBorders(ParagraphBorders.all(new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(0.5), Color.fromHex("FF0000")))),
                        new TableCell("x").withRowSpan(2), new TableCell("y")).withHeight(Length.fromPoints(30)).withHeightRule(TableRowHeightRule.AT_LEAST),
                new TableRow(new TableCell("a"), new TableCell("b"))))
                .withBorder(new ParagraphBorder(BorderStyle.DOUBLE, Length.fromPoints(1), Color.fromHex("0000FF"))).withCellPadding(Length.fromPoints(4)).withWidthPercent(80.0);
        return new PortableDocument(new DocumentMetadata(), new Section(table));
    }

    private static List<String> warnings(PortableDocument document, DocumentFormat format, ByteArrayOutputStream buffer) throws IOException {
        return DocumentWriter.write(document, buffer, format).warnings().stream().map(warning -> warning.message()).toList();
    }

    @Test
    void writesTableFeatures() throws IOException {
        String body = Packages.readText(Packages.write(decorated(), DocumentFormat.DOCX), "word/document.xml");
        for (String expected : List.of("w:tblW w:w=\"4000\" w:type=\"pct\"", "<w:tblBorders>", "w:top w:val=\"double\"", "<w:tblCellMar>", "w:trHeight w:val=\"600\" w:hRule=\"atLeast\"",
                "w:gridSpan w:val=\"2\"", "w:vAlign w:val=\"center\"", "w:fill=\"EEEEEE\"", "<w:tcBorders>", "w:color=\"FF0000\"", "<w:tcMar>", "<w:vMerge w:val=\"restart\"")) {
            assertTrue(body.contains(expected), "DOCX: " + expected);
        }
        ByteArrayOutputStream odt = new ByteArrayOutputStream();
        List<String> odtWarnings = warnings(decorated(), DocumentFormat.ODT, odt);
        assertTrue(odtWarnings.stream().noneMatch(warning -> warning.contains("row spanning") || warning.contains("column spanning") || warning.contains("table width")), odtWarnings.toString());
        String content = Packages.readText(odt.toByteArray(), "content.xml");
        for (String expected : List.of("table:number-columns-spanned=\"2\"", "<table:covered-table-cell", "table:number-rows-spanned=\"2\"", "fo:background-color=\"#EEEEEE\"",
                "fo:border-top=\"", "style:rel-width=\"80%\"", "style:min-row-height=\"39pt\"", "style:vertical-align=\"middle\"")) {
            assertTrue(content.contains(expected), "ODT: " + expected);
        }
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        List<String> pdfWarnings = warnings(decorated(), DocumentFormat.PDF, pdf);
        assertTrue(pdfWarnings.stream().noneMatch(warning -> warning.contains("row spanning") || warning.contains("column spanning") || warning.contains("cell background")));
        String drawn = PdfStreams.decompress(pdf.toByteArray());
        assertTrue(drawn.contains("0.933 0.933 0.933 rg") && drawn.contains("(Header") && drawn.contains("(Value)"));
    }

    private record Piece(double x, double y, String text) {}

    private static List<Piece> pieces(PortableDocument document) {
        Matcher matcher = Pattern.compile("([0-9.]+) ([0-9.]+) Td\n\\(([^)]*)\\) Tj").matcher(PdfStreams.decompress(Packages.write(document, DocumentFormat.PDF)));
        List<Piece> pieces = new ArrayList<>();
        while (matcher.find()) {
            if (!matcher.group(3).isBlank()) {
                pieces.add(new Piece(Double.parseDouble(matcher.group(1)), Double.parseDouble(matcher.group(2)), matcher.group(3)));
            }
        }
        return pieces;
    }

    private record Line(double start, int words) {}

    private static List<Line> cellLines(Paragraph paragraph) {
        Map<Double, List<Piece>> byLine = new LinkedHashMap<>();
        for (Piece piece : pieces(new PortableDocument(new DocumentMetadata(), new Section(new TableBlock(List.of(new TableRow(new TableCell(paragraph)))))))) {
            byLine.computeIfAbsent(piece.y(), ignored -> new ArrayList<>()).add(piece);
        }
        return byLine.values().stream().map(line -> new Line(line.stream().mapToDouble(Piece::x).min().orElseThrow(), line.size())).toList();
    }

    @Test
    void appliesParagraphIndentsInCells() {
        double plain = cellLines(new Paragraph(new TextRun("Plain"))).get(0).start();
        double indented = cellLines(new Paragraph(new TextRun("Left")).withStyle(new ParagraphStyle().withLeftIndent(Length.fromPoints(36)))).get(0).start();
        assertEquals(36, indented - plain, 0.01);
        List<Line> lines = cellLines(new Paragraph(new TextRun(String.join(" ", Collections.nCopies(60, "Wort")))).withStyle(new ParagraphStyle().withFirstLineIndent(Length.fromPoints(72))));
        assertTrue(lines.size() > 2 && Math.abs(lines.get(0).start() - plain - 72) < 0.01 && Math.abs(lines.get(1).start() - plain) < 0.01, lines.toString());
        assertTrue(lines.get(0).words() < lines.get(1).words(), "the indented first line wraps earlier");
    }

    private static List<Piece> cellPieces(Block content) {
        return pieces(Lists.document(new TableBlock(List.of(new TableRow(new TableCell(content))))));
    }

    @Test
    void hangsListMarkersInCells() {
        double left = cellPieces(new Paragraph(new TextRun("Plain"))).get(0).x();
        ListBlock nested = Lists.list(ListKind.NUMBER, List.of(new ListItem(new Paragraph(new TextRun("Inner")))), ListNumberFormat.DECIMAL, 1, null, false, 2);
        ListBlock list = Lists.list(ListKind.NUMBER, List.of(new ListItem(List.of(new Paragraph(new TextRun(String.join(" ", Collections.nCopies(40, "Wort")))), nested))));
        List<Piece> pieces = cellPieces(list);
        Piece marker = pieces.stream().filter(piece -> piece.text().equals("1.")).findFirst().orElseThrow();
        Piece firstWord = pieces.stream().filter(piece -> piece.text().startsWith("Wort")).findFirst().orElseThrow();
        double secondLine = pieces.stream().filter(piece -> piece.y() < firstWord.y() - 1 && piece.text().startsWith("Wort")).mapToDouble(Piece::x).min().orElseThrow();
        Piece inner = pieces.stream().filter(piece -> piece.text().equals("Inner")).findFirst().orElseThrow();
        Piece innerMarker = pieces.stream().filter(piece -> piece.text().equals("1.")).reduce((first, second) -> second).orElseThrow();
        assertEquals(18, marker.x() - left, 0.01, "the marker hangs at 18 pt");
        assertEquals(36, firstWord.x() - left, 0.01, "the text starts at 36 pt");
        assertEquals(36, secondLine - left, 0.01, "a wrapped line aligns with the text");
        assertEquals(54, innerMarker.x() - left, 0.01);
        assertEquals(72, inner.x() - left, 0.01);
        List<Piece> deep = cellPieces(Lists.list(ListKind.NUMBER, List.of(new ListItem(new Paragraph(new TextRun("Deep")))), ListNumberFormat.DECIMAL, 1, null, false, 3));
        assertEquals(90, deep.stream().filter(piece -> piece.text().equals("1.")).findFirst().orElseThrow().x() - left, 0.01);
        assertEquals(108, deep.stream().filter(piece -> piece.text().equals("Deep")).findFirst().orElseThrow().x() - left, 0.01);
    }

    @Test
    void rejectsInvalidTableValues() {
        assertThrows(IllegalArgumentException.class, () -> new TableCell("x").withColumnSpan(0));
        assertThrows(IllegalArgumentException.class, () -> new TableCell("x").withRowSpan(0));
        assertThrows(IllegalArgumentException.class, () -> new TableCell("x").withPadding(Length.fromPoints(-1)));
        assertThrows(IllegalArgumentException.class, () -> new TableRow(new TableCell("x")).withHeight(Length.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new TableBlock(List.of()).withWidthPercent(0.0));
        assertThrows(IllegalArgumentException.class, () -> new TableBlock(List.of()).withWidthPercent(601.0));
        assertThrows(IllegalArgumentException.class, () -> new TableBlock(List.of()).withCellPadding(Length.fromPoints(-1)));
    }

    // --- SearchChecks --------------------------------------------------------------------------------------------

    private static PortableDocument invoices() {
        ListBlock list = Lists.list(ListKind.BULLET, List.of(new ListItem(new Paragraph(new TextRun("Price list without VAT")))));
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell(new Paragraph(new TextRun("Invoice"))))));
        return Lists.fix(new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(new Heading(HeadingLevel.LEVEL1, new TextRun("Invoice 2026")),
                new Paragraph(new TextRun("The invoice includes VAT.")), list, table))));
    }

    @Test
    void findsAndReplaces() {
        List<TextMatch> matches = DocumentSearch.find(invoices(), new TextQuery("Invoice"));
        assertEquals(3, matches.size());
        assertTrue(matches.get(0).sectionIndex() == 0 && matches.get(0).index() == 0 && matches.get(0).text().equals("Invoice"));
        assertInstanceOf(Paragraph.class, matches.get(1).block());
        assertInstanceOf(Paragraph.class, matches.get(2).block(), "the paragraph in the table cell");
        PortableDocument document = invoices();
        PortableDocument replaced = DocumentSearch.replace(document, new TextQuery("Invoice"), "Receipt");
        assertTrue(DocumentSearch.find(replaced, new TextQuery("Invoice")).isEmpty() && DocumentSearch.find(replaced, new TextQuery("Receipt")).size() == 3);
        assertEquals(3, DocumentSearch.find(document, new TextQuery("Invoice")).size(), "the original is unchanged");
        String written = Packages.readText(Packages.write(replaced, DocumentFormat.DOCX), "word/document.xml");
        assertTrue(written.contains("Receipt") && !written.contains("Invoice"));
    }

    @Test
    void keepsPropertiesAndFormatting() {
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell(new Paragraph(new TextRun("Invoice")))))).withCornerRadius(Length.fromPoints(6));
        TableBlock copy = (TableBlock) DocumentSearch.replace(new PortableDocument(new DocumentMetadata(), new Section(table)), new TextQuery("Invoice"), "Receipt")
                .sections().get(0).blocks().get(0);
        assertNotSame(table, copy);
        assertEquals(Length.fromPoints(6), copy.cornerRadius(), "the corner radius is kept");
        PortableDocument formatted = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.of(new TextRun("before ").withBold(true), new TextRun("after")))));
        Paragraph paragraph = (Paragraph) DocumentSearch.replace(formatted, new TextQuery("after"), "new").sections().get(0).blocks().get(0);
        assertEquals(2, paragraph.inlines().size());
        TextRun first = (TextRun) paragraph.inlines().get(0);
        TextRun second = (TextRun) paragraph.inlines().get(1);
        assertTrue(first.text().equals("before ") && Boolean.TRUE.equals(first.bold()) && second.text().equals("new") && !Boolean.TRUE.equals(second.bold()));
        PortableDocument nested = Lists.fix(new PortableDocument(new DocumentMetadata(), new Section(Lists.list(ListKind.NUMBER,
                List.of(new ListItem(new Paragraph(List.of(new TextRun("a "), new TextRun("b")))))))));
        assertEquals(1, DocumentSearch.find(nested, new TextQuery("b")).size(), "the text in the list item is found");
    }

    @Test
    void keepsCharacterStyleWhenSplittingRuns() {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("before old after").withCharacterStyleName("Emphasis"))))
                .withCharacterStyles(List.of(new CharacterStyle("Emphasis").withItalic(true)));
        PortableDocument replaced = DocumentSearch.replace(document, new TextQuery("old"), "new");
        List<TextRun> runs = ((Paragraph) replaced.sections().get(0).blocks().get(0)).inlines().stream().filter(TextRun.class::isInstance).map(TextRun.class::cast).toList();
        assertTrue(runs.size() == 3 && runs.stream().allMatch(run -> "Emphasis".equals(run.characterStyleName())));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            List<TextRun> read = ((Paragraph) Packages.read(Packages.write(replaced, format), format).sections().get(0).blocks().get(0)).inlines().stream()
                    .filter(TextRun.class::isInstance).map(TextRun.class::cast).toList();
            assertTrue(!read.isEmpty() && read.stream().allMatch(run -> "Emphasis".equals(run.characterStyleName())), format.toString());
        }
    }

    @Test
    void honoursQueryOptions() {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("Invoice invoices INVOICE"))));
        assertEquals(3, DocumentSearch.find(document, new TextQuery("invoice")).size());
        assertEquals(1, DocumentSearch.find(document, new TextQuery("invoice").withMatchCase(true)).size());
        assertEquals(2, DocumentSearch.find(document, new TextQuery("invoice").withWholeWord(true)).size());
        assertEquals(3, DocumentSearch.find(document, new TextQuery("Invoic(e)?").withRegex(true)).size());
    }

    /** The C# check uses (a+)+$; JDK 25 cuts that classic pattern short, so a pattern that still backtracks for seconds stands in. */
    @Test
    void limitsRegexTime() {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("a".repeat(40) + "!"))));
        TextQuery query = new TextQuery("(.*a){12}x").withRegex(true);
        long start = System.nanoTime();
        assertThrows(DocumentValidationException.class, () -> DocumentSearch.find(document, query));
        assertThrows(DocumentValidationException.class, () -> DocumentSearch.replace(document, query, "x"));
        assertTrue(System.nanoTime() - start < 20_000_000_000L, "the time limit is enforced");
    }

    @Test
    void honoursCancellation() {
        for (Runnable search : List.<Runnable>of(() -> DocumentSearch.find(invoices(), new TextQuery("Invoice")),
                () -> DocumentSearch.replace(invoices(), new TextQuery("Invoice").withRegex(true), "x"))) {
            Thread.currentThread().interrupt();
            try {
                assertThrows(CancellationException.class, search::run);
            } finally {
                Thread.interrupted();
            }
        }
    }

}
