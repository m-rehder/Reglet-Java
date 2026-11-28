package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.DocumentWriteException;
import com.maganati.reglet.Equation;
import com.maganati.reglet.FontException;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.LengthUnit;
import com.maganati.reglet.MathDelimiter;
import com.maganati.reglet.MathFraction;
import com.maganati.reglet.MathNary;
import com.maganati.reglet.MathNode;
import com.maganati.reglet.MathRadical;
import com.maganati.reglet.MathRow;
import com.maganati.reglet.MathScript;
import com.maganati.reglet.MathText;
import com.maganati.reglet.MathTextStyle;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.RegletError;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.internal.PackagePath;
import com.maganati.reglet.internal.TableLayout;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Ports of CoreModelChecks and EquationChecks (ADR-0031). */
class CoreModelAndEquationTest {
    // --- CoreModelChecks -----------------------------------------------------------------------------------------

    @Test
    void copiesInputsAndRejectsNulls() {
        byte[] source = {1, 2, 3};
        ImageBlock image = new ImageBlock(source, ImageMediaType.PNG);
        source[0] = 9;
        image.data()[0] = 8;
        assertEquals(1, image.data()[0], "the image copies its bytes and does not expose them");
        List<String> keywords = new ArrayList<>(List.of("original"));
        DocumentMetadata metadata = new DocumentMetadata().withKeywords(keywords);
        keywords.set(0, "changed");
        assertEquals("original", metadata.keywords().get(0));
        List<Length> widths = new ArrayList<>(List.of(Length.fromCentimeters(3)));
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell("Value")))).withColumnWidths(widths);
        widths.set(0, Length.fromCentimeters(5));
        assertEquals(Length.fromCentimeters(3), table.columnWidths().get(0));
        Section section = new Section(new Paragraph(new TextRun("Text")));
        assertThrows(RuntimeException.class, () -> new PortableDocument(new DocumentMetadata(), Arrays.asList(section, null)));
        assertThrows(RuntimeException.class, () -> new Section(Arrays.asList((Block) null)));
        assertThrows(RuntimeException.class, () -> new Paragraph(Arrays.asList((Inline) null)));
        assertThrows(RuntimeException.class, () -> new DocumentMetadata().withKeywords(Arrays.asList((String) null)));
        assertThrows(RuntimeException.class, () -> new TableBlock(Arrays.asList((TableRow) null)));
    }

    @Test
    void rejectsInvalidProperties() {
        Paragraph paragraph = new Paragraph(new TextRun("Text"));
        assertThrows(NullPointerException.class, () -> new PortableDocument(new DocumentMetadata(), new Section(paragraph)).withDefaults(null));
        assertThrows(NullPointerException.class, () -> new Section(paragraph).withPageSize(null));
        assertThrows(NullPointerException.class, () -> new Paragraph(new TextRun("Text")).withStyle(null));
        assertThrows(IllegalArgumentException.class, () -> new ImageBlock(new byte[] {1}, ImageMediaType.PNG).withWidth(Length.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new TextRun("Text").withFontSize(Length.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new TableBlock(List.of()).withColumnWidths(List.of(Length.ZERO)));
        assertThrows(NullPointerException.class, () -> new Heading(null, new TextRun("Title"))); // C#: undefined enum values
        assertThrows(NullPointerException.class, () -> new Section(paragraph).withOrientation(null));
        assertThrows(NullPointerException.class, () -> PdfWriteOptions.DEFAULT.withUnsupportedContent(null));
    }

    @Test
    void convertsLengthsColorsAndDefaults() {
        assertEquals(25.4, Length.fromInches(1).to(LengthUnit.MILLIMETERS), 1e-10);
        assertEquals(new Color(0x1A, 0x2B, 0x3C), Color.fromHex("#1A2B3C"));
        assertThrows(IllegalArgumentException.class, () -> Color.fromHex("#12345G"));
        assertThrows(IllegalArgumentException.class, () -> Color.fromHex(" 12345"));
        assertEquals(72, Length.fromInches(1).points(), 1e-9);
        assertEquals(72, Length.fromMillimeters(25.4).points(), 1e-9);
        assertEquals(72, Length.fromCentimeters(2.54).points(), 1e-9);
        assertEquals(2.54, Length.fromCentimeters(2.54).to(LengthUnit.CENTIMETERS), 1e-9);
        assertEquals(1, new Length(72).to(LengthUnit.INCHES));
        Section section = new Section(new Paragraph(new TextRun("x")));
        assertEquals(PageSize.A4, section.pageSize());
        assertEquals(210 * 72 / 25.4, PageSize.A4.width().points(), 1e-9);
        assertEquals(297 * 72 / 25.4, PageSize.A4.height().points(), 1e-9);
        assertNotEquals(PageSize.A4, PageSize.LETTER);
        assertEquals(PageMargins.NORMAL, section.margins());
        assertTrue(PageMargins.NORMAL.left().points() == 72 && PageMargins.NORMAL.right().points() == 72 && PageMargins.NORMAL.top().points() == 72
                && PageMargins.NORMAL.bottom().points() == 72);
    }

    @Test
    void resolvesTableWidths() throws IOException {
        List<TableRow> rows = List.of(new TableRow(new TableCell("a")));
        TableBlock explicit = new TableBlock(rows).withColumnWidths(List.of(Length.fromPoints(100)));
        double[] widths = TableLayout.resolveColumnWidths(explicit, 3, 400);
        assertTrue(widths.length == 3 && widths[0] == 100 && Math.abs(widths[1] - 150) < 1e-9 && Math.abs(widths[2] - 150) < 1e-9);
        assertArrayEquals(new double[] {150, 150}, TableLayout.resolveColumnWidths(new TableBlock(rows), 2, 300), 1e-9);
        assertThrows(IllegalArgumentException.class, () -> TableLayout.resolveColumnWidths(explicit, 2, 100));
        assertThrows(DocumentValidationException.class, () -> TableLayout.resolveColumnWidths(explicit, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> TableLayout.resolveColumnWidths(new TableBlock(rows).withColumnWidths(List.of(Length.fromPoints(50), Length.fromPoints(50))), 1, 200));
        assertArrayEquals(new double[] {150, 50}, TableLayout.resolveColumnWidths(new TableBlock(rows).withColumnWidths(List.of(Length.fromPoints(300), Length.fromPoints(100))), 2, 200), 1e-9,
                "a too wide full set is scaled down");
        PortableDocument table = new PortableDocument(new DocumentMetadata(), new Section(new TableBlock(List.of(new TableRow(new TableCell("a"), new TableCell("b"))))));
        for (DocumentFormat source : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            PortableDocument read = Packages.read(Packages.write(table, source), source);
            for (DocumentFormat target : List.of(DocumentFormat.DOCX, DocumentFormat.ODT, DocumentFormat.PDF)) {
                DocumentWriter.write(read, new ByteArrayOutputStream(), target);
            }
        }
    }

    @Test
    void snapshotsWarningsAndExposesTheErrorHierarchy() {
        List<WriteWarning> warnings = new ArrayList<>(List.of(new WriteWarning("First warning")));
        WriteResult result = new WriteResult(warnings);
        warnings.add(new WriteWarning("Second warning"));
        assertEquals(1, result.warnings().size());
        assertThrows(UnsupportedOperationException.class, () -> result.warnings().add(new WriteWarning("x")));
        assertInstanceOf(IllegalArgumentException.class, new DocumentValidationException("v"));
        assertInstanceOf(UnsupportedOperationException.class, new UnsupportedFeatureException("u"));
        assertInstanceOf(IOException.class, new DocumentWriteException("w"));
        for (Exception error : List.of(new DocumentValidationException("v"), new UnsupportedFeatureException("u"), new FontException("f"), new ImageException("i"),
                new DocumentWriteException("w"))) {
            assertInstanceOf(RegletError.class, error);
        }
    }

    @Test
    void rejectsUnsafePackagePaths() {
        assertEquals("word/document.xml", PackagePath.validate("word/document.xml"));
        assertEquals("[Content_Types].xml", PackagePath.validate("[Content_Types].xml"));
        assertEquals("_rels/.rels", PackagePath.validate("_rels/.rels"));
        for (String path : List.of("/etc/passwd", "../secret.xml", "word/../../x.xml", "C:/x")) {
            assertThrows(DocumentValidationException.class, () -> PackagePath.validate(path), path);
        }
    }

    // --- EquationChecks ------------------------------------------------------------------------------------------

    private static MathText t(String text) {
        return new MathText(text);
    }

    private static MathRow row(MathNode... items) {
        return new MathRow(List.of(items));
    }

    static Equation quadratic() {
        return new Equation(row(t("x"), t("="), new MathFraction(row(t("−"), t("b"), t("±"), new MathRadical(row(new MathScript(t("b"), t("2"), null), t("−"), t("4"), t("a"), t("c")))),
                row(t("2"), t("a"))))).withAltText("Quadratic formula");
    }

    private static Equation sum() {
        return new Equation(row(new MathNary('∑', new MathScript(t("x"), null, t("i")), new MathRow(List.of(t("i"), t("="), t("1"))), t("n")), t("="),
                new MathNary('∫', row(t("f"), new MathDelimiter('(', ')', List.of(t("t"))), t("d"), t("t")), t("0"), t("1")), t("+"), new MathRadical(t("y"), t("3"))));
    }

    private static PortableDocument equations() {
        return new PortableDocument(new DocumentMetadata(), new Section(List.of(new Paragraph(new TextRun("Before")), quadratic(), sum(), new Paragraph(new TextRun("After")))));
    }

    private static String or(MathNode node) {
        return node == null ? "-" : shape(node);
    }

    /** The kinds of a formula in order, so two trees can be compared. */
    static String shape(MathNode node) {
        return switch (node) {
            case MathText text -> "t[" + text.text() + "|" + text.style() + "]";
            case MathRow row -> "r(" + row.items().stream().map(CoreModelAndEquationTest::shape).collect(Collectors.joining(",")) + ")";
            case MathFraction fraction -> "f(" + shape(fraction.numerator()) + "," + shape(fraction.denominator()) + ")";
            case MathScript script -> "s(" + shape(script.base()) + "," + or(script.subscript()) + "," + or(script.superscript()) + ")";
            case MathRadical radical -> "q(" + shape(radical.radicand()) + "," + or(radical.degree()) + ")";
            case MathNary nary -> "n" + nary.operator() + "(" + or(nary.lower()) + "," + or(nary.upper()) + "," + shape(nary.body()) + ")";
            case MathDelimiter delimiter -> "d" + delimiter.open() + delimiter.close() + "(" + delimiter.items().stream().map(CoreModelAndEquationTest::shape).collect(Collectors.joining(",")) + ")";
            default -> "?";
        };
    }

    private static List<Equation> equationsOf(PortableDocument document) {
        return document.sections().get(0).blocks().stream().filter(Equation.class::isInstance).map(Equation.class::cast).toList();
    }

    @Test
    void rejectsInvalidMathNodes() {
        assertThrows(IllegalArgumentException.class, () -> new MathText(""));
        assertThrows(IllegalArgumentException.class, () -> new MathRow(List.of()));
        assertThrows(IllegalArgumentException.class, () -> new MathScript(t("x"), null, null));
        assertThrows(IllegalArgumentException.class, () -> new MathNary('x', t("y"), null, null));
        assertThrows(IllegalArgumentException.class, () -> new MathDelimiter('x', ')', List.of(t("y"))));
        assertTrue(new MathText("x").style() == MathTextStyle.ITALIC && new MathText("2").style() == MathTextStyle.NORMAL, "automatic style");
        assertThrows(IllegalArgumentException.class, () -> {
            MathNode deep = t("x");
            for (int index = 0; index < 100; index++) {
                deep = new MathScript(deep, t("2"), null);
            }
        });
    }

    @Test
    void writesAndReadsEquations() {
        byte[] docx = Packages.write(equations(), DocumentFormat.DOCX);
        String xml = Packages.readText(docx, "word/document.xml");
        assertTrue(xml.contains("<m:oMathPara") && xml.contains("<m:f>") && xml.contains("<m:rad>") && xml.contains("<m:nary>"));
        PortableDocument fromDocx = Packages.read(docx, DocumentFormat.DOCX);
        List<Equation> docxEquations = equationsOf(fromDocx);
        assertEquals(2, docxEquations.size());
        assertEquals(shape(quadratic().root()), shape(docxEquations.get(0).root()));
        assertEquals(shape(sum().root()), shape(docxEquations.get(1).root()));
        assertEquals(4, fromDocx.sections().get(0).blocks().size());
        byte[] odt = Packages.write(equations(), DocumentFormat.ODT);
        String content = Packages.readText(odt, "Object 1/content.xml");
        assertTrue(content.contains("<math:mfrac>") && content.contains("<math:msqrt>"));
        assertTrue(Packages.readText(odt, "META-INF/manifest.xml").contains("application/vnd.oasis.opendocument.formula"));
        List<Equation> odtEquations = equationsOf(Packages.read(odt, DocumentFormat.ODT));
        assertEquals(2, odtEquations.size());
        assertEquals(shape(quadratic().root()), shape(odtEquations.get(0).root()));
        assertEquals(shape(sum().root()), shape(odtEquations.get(1).root()));
        assertEquals("Quadratic formula", odtEquations.get(0).altText());
        PortableDocument aligned = new PortableDocument(new DocumentMetadata(), new Section(List.of(new Equation(t("a")).withAlignment(TextAlignment.LEFT), new Equation(t("b")),
                new Equation(t("c")).withAlignment(TextAlignment.RIGHT))));
        byte[] alignedBytes = Packages.write(aligned, DocumentFormat.ODT);
        assertTrue(Packages.readText(alignedBytes, "content.xml").contains("<text:p text:style-name=\"MathRight\">"));
        assertEquals(Arrays.asList(TextAlignment.LEFT, null, TextAlignment.RIGHT), equationsOf(Packages.read(alignedBytes, DocumentFormat.ODT)).stream().map(Equation::alignment).toList());
    }

    private static List<String> messages(PortableDocument document, DocumentFormat format) throws IOException {
        return DocumentWriter.write(document, new ByteArrayOutputStream(), format).warnings().stream().map(WriteWarning::message).toList();
    }

    @Test
    void drawsPdfAndReportsInBands() throws IOException {
        assertTrue(new String(Packages.write(equations(), DocumentFormat.PDF), 0, 4, StandardCharsets.ISO_8859_1).equals("%PDF"));
        PortableDocument withHeader = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("x"))).withHeader(new HeaderFooter(List.<Block>of(quadratic()))));
        assertTrue(messages(withHeader, DocumentFormat.DOCX).stream().anyMatch(message -> message.contains("equation in a header")));
        assertTrue(messages(withHeader, DocumentFormat.ODT).stream().anyMatch(message -> message.contains("equation in the header")));
    }

    @Test
    void drawsInTableCells() throws IOException {
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell(List.<Block>of(quadratic())), new TableCell(List.<Block>of(HeadersAnchorsDiagramsTest.sample())))));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(table)));
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(document, pdf, DocumentFormat.PDF);
        assertTrue(result.warnings().stream().noneMatch(warning -> warning.message().contains("not rendered")), result.warnings().toString());
        String text = Packages.read(pdf.toByteArray(), DocumentFormat.PDF).sections().stream().flatMap(section -> section.blocks().stream()).filter(Paragraph.class::isInstance)
                .flatMap(block -> ((Paragraph) block).inlines().stream()).filter(TextRun.class::isInstance).map(run -> ((TextRun) run).text()).collect(Collectors.joining());
        assertTrue(text.contains("Process"), "diagram node text in the cell: " + text);
        assertTrue(pdf.toString(StandardCharsets.ISO_8859_1).contains("/S /Formula"), "formula tagged in the cell");
        byte[] docx = Packages.write(document, DocumentFormat.DOCX);
        PortableDocument back = Packages.read(docx, DocumentFormat.DOCX);
        List<Block> cell = ((TableBlock) back.sections().get(0).blocks().get(0)).rows().get(0).cells().get(0).blocks();
        assertTrue(cell.size() == 1 && cell.get(0) instanceof Equation, cell.toString());
        String xml = Packages.readText(docx, "word/document.xml");
        String group = xml.substring(xml.indexOf("<wpg:wgp"));
        Matcher sizes = Pattern.compile("<w:sz w:val=\"(\\d+)\"").matcher(group);
        int max = 0;
        int count = 0;
        while (sizes.find()) {
            max = Math.max(max, Integer.parseInt(sizes.group(1)));
            count++;
        }
        assertTrue(count > 0 && max < 22, "node text scaled with the diagram");
        assertTrue(group.contains("lIns=\"") && !group.contains("lIns=\"91440\""), "text margins scaled with the diagram");
        String odt = Packages.readText(Packages.write(document, DocumentFormat.ODT), "content.xml");
        Matcher fonts = Pattern.compile("fo:font-size=\"([0-9.]+)pt\"").matcher(odt);
        double maxFont = 0;
        int fontCount = 0;
        while (fonts.find()) {
            maxFont = Math.max(maxFont, Double.parseDouble(fonts.group(1)));
            fontCount++;
        }
        assertTrue(fontCount > 0 && maxFont < 11 && odt.contains("draw:textarea-vertical-align=\"middle\""));
    }
}
