package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.AlphabeticalIndex;
import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentDefaults;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Field;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.HorizontalAnchor;
import com.maganati.reglet.HorizontalFloatAlignment;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ImageWrap;
import com.maganati.reglet.IndexEntry;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageCountField;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableOfFigures;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.internal.TableLayout;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Ports of MigraDocParityChecks (M1–M5) and FigureIndexChecks. */
class MigraDocAndIndexTest {
    // --- MigraDocParityChecks ------------------------------------------------------------------------------------

    private record Piece(double size, double x, double y, String text) {}

    private static List<Piece> pieces(PortableDocument document) {
        Matcher matcher = Pattern.compile("/F\\d+ ([\\d.]+) Tf\\s*(-?[\\d.]+) (-?[\\d.]+) Td\\s*\\(([^)]*)\\) Tj")
                .matcher(PdfStreams.decompressPages(Packages.write(document, DocumentFormat.PDF)).get(0));
        List<Piece> pieces = new ArrayList<>();
        while (matcher.find()) {
            pieces.add(new Piece(Double.parseDouble(matcher.group(1)), Double.parseDouble(matcher.group(2)), Double.parseDouble(matcher.group(3)), matcher.group(4)));
        }
        return pieces;
    }

    private static Piece piece(List<Piece> pieces, String text) {
        List<Piece> matching = pieces.stream().filter(piece -> piece.text().equals(text)).toList();
        assertEquals(1, matching.size(), text + " in " + pieces);
        return matching.get(0);
    }

    private static PortableDocument document(DocumentDefaults defaults, Section section) {
        return new PortableDocument(new DocumentMetadata(), section).withDefaults(defaults);
    }

    private static DocumentDefaults size(double points) {
        return DocumentDefaults.DEFAULT.withFontSize(Length.fromPoints(points));
    }

    @Test
    void pageFieldsTakeTheParagraphFont() {
        ParagraphStyle style = new ParagraphStyle().withAlignment(TextAlignment.RIGHT).withFontSize(Length.fromPoints(10));
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell(List.of(new Paragraph(new TextRun("Left")))),
                new TableCell(List.of(new Paragraph(List.of(new PageNumberField(), new TextRun(" von "), new PageCountField())).withStyle(style))))));
        List<Piece> pieces = pieces(document(size(1), new Section(new Paragraph(new TextRun("Body"))).withPageSize(PageSize.A4).withHeader(new HeaderFooter(List.<Block>of(table)))));
        int von = -1;
        for (int index = 0; index < pieces.size(); index++) {
            if (pieces.get(index).text().equals("von")) {
                von = index;
            }
        }
        assertTrue(von > 1, "the header line is drawn: " + pieces);
        Piece number = pieces.get(von - 2);
        Piece count = pieces.get(von + 2);
        assertTrue(number.text().equals("1") && count.text().equals("1") && number.size() == 10 && count.size() == 10, number + " " + count);
        // Helvetica: "1" is 5.56 pt wide at 10 pt, the space 2.78 pt.
        assertEquals(number.x() + 5.56 + 2.78, pieces.get(von).x(), 0.05, "' von ' follows the page number without overlap");
        // A4 523.28 pt of content, the right cell padding 5.4 pt.
        assertEquals(72 + 451.28 - 5.4, count.x() + 5.56, 0.05, "the count ends at the right edge of the cell");
    }

    private static double pitch(double documentSize) {
        ParagraphStyle nine = new ParagraphStyle().withFontSize(Length.fromPoints(9));
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell(List.of(new Paragraph(new TextRun("A")).withStyle(nine)))),
                new TableRow(new TableCell(List.of(new Paragraph(new TextRun("B")).withStyle(nine))))));
        List<Piece> pieces = pieces(document(size(documentSize), new Section(table)));
        return piece(pieces, "A").y() - piece(pieces, "B").y();
    }

    @Test
    void cellLineHeightComesFromTheParagraph() {
        double pitch = pitch(9);
        assertEquals(pitch, pitch(10), 0.01);
        assertEquals(pitch, pitch(1), 0.01);
    }

    private static double gap(List<Inline> spacer, Double styleSize, double documentSize) {
        ParagraphStyle tight = new ParagraphStyle().withSpaceAfter(Length.ZERO);
        List<Piece> pieces = pieces(document(size(documentSize), new Section(List.<Block>of(new Paragraph(new TextRun("x")).withStyle(tight),
                new Paragraph(spacer).withStyle(tight.withFontSize(styleSize == null ? null : Length.fromPoints(styleSize))), new Paragraph(new TextRun("y"))))));
        return piece(pieces, "x").y() - piece(pieces, "y").y();
    }

    @Test
    void emptyParagraphTakesItsRunsSize() {
        List<Inline> noBreak = List.of(new TextRun(" ").withFontSize(Length.fromPoints(20)));
        double reference = gap(noBreak, null, 11);
        assertEquals(gap(List.of(), null, 11), gap(List.of(new TextRun("").withFontSize(Length.fromPoints(20))), null, 11), 0.01,
                "an empty 20 pt run leaves the paragraph at its mark's size");
        assertEquals(reference, gap(List.of(), 20.0, 11), 0.01, "a 20 pt paragraph mark gives a 20 pt line");
        assertEquals(gap(noBreak, null, 1), gap(List.of(), 20.0, 1), 0.01, "an empty paragraph takes its style's size, not the document's");
    }

    private static ImageBlock logo(boolean takesLine) {
        return new ImageBlock(TestImages.rgbPng(4, 4, 0, 0, 255), ImageMediaType.PNG).withWidth(Length.fromPoints(60)).withHeight(Length.fromPoints(30))
                .withWrap(ImageWrap.IN_FRONT).withHorizontalRelativeTo(HorizontalAnchor.MARGIN).withHorizontalAlignment(HorizontalFloatAlignment.RIGHT).withTakesAnchorLine(takesLine);
    }

    private static double headerBaseline(Block... header) {
        List<Block> blocks = new ArrayList<>(List.of(header));
        blocks.add(new Paragraph(new TextRun("HEADERTEXT")));
        return piece(pieces(document(DocumentDefaults.DEFAULT, new Section(new Paragraph(new TextRun("Body"))).withHeader(new HeaderFooter(blocks)))), "HEADERTEXT").y();
    }

    @Test
    void floatingImageWithoutAnchorLine() throws IOException {
        double plain = headerBaseline();
        assertEquals(plain, headerBaseline(logo(false)), 0.01, "without its anchor line the logo leaves the header text where it was");
        assertTrue(headerBaseline(logo(true)) < plain - 5, "with its anchor line the header text moves down a line");
        PortableDocument document = document(DocumentDefaults.DEFAULT, new Section(List.<Block>of(logo(false), new Paragraph(new TextRun("Text")))));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            WriteResult result = DocumentWriter.write(document, new ByteArrayOutputStream(), format);
            assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("without an anchor line")), format + ": " + result.warnings());
        }
    }

    @Test
    void cellPaddingPerAxisAndTableIndent() {
        Length padding = Length.fromMillimeters(1.2);
        java.util.function.Supplier<TableBlock> table = () -> new TableBlock(List.of(new TableRow(new TableCell(List.of(new Paragraph(new TextRun("FIRST")))),
                new TableCell(List.of(new Paragraph(new TextRun("SECOND")))))))
                .withCellPaddingHorizontal(padding).withCellPaddingVertical(Length.ZERO).withLeftIndent(Length.fromPoints(-padding.points()));
        Paragraph top = new Paragraph(new TextRun("TOP")).withStyle(new ParagraphStyle().withSpaceAfter(Length.ZERO));
        List<Piece> pieces = pieces(document(DocumentDefaults.DEFAULT, new Section(List.<Block>of(top, table.get()))));
        assertEquals(72, piece(pieces, "FIRST").x(), 0.01, "the first column's text stands at the margin");
        List<Piece> plain = pieces(document(DocumentDefaults.DEFAULT, new Section(List.<Block>of(top,
                new TableBlock(List.of(new TableRow(new TableCell(List.of(new Paragraph(new TextRun("FIRST"))))))).withCellPadding(padding)))));
        double gap = piece(pieces, "TOP").y() - piece(pieces, "FIRST").y();
        double paddedGap = piece(plain, "TOP").y() - piece(plain, "FIRST").y();
        assertEquals(padding.points(), paddedGap - gap, 0.01, "no vertical padding above the text, where a uniform padding adds it");
        TableCell cell = new TableCell(List.of(new Paragraph(new TextRun("C")))).withPaddingHorizontal(Length.fromPoints(2)).withPaddingVertical(Length.fromPoints(1));
        assertEquals(new TableLayout.Padding(Length.fromPoints(2), Length.fromPoints(1)), TableLayout.cellPadding(table.get(), cell));
        assertEquals(new TableLayout.Padding(Length.fromPoints(3), Length.fromPoints(3)), TableLayout.cellPadding(table.get(), new TableCell(List.<Block>of()).withPadding(Length.fromPoints(3))));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            PortableDocument read = Packages.read(Packages.write(document(DocumentDefaults.DEFAULT, new Section(table.get())), format), format);
            TableBlock readTable = (TableBlock) read.sections().get(0).blocks().stream().filter(TableBlock.class::isInstance).findFirst().orElseThrow();
            assertTrue(readTable.cellPadding() == null && near(readTable.cellPaddingHorizontal(), padding.points()) && near(readTable.cellPaddingVertical(), 0),
                    format + ": " + readTable.cellPadding() + ", " + readTable.cellPaddingHorizontal() + ", " + readTable.cellPaddingVertical());
            assertTrue(near(readTable.leftIndent(), -padding.points()), format + ": the table indent survives (" + readTable.leftIndent() + ")");
        }
    }

    private static boolean near(Length value, double points) {
        return value != null && Math.abs(value.points() - points) < 0.05;
    }

    // --- FigureIndexChecks ---------------------------------------------------------------------------------------

    private static Paragraph caption(String label, int number, String text) {
        return new Paragraph(List.of(new TextRun(label + " "), new Field("SEQ " + label + " \\* ARABIC", String.valueOf(number)), new TextRun(": " + text)));
    }

    private static Paragraph mark(String text, IndexEntry entry) {
        return new Paragraph(List.of(new TextRun(text), entry));
    }

    private static PortableDocument indexDocument() {
        return new PortableDocument(new DocumentMetadata(), new Section(List.of(new TableOfFigures().withTitle("Figures"), new AlphabeticalIndex().withTitle("Index"), new PageBreak(),
                caption("Figure", 1, "First picture"), mark("Apples grow.", new IndexEntry("Apple")), mark("Pears too.", new IndexEntry("Fruit", "Pear")), new PageBreak(),
                caption("Figure", 2, "Second picture"), caption("Table", 1, "A table"), mark("Apples again.", new IndexEntry("Apple")),
                mark("Oranges.", new IndexEntry("Ångström \"quoted\": text")))));
    }

    @Test
    void rejectsInvalidIndexValues() {
        assertThrows(IllegalArgumentException.class, () -> new TableOfFigures().withLabel(""));
        assertThrows(IllegalArgumentException.class, () -> new TableOfFigures().withLabel("Fig\"ure"));
        assertThrows(IllegalArgumentException.class, () -> new IndexEntry(" "));
        assertThrows(IllegalArgumentException.class, () -> new IndexEntry("a", "b\nc"));
    }

    @Test
    void writesIndexesInDocxAndOdt() {
        String body = Packages.readText(Packages.write(indexDocument(), DocumentFormat.DOCX), "word/document.xml");
        assertTrue(body.contains("TOC \\h \\z \\c \"Figure\"") && body.contains("First picture"));
        assertTrue(!body.contains("A table</w:t>") || Xml.count(body, "A table") == 1, "a caption of another label is not listed");
        assertTrue(body.contains("INDEX \\h") && body.contains(" XE \"Apple\" ") && body.contains(" XE \"Fruit:Pear\" ") && body.contains("XE \"Ångström \\\"quoted\\\"\\: text\""));
        assertTrue(body.contains("<w:vanish") && Xml.count(body, ">Apple<") <= 1);
        String content = Packages.readText(Packages.write(indexDocument(), DocumentFormat.ODT), "content.xml");
        assertTrue(content.contains("<text:illustration-index ") && content.contains("text:caption-sequence-name=\"Figure\"") && content.contains("<text:alphabetical-index "));
        assertTrue(content.contains("<text:alphabetical-index-mark text:string-value=\"Apple\"") && content.contains("text:string-value=\"Pear\" text:key1=\"Fruit\"")
                && content.contains("First picture"));
        String tables = Packages.readText(Packages.write(new PortableDocument(new DocumentMetadata(), new Section(List.of(new TableOfFigures().withLabel("Table"),
                caption("Table", 1, "A table")))), DocumentFormat.ODT), "content.xml");
        assertTrue(tables.contains("<text:table-index ") && tables.contains("<text:table-index-source "), "the label Table gives a table index");
    }

    @Test
    void rendersIndexesInPdf() throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(indexDocument(), buffer, DocumentFormat.PDF);
        List<String> pages = DocumentReader.readPdfPages(new ByteArrayInputStream(buffer.toByteArray()));
        assertEquals(3, pages.size());
        String first = pages.get(0);
        assertTrue(first.contains("Figure 1: First picture") && first.contains("Figure 2: Second picture") && !first.contains("A table"), first);
        List<String> raw = List.of(first.split("\n"));
        assertTrue(raw.stream().anyMatch(line -> line.contains("First picture") && line.stripTrailing().endsWith("2")), "the first caption shows page 2");
        assertTrue(raw.stream().anyMatch(line -> line.contains("Second picture") && line.stripTrailing().endsWith("3")), "the second caption shows page 3");
        assertFalse(result.hasWarnings(), result.warnings().toString());
        List<String> lines = raw.stream().map(String::strip).toList();
        assertTrue(lines.contains("Apple, 2, 3"), "an entry on two pages lists both pages: " + lines);
        assertTrue(lines.contains("Fruit") && lines.contains("Pear, 2"), "a sub entry stands below its main entry");
        assertTrue(lines.indexOf("A") < lines.indexOf("Apple, 2, 3") && lines.indexOf("Apple, 2, 3") < lines.indexOf("F"), "the entries are grouped by letter");
        int angstrom = -1;
        for (int index = 0; index < lines.size(); index++) {
            if (lines.get(index).startsWith("Ångström")) {
                angstrom = index;
                break;
            }
        }
        assertTrue(lines.indexOf("A") < angstrom, "an accented entry sorts with its base letter");
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            assertFalse(Packages.read(Packages.write(indexDocument(), format), format).sections().isEmpty());
        }
    }
}
