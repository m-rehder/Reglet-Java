package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Diagram;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.FlowConnector;
import com.maganati.reglet.FlowNode;
import com.maganati.reglet.FlowNodeKind;
import com.maganati.reglet.FlowSide;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.HorizontalAnchor;
import com.maganati.reglet.HorizontalFloatAlignment;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ImageWrap;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.LengthUnit;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.PositionedArea;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.Section;
import com.maganati.reglet.ShapeDash;
import com.maganati.reglet.ShapeKind;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.VerticalAnchor;
import com.maganati.reglet.VerticalFloatAlignment;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.internal.PlacedShape;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Ports of HeaderFooterChecks, FloatAnchorChecks and DiagramChecks. */
class HeadersAnchorsDiagramsTest {
    // --- HeaderFooterChecks --------------------------------------------------------------------------------------

    private static HeaderFooter band(Inline inline) {
        return new HeaderFooter(new Paragraph(inline));
    }

    private static PortableDocument variants() {
        return new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(new Paragraph(new TextRun("Page 1")), new PageBreak(), new Paragraph(new TextRun("Page 2"))))
                .withHeader(band(new TextRun("Header"))).withFirstHeader(band(new TextRun("First page"))).withEvenHeader(band(new TextRun("Even page")))
                .withFooter(band(new PageNumberField())).withPageNumberStart(5));
    }

    @Test
    void writesHeaderVariants() {
        byte[] docx = Packages.write(variants(), DocumentFormat.DOCX);
        String body = Packages.readText(docx, "word/document.xml");
        assertTrue(body.contains("<w:titlePg") && body.contains("w:type=\"first\"") && body.contains("w:type=\"even\"") && body.contains("w:pgNumType w:start=\"5\""));
        assertTrue(Packages.readText(docx, "word/settings.xml").contains("w:evenAndOddHeaders"));
        String content = PdfStreams.decompress(Packages.write(variants(), DocumentFormat.PDF));
        assertTrue(content.contains("(First) Tj") && content.contains("(Even) Tj") && content.contains("(5) Tj") && content.contains("(6) Tj"));
    }

    @Test
    void writesAndReadsOdtVariants() throws IOException {
        PortableDocument source = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("Body"))).withHeader(band(new TextRun("Default")))
                .withFirstHeader(new HeaderFooter(List.<Block>of(new Paragraph(new TextRun("First").withBold(true)), new ImageBlock(TestImages.rgbPng(2, 2, 255, 0, 0), ImageMediaType.PNG))))
                .withEvenHeader(band(new TextRun("Even"))).withFirstFooter(band(new TextRun("First footer"))).withEvenFooter(new HeaderFooter(List.of())).withPageNumberStart(5));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(source, buffer, DocumentFormat.ODT);
        String styles = Packages.readText(buffer.toByteArray(), "styles.xml");
        assertTrue(styles.contains("style:header-first") && styles.contains("style:header-left") && styles.contains("style:footer-first") && styles.contains("style:footer-left"));
        assertTrue(Packages.readText(buffer.toByteArray(), "content.xml").contains("style:page-number=\"5\""));
        assertTrue(result.warnings().stream().noneMatch(warning -> warning.message().contains("starting page number")));
        Section section = Packages.read(buffer.toByteArray(), DocumentFormat.ODT).sections().get(0);
        TextRun first = (TextRun) ((Paragraph) section.firstHeader().blocks().get(0)).inlines().get(0);
        assertTrue(first.text().equals("First") && Boolean.TRUE.equals(first.bold()));
        assertTrue(section.firstHeader().blocks().stream().anyMatch(ImageBlock.class::isInstance));
        assertEquals("Even", ((TextRun) ((Paragraph) section.evenHeader().blocks().get(0)).inlines().get(0)).text());
        assertEquals("First footer", ((TextRun) ((Paragraph) section.firstFooter().blocks().get(0)).inlines().get(0)).text());
        assertTrue(section.evenFooter() != null && section.evenFooter().blocks().isEmpty());
    }

    @Test
    void writesOdtSectionPageNumbers() throws IOException {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), List.of(new Section(new Paragraph(new TextRun("One"))).withPageNumberStart(5),
                new Section(new Paragraph(new TextRun("Two"))).withPageNumberStart(10), new Section(new Paragraph(new TextRun("Three"))).withPageNumberStart(20)));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(document, buffer, DocumentFormat.ODT);
        String content = Packages.readText(buffer.toByteArray(), "content.xml");
        assertTrue(content.contains("style:page-number=\"5\"") && content.contains("style:page-number=\"10\"") && content.contains("style:page-number=\"20\""));
        assertTrue(result.warnings().stream().noneMatch(warning -> warning.message().contains("starting page number")));
        assertThrows(IllegalArgumentException.class, () -> new Section(new Paragraph(new TextRun("x"))).withPageNumberStart(-1));
    }

    // --- FloatAnchorChecks ---------------------------------------------------------------------------------------

    private static ImageBlock logo() {
        return new ImageBlock(TestImages.rgbPng(40, 20, 0, 0, 255), ImageMediaType.PNG).withWidth(Length.fromPoints(80)).withHeight(Length.fromPoints(40))
                .withWrap(ImageWrap.IN_FRONT).withHorizontalRelativeTo(HorizontalAnchor.PAGE).withHorizontalAlignment(HorizontalFloatAlignment.RIGHT)
                .withVerticalRelativeTo(VerticalAnchor.PAGE).withOffsetY(Length.fromMillimeters(15));
    }

    private static double[] imageMatrix(Block... blocks) {
        byte[] pdf = Packages.write(new PortableDocument(new DocumentMetadata(), new Section(List.of(blocks)).withPageSize(PageSize.A4)), DocumentFormat.PDF);
        Matcher matcher = Pattern.compile("([-\\d. ]+) cm\\s*/Im\\d+ Do").matcher(PdfStreams.decompressPages(pdf).get(0));
        assertTrue(matcher.find());
        return Arrays.stream(matcher.group(1).trim().split(" ")).mapToDouble(Double::parseDouble).toArray();
    }

    @Test
    void pageAnchoredImageIgnoresTheParagraph() {
        double[] first = imageMatrix(logo(), new Paragraph(new TextRun("Text")));
        double[] later = imageMatrix(new Paragraph(new TextRun("One")), new Paragraph(new TextRun("Two")), new Paragraph(new TextRun("Three")), logo());
        assertTrue(Arrays.equals(first, later), Arrays.toString(first) + " / " + Arrays.toString(later));
        // A4 is 595.28 x 841.89 pt: right-aligned to the page edge, 15 mm (42.52 pt) below its top.
        assertEquals(595.28 - 80, first[4], 0.05);
        assertEquals(841.89 - 42.52 - 40, first[5], 0.05);
    }

    @Test
    void alignsWithinTheMargin() {
        ImageBlock centered = new ImageBlock(TestImages.rgbPng(4, 4, 0, 0, 0), ImageMediaType.PNG).withWidth(Length.fromPoints(100)).withHeight(Length.fromPoints(50))
                .withWrap(ImageWrap.BEHIND).withHorizontalRelativeTo(HorizontalAnchor.MARGIN).withHorizontalAlignment(HorizontalFloatAlignment.CENTER)
                .withVerticalRelativeTo(VerticalAnchor.MARGIN).withVerticalAlignment(VerticalFloatAlignment.BOTTOM);
        double[] numbers = imageMatrix(new Paragraph(new TextRun("Text")), centered);
        assertEquals((595.28 - 100) / 2, numbers[4], 0.05);
        assertEquals(72, numbers[5], 0.05);
    }

    private static double headerBaseline(Block first) {
        Section section = new Section(new Paragraph(new TextRun("Body"))).withHeader(new HeaderFooter(List.of(first, new Paragraph(new TextRun("HEADERTEXT")))));
        byte[] pdf = Packages.write(new PortableDocument(new DocumentMetadata(), section), DocumentFormat.PDF);
        Matcher matcher = Pattern.compile("(-?[\\d.]+) (-?[\\d.]+) Td\\s*\\(HEADERTEXT\\) Tj").matcher(PdfStreams.decompressPages(pdf).get(0));
        assertTrue(matcher.find(), "the header text is drawn");
        return Double.parseDouble(matcher.group(2));
    }

    /** A logo in front of the text as the first block of a header keeps an empty anchor line, as in Word and LibreOffice. */
    @Test
    void headerLogoKeepsItsAnchorLine() {
        assertEquals(headerBaseline(new Paragraph(List.<Inline>of())), headerBaseline(logo()), 0.01);
    }

    private static PortableDocument anchorSample() {
        return new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(new Paragraph(new TextRun("Text")), logo(),
                new DrawingShape(ShapeKind.RECTANGLE, Length.fromPoints(50), Length.fromPoints(20)).withWrap(ImageWrap.SQUARE).withHorizontalRelativeTo(HorizontalAnchor.MARGIN)
                        .withOffsetX(Length.fromPoints(30)).withVerticalRelativeTo(VerticalAnchor.MARGIN).withVerticalAlignment(VerticalFloatAlignment.CENTER))));
    }

    private static void checkAnchors(PortableDocument document, DocumentFormat format) {
        ImageBlock image = (ImageBlock) document.sections().get(0).blocks().stream().filter(ImageBlock.class::isInstance).findFirst().orElseThrow();
        assertTrue(image.horizontalRelativeTo() == HorizontalAnchor.PAGE && image.horizontalAlignment() == HorizontalFloatAlignment.RIGHT
                && image.verticalRelativeTo() == VerticalAnchor.PAGE && image.verticalAlignment() == null, format + ": the image anchors survive");
        assertEquals(15, image.offsetY().to(LengthUnit.MILLIMETERS), 0.05);
        DrawingShape shape = (DrawingShape) document.sections().get(0).blocks().stream().filter(DrawingShape.class::isInstance).findFirst().orElseThrow();
        assertTrue(shape.horizontalRelativeTo() == HorizontalAnchor.MARGIN && shape.horizontalAlignment() == null && shape.verticalRelativeTo() == VerticalAnchor.MARGIN
                && shape.verticalAlignment() == VerticalFloatAlignment.CENTER, format + ": the shape anchors survive");
        assertEquals(30, shape.offsetX().points(), 0.05);
    }

    @Test
    void anchorsRoundTrip() throws IOException {
        byte[] docx = Packages.write(anchorSample(), DocumentFormat.DOCX);
        String xml = Packages.readText(docx, "word/document.xml");
        assertTrue(xml.contains("<wp:positionH relativeFrom=\"page\"><wp:align>right</wp:align></wp:positionH>")
                && xml.contains("<wp:positionV relativeFrom=\"margin\"><wp:align>center</wp:align></wp:positionV>"));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            ReadResult result = DocumentReader.read(new ByteArrayInputStream(Packages.write(anchorSample(), format)), format);
            assertTrue(result.warnings().stream().noneMatch(warning -> warning.message().contains("position")), result.warnings().toString());
            checkAnchors(result.document(), format);
        }
    }

    // --- DiagramChecks -------------------------------------------------------------------------------------------

    private static Length p(double points) {
        return Length.fromPoints(points);
    }

    private static FlowNode node(String id, FlowNodeKind kind, String text, double x, double y, double w, double h) {
        return new FlowNode(id, kind, text, p(x), p(y), p(w), p(h));
    }

    private static FlowNode node(String id, FlowNodeKind kind, String text, double x, double y) {
        return node(id, kind, text, x, y, 120, 44);
    }

    static Diagram sample() {
        return new Diagram(p(400), p(330), List.of(node("start", FlowNodeKind.TERMINATOR, "Start", 140, 0), node("read", FlowNodeKind.INPUT_OUTPUT, "Read input", 140, 66),
                node("check", FlowNodeKind.DECISION, "Valid?", 140, 132, 120, 70), node("work", FlowNodeKind.PROCESS, "Process", 140, 224),
                node("fail", FlowNodeKind.PROCESS, "Report error", 290, 145, 110, 44), node("end", FlowNodeKind.TERMINATOR, "End", 140, 286)),
                List.of(new FlowConnector("start", FlowSide.BOTTOM, "read", FlowSide.TOP), new FlowConnector("read", FlowSide.BOTTOM, "check", FlowSide.TOP),
                        new FlowConnector("check", FlowSide.BOTTOM, "work", FlowSide.TOP).withLabel("Ja"), new FlowConnector("check", FlowSide.RIGHT, "fail", FlowSide.LEFT).withLabel("No"),
                        new FlowConnector("work", FlowSide.BOTTOM, "end", FlowSide.TOP), new FlowConnector("fail", FlowSide.BOTTOM, "end", FlowSide.RIGHT).withDash(ShapeDash.DASH)))
                .withAltText("Flow of the input check");
    }

    @Test
    void rejectsInvalidDiagrams() {
        FlowNode a = node("a", FlowNodeKind.PROCESS, "A", 0, 0);
        assertThrows(IllegalArgumentException.class, () -> new Diagram(p(200), p(100), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Diagram(p(200), p(100), List.of(a, a)));
        assertThrows(IllegalArgumentException.class, () -> new Diagram(p(100), p(100), List.of(a)));
        assertThrows(IllegalArgumentException.class, () -> new Diagram(p(200), p(100), List.of(a), List.of(new FlowConnector("a", FlowSide.RIGHT, "b", FlowSide.LEFT))));
        assertThrows(IllegalArgumentException.class, () -> new Diagram(p(0), p(100), List.of(a)));
        assertThrows(IllegalArgumentException.class, () -> node("", FlowNodeKind.PROCESS, "x", 0, 0));
    }

    @Test
    void routesConnectors() {
        List<PlacedShape> shapes = sample().shapes();
        assertEquals(4 + 6 + 6, shapes.stream().filter(placed -> placed.shape().kind() == ShapeKind.FREEFORM).count(), "symbols, lines and arrowheads");
        assertEquals(4 + 2, shapes.stream().filter(placed -> placed.shape().kind() == ShapeKind.TEXT_BOX && placed.shape().fill() == null).count(), "text boxes without fill");
        Diagram straight = new Diagram(p(200), p(200), List.of(node("a", FlowNodeKind.PROCESS, "A", 40, 0), node("b", FlowNodeKind.PROCESS, "B", 40, 100)),
                List.of(new FlowConnector("a", FlowSide.BOTTOM, "b", FlowSide.TOP)));
        PlacedShape line = straight.shapes().stream().filter(placed -> placed.shape().kind() == ShapeKind.FREEFORM).findFirst().orElseThrow();
        assertTrue(Math.abs(line.shape().width().points() - 1) < 0.01 && Math.abs(line.shape().height().points() - (56 - 8 + 1)) < 0.51,
                line.shape().width().points() + "x" + line.shape().height().points());
        assertEquals(99.5, line.x().points(), 0.01);
        Diagram elbow = new Diagram(p(300), p(200), List.of(node("a", FlowNodeKind.PROCESS, "A", 0, 0), node("b", FlowNodeKind.PROCESS, "B", 180, 120)),
                List.of(new FlowConnector("a", FlowSide.RIGHT, "b", FlowSide.TOP)));
        DrawingShape elbowLine = elbow.shapes().stream().filter(placed -> placed.shape().kind() == ShapeKind.FREEFORM && placed.shape().fill() == null).findFirst().orElseThrow().shape();
        assertEquals(3, elbowLine.path().size(), "an elbow has one bend");
    }

    @Test
    void writesDiagramsInEveryFormat() throws IOException {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(new Paragraph(new TextRun("Before")), sample(), new Paragraph(new TextRun("After")))));
        byte[] docx = Packages.write(document, DocumentFormat.DOCX);
        String xml = Packages.readText(docx, "word/document.xml");
        assertTrue(xml.contains("<wpg:wgp") && xml.contains("wpg:grpSpPr"));
        assertEquals(sample().shapes().size(), Pattern.compile("<wps:wsp[ >]").matcher(xml).results().count(), "docx shape count");
        assertTrue(xml.contains("<wp:extent ") && !xml.contains("<a:extent"), "Word rejects a:extent in wp:inline");
        assertTrue(xml.contains("Flow of the input check"));
        byte[] odt = Packages.write(document, DocumentFormat.ODT);
        String content = Packages.readText(odt, "content.xml");
        assertTrue(content.contains("<draw:g ") && content.contains("Process"));
        // The parts of the group do not turn into loose shapes or paragraphs: DOCX reads it as one area, ODT reports it.
        List<Block> blocks = DocumentReader.read(new ByteArrayInputStream(docx), DocumentFormat.DOCX).document().sections().get(0).blocks();
        assertTrue(blocks.size() == 3 && blocks.get(1) instanceof PositionedArea area && area.items().size() == sample().shapes().size(), "DOCX reads the group as an area");
        ReadResult read = DocumentReader.read(new ByteArrayInputStream(odt), DocumentFormat.ODT);
        assertEquals(2, read.document().sections().get(0).blocks().size(), "ODT: the group parts do not turn into loose blocks");
        assertTrue(read.warnings().stream().anyMatch(warning -> warning.message().contains("not mapped")), "ODT reports the group");
        byte[] pdf = Packages.write(document, DocumentFormat.PDF);
        assertTrue(pdf.length > 1000 && new String(pdf, 0, 4, java.nio.charset.StandardCharsets.ISO_8859_1).equals("%PDF"));
    }
}
