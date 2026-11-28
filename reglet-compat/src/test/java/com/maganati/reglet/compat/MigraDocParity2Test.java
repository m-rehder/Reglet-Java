package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Inline;
import com.maganati.reglet.InlineImage;
import com.maganati.reglet.Length;
import com.maganati.reglet.LineSpacing;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageOrientation;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Port of MigraDocParity2Checks: layout details measured in Word and MigraDoc. */
class MigraDocParity2Test {
    private static final Pattern PIECE = Pattern.compile("/F\\d+ ([\\d.]+) Tf\\s*(-?[\\d.]+) (-?[\\d.]+) Td\\s*\\(([^)]*)\\) Tj");

    private record Piece(double size, double x, double y, String text) {}

    private static List<List<Piece>> pages(PortableDocument document) {
        return PdfStreams.decompressPages(Packages.write(document, DocumentFormat.PDF)).stream().map(page -> PIECE.matcher(page).results()
                .map(match -> new Piece(Double.parseDouble(match.group(1)), Double.parseDouble(match.group(2)), Double.parseDouble(match.group(3)), match.group(4))).toList()).toList();
    }

    private static PortableDocument document(Section section) {
        return new PortableDocument(new DocumentMetadata(), section);
    }

    private static int pageOf(List<List<Piece>> pages, String text) {
        return IntStream.range(0, pages.size()).filter(index -> pages.get(index).stream().anyMatch(piece -> piece.text().equals(text))).findFirst().orElse(-1);
    }

    private static Piece single(List<Piece> page, String text) {
        List<Piece> found = page.stream().filter(piece -> piece.text().equals(text)).toList();
        assertEquals(1, found.size(), text);
        return found.get(0);
    }

    private static Paragraph paragraph(String text, ParagraphStyle style) {
        return new Paragraph(new TextRun(text)).withStyle(style);
    }

    private static PortableDocument sheet(int fillers, boolean keep) {
        List<TableRow> rows = new ArrayList<>(List.of(new TableRow(new TableCell(List.<Block>of(new Paragraph(new TextRun("HEAD"))))).withHeader(true)));
        for (int index = 0; index < fillers; index++) {
            rows.add(new TableRow(new TableCell(List.<Block>of(new Paragraph(new TextRun("row" + index))))));
        }
        rows.add(new TableRow(new TableCell(IntStream.rangeClosed(1, 5).mapToObj(line -> (Block) new Paragraph(new TextRun("L" + line))).toList())).withKeepTogether(keep));
        return document(new Section(new TableBlock(rows)));
    }

    @Test
    void rowKeptOnOnePage() {
        int fillers = IntStream.range(20, 80).filter(count -> {
            List<List<Piece>> pages = pages(sheet(count, false));
            return pageOf(pages, "L1") == 0 && pageOf(pages, "L5") == 1;
        }).findFirst().orElseThrow();
        List<List<Piece>> kept = pages(sheet(fillers, true));
        assertTrue(IntStream.rangeClosed(1, 5).allMatch(line -> pageOf(kept, "L" + line) == 1), "the kept row starts whole on the next page");
        assertTrue(single(kept.get(1), "HEAD").y() > single(kept.get(1), "L1").y(), "below the repeated header row");
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            List<TableRow> rows = ((TableBlock) Packages.read(Packages.write(sheet(3, true), format), format).sections().get(0).blocks().get(0)).rows();
            assertTrue(rows.get(rows.size() - 1).keepTogether() && !rows.get(1).keepTogether(), format.toString());
        }
    }

    private static final ParagraphStyle EXACT = ParagraphStyle.DEFAULT.withLineSpacing(LineSpacing.exactly(Length.fromPoints(12))).withSpaceBefore(Length.ZERO).withSpaceAfter(Length.ZERO);

    private static long linesOnFirstPage(int lines, int room, boolean inCell, Boolean widowControl) {
        Paragraph spacer = paragraph("top", EXACT.withLineSpacing(LineSpacing.exactly(Length.fromPoints(PageSize.A4.height().points() - 144 - room * 12 - 2))));
        Paragraph text = paragraph(IntStream.rangeClosed(1, lines).mapToObj(line -> "L" + line).collect(Collectors.joining("\n")), EXACT.withWidowControl(widowControl));
        Block block = inCell ? new TableBlock(List.of(new TableRow(new TableCell(List.<Block>of(text)).withPaddingVertical(Length.ZERO)))) : text;
        return pages(document(new Section(List.of(spacer, block)).withMargins(new PageMargins(Length.fromPoints(72))))).get(0).stream()
                .filter(piece -> piece.text().startsWith("L")).count();
    }

    @Test
    void widowControlKeepsTwoLinesOnEachPage() {
        int[][] word = {{2, 1, 0}, {3, 1, 0}, {3, 2, 0}, {4, 1, 0}, {4, 2, 2}, {4, 3, 2}, {5, 1, 0}, {5, 2, 2}, {5, 3, 3}, {5, 4, 3}};
        for (boolean inCell : new boolean[] {false, true}) {
            for (int[] item : word) {
                String label = item[0] + " lines, room for " + item[1] + ", in a cell " + inCell;
                assertEquals(item[2], linesOnFirstPage(item[0], item[1], inCell, null), label);
                assertEquals(item[1], linesOnFirstPage(item[0], item[1], inCell, false), label + ", widow control off");
            }
        }
        PortableDocument document = document(new Section(List.<Block>of(paragraph("off", ParagraphStyle.DEFAULT.withWidowControl(false)), new Paragraph(new TextRun("default")))));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            byte[] bytes = Packages.write(document, format);
            List<Block> blocks = Packages.read(bytes, format).sections().get(0).blocks();
            assertEquals(Boolean.FALSE, ((Paragraph) blocks.get(0)).style().widowControl(), format.toString());
            assertNull(((Paragraph) blocks.get(1)).style().widowControl(), format.toString());
            if (format == DocumentFormat.DOCX) {
                String body = Packages.readText(bytes, "word/document.xml");
                assertTrue(body.contains("<w:widowControl w:val=\"0\" />") && body.split("widowControl", -1).length == 2, "only the explicit off is written");
            } else {
                assertTrue(Packages.readText(bytes, "styles.xml").contains("fo:widows=\"2\"") && Packages.readText(bytes, "content.xml").contains("fo:widows=\"0\""));
            }
        }
    }

    private static int pageOfTitle(boolean keepNext) {
        ParagraphStyle exact = ParagraphStyle.DEFAULT.withSpaceBefore(Length.ZERO).withSpaceAfter(Length.ZERO);
        Paragraph spacer = paragraph("top", exact.withLineSpacing(LineSpacing.exactly(Length.fromPoints(PageSize.A4.height().points() - 144 - 20))));
        Function<String, TableRow> row = text -> new TableRow(new TableCell(List.<Block>of(paragraph(text, exact.withKeepWithNext(text.equals("TITLE") && keepNext ? true : null)))));
        TableBlock table = new TableBlock(List.of(row.apply("TITLE"), row.apply("ITEM")));
        return pageOf(pages(document(new Section(List.of(spacer, table)).withMargins(new PageMargins(Length.fromPoints(72))))), "TITLE");
    }

    @Test
    void keepNextRowMovesWithTheNextRow() {
        assertEquals(1, pageOfTitle(true));
        assertEquals(0, pageOfTitle(false));
    }

    @Test
    void trailingSpacesHangOverTheEdge() {
        for (TextAlignment alignment : List.of(TextAlignment.RIGHT, TextAlignment.CENTER)) {
            for (boolean inCell : new boolean[] {false, true}) {
                Function<String, Double> x = text -> {
                    Paragraph p = new Paragraph(new TextRun(text).withBold(true)).withStyle(ParagraphStyle.DEFAULT.withAlignment(alignment));
                    Block block = inCell ? new TableBlock(List.of(new TableRow(new TableCell(List.<Block>of(p))))) : p;
                    return pages(document(new Section(block))).get(0).stream().filter(piece -> piece.text().equals("Date:")).findFirst().orElseThrow().x();
                };
                assertEquals(x.apply("Date:"), x.apply("Date: "), 0.01, alignment + ", in a cell " + inCell);
            }
        }
    }

    private static List<Piece> cell(String text) {
        return pages(document(new Section(new TableBlock(List.of(new TableRow(new TableCell(List.<Block>of(new Paragraph(new TextRun(text)))))))
                .withColumnWidths(List.of(Length.fromCentimeters(7.5)))))).get(0);
    }

    @Test
    void lineBreaksAfterHyphen() {
        List<Piece> pieces = cell("Typ: UP-Lochung, handelsübliche UP-Kombination, Blindabdeckung 80x80mm");
        List<Piece> hyphens = IntStream.range(3, pieces.size()).filter(index -> pieces.get(index).text().equals("UP-")).mapToObj(pieces::get).toList();
        assertEquals(1, hyphens.size());
        Piece word = single(pieces, "Kombination,");
        assertTrue(word.y() < hyphens.get(0).y() - 5 && Math.abs(word.x() - pieces.get(0).x()) < 0.01, "the line breaks after 'UP-'");
        assertTrue(cell("Temperatur zwischen aaaaaaaaaaaaaaaaa -5 und +5 Grad").stream().anyMatch(piece -> piece.text().equals("-5")), "'-5' is not split");
        List<Piece> slash = cell("Kabel und weitere Staub-/Putzschutzabdeckung.");
        int head = IntStream.range(0, slash.size()).filter(index -> slash.get(index).text().equals("Staub-")).findFirst().orElse(-1);
        assertTrue(head >= 0 && slash.get(head + 1).text().equals("/Putzschutzabdeckung.") && slash.get(head + 1).y() < slash.get(head).y() - 5,
                slash.stream().map(Piece::text).collect(Collectors.joining(" | ")));
        List<Piece> dates = cell("Daten " + String.join("-", java.util.Collections.nCopies(6, "12-12-2022")));
        Piece last = dates.get(dates.size() - 1);
        boolean rest = dates.stream().skip(1).allMatch(piece -> piece.text().endsWith("-") || piece == last || piece.text().equals("Daten") || piece.text().equals(" "));
        assertTrue(dates.size() > 2 && rest && Character.isDigit(last.text().charAt(0)) && last.y() < dates.get(dates.size() - 2).y() - 5,
                dates.stream().map(Piece::text).collect(Collectors.joining(" | ")));
    }

    @Test
    void fixedColumnWidthsOverflow() {
        List<Length> widths = List.of(Length.fromCentimeters(4), Length.fromCentimeters(4), Length.fromCentimeters(4), Length.fromCentimeters(4.72));
        Function<Boolean, TableBlock> header = fixed -> new TableBlock(List.of(new TableRow(List.of("A", "B", "C", "PAGE").stream()
                .map(text -> new TableCell(List.<Block>of(new Paragraph(new TextRun(text))))).toList()))).withColumnWidths(widths).withFixedColumnWidths(fixed);
        ToDoubleFunction<Boolean> pageX = fixed -> single(pages(document(new Section(header.apply(fixed)))).get(0), "PAGE").x();
        double expected = 72 + widths.stream().limit(3).mapToDouble(Length::points).sum() + 5.4;
        assertEquals(expected, pageX.applyAsDouble(true), 0.01, "fixed widths are kept past the margin");
        assertTrue(pageX.applyAsDouble(false) < expected - 10, "by default the table shrinks to the text width");
        TableBlock read = (TableBlock) Packages.read(Packages.write(document(new Section(header.apply(true))), DocumentFormat.DOCX), DocumentFormat.DOCX).sections().get(0).blocks().get(0);
        assertTrue(read.fixedColumnWidths() && Math.abs(read.columnWidths().stream().mapToDouble(Length::points).sum() - widths.stream().mapToDouble(Length::points).sum()) < 0.1);
    }

    private static TableBlock percents(Double... values) {
        return new TableBlock(List.of(new TableRow(List.of("A", "B", "C").stream().map(text -> new TableCell(List.<Block>of(new Paragraph(new TextRun(text))))).toList())))
                .withColumnWidthPercents(List.of(values));
    }

    @Test
    void columnWidthsInPercent() throws IOException {
        List<Piece> page = pages(document(new Section(percents(20.0)))).get(0);
        double text = 595.28 - 144;
        assertEquals(72 + text * 0.2 + 5.4, single(page, "B").x(), 0.01);
        assertEquals(72 + text * 0.6 + 5.4, single(page, "C").x(), 0.01);
        PortableDocument landscape = document(new Section(percents(20.0, 30.0, 50.0)).withOrientation(PageOrientation.LANDSCAPE));
        byte[] docx = Packages.write(landscape, DocumentFormat.DOCX);
        String body = Packages.readText(docx, "word/document.xml");
        assertTrue(body.contains("w:tblW w:w=\"5000\" w:type=\"pct\"") && body.contains("w:tcW w:w=\"1000\" w:type=\"pct\"") && body.contains("w:tcW w:w=\"2500\" w:type=\"pct\""));
        long grid = Math.round((841.89 - 144) * 20 * 0.5);
        assertTrue(body.contains("w:gridCol w:w=\"" + grid + "\""), "the grid comes from the section's text width");
        assertEquals(List.of(20.0, 30.0, 50.0), ((TableBlock) Packages.read(docx, DocumentFormat.DOCX).sections().get(0).blocks().get(0)).columnWidthPercents());
        Packages.write(landscape, DocumentFormat.ODT);
        assertThrows(IllegalArgumentException.class, () -> percents(60.0, 50.0), "column percents past 100 are rejected"); // ArgumentOutOfRangeException in C#
    }

    private static List<Piece> headerPage(int lines, Section template) {
        PageMargins margins = new PageMargins(Length.fromCentimeters(4), Length.fromPoints(72), Length.fromPoints(72), Length.fromPoints(72));
        HeaderFooter header = new HeaderFooter(IntStream.rangeClosed(1, lines).mapToObj(line -> (Block) new Paragraph(new TextRun("H" + line))).toList());
        Section base = template != null ? template : new Section(new Paragraph(new TextRun("BODY")));
        return pages(document(base.withMargins(margins).withHeader(header).withBlocks(List.<Block>of(new Paragraph(new TextRun("BODY")))))).get(0);
    }

    @Test
    void headerDistanceAndBodyStart() throws IOException {
        double defaultTop = single(headerPage(1, null), "H1").y();
        double near = single(headerPage(1, new Section(List.of()).withHeaderDistance(Length.fromCentimeters(1.25))), "H1").y();
        assertEquals(36 - Length.fromCentimeters(1.25).points(), near - defaultTop, 0.01, "a 1.25 cm header distance lifts the header");
        double bodyAtMargin = single(headerPage(1, null), "BODY").y();
        assertTrue(single(headerPage(8, null), "BODY").y() < bodyAtMargin - 10, "a tall header pushes the body down");
        assertEquals(bodyAtMargin, single(headerPage(8, new Section(List.of()).withHeaderPushesBody(false)), "BODY").y(), 0.01);
        PortableDocument document = document(new Section(new Paragraph(new TextRun("BODY"))).withHeaderDistance(Length.fromCentimeters(1.25)).withFooterDistance(Length.fromPoints(20))
                .withHeaderPushesBody(false));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult written = DocumentWriter.write(document, buffer, DocumentFormat.DOCX);
        assertTrue(written.warnings().stream().anyMatch(warning -> warning.message().contains("does not push the body")));
        Section read = Packages.read(buffer.toByteArray(), DocumentFormat.DOCX).sections().get(0);
        assertTrue(Math.abs(read.headerDistance().points() - Length.fromCentimeters(1.25).points()) < 0.05 && Length.fromPoints(20).equals(read.footerDistance()));
        assertNull(Packages.read(Packages.write(document(new Section(new Paragraph(new TextRun("x")))), DocumentFormat.DOCX), DocumentFormat.DOCX).sections().get(0).headerDistance(),
                "Word's 0.5 in default reads as null");
    }

    @Test
    void inlineImageStandsOnTheBaseline() {
        ParagraphStyle ten = new ParagraphStyle().withFontSize(Length.fromPoints(10)).withSpaceAfter(Length.ZERO);
        InlineImage picture = new InlineImage(TestImages.rgbPng(4, 4, 0, 128, 0), ImageMediaType.PNG, Length.fromPoints(100), Length.fromPoints(227.2));
        Function<Paragraph, Double> gap = middle -> {
            List<Piece> pieces = pages(document(new Section(List.<Block>of(paragraph("TOP", ten), middle, paragraph("NEXT", ten))))).get(0);
            return single(pieces, "TOP").y() - single(pieces, "NEXT").y();
        };
        Paragraph mixedLine = new Paragraph(List.<Inline>of(new TextRun("A "), picture, new TextRun(" B"))).withStyle(ten.withAlignment(TextAlignment.RIGHT));
        assertEquals(227.2 - 9.05, gap.apply(mixedLine) - gap.apply(paragraph("MID", ten)), 0.02, "the image line is 218.15 pt higher than a text line");
        PortableDocument two = document(new Section(List.<Block>of(paragraph("TOP", ten), mixedLine)));
        String content = PdfStreams.decompressPages(Packages.write(two, DocumentFormat.PDF)).get(0);
        Matcher draw = Pattern.compile("([\\d.]+) 0 0 ([\\d.]+) (-?[\\d.]+) (-?[\\d.]+) cm\\s*/\\w+ Do").matcher(content);
        assertTrue(draw.find() && Double.parseDouble(draw.group(1)) == 100 && Math.abs(Double.parseDouble(draw.group(2)) - 227.2) < 0.01, "the image is drawn at its size");
        Piece b = single(pages(two).get(0), "B");
        assertEquals(b.y(), Double.parseDouble(draw.group(4)), 0.01, "the image's bottom is on the baseline");
        assertTrue(b.x() > Double.parseDouble(draw.group(3)) + 100);
        List<Piece> cell = pages(document(new Section(new TableBlock(List.of(new TableRow(
                new TableCell(List.<Block>of(paragraph("L1", ten), new Paragraph(List.<Inline>of(picture)).withStyle(ten), paragraph("L3", ten))),
                new TableCell(List.<Block>of(paragraph("R1", ten), paragraph("R2", ten))))))))).get(0);
        double pitch = single(cell, "R1").y() - single(cell, "R2").y();
        assertEquals(2 * pitch + 227.2 - 9.05, single(cell, "L1").y() - single(cell, "L3").y(), 0.02, "only the image line grows");
        PortableDocument mixed = document(new Section(List.<Block>of(new Paragraph(List.<Inline>of(new TextRun("A "), picture, new TextRun(" B"))),
                new ImageBlock(TestImages.rgbPng(2, 2, 255, 0, 0), ImageMediaType.PNG))));
        List<Block> blocks = Packages.read(Packages.write(mixed, DocumentFormat.DOCX), DocumentFormat.DOCX).sections().get(0).blocks();
        List<Inline> read = blocks.stream().filter(Paragraph.class::isInstance).map(Paragraph.class::cast).findFirst().orElseThrow().inlines();
        assertTrue(read.size() == 3 && read.get(1) instanceof InlineImage image && Math.abs(image.image().height().points() - 227.2) < 0.01, "the inline image survives");
        assertEquals(1, blocks.stream().filter(ImageBlock.class::isInstance).count(), "an image block stays an image block");
        String odt = Packages.readText(Packages.write(mixed, DocumentFormat.ODT), "content.xml");
        assertTrue(Pattern.compile("<text:p[^>]*>(<text:span[^>]*>)?A( |<text:s ?/>)(</text:span>)?<draw:frame[^>]*text:anchor-type=\"as-char\"").matcher(odt).find(), "ODT: as a character");
        String html = new String(Packages.write(mixed, DocumentFormat.HTML), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(Pattern.compile("<p[^>]*>A <img style=\"vertical-align:baseline\"").matcher(html).find(), "HTML: the image stands in the paragraph");
    }
}
