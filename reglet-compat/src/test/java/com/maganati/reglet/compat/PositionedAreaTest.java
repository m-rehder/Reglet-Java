package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.Length;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.PositionedArea;
import com.maganati.reglet.Section;
import com.maganati.reglet.ShapeKind;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.pdf.PdfDocumentReader;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfHtmlOptions;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Port of PositionedAreaChecks: items at fixed places in a block of fixed height, in every writer and the HTML reader. */
class PositionedAreaTest {
    private static Length p(double points) {
        return Length.fromPoints(points);
    }

    private static Paragraph text(String text) {
        return new Paragraph(new TextRun(text));
    }

    private static DrawingShape box(String text, double x, double y) {
        return new DrawingShape(ShapeKind.TEXT_BOX, p(100), p(20), List.of(text(text)), null).withOffsetX(p(x)).withOffsetY(p(y));
    }

    static PositionedArea sample() {
        return new PositionedArea(p(400), p(100), List.of(
                box("Alpha", 0, 0),
                box("Beta", 200, 50),
                new DrawingShape(ShapeKind.RECTANGLE, p(50), p(10)).withOffsetX(p(0)).withOffsetY(p(80)).withOutline(new Color(0, 0, 0)).withFill(new Color(232, 238, 244)),
                new DrawingShape(ShapeKind.LINE, p(120), p(0)).withOffsetX(p(250)).withOffsetY(p(95)).withOutline(new Color(0, 0, 0))));
    }

    private static PortableDocument document(boolean withArea) {
        return new PortableDocument(new DocumentMetadata(), new Section(withArea
                ? List.<Block>of(text("Before"), sample(), text("After"))
                : List.<Block>of(text("Before"), text("After"))));
    }

    @Test
    void rejectsInvalidAreas() {
        assertThrows(IllegalArgumentException.class, () -> new PositionedArea(p(0), p(10), List.of()), "a width of zero");
        assertThrows(IllegalArgumentException.class, () -> new PositionedArea(p(10), p(-1), List.of()), "a negative height");
        assertThrows(IllegalArgumentException.class, () -> new PositionedArea(p(10), p(10), List.of(box("x", -1, 0))), "a negative offset");
        assertThrows(IllegalArgumentException.class, () -> new PositionedArea(p(10), p(10), Collections.nCopies(PositionedArea.MAX_ITEMS + 1, box("x", 0, 0))), "too many items");
        assertEquals(0, new PositionedArea(p(10), p(10), List.of()).items().size(), "an empty area is allowed");
    }

    /** The text of the items lands at their offsets (no inset), and the area takes exactly its height. */
    @Test
    void pdfPlacesItemsExactly() throws IOException {
        Map<String, double[]> with = positions(document(true));
        Map<String, double[]> without = positions(document(false));
        assertTrue(Math.abs(with.get("Alpha")[0] - with.get("Before")[0]) < 0.01, "the first item starts at the area's left edge");
        assertTrue(Math.abs(with.get("Beta")[0] - with.get("Alpha")[0] - 200) < 0.01 && Math.abs(with.get("Beta")[1] - with.get("Alpha")[1] - 50) < 0.01,
                "the second item is 200 pt right and 50 pt down");
        assertTrue(Math.abs(with.get("After")[1] - without.get("After")[1] - 100) < 0.01,
                "the area takes exactly its height: " + with.get("After")[1] + " vs " + without.get("After")[1]);

        byte[] pdf = Packages.write(document(true), DocumentFormat.PDF);
        List<String> texts = new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(pdf));
        assertTrue(texts.size() == 1 && texts.get(0).contains("Alpha") && texts.get(0).contains("Beta"), "the text is in the PDF");
    }

    /** The left edge and baseline of each word in the paged HTML, which takes them from the PDF. */
    private static Map<String, double[]> positions(PortableDocument document) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        new PdfDocumentWriter().writeHtml(document, output, PdfWriteOptions.DEFAULT, PdfHtmlOptions.DEFAULT);
        String html = output.toString(StandardCharsets.UTF_8);
        Map<String, double[]> positions = new HashMap<>();
        Matcher match = Pattern.compile("<text[^>]* x=\"([-\\d.]+)\" y=\"([-\\d.]+)\"[^>]*>([^<]+)</text>").matcher(html);
        while (match.find()) {
            positions.putIfAbsent(match.group(3).trim(), new double[] {Double.parseDouble(match.group(1)), Double.parseDouble(match.group(2))});
        }
        for (String word : List.of("Before", "After")) {
            assertTrue(positions.containsKey(word), "\"" + word + "\" in the paged HTML: " + positions.keySet());
        }
        return positions;
    }

    @Test
    void docxAndOdtWriteAGroup() {
        String xml = Packages.readText(Packages.write(document(true), DocumentFormat.DOCX), "word/document.xml");
        assertTrue(xml.contains("<wpg:wgp") && xml.contains("name=\"Area "), "DOCX: a group named as an area");
        assertEquals(4, Pattern.compile("<wps:wsp[ >]").matcher(xml).results().count(), "DOCX: four shapes");
        assertTrue(xml.contains("lIns=\"0\"") && xml.contains("w:after=\"0\""), "DOCX: no text inset, no space after the area");
        assertTrue(xml.contains("Alpha") && xml.contains("Beta"), "DOCX: the text");

        String content = Packages.readText(Packages.write(document(true), DocumentFormat.ODT), "content.xml");
        assertTrue(content.contains("<draw:g ") && content.contains("Beta"), "ODT: a group with the text");
    }

    @Test
    void htmlWritesAndReadsTheArea() {
        String html = new String(Packages.write(document(true), DocumentFormat.HTML), StandardCharsets.UTF_8);
        assertTrue(html.contains("<div class=\"area\" style=\"position:relative;width:400pt;height:100pt\">"), "HTML: the area: " + html);
        assertTrue(html.contains("left:200pt;top:50pt;width:100pt;height:20pt"), "HTML: the second item at its place");
        assertTrue(html.contains("border-top:1pt solid #000000"), "HTML: the line as a border");

        List<Block> read = Packages.read(html.getBytes(StandardCharsets.UTF_8), DocumentFormat.HTML).sections().get(0).blocks();
        List<PositionedArea> areas = read.stream().filter(PositionedArea.class::isInstance).map(PositionedArea.class::cast).toList();
        assertEquals(1, areas.size());
        PositionedArea area = areas.get(0);
        assertTrue(area.width().points() == 400 && area.height().points() == 100 && area.items().size() == 4,
                "HTML round trip: " + area.width().points() + " x " + area.height().points() + ", " + area.items().size() + " items");
        DrawingShape beta = area.items().get(1);
        List<TextRun> runs = ((Paragraph) beta.content().get(0)).inlines().stream().filter(TextRun.class::isInstance).map(TextRun.class::cast).toList();
        assertTrue(beta.kind() == ShapeKind.TEXT_BOX && beta.offsetX().points() == 200 && beta.offsetY().points() == 50 && beta.width().points() == 100
                && beta.height().points() == 20 && runs.size() == 1 && runs.get(0).text().equals("Beta"), "HTML round trip: the text box keeps place, size and text");
        DrawingShape rectangle = area.items().get(2);
        assertTrue(rectangle.kind() == ShapeKind.RECTANGLE && new Color(232, 238, 244).equals(rectangle.fill()) && new Color(0, 0, 0).equals(rectangle.outline()),
                "HTML round trip: the rectangle keeps fill and outline");
        assertTrue(area.items().get(3).kind() == ShapeKind.LINE && area.items().get(3).width().points() == 120, "HTML round trip: the line");
        assertEquals(2, read.stream().filter(Paragraph.class::isInstance).count(), "the paragraphs around the area stay paragraphs");
    }

    @Test
    void htmlReadsMillimetres() {
        String html = """
                <html><body>
                <div style="position:relative;width:170mm;height:30mm">
                  <p style="position:absolute;left:10mm;top:5mm;width:50mm;height:6mm">Window address</p>
                  <div style="position:absolute;left:100mm;top:0;width:60mm;height:20mm;border:0.5pt solid #333333"><p>Invoice</p><p><b>Number</b></p></div>
                </div>
                <p style="margin-left:1cm">Indented by a centimetre</p>
                </body></html>
                """;
        List<Block> blocks = Packages.read(html.getBytes(StandardCharsets.UTF_8), DocumentFormat.HTML).sections().get(0).blocks();
        List<PositionedArea> areas = blocks.stream().filter(PositionedArea.class::isInstance).map(PositionedArea.class::cast).toList();
        assertEquals(1, areas.size());
        PositionedArea area = areas.get(0);
        assertTrue(near(area.width().points(), 170) && near(area.height().points(), 30), "the area's size in mm");
        assertTrue(near(area.items().get(0).offsetX().points(), 10) && near(area.items().get(0).offsetY().points(), 5) && near(area.items().get(0).width().points(), 50),
                "the item's place in mm");
        assertTrue(area.items().get(1).content().size() == 2 && area.items().get(1).outlineWidth().points() == 0.5
                && new Color(0x33, 0x33, 0x33).equals(area.items().get(1).outline()), "a box with two paragraphs and a border");
        List<Paragraph> paragraphs = blocks.stream().filter(Paragraph.class::isInstance).map(Paragraph.class::cast).toList();
        assertEquals(1, paragraphs.size());
        Length indent = paragraphs.get(0).style().leftIndent();
        assertTrue(near(indent != null ? indent.points() : 0, 10), "cm works outside areas too: " + indent);
    }

    private static boolean near(double value, double millimetres) {
        return Math.abs(value - millimetres * 72 / 25.4) < 0.01;
    }
}
