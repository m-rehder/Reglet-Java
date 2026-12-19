package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.HorizontalFloatAlignment;
import com.maganati.reglet.ImageWrap;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.PositionedArea;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.Section;
import com.maganati.reglet.ShapeArrow;
import com.maganati.reglet.ShapeArrowSize;
import com.maganati.reglet.ShapeDash;
import com.maganati.reglet.ShapeKind;
import com.maganati.reglet.ShapePathCommand;
import com.maganati.reglet.ShapePathStep;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.VerticalFloatAlignment;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Port of DrawingShapeChecks (ADR-0022): shapes and text boxes in the model, DOCX, ODT and PDF. */
class DrawingShapeTest {
    private static Length pt(double value) {
        return Length.fromPoints(value);
    }

    private static DrawingShape box(String text) {
        return new DrawingShape(ShapeKind.TEXT_BOX, pt(200), pt(60), List.of(new Paragraph(new TextRun(text))), null).withFill(Color.fromHex("#EEEEEE"))
                .withOutline(Color.BLACK).withWrap(ImageWrap.IN_FRONT).withOffsetX(pt(10)).withOffsetY(pt(20)).withAltText("Letterhead");
    }

    private static List<Block> shapes() {
        return List.of(new DrawingShape(ShapeKind.RECTANGLE, pt(100), pt(50)).withFill(Color.fromHex("#FF0000")).withRotation(15),
                new DrawingShape(ShapeKind.LINE, pt(100), pt(0)).withOutline(Color.BLACK).withDash(ShapeDash.DASH).withOutlineWidth(pt(2)),
                new DrawingShape(ShapeKind.ELLIPSE, pt(40), pt(40)).withOutline(Color.BLACK),
                new DrawingShape(ShapeKind.FREEFORM, pt(50), pt(50), null, List.of(new ShapePathStep(ShapePathCommand.MOVE_TO, pt(0), pt(0)),
                        new ShapePathStep(ShapePathCommand.LINE_TO, pt(50), pt(0)), new ShapePathStep(ShapePathCommand.CUBIC_TO, pt(50), pt(50), pt(60), pt(10), pt(60), pt(40)),
                        new ShapePathStep(ShapePathCommand.CLOSE, pt(0), pt(0)))).withFill(Color.fromHex("#00FF00")),
                new Paragraph(new TextRun("Body text")));
    }

    private static PortableDocument document() {
        return new PortableDocument(new DocumentMetadata(), new Section(shapes()).withHeader(new HeaderFooter(List.<Block>of(box("In the header")))));
    }

    private static byte[] write(PortableDocument document, DocumentFormat format) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(document, buffer, format);
        assertFalse(format != DocumentFormat.DOCX && result.hasWarnings(), result.warnings().toString());
        return buffer.toByteArray();
    }

    private static ReadResult read(byte[] bytes, DocumentFormat format) throws IOException {
        return DocumentReader.read(new ByteArrayInputStream(bytes), format);
    }

    private static List<DrawingShape> shapesOf(List<Block> blocks) {
        return blocks.stream().filter(DrawingShape.class::isInstance).map(DrawingShape.class::cast).toList();
    }

    private static String text(DrawingShape box) {
        return ((Paragraph) box.content().get(0)).inlines().stream().map(inline -> ((TextRun) inline).text()).collect(Collectors.joining()).replace('\u00A0', ' ');
    }

    @Test
    void rejectsInvalidShapes() {
        assertThrows(IllegalArgumentException.class, () -> new DrawingShape(ShapeKind.RECTANGLE, pt(0), pt(10)));
        assertThrows(IllegalArgumentException.class, () -> new DrawingShape(ShapeKind.LINE, pt(0), pt(0)));
        assertThrows(IllegalArgumentException.class, () -> new DrawingShape(ShapeKind.RECTANGLE, pt(-1), pt(10)));
        assertThrows(IllegalArgumentException.class, () -> new DrawingShape(ShapeKind.TEXT_BOX, pt(10), pt(10)));
        assertThrows(IllegalArgumentException.class, () -> new DrawingShape(ShapeKind.RECTANGLE, pt(10), pt(10), List.of(new PageBreak()), null));
        assertThrows(IllegalArgumentException.class, () -> new DrawingShape(ShapeKind.TEXT_BOX, pt(10), pt(10), List.of(new PageBreak()), null));
        assertThrows(IllegalArgumentException.class, () -> new DrawingShape(ShapeKind.FREEFORM, pt(10), pt(10), null, List.of(new ShapePathStep(ShapePathCommand.LINE_TO, pt(1), pt(1)))));
        assertThrows(IllegalArgumentException.class, () -> new DrawingShape(ShapeKind.RECTANGLE, pt(10), pt(10)).withOutlineWidth(pt(0)));
        assertThrows(IllegalArgumentException.class, () -> new DrawingShape(ShapeKind.ELLIPSE, pt(10), pt(10), List.of(new Paragraph(new TextRun("No label"))), null));
    }

    @Test
    void writesDocx() throws IOException {
        byte[] bytes = write(document(), DocumentFormat.DOCX);
        String body = Packages.readText(bytes, "word/document.xml");
        Xml.parse(body);
        assertTrue(body.contains("prst=\"rect\"") && body.contains("prst=\"line\"") && body.contains("prst=\"ellipse\""));
        assertTrue(body.contains("rot=\"900000\"") && body.contains("<a:srgbClr val=\"FF0000\""));
        assertTrue(body.contains("prstDash val=\"dash\"") && body.contains("w=\"25400\""));
        assertTrue(body.contains("<a:custGeom") && body.contains("<a:cubicBezTo") && body.contains("<a:close") && body.contains("Body text"));
        String header = Packages.readText(bytes, "word/header1.xml");
        Xml.parse(header);
        assertTrue(header.contains("txBox=\"1\"") && header.contains("<w:txbxContent>") && header.contains("In the header"));
        assertTrue(header.contains("<wp:anchor") && header.contains("behindDoc=\"0\"") && header.contains("descr=\"Letterhead\""));
        assertTrue(header.contains("<wp:posOffset>127000</wp:posOffset>"), "10 pt is 127000 EMU");
    }

    @Test
    void readsDocx() throws IOException {
        byte[] bytes = write(document(), DocumentFormat.DOCX);
        ReadResult read = read(bytes, DocumentFormat.DOCX);
        assertTrue(read.warnings().stream().noneMatch(warning -> warning.message().toLowerCase().contains("shape")), read.warnings().toString());
        List<DrawingShape> shapes = shapesOf(read.document().sections().get(0).blocks());
        assertEquals(List.of(ShapeKind.RECTANGLE, ShapeKind.LINE, ShapeKind.ELLIPSE, ShapeKind.FREEFORM), shapes.stream().map(DrawingShape::kind).toList());
        assertTrue(Color.fromHex("#FF0000").equals(shapes.get(0).fill()) && shapes.get(0).outline() == null && Math.abs(shapes.get(0).rotation() - 15) < 1e-9);
        assertTrue(shapes.get(1).dash() == ShapeDash.DASH && shapes.get(1).outlineWidth().points() == 2 && shapes.get(1).height().points() == 0);
        List<ShapePathStep> path = shapes.get(3).path();
        assertTrue(path.size() == 4 && path.get(2).command() == ShapePathCommand.CUBIC_TO && Math.abs(path.get(2).x1().points() - 60) < 1e-6 && path.get(3).command() == ShapePathCommand.CLOSE);
        assertTrue(read.document().sections().get(0).blocks().stream().anyMatch(Paragraph.class::isInstance));
        DrawingShape box = (DrawingShape) read.document().sections().get(0).header().blocks().get(0);
        assertEquals(1, read.document().sections().get(0).header().blocks().size());
        assertTrue(box.kind() == ShapeKind.TEXT_BOX && box.wrap() == ImageWrap.IN_FRONT && box.offsetX().points() == 10 && box.offsetY().points() == 20 && "Letterhead".equals(box.altText()));
        assertTrue(Color.fromHex("#EEEEEE").equals(box.fill()) && Color.BLACK.equals(box.outline()) && "In the header".equals(text(box)));
        // Word's own wrapping in an alternate content; an unknown geometry is reported.
        String xml = Packages.readText(bytes, "word/document.xml");
        String wrapped = xml.replace("<w:drawing>", "<mc:AlternateContent xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\"><mc:Choice Requires=\"wps\"><w:drawing>")
                .replace("</w:drawing>", "</w:drawing></mc:Choice><mc:Fallback /></mc:AlternateContent>").replace("prst=\"ellipse\"", "prst=\"star5\"");
        ReadResult foreign = read(Packages.replacePart(bytes, "word/document.xml", wrapped), DocumentFormat.DOCX);
        assertEquals(3, shapesOf(foreign.document().sections().get(0).blocks()).size());
        assertTrue(foreign.warnings().stream().anyMatch(warning -> warning.message().contains("star5")));
        // Theme colors (with a luminance change) and the colors of a shape style.
        String themed = xml.replace("<a:solidFill><a:srgbClr val=\"FF0000\" /></a:solidFill>", "<a:solidFill><a:schemeClr val=\"accent2\"><a:lumMod val=\"50000\" /></a:schemeClr></a:solidFill>")
                .replace("<a:solidFill><a:srgbClr val=\"00FF00\" /></a:solidFill>", "")
                .replace("<wps:bodyPr />", "<wps:style><a:lnRef idx=\"0\"><a:schemeClr val=\"accent1\" /></a:lnRef><a:fillRef idx=\"1\"><a:schemeClr val=\"accent1\"><a:shade val=\"50000\" /></a:schemeClr></a:fillRef></wps:style><wps:bodyPr />");
        assertFalse(themed.equals(xml), "the replacements apply");
        ReadResult themedRead = read(Packages.replacePart(bytes, "word/document.xml", themed), DocumentFormat.DOCX);
        List<DrawingShape> themedShapes = shapesOf(themedRead.document().sections().get(0).blocks());
        Color darker = themedShapes.get(0).fill();
        assertTrue(Math.abs(darker.red() - 0x84) <= 1 && Math.abs(darker.green() - 0x3C) <= 1 && Math.abs(darker.blue() - 0x0C) <= 1, String.valueOf(darker));
        assertEquals(Color.fromHex("#223962"), themedShapes.get(3).fill());
        assertTrue(themedRead.warnings().stream().noneMatch(warning -> warning.message().toLowerCase().contains("color")));
        assertEquals(4, shapesOf(read(write(read.document(), DocumentFormat.DOCX), DocumentFormat.DOCX).document().sections().get(0).blocks()).size(), "a second round trip is stable");
    }

    @Test
    void writesOdt() throws IOException {
        byte[] bytes = write(document(), DocumentFormat.ODT);
        assertFalse(read(bytes, DocumentFormat.ODT).document().sections().isEmpty());
        String content = Packages.readText(bytes, "content.xml");
        Xml.parse(content);
        assertTrue(content.contains("<draw:rect ") && content.contains("<draw:line ") && content.contains("<draw:ellipse ") && content.contains("<draw:path "));
        assertTrue(content.contains("draw:transform=\"rotate (-0.2618)"), "15 degrees clockwise is -0.2618 rad");
        assertTrue(content.contains("svg:d=\"M 0 0 L 500 0 C 600 100 600 400 500 500 Z\""), "the path in tenths of a point");
        assertTrue(content.contains("draw:fill-color=\"#FF0000\"") && content.contains("draw:stroke=\"dash\"") && content.contains("svg:stroke-width=\"0.071cm\""));
        assertTrue(content.contains(">Body<"));
        String styles = Packages.readText(bytes, "styles.xml");
        Xml.parse(styles);
        assertTrue(styles.contains("<draw:stroke-dash ") && styles.contains("<draw:frame ") && styles.contains("<draw:text-box>") && styles.contains("header</text:p>"));
        assertTrue(styles.contains("svg:x=\"0.353cm\"") && styles.contains("text:anchor-type=\"paragraph\""));
    }

    @Test
    void readsOdt() throws IOException {
        List<Block> blocks = new ArrayList<>(shapes());
        blocks.add(new DrawingShape(ShapeKind.RECTANGLE, pt(150), pt(40)).withFill(Color.fromHex("#FF0000")).withRotation(30).withWrap(ImageWrap.IN_FRONT).withOffsetX(pt(100)).withOffsetY(pt(60)));
        ReadResult read = read(write(new PortableDocument(new DocumentMetadata(), new Section(blocks).withHeader(document().sections().get(0).header())), DocumentFormat.ODT), DocumentFormat.ODT);
        assertTrue(read.warnings().stream().noneMatch(warning -> warning.message().toLowerCase().contains("drawing object") || warning.message().toLowerCase().contains("shape")), read.warnings().toString());
        List<DrawingShape> shapes = shapesOf(read.document().sections().get(0).blocks());
        assertEquals(List.of(ShapeKind.RECTANGLE, ShapeKind.LINE, ShapeKind.ELLIPSE, ShapeKind.FREEFORM, ShapeKind.RECTANGLE), shapes.stream().map(DrawingShape::kind).toList());
        assertTrue(Color.fromHex("#FF0000").equals(shapes.get(0).fill()) && shapes.get(0).outline() == null && Math.abs(shapes.get(0).rotation() - 15) < 0.01);
        assertTrue(shapes.get(1).dash() == ShapeDash.DASH && Math.abs(shapes.get(1).outlineWidth().points() - 2) < 0.05 && shapes.get(1).height().points() == 0);
        List<ShapePathStep> path = shapes.get(3).path();
        assertTrue(path.size() == 4 && path.get(2).command() == ShapePathCommand.CUBIC_TO && Math.abs(path.get(2).x1().points() - 60) < 0.05 && path.get(3).command() == ShapePathCommand.CLOSE);
        DrawingShape anchored = shapes.get(4);
        assertTrue(Math.abs(anchored.rotation() - 30) < 0.01 && anchored.wrap() == ImageWrap.IN_FRONT && Math.abs(anchored.offsetX().points() - 100) < 0.1 && Math.abs(anchored.offsetY().points() - 60) < 0.1);
        DrawingShape box = (DrawingShape) read.document().sections().get(0).header().blocks().get(0);
        assertTrue(box.kind() == ShapeKind.TEXT_BOX && box.wrap() == ImageWrap.IN_FRONT && Math.abs(box.offsetX().points() - 10) < 0.05 && "Letterhead".equals(box.altText()));
        assertTrue(Color.fromHex("#EEEEEE").equals(box.fill()) && Color.BLACK.equals(box.outline()) && "In the header".equals(text(box)));
    }

    @Test
    void rendersPdf() throws IOException {
        List<Block> body = List.of(new DrawingShape(ShapeKind.RECTANGLE, pt(100), pt(50)).withFill(Color.fromHex("#FF0000")).withOutline(Color.BLACK).withRotation(15),
                new DrawingShape(ShapeKind.LINE, pt(100), pt(0)).withOutline(Color.BLACK).withDash(ShapeDash.DASH),
                new DrawingShape(ShapeKind.ELLIPSE, pt(40), pt(40)).withOutline(Color.BLACK),
                new DrawingShape(ShapeKind.FREEFORM, pt(50), pt(50), null, List.of(new ShapePathStep(ShapePathCommand.MOVE_TO, pt(0), pt(0)),
                        new ShapePathStep(ShapePathCommand.CUBIC_TO, pt(50), pt(50), pt(60), pt(10), pt(60), pt(40)), new ShapePathStep(ShapePathCommand.CLOSE, pt(0), pt(0))))
                        .withFill(Color.fromHex("#00FF00")),
                new DrawingShape(ShapeKind.TEXT_BOX, pt(220), pt(60), List.of(new Paragraph(new TextRun("Inline box text")), new Heading(HeadingLevel.LEVEL1, new TextRun("Not an outline entry"))), null)
                        .withOutline(Color.BLACK),
                new Paragraph(new TextRun("Body text")), new Heading(HeadingLevel.LEVEL1, new TextRun("Real heading")));
        byte[] pdf = write(new PortableDocument(new DocumentMetadata(), new Section(body).withHeader(new HeaderFooter(List.<Block>of(box("In the header"))))), DocumentFormat.PDF);
        String text = String.join("\n", DocumentReader.readPdfPages(new ByteArrayInputStream(pdf)));
        assertTrue(text.contains("In the header") && text.contains("Inline box text") && text.contains("Body text"), text);
    }

    /** Arrowheads of lines and open paths: DOCX (a:headEnd, a:tailEnd), ODT (markers) and the PDF (.NET 8f4784a). */
    @Test
    void keepsArrowheads() throws IOException {
        List<ShapePathStep> path = List.of(new ShapePathStep(ShapePathCommand.MOVE_TO, pt(0), pt(50)), new ShapePathStep(ShapePathCommand.LINE_TO, pt(100), pt(0)));
        java.util.function.Function<Boolean, List<Block>> shapes = arrows -> List.of(
                new DrawingShape(ShapeKind.LINE, pt(100), pt(50)).withOutline(Color.BLACK)
                        .withStartArrow(arrows ? ShapeArrow.OVAL : ShapeArrow.NONE).withEndArrow(arrows ? ShapeArrow.TRIANGLE : ShapeArrow.NONE),
                new DrawingShape(ShapeKind.FREEFORM, pt(100), pt(50), null, path).withOutline(Color.BLACK)
                        .withStartArrow(arrows ? ShapeArrow.OPEN : ShapeArrow.NONE).withEndArrow(arrows ? ShapeArrow.STEALTH : ShapeArrow.NONE),
                new DrawingShape(ShapeKind.LINE, pt(80), pt(0)).withOutline(Color.BLACK).withOutlineWidth(pt(3)).withEndArrow(arrows ? ShapeArrow.DIAMOND : ShapeArrow.NONE),
                new Paragraph(new TextRun("After")));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(shapes.apply(true)));
        java.util.function.Function<ReadResult, List<List<ShapeArrow>>> arrowsOf = read ->
                shapesOf(read.document().sections().get(0).blocks()).stream().map(shape -> List.of(shape.startArrow(), shape.endArrow())).toList();
        List<List<ShapeArrow>> expected = List.of(List.of(ShapeArrow.OVAL, ShapeArrow.TRIANGLE), List.of(ShapeArrow.OPEN, ShapeArrow.STEALTH),
                List.of(ShapeArrow.NONE, ShapeArrow.DIAMOND));

        byte[] docx = write(document, DocumentFormat.DOCX);
        String body = entry(docx, "word/document.xml");
        assertTrue(body.contains("<a:headEnd type=\"oval\"") && body.contains("<a:tailEnd type=\"triangle\""), body);
        assertEquals(expected, arrowsOf.apply(read(docx, DocumentFormat.DOCX)));
        // A line flipped horizontally runs from its right end: its head is at the model's end.
        byte[] flipped = rezip(docx, "word/document.xml", body.replace("<a:xfrm>", "<a:xfrm flipH=\"1\" flipV=\"1\">"));
        assertEquals(List.of(ShapeArrow.TRIANGLE, ShapeArrow.OVAL), arrowsOf.apply(read(flipped, DocumentFormat.DOCX)).get(0));

        byte[] odt = write(document, DocumentFormat.ODT);
        assertTrue(entry(odt, "styles.xml").contains("draw:name=\"Arrow\""));
        String content = entry(odt, "content.xml");
        assertTrue(content.contains("draw:marker-end=\"Arrow\""), content);
        assertEquals(expected, arrowsOf.apply(read(odt, DocumentFormat.ODT)));
        String reversed = content.replaceAll("svg:x1=\"([^\"]*)\" svg:y1=\"([^\"]*)\" svg:x2=\"([^\"]*)\" svg:y2=\"([^\"]*)\"",
                "svg:x1=\"$3\" svg:y1=\"$4\" svg:x2=\"$1\" svg:y2=\"$2\"");
        assertEquals(List.of(ShapeArrow.TRIANGLE, ShapeArrow.OVAL), arrowsOf.apply(read(rezip(odt, "content.xml", reversed), DocumentFormat.ODT)).get(0));

        String with = PdfStreams.decompress(write(document, DocumentFormat.PDF));
        String without = PdfStreams.decompress(write(new PortableDocument(new DocumentMetadata(), new Section(shapes.apply(false))), DocumentFormat.PDF));
        // Filled heads (oval, triangle, stealth, diamond) and the open one stroked.
        assertEquals(4, count(with, "f") - count(without, "f"), with);
        assertEquals(1, count(with, "S") - count(without, "S"), with);
    }

    /** The label of a line or an open path (the text of an ODT connector): DOCX, ODT, the PDF and HTML (.NET e38b129, 4295bc1, abb6c8c). */
    @Test
    void keepsLabels() throws IOException {
        List<ShapePathStep> bentPath = List.of(new ShapePathStep(ShapePathCommand.MOVE_TO, pt(0), pt(0)),
                new ShapePathStep(ShapePathCommand.LINE_TO, pt(60), pt(0)), new ShapePathStep(ShapePathCommand.LINE_TO, pt(60), pt(30)));
        DrawingShape yes = new DrawingShape(ShapeKind.LINE, pt(0), pt(40), List.of(new Paragraph(new TextRun("Yes"))), null)
                .withOutline(Color.BLACK).withEndArrow(ShapeArrow.TRIANGLE);
        DrawingShape bent = new DrawingShape(ShapeKind.FREEFORM, pt(60), pt(30), List.of(new Paragraph(new TextRun("No"))), bentPath).withOutline(Color.BLACK);
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.of(yes, bent, new Paragraph(new TextRun("After")))));
        java.util.function.Function<ReadResult, List<String>> labels = read -> shapesOf(read.document().sections().get(0).blocks()).stream()
                .map(shape -> shape.kind() + ":" + (shape.content() == null ? "" : shape.content().stream().filter(Paragraph.class::isInstance)
                        .flatMap(paragraph -> ((Paragraph) paragraph).inlines().stream()).filter(TextRun.class::isInstance)
                        .map(run -> ((TextRun) run).text()).collect(Collectors.joining()))).toList();
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            ReadResult read = read(write(document, format), format);
            assertEquals(List.of("LINE:Yes", "FREEFORM:No"), labels.apply(read), format + "");
            assertTrue(read.warnings().isEmpty(), format + ": " + read.warnings());
        }

        String longLabel = "A label that is much longer than the line it belongs to";
        PortableDocument labelled = new PortableDocument(new DocumentMetadata(), new Section(List.of(yes, bent,
                new DrawingShape(ShapeKind.LINE, pt(0), pt(30), List.of(new Paragraph(new TextRun(longLabel))), null).withOutline(Color.BLACK))));
        String text = String.join("\n", DocumentReader.readPdfPages(new ByteArrayInputStream(write(labelled, DocumentFormat.PDF))));
        assertTrue(text.contains("Yes") && text.contains("No") && text.contains(longLabel), "PDF: the labels are drawn whole: " + text);

        // Alignment and offset, as LibreOffice's text area: kept by ODT, reported by DOCX, applied by the PDF and HTML.
        DrawingShape placed = placed(HorizontalFloatAlignment.LEFT, VerticalFloatAlignment.BOTTOM, -3, 2.5);
        PortableDocument placedDocument = new PortableDocument(new DocumentMetadata(), new Section(List.of(placed)));
        DrawingShape odt = shapesOf(read(write(placedDocument, DocumentFormat.ODT), DocumentFormat.ODT).document().sections().get(0).blocks()).get(0);
        assertEquals(HorizontalFloatAlignment.LEFT, odt.labelHorizontalAlignment());
        assertEquals(VerticalFloatAlignment.BOTTOM, odt.labelVerticalAlignment());
        assertEquals(-3, odt.labelOffsetX().points(), 0.05);
        assertEquals(2.5, odt.labelOffsetY().points(), 0.05);
        WriteResult docxResult = DocumentWriter.write(placedDocument, new ByteArrayOutputStream(), DocumentFormat.DOCX);
        assertTrue(docxResult.warnings().stream().anyMatch(warning -> warning.message().contains("label")), docxResult.warnings().toString());

        // In the PDF the label starts at the left end of the line (plus 2 pt padding, minus the offset) or ends at its right end.
        double leftX = labelX(placed(HorizontalFloatAlignment.LEFT, VerticalFloatAlignment.CENTER, 0, 0));
        double movedX = labelX(placed);
        double rightX = labelX(placed(HorizontalFloatAlignment.RIGHT, VerticalFloatAlignment.CENTER, 0, 0));
        assertTrue(Math.abs(leftX - 74) < 0.5 && Math.abs(movedX - 71) < 0.5 && rightX > 140 && rightX < 172, leftX + " " + movedX + " " + rightX);

        // In HTML the label stands in its own box beside the line, aligned as in the PDF, not clipped by the line's box.
        String placedHtml = html(new PositionedArea(pt(120), pt(20), List.of(new DrawingShape(ShapeKind.LINE, pt(100), pt(0), placed.content(), null)
                .withOutline(Color.BLACK).withOffsetX(pt(10)).withOffsetY(pt(10)).withLabelHorizontalAlignment(HorizontalFloatAlignment.RIGHT).withLabelOffsetY(pt(-5)))));
        assertTrue(placedHtml.contains("translate(-100%,-50%);white-space:nowrap;left:110pt;top:5pt"), placedHtml);
        String bentHtml = html(new PositionedArea(pt(100), pt(50), List.of(bent.withOffsetX(pt(10)).withOffsetY(pt(5)))));
        assertTrue(bentHtml.contains("left:40pt;top:20pt") && bentHtml.contains(">No<"), bentHtml);
    }

    /** Arrowhead sizes (Word's w and len), the line cut back under a filled head in the PDF, and the arrows of a VML line (.NET f5e6f60). */
    @Test
    void keepsTextInsets() throws IOException {
        // Phase 13c (.NET ab73390): the room between the edge of a text box and its text. Without it every format took its own
        // default, and LibreOffice cut off the text of a narrow ODT frame written to DOCX (Word's 0.1 in a side instead of none).
        com.maganati.reglet.PageMargins insets = new com.maganati.reglet.PageMargins(pt(1), pt(2), pt(3), pt(4));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.of(box("Inset").withTextInsets(insets))));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT, DocumentFormat.RTF)) {
            DrawingShape back = only(Packages.read(Packages.write(document, format), format));
            com.maganati.reglet.PageMargins read = back.textInsets();
            assertTrue(read != null && near(read.top(), 1) && near(read.right(), 2) && near(read.bottom(), 3) && near(read.left(), 4),
                    format + " keeps the insets of a text box: " + read);
        }

        // What the source means without a value: Word's defaults in DOCX, none for an ODT frame.
        PortableDocument plain = new PortableDocument(new DocumentMetadata(), new Section(List.of(box("Plain"))));
        com.maganati.reglet.PageMargins word = only(Packages.read(Packages.write(plain, DocumentFormat.DOCX), DocumentFormat.DOCX)).textInsets();
        assertTrue(word != null && near(word.left(), 7.2) && near(word.top(), 3.6), "DOCX without insets: Word's defaults: " + word);
        byte[] odt = Packages.write(plain, DocumentFormat.ODT);
        // The default room is written per side: LibreOffice ignores the fo:padding shorthand on a frame it reads as a drawing
        // shape, so the text touched the outline.
        String content = Packages.readText(odt, "content.xml");
        assertTrue(content.contains("fo:padding-left=\"0.14cm\"") && !content.contains("fo:padding="), "ODT writes the default room of a box per side");
        odt = Packages.replacePart(odt, "content.xml", content.replaceAll("fo:padding-(left|right|top|bottom)=\"0.14cm\"", ""));
        com.maganati.reglet.PageMargins none = only(Packages.read(odt, DocumentFormat.ODT)).textInsets();
        assertTrue(none != null && near(none.left(), 0) && near(none.top(), 0), "an ODT frame without padding has none: " + none);

        // The PDF lays the text out inside the insets.
        assertTrue(Packages.write(document, DocumentFormat.PDF).length > 0);
    }

    @Test
    void growsWithText() throws IOException {
        // Phase 13c (.NET ded9306): a box that grows with its text (ODT fo:min-height, DOCX a:spAutoFit) was written with a
        // fixed height, and LibreOffice cut off its last lines.
        List<Block> lines = new java.util.ArrayList<>();
        for (int n = 1; n <= 6; n++) {
            lines.add(new Paragraph(new TextRun("Line " + n)));
        }
        DrawingShape tall = new DrawingShape(ShapeKind.TEXT_BOX, pt(100), pt(10), lines, null).withTextInsets(new com.maganati.reglet.PageMargins(pt(0)));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.of(tall.withGrowsWithText(true))));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT, DocumentFormat.RTF)) {
            DrawingShape back = only(Packages.read(Packages.write(document, format), format));
            assertTrue(back.growsWithText() && near(back.height(), 10), format + " keeps a growing box and its least height: " + back.growsWithText() + " " + back.height());
        }

        // The PDF draws all six lines; clipped at 10 pt it showed one (the text is in the page either way, so the picture tells).
        byte[] grown = png(new PortableDocument(new DocumentMetadata(), new Section(List.of(tall.withGrowsWithText(true)))));
        byte[] clipped = png(new PortableDocument(new DocumentMetadata(), new Section(List.of(tall))));
        assertFalse(java.util.Arrays.equals(grown, clipped), "the PDF draws more of a box that grows with its text");
    }

    private static byte[] png(PortableDocument document) throws IOException {
        return com.maganati.reglet.imaging.PdfRasterizer.renderPage(new java.io.ByteArrayInputStream(Packages.write(document, DocumentFormat.PDF)), 1,
                new com.maganati.reglet.imaging.PdfRasterOptions().withResolution(72)).png();
    }

    @Test
    void holdsTablesAndLists() throws IOException {
        // .NET a940eb0: a text box holds lists and tables (Word's own templates such as EquityLetter.dotx and LibreOffice's
        // business cards put tables in boxes); they were read as their paragraphs, so the table was flattened.
        com.maganati.reglet.TableBlock table = new com.maganati.reglet.TableBlock(List.of(
                new com.maganati.reglet.TableRow(new com.maganati.reglet.TableCell("Name"), new com.maganati.reglet.TableCell("Ada")),
                new com.maganati.reglet.TableRow(new com.maganati.reglet.TableCell("Phone"), new com.maganati.reglet.TableCell("123"))));
        com.maganati.reglet.ListBlock list = new com.maganati.reglet.ListBlock("B", List.of(new com.maganati.reglet.ListItem(new Paragraph(new TextRun("First"))),
                new com.maganati.reglet.ListItem(new Paragraph(new TextRun("Second")))));
        DrawingShape box = new DrawingShape(ShapeKind.TEXT_BOX, pt(200), pt(120), List.of(new Paragraph(new TextRun("Card")), table, list), null)
                .withWrap(ImageWrap.SQUARE).withOutline(Color.fromRgb(200, 0, 0));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.of(box, new Paragraph(new TextRun("After")))))
                .withNumbering(List.of(new com.maganati.reglet.NumberingDefinition("B", List.of(new com.maganati.reglet.NumberingLevel().withKind(com.maganati.reglet.ListKind.BULLET)))));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT, DocumentFormat.RTF, DocumentFormat.HTML)) {
            // HTML writes boxes in a positioned area only.
            PortableDocument source = format != DocumentFormat.HTML ? document : document.withSections(List.of(new Section(List.of(
                    new PositionedArea(pt(220), pt(140), List.of(new DrawingShape(ShapeKind.TEXT_BOX, pt(200), pt(120), box.content(), null)))))));
            byte[] bytes = Packages.write(source, format);
            List<String> errors = format == DocumentFormat.DOCX ? PackageValidators.docx(bytes) : format == DocumentFormat.ODT ? PackageValidators.odt(bytes) : List.of();
            assertTrue(errors.isEmpty(), format + ": a box with a table is valid: " + errors);
            PortableDocument read = Packages.read(bytes, format);
            List<Block> all = read.sections().stream().flatMap(section -> section.blocks().stream()).toList();
            DrawingShape back = all.stream().filter(DrawingShape.class::isInstance).map(DrawingShape.class::cast).findFirst()
                    .orElseGet(() -> all.stream().filter(PositionedArea.class::isInstance).flatMap(area -> ((PositionedArea) area).items().stream()).findFirst().orElse(null));
            List<com.maganati.reglet.TableBlock> tables = back == null ? List.of() : back.content().stream()
                    .filter(com.maganati.reglet.TableBlock.class::isInstance).map(com.maganati.reglet.TableBlock.class::cast).toList();
            List<com.maganati.reglet.ListBlock> lists = back == null ? List.of() : back.content().stream()
                    .filter(com.maganati.reglet.ListBlock.class::isInstance).map(com.maganati.reglet.ListBlock.class::cast).toList();
            assertTrue(tables.size() == 1 && tables.get(0).rows().size() == 2 && tables.get(0).rows().get(1).cells().size() == 2
                    && lists.size() == 1 && lists.get(0).items().size() == 2, format + " keeps the table and the list of a text box: " + (back == null ? null : back.content()));
            if (format == DocumentFormat.ODT) {
                // A Writer text frame (parent "Frame"): LibreOffice reads any other frame as a drawing shape and drops the
                // table. Its outline is the frame's border; the column styles are laid out across the box and declared.
                String xml = Packages.readText(bytes, "content.xml");
                assertTrue(Packages.readText(bytes, "styles.xml").contains("style:name=\"Frame\"") && xml.contains("style:parent-style-name=\"Frame\"")
                        && xml.contains("fo:border=\"0.035cm solid #C80000\""), "ODT: the box is a text frame with its outline as border");
                java.util.regex.Matcher used = java.util.regex.Pattern.compile("table:style-name=\"(co[^\"]+)\"").matcher(xml);
                while (used.find()) {
                    assertTrue(xml.contains("style:name=\"" + used.group(1) + "\""), "ODT: the column style " + used.group(1) + " of a table in a box is declared");
                }
                assertEquals(Color.fromRgb(200, 0, 0), back.outline(), "ODT: the outline of the frame is read back");
            }
        }

        // The PDF lays the table out inside the box.
        String text = new String(Packages.write(Packages.read(Packages.write(document, DocumentFormat.PDF), DocumentFormat.PDF), DocumentFormat.TEXT), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(text.contains("Phone") && text.contains("Second"), "the PDF draws the table and the list of the box: " + text);
        assertThrows(IllegalArgumentException.class, () -> new DrawingShape(ShapeKind.LINE, pt(100), pt(0), List.of(table), null), "a label holds no table");
    }

    private static DrawingShape only(PortableDocument document) {
        List<DrawingShape> shapes = document.sections().get(0).blocks().stream().filter(DrawingShape.class::isInstance).map(DrawingShape.class::cast).toList();
        assertEquals(1, shapes.size(), shapes.toString());
        return shapes.get(0);
    }

    private static boolean near(Length length, double points) {
        return Math.abs(length.points() - points) < 0.05;
    }

    @Test
    void keepsArrowSizes() throws IOException {
        DrawingShape sized = new DrawingShape(ShapeKind.LINE, pt(100), pt(0)).withOutline(Color.BLACK).withOutlineWidth(pt(2))
                .withStartArrow(ShapeArrow.TRIANGLE).withStartArrowWidth(ShapeArrowSize.LARGE).withStartArrowLength(ShapeArrowSize.SMALL)
                .withEndArrow(ShapeArrow.STEALTH).withEndArrowWidth(ShapeArrowSize.SMALL).withEndArrowLength(ShapeArrowSize.SMALL);
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.of(sized)));
        java.util.function.Function<DrawingShape, String> sizes = shape ->
                shape.startArrowWidth() + "/" + shape.startArrowLength() + " " + shape.endArrowWidth() + "/" + shape.endArrowLength();

        byte[] docx = write(document, DocumentFormat.DOCX);
        String body = entry(docx, "word/document.xml");
        assertTrue(body.contains("<a:headEnd type=\"triangle\" w=\"lg\" len=\"sm\""), body);
        assertEquals("LARGE/SMALL SMALL/SMALL", sizes.apply(shapesOf(read(docx, DocumentFormat.DOCX).document().sections().get(0).blocks()).get(0)));

        // ODT has the width of a marker only; the length follows it, and a length of its own is reported.
        ByteArrayOutputStream odt = new ByteArrayOutputStream();
        WriteResult odtResult = DocumentWriter.write(document, odt, DocumentFormat.ODT);
        assertTrue(odtResult.warnings().stream().anyMatch(warning -> warning.message().contains("length of an arrowhead")), odtResult.warnings().toString());
        assertEquals("LARGE/LARGE SMALL/SMALL", sizes.apply(shapesOf(read(odt.toByteArray(), DocumentFormat.ODT).document().sections().get(0).blocks()).get(0)));

        // In the PDF a filled head covers the end of the line: the line stops short of the tips.
        String stream = PdfStreams.decompress(write(document, DocumentFormat.PDF));
        java.util.regex.Matcher stroke = java.util.regex.Pattern.compile("([\\d.]+) ([\\d.]+) m\n([\\d.]+) ([\\d.]+) l\nS").matcher(stream);
        assertTrue(stroke.find(), stream);
        // Both heads are small along the line: 2 x 2 pt (more than the least 0.2 cm x 2/3); a triangle cuts 0.8 of it, a stealth 0.5.
        assertEquals(72 + 0.8 * 4, Double.parseDouble(stroke.group(1)), 0.05, stream);
        assertEquals(172 - 0.5 * 4, Double.parseDouble(stroke.group(3)), 0.05, stream);

        // A VML line (Word 2007 and older): its ends, outline and arrows, drawn backwards so that its ends swap.
        byte[] plain = write(new PortableDocument(new DocumentMetadata(), new Section(List.of(new Paragraph(new TextRun("VMLLINE"))))), DocumentFormat.DOCX);
        String xml = entry(plain, "word/document.xml").replaceAll("<w:r>(?:(?!<w:r>).)*?VMLLINE</w:t></w:r>",
                "<w:r><w:pict><v:line xmlns:v=\"urn:schemas-microsoft-com:vml\" from=\"120pt,10pt\" to=\"20pt,10pt\" strokecolor=\"#FF0000\" strokeweight=\"1.5pt\">"
                        + "<v:stroke dashstyle=\"dash\" startarrow=\"block\" startarrowwidth=\"wide\" endarrow=\"oval\" endarrowlength=\"short\"/></v:line></w:pict></w:r>");
        ReadResult vmlRead = read(rezip(plain, "word/document.xml", xml), DocumentFormat.DOCX);
        List<DrawingShape> vml = shapesOf(vmlRead.document().sections().get(0).blocks());
        assertEquals(1, vml.size(), vmlRead.warnings().toString());
        DrawingShape line = vml.get(0);
        assertEquals(ShapeKind.LINE, line.kind());
        assertEquals(ShapeDash.DASH, line.dash());
        assertEquals(List.of(ShapeArrow.OVAL, ShapeArrow.TRIANGLE), List.of(line.startArrow(), line.endArrow()));
        assertEquals("MEDIUM/SMALL LARGE/MEDIUM", sizes.apply(line));
        assertEquals(100, line.width().points(), 1e-9);
        assertEquals(0, line.height().points(), 1e-9);
        assertEquals(Color.fromHex("#FF0000"), line.outline());
        assertEquals(1.5, line.outlineWidth().points(), 1e-9);
    }

    private static DrawingShape placed(HorizontalFloatAlignment across, VerticalFloatAlignment down, double dx, double dy) {
        return new DrawingShape(ShapeKind.LINE, pt(100), pt(0), List.of(new Paragraph(new TextRun("Lbl"))), null).withOutline(Color.BLACK)
                .withLabelHorizontalAlignment(across).withLabelVerticalAlignment(down).withLabelOffsetX(pt(dx)).withLabelOffsetY(pt(dy));
    }

    private static double labelX(DrawingShape shape) throws IOException {
        String stream = PdfStreams.decompress(write(new PortableDocument(new DocumentMetadata(), new Section(List.of(shape))), DocumentFormat.PDF));
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("([\\d.]+) [\\d.]+ Td").matcher(stream.substring(0, stream.indexOf("(Lbl) Tj")));
        String last = null;
        while (matcher.find()) {
            last = matcher.group(1);
        }
        return Double.parseDouble(last);
    }

    private static String html(PositionedArea area) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        DocumentWriter.write(new PortableDocument(new DocumentMetadata(), new Section(List.of(area))), buffer, DocumentFormat.HTML);
        return buffer.toString(java.nio.charset.StandardCharsets.UTF_8);
    }

    private static long count(String content, String operator) {
        return content.lines().filter(line -> line.equals(operator) || line.endsWith(" " + operator)).count();
    }

    private static String entry(byte[] zip, String name) throws IOException {
        try (java.util.zip.ZipInputStream input = new java.util.zip.ZipInputStream(new ByteArrayInputStream(zip))) {
            for (java.util.zip.ZipEntry entry = input.getNextEntry(); entry != null; entry = input.getNextEntry()) {
                if (entry.getName().equals(name)) {
                    return new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                }
            }
        }
        throw new IOException("no " + name);
    }

    private static byte[] rezip(byte[] zip, String name, String replacement) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (java.util.zip.ZipInputStream input = new java.util.zip.ZipInputStream(new ByteArrayInputStream(zip));
                java.util.zip.ZipOutputStream target = new java.util.zip.ZipOutputStream(output)) {
            for (java.util.zip.ZipEntry entry = input.getNextEntry(); entry != null; entry = input.getNextEntry()) {
                byte[] data = entry.getName().equals(name) ? replacement.getBytes(java.nio.charset.StandardCharsets.UTF_8) : input.readAllBytes();
                target.putNextEntry(new java.util.zip.ZipEntry(entry.getName()));
                target.write(data);
                target.closeEntry();
            }
        }
        return output.toByteArray();
    }
}
