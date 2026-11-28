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
import com.maganati.reglet.ImageWrap;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.Section;
import com.maganati.reglet.ShapeDash;
import com.maganati.reglet.ShapeKind;
import com.maganati.reglet.ShapePathCommand;
import com.maganati.reglet.ShapePathStep;
import com.maganati.reglet.TextRun;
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
}
