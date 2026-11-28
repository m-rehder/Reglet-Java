package com.maganati.reglet.examples;

import com.maganati.reglet.Barcode;
import com.maganati.reglet.BarcodeSymbology;
import com.maganati.reglet.Block;
import com.maganati.reglet.Chart;
import com.maganati.reglet.ChartKind;
import com.maganati.reglet.ChartLegendPosition;
import com.maganati.reglet.ChartSeries;
import com.maganati.reglet.Diagram;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.Equation;
import com.maganati.reglet.FlowConnector;
import com.maganati.reglet.FlowNode;
import com.maganati.reglet.FlowNodeKind;
import com.maganati.reglet.FlowSide;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ImageWrap;
import com.maganati.reglet.Length;
import com.maganati.reglet.MathDelimiter;
import com.maganati.reglet.MathFraction;
import com.maganati.reglet.MathNary;
import com.maganati.reglet.MathNode;
import com.maganati.reglet.MathRadical;
import com.maganati.reglet.MathRow;
import com.maganati.reglet.MathScript;
import com.maganati.reglet.MathText;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.QrErrorCorrection;
import com.maganati.reglet.Section;
import com.maganati.reglet.ShapeDash;
import com.maganati.reglet.ShapeKind;
import com.maganati.reglet.TextRun;
import java.util.List;

/** Graphics: pictures, shapes, charts, barcodes, flow diagrams and formulas. */
public final class Graphics {
    private Graphics() {}

    /** The examples of this category. */
    public static List<Example> all() {
        return List.of(
            Example.of("graphics", "pictures", "A picture in the text, one scaled to a width and one with text flowing around it.", Graphics::pictures),
            Example.of("graphics", "shapes", "Rectangles, an ellipse, a dashed line and a text box.", Graphics::shapes),
            Example.of("graphics", "charts", "Column, line and pie charts that Word and LibreOffice can still edit.", Graphics::charts),
            Example.of("graphics", "barcodes", "A QR code, an EAN-13 and a Code 128 barcode, drawn as vector shapes.", Graphics::barcodes),
            Example.of("graphics", "flow-diagram", "A flow chart with start, steps, a decision and labelled arrows.", Graphics::flowDiagram),
            Example.of("graphics", "formulas", "Fractions, roots, sums and integrals as real, editable formulas.", Graphics::formulas));
    }

    private static PortableDocument pictures() {
        byte[] picture = Assets.gradientPng(320, 200);
        List<Block> blocks = List.of(
            new Heading(HeadingLevel.LEVEL1, new TextRun("Pictures")),
            new Paragraph(new TextRun("In its own size:")),
            new ImageBlock(picture, ImageMediaType.PNG).withAltText("A petrol and orange colour gradient"),
            new Paragraph(new TextRun("Scaled to 5 cm wide, the height follows:")),
            new ImageBlock(picture, ImageMediaType.PNG).withWidth(Length.fromCentimeters(5)).withAltText("The gradient, smaller"),
            new ImageBlock(picture, ImageMediaType.PNG).withWidth(Length.fromCentimeters(4)).withWrap(ImageWrap.SQUARE).withAltText("The gradient beside the text"),
            new Paragraph(new TextRun("The text flows around this picture. " + Words.paragraph(9, 80))));
        return new PortableDocument(new DocumentMetadata().withTitle("Pictures"), new Section(blocks));
    }

    private static PortableDocument shapes() {
        List<Block> blocks = List.of(
            new Heading(HeadingLevel.LEVEL1, new TextRun("Shapes")),
            new Paragraph(new TextRun("Shapes are vector drawings; Word and LibreOffice can still move and edit them.")),
            new DrawingShape(ShapeKind.RECTANGLE, cm(6), cm(1.5)).withFill(Assets.PETROL),
            new DrawingShape(ShapeKind.ROUND_RECTANGLE, cm(6), cm(1.5)).withFill(Assets.TINT).withOutline(Assets.PETROL),
            new DrawingShape(ShapeKind.ELLIPSE, cm(3), cm(3)).withFill(Assets.ACCENT),
            new DrawingShape(ShapeKind.LINE, cm(10), Length.ZERO).withOutline(Assets.PETROL).withDash(ShapeDash.DASH).withOutlineWidth(Length.fromPoints(2)),
            new DrawingShape(ShapeKind.TEXT_BOX, cm(10), cm(2.5),
                List.of(new Paragraph(new TextRun("A text box holds its own paragraphs. It is useful for a pull quote or a note beside the text.").withItalic(true))),
                null)
                .withOutline(Assets.ACCENT));
        return new PortableDocument(new DocumentMetadata().withTitle("Shapes"), new Section(blocks));
    }

    private static Length cm(double value) {
        return Length.fromCentimeters(value);
    }

    private static PortableDocument charts() {
        List<String> months = List.of("Jan", "Feb", "Mar", "Apr", "May", "Jun");
        Chart column = new Chart(ChartKind.COLUMN, List.of(
                new ChartSeries("2025", List.of(12.0, 15.0, 14.0, 18.0, 21.0, 24.0)).withColor(Assets.TINT),
                new ChartSeries("2026", List.of(14.0, 17.0, 19.0, 22.0, 26.0, 29.0)).withColor(Assets.PETROL)), months)
            .withTitle("Visitors (thousands)").withValueAxisTitle("Visitors");
        Chart line = new Chart(ChartKind.LINE, List.of(new ChartSeries("Temperature", List.of(3.1, 4.5, 8.2, 12.6, 16.9, 20.4)).withColor(Assets.ACCENT)), months)
            .withTitle("Average temperature (°C)");
        Chart pie = new Chart(ChartKind.PIE, List.of(new ChartSeries("Share", List.of(45.0, 30.0, 15.0, 10.0))), List.of("Print", "Web", "Mobile", "Other"))
            .withTitle("Readers by channel").withLegend(ChartLegendPosition.RIGHT);

        return new PortableDocument(new DocumentMetadata().withTitle("Charts"), new Section(List.of(
            new Heading(HeadingLevel.LEVEL1, new TextRun("Charts")), column, line, pie)));
    }

    private static PortableDocument barcodes() {
        List<Block> blocks = List.of(
            new Heading(HeadingLevel.LEVEL1, new TextRun("Barcodes")),
            new Paragraph(new TextRun("QR code with a web address:")),
            Barcode.create(BarcodeSymbology.QR_CODE, "https://maganati.com", Length.fromMillimeters(0.8), null, null, null, QrErrorCorrection.MEDIUM),
            new Paragraph(new TextRun("EAN-13 (the check digit is computed):")),
            Barcode.create(BarcodeSymbology.EAN13, "400638133393" + Barcode.eanCheckDigit("400638133393")),
            new Paragraph(new TextRun("Code 128 with letters and digits:")),
            Barcode.create(BarcodeSymbology.CODE128, "REGLET-2026-0042", null, null, Assets.PETROL, null, QrErrorCorrection.MEDIUM));
        return new PortableDocument(new DocumentMetadata().withTitle("Barcodes"), new Section(blocks));
    }

    private static Length p(double points) {
        return Length.fromPoints(points);
    }

    private static FlowNode node(String id, FlowNodeKind kind, String text, double x, double y, double width) {
        return new FlowNode(id, kind, text, p(x), p(y), p(width), p(44)).withFill(Assets.TINT).withOutline(Assets.PETROL);
    }

    private static PortableDocument flowDiagram() {
        Diagram diagram = new Diagram(p(420), p(330),
            List.of(
                node("order", FlowNodeKind.TERMINATOR, "Order received", 140, 0, 130),
                node("stock", FlowNodeKind.DECISION, "In stock?", 140, 80, 130),
                node("ship", FlowNodeKind.PROCESS, "Pack and ship", 140, 180, 130),
                node("reorder", FlowNodeKind.PROCESS, "Reorder from supplier", 300, 80, 120),
                node("done", FlowNodeKind.TERMINATOR, "Done", 140, 280, 130)),
            List.of(
                new FlowConnector("order", FlowSide.BOTTOM, "stock", FlowSide.TOP),
                new FlowConnector("stock", FlowSide.BOTTOM, "ship", FlowSide.TOP).withLabel("Yes"),
                new FlowConnector("stock", FlowSide.RIGHT, "reorder", FlowSide.LEFT).withLabel("No"),
                new FlowConnector("reorder", FlowSide.BOTTOM, "ship", FlowSide.RIGHT).withDash(ShapeDash.DASH),
                new FlowConnector("ship", FlowSide.BOTTOM, "done", FlowSide.TOP)))
            .withAltText("How an order is handled");

        return new PortableDocument(new DocumentMetadata().withTitle("Flow diagram"), new Section(List.of(
            new Heading(HeadingLevel.LEVEL1, new TextRun("Order handling")), diagram)));
    }

    private static MathNode t(String text) {
        return new MathText(text);
    }

    private static MathRow r(MathNode... items) {
        return new MathRow(List.of(items));
    }

    private static MathNode squared(String base) {
        return new MathScript(t(base), t("2"), null);
    }

    private static PortableDocument formulas() {
        Equation quadratic = new Equation(r(t("x"), t("="),
            new MathFraction(r(t("−"), t("b"), t("±"), new MathRadical(r(squared("b"), t("−"), t("4"), t("a"), t("c")))), r(t("2"), t("a")))))
            .withAltText("The quadratic formula");
        Equation series = new Equation(r(new MathNary('∑', squared("k"), r(t("k"), t("="), t("1")), t("n")), t("="),
            new MathFraction(r(t("n"), new MathDelimiter('(', ')', List.of(r(t("n"), t("+"), t("1")))),
                new MathDelimiter('(', ')', List.of(r(t("2"), t("n"), t("+"), t("1"))))), t("6"))));
        Equation integral = new Equation(r(new MathNary('∫', r(squared("x"), t("d"), t("x")), t("0"), t("1")), t("="),
            new MathFraction(t("1"), t("3"))));

        return new PortableDocument(new DocumentMetadata().withTitle("Formulas"), new Section(List.of(
            new Heading(HeadingLevel.LEVEL1, new TextRun("Formulas")),
            new Paragraph(new TextRun("Formulas are written as Office Math in Word and as MathML in LibreOffice, so they stay editable.")),
            quadratic, series, integral)));
    }
}
