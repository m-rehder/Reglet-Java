package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.Color;
import com.maganati.reglet.ColumnBreak;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Length;
import com.maganati.reglet.LineSpacing;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphBorders;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TabStop;
import com.maganati.reglet.TabStopAlignment;
import com.maganati.reglet.TabStopLeader;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.Typography;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.internal.ParagraphSpacing;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.Test;

/** Port of ParagraphFormattingChecks: paragraph properties, and explicit "off" values that override a style. */
class ParagraphFormattingTest {
    private static final List<DocumentFormat> FORMATS = List.of(DocumentFormat.DOCX, DocumentFormat.ODT);

    private static ParagraphStyle named(PortableDocument read, String name) {
        List<ParagraphStyle> found = read.styles().stream().filter(style -> name.equals(style.styleName())).toList();
        assertEquals(1, found.size(), name);
        return found.get(0);
    }

    /** Writes a paragraph with {@code own} over the named {@code style}, reads it back in both formats and checks both. */
    private static void overStyle(ParagraphStyle style, ParagraphStyle own, BiConsumer<ParagraphStyle, ParagraphStyle> check) {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("x")).withStyle(own))).withStyles(List.of(style));
        for (DocumentFormat format : FORMATS) {
            PortableDocument read = Packages.read(Packages.write(document, format), format);
            check.accept(named(read, style.styleName()), ((Paragraph) read.sections().get(0).blocks().get(0)).style());
        }
    }

    @Test
    void keepsExplicitZeroSpacing() {
        ParagraphStyle zero = new ParagraphStyle().withSpaceAfter(Length.ZERO);
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(new Paragraph(new TextRun("explicit")).withStyle(zero),
                new Paragraph(new TextRun("default")))));
        for (DocumentFormat format : FORMATS) {
            List<Block> blocks = Packages.read(Packages.write(document, format), format).sections().get(0).blocks();
            assertEquals(Length.ZERO, ((Paragraph) blocks.get(0)).style().spaceAfter(), format.toString());
            assertNull(((Paragraph) blocks.get(1)).style().spaceAfter(), format.toString());
        }
        ParagraphSpacing spacing = new ParagraphSpacing();
        assertEquals(0, spacing.spaceAfter(new Paragraph(new TextRun("x")).withStyle(zero)));
        assertEquals(Typography.PARAGRAPH_SPACE_AFTER.points(), spacing.spaceAfter(new Paragraph(new TextRun("x"))), 1e-9);
        ParagraphStyle explicitNamed = new ParagraphStyle().withStyleName("Eng").withSpaceAfter(Length.ZERO);
        PortableDocument styles = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("named")).withStyle(explicitNamed)))
                .withStyles(List.of(explicitNamed, new ParagraphStyle().withStyleName("Wide")));
        for (DocumentFormat format : FORMATS) {
            PortableDocument read = Packages.read(Packages.write(styles, format), format);
            assertEquals(Length.ZERO, named(read, "Eng").spaceAfter(), format.toString());
            assertNull(named(read, "Wide").spaceAfter(), format.toString());
        }
    }

    @Test
    void keepsExplicitOffValuesOverAStyle() {
        overStyle(new ParagraphStyle().withStyleName("Spaced").withSpaceBefore(Length.fromPoints(18)).withSpaceAfter(Length.fromPoints(12)),
                new ParagraphStyle().withStyleName("Spaced").withSpaceBefore(Length.ZERO).withSpaceAfter(Length.ZERO), (style, own) -> {
                    assertTrue(style.spaceBefore().points() == 18 && style.spaceAfter().points() == 12);
                    assertTrue(Length.ZERO.equals(own.spaceBefore()) && Length.ZERO.equals(own.spaceAfter()));
                });
        overStyle(new ParagraphStyle().withStyleName("Bordered").withBorders(ParagraphBorders.all(new ParagraphBorder(BorderStyle.DOUBLE, Length.fromPoints(1), Color.fromHex("123456")))),
                new ParagraphStyle().withStyleName("Bordered").withBorders(ParagraphBorders.NONE), (style, own) -> {
                    assertTrue(style.borders() != null && style.borders().top() != null);
                    ParagraphBorders borders = own.borders();
                    assertTrue(borders != null && borders.top() == null && borders.right() == null && borders.bottom() == null && borders.left() == null, "explicit no borders");
                });
        overStyle(new ParagraphStyle().withStyleName("Rtl").withRightToLeft(true), new ParagraphStyle().withStyleName("Rtl").withRightToLeft(false), (style, own) -> {
            assertEquals(Boolean.TRUE, style.rightToLeft());
            assertEquals(Boolean.FALSE, own.rightToLeft());
        });
        overStyle(new ParagraphStyle().withStyleName("Tabs").withTabStops(List.of(new TabStop(Length.fromPoints(100), TabStopAlignment.RIGHT, TabStopLeader.DOT))),
                new ParagraphStyle().withStyleName("Tabs").withTabStops(List.of()), (style, own) -> {
                    assertEquals(1, style.tabStops().size());
                    assertTrue(own.tabStops() != null && own.tabStops().isEmpty(), "explicit no tab stops");
                });
        overStyle(new ParagraphStyle().withStyleName("Keep").withKeepWithNext(true).withKeepTogether(true).withPageBreakBefore(true),
                new ParagraphStyle().withStyleName("Keep").withKeepWithNext(false).withKeepTogether(false).withPageBreakBefore(false), (style, own) -> {
                    assertTrue(style.keepWithNext() && style.keepTogether() && style.pageBreakBefore());
                    assertTrue(Boolean.FALSE.equals(own.keepWithNext()) && Boolean.FALSE.equals(own.keepTogether()) && Boolean.FALSE.equals(own.pageBreakBefore()));
                });
        overStyle(new ParagraphStyle().withStyleName("Centered").withAlignment(TextAlignment.CENTER), new ParagraphStyle().withStyleName("Centered").withAlignment(TextAlignment.LEFT),
                (style, own) -> {
                    assertEquals(TextAlignment.CENTER, style.alignment());
                    assertEquals(TextAlignment.LEFT, own.alignment());
                });
        overStyle(new ParagraphStyle().withStyleName("Indented").withLeftIndent(Length.fromPoints(24)).withRightIndent(Length.fromPoints(12)).withFirstLineIndent(Length.fromPoints(6)),
                new ParagraphStyle().withStyleName("Indented").withLeftIndent(Length.ZERO).withRightIndent(Length.ZERO).withFirstLineIndent(Length.ZERO), (style, own) -> {
                    assertTrue(style.leftIndent().points() == 24 && style.rightIndent().points() == 12 && style.firstLineIndent().points() == 6);
                    assertTrue(own.leftIndent().points() == 0 && own.rightIndent().points() == 0 && own.firstLineIndent().points() == 0);
                });
    }

    private static PortableDocument decorated() {
        ParagraphStyle style = ParagraphStyle.DEFAULT.withLineSpacing(LineSpacing.multiple(1.5))
                .withBorders(ParagraphBorders.all(new ParagraphBorder(BorderStyle.DOUBLE, Length.fromPoints(1), Color.fromHex("0000FF")))).withBackground(Color.fromHex("EEEEEE"))
                .withKeepWithNext(true).withKeepTogether(true).withPageBreakBefore(true).withTabStops(List.of(new TabStop(Length.fromPoints(100), TabStopAlignment.RIGHT, TabStopLeader.DOT)))
                .withRightToLeft(true);
        return new PortableDocument(new DocumentMetadata(), new Section(List.of(new Paragraph(new TextRun("First paragraph.")),
                new Paragraph(new TextRun("Second paragraph with tab.\tValue")).withStyle(style), new ColumnBreak())).withTextColumns(2));
    }

    @Test
    void writesParagraphProperties() throws IOException {
        String body = Packages.readText(Packages.write(decorated(), DocumentFormat.DOCX), "word/document.xml");
        for (String expected : List.of("w:line=\"360\" w:lineRule=\"auto\"", "<w:pBdr>", "w:top w:val=\"double\"", "w:fill=\"EEEEEE\"", "<w:keepNext", "<w:keepLines",
                "<w:pageBreakBefore", "<w:tabs>", "w:leader=\"dot\"", "w:tab w:val=\"right\" w:pos=\"2000\"", "<w:bidi", "w:cols w:num=\"2\"", "w:br w:type=\"column\"")) {
            assertTrue(body.contains(expected), "DOCX: " + expected);
        }
        byte[] odt = Packages.write(decorated(), DocumentFormat.ODT);
        String content = Packages.readText(odt, "content.xml");
        for (String expected : List.of("fo:line-height=\"150%\"", "fo:border-top=\"1pt double #0000FF\"", "fo:background-color=\"#EEEEEE\"", "fo:keep-with-next=\"always\"",
                "fo:keep-together=\"always\"", "fo:break-before=\"page\"", "style:tab-stops", "style:leader-text=\".\"", "style:tab-stop style:position=\"100pt\"",
                "style:writing-mode=\"rl-tb\"", "text:br text:type=\"column\"")) {
            assertTrue(content.contains(expected), "ODT: " + expected);
        }
        assertTrue(Packages.readText(odt, "styles.xml").contains("fo:column-count=\"2\""));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().write(decorated(), buffer, PdfWriteOptions.DEFAULT.withCollectMetrics(true));
        assertTrue(result.metrics() != null && result.metrics().pages() >= 2, "pageBreakBefore starts a new page");
        assertFalse(result.warnings().stream().anyMatch(warning -> warning.message().contains("multi-column")));
        String pdf = PdfStreams.decompress(buffer.toByteArray());
        assertTrue(pdf.contains(" re\n") && pdf.contains("\nf\n") && pdf.contains(" m\n") && pdf.contains(" l\n"));
    }

    @Test
    void rejectsInvalidValues() {
        assertThrows(IllegalArgumentException.class, () -> LineSpacing.multiple(0));
        assertThrows(IllegalArgumentException.class, () -> LineSpacing.exactly(Length.ZERO));
        assertThrows(NullPointerException.class, () -> new ParagraphBorder(null)); // C#: an undefined enum value
        assertThrows(IllegalArgumentException.class, () -> new ParagraphBorder(BorderStyle.SINGLE, Length.ZERO, Color.BLACK));
        assertThrows(IllegalArgumentException.class, () -> new TabStop(Length.fromPoints(-1)));
        assertThrows(NullPointerException.class, () -> new TabStop(Length.fromPoints(10), null));
        assertThrows(NullPointerException.class, () -> new TabStop(Length.fromPoints(10), TabStopAlignment.LEFT, null));
        Section section = new Section(new Paragraph(new TextRun("x")));
        assertThrows(IllegalArgumentException.class, () -> section.withTextColumns(0));
        assertThrows(IllegalArgumentException.class, () -> section.withTextColumns(13));
    }

    private static int firstLineLength(double indent, double left) throws IOException {
        String text = String.join(" ", java.util.Collections.nCopies(200, "Wort"));
        PortableDocument document = PortableDocument.create().paragraph(p -> p.style(new ParagraphStyle().withFirstLineIndent(Length.fromPoints(indent))
                .withLeftIndent(Length.fromPoints(left))).text(text)).build();
        return DocumentReader.readPdfPages(new ByteArrayInputStream(Packages.write(document, DocumentFormat.PDF))).get(0).split("\n")[0].length();
    }

    @Test
    void wrapsFirstLineAtItsOwnWidth() throws IOException {
        assertTrue(firstLineLength(72, 0) < firstLineLength(0, 0), "a first-line indent shortens the first line");
        assertTrue(firstLineLength(-36, 36) > firstLineLength(0, 36), "a hanging first line holds more text");
    }
}
