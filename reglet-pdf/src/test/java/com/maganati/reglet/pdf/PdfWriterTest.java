package com.maganati.reglet.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.maganati.reglet.*;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.fonts.FontFace;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** The PDF writer against the .NET reference ({@code parity/pdf-sample.net.pdf}, made from the same sample in C#). */
class PdfWriterTest {
    static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAIAAAABCAYAAAD0In+KAAAAEUlEQVR4nGP4z8DwHwQZGBgAJPIF+08CpZgAAAAASUVORK5CYII=");

    /** The ODT writer's sample (tools/port/dotnet-ref/pdf/writer.cs.example builds it in C#). */
    static PortableDocument sample() {
        PortableDocument built = PortableDocument.create().heading("Titel").paragraph(p -> p.text("Normal ").bold("fett ").italic("kursiv"))
                .bulletList("Eins", "Zwei").numberedList("Erstens", "Zweitens").table(t -> t.header("A", "B").row("1", "2")).image(PNG, ImageMediaType.PNG)
                .pageBreak().build();
        Section section = built.sections().get(0);
        List<Block> extra = List.of(new TableOfContents(),
                new Paragraph(List.of(new TextRun("rot").withColor(Color.fromHex("FF0000")).withFontFamily("Arial").withFontSize(Length.fromPoints(14)),
                        new TextRun(" gelb").withHighlight(Color.fromHex("FFFF00")), new TextRun(" schatten").withHighlight(Color.fromHex("123456")),
                        new Bookmark("Ziel"), new TextRun("  zwei  Leer\tTab\nZeile"), new BookmarkEnd("Ziel"), new Hyperlink("https://example.com/a?b=1&c=2", "Link"),
                        new Hyperlink("#Ziel", "intern"), new Footnote(new Paragraph(new TextRun("Fußnote"))),
                        new Footnote(new Paragraph(new TextRun("Endnote"))).withKind(NoteKind.ENDNOTE), new PageRefField("Ziel"),
                        new Comment(1, "Maik", "Ein Kommentar").withDate(OffsetDateTime.of(2026, 11, 27, 10, 0, 0, 0, ZoneOffset.UTC)), new TextRun("kommentiert"),
                        new CommentEnd(1), new TrackedChange(1, TrackedChangeKind.INSERTION, "Maik").withDate(OffsetDateTime.of(2026, 11, 27, 11, 0, 0, 0, ZoneOffset.UTC)),
                        new TextRun("eingefügt"), new TrackedChangeEnd(1), new Field("DOCPROPERTY Title"))),
                new Paragraph(new TextRun("Stil")).withStyle(new ParagraphStyle().withAlignment(TextAlignment.CENTER).withSpaceBefore(Length.fromPoints(12))
                        .withLeftIndent(Length.fromPoints(18)).withFirstLineIndent(Length.fromPoints(-9)).withKeepWithNext(true)
                        .withLineSpacing(LineSpacing.multiple(1.5)).withEastAsianLatinSpacing(false)),
                new DrawingShape(ShapeKind.TEXT_BOX, Length.fromPoints(120), Length.fromPoints(40), List.of(new Paragraph(new TextRun("Box"))), null)
                        .withFill(Color.fromHex("EEEEEE")).withOutline(Color.fromHex("000000")),
                new Equation(new MathFraction(new MathText("a"), new MathText("b"))),
                new Chart(ChartKind.COLUMN, List.of(new ChartSeries("S", List.of(1.0, 2.5, 3.0))), List.of("x", "y", "z")).withTitle("Diagramm"),
                new FormField(FormFieldKind.CHECK_BOX, "ok").withChecked(true), new FormField(FormFieldKind.TEXT, "name"),
                new ImageBlock(PNG, ImageMediaType.PNG).withWrap(ImageWrap.SQUARE).withAltText("schwebend"));
        List<Block> blocks = new ArrayList<>(section.blocks());
        blocks.addAll(extra);
        DocumentMetadata metadata = new DocumentMetadata().withTitle("Probe").withAuthor("Maik").withSubject("Test").withLanguage("de-DE")
                .withKeywords(List.of("a", "b")).withCreated(OffsetDateTime.of(2026, 11, 27, 9, 30, 0, 0, ZoneOffset.ofHours(1)))
                .withCustomProperties(Map.of("Projekt", "Reglet"));
        return new PortableDocument(metadata, List.of(
                section.withBlocks(blocks)
                        .withHeader(new HeaderFooter(new Paragraph(List.of(new TextRun("Seite "), new PageNumberField(), new TextRun(" von "), new PageCountField()))))
                        .withFooter(new HeaderFooter(new Paragraph(new TextRun("Fuß")))),
                new Section(new Paragraph(new TextRun("Zweiter Abschnitt"))).withOrientation(PageOrientation.LANDSCAPE)
                        .withFirstHeader(new HeaderFooter(new Paragraph(new TextRun("Erste")))))).withNumbering(built.numbering());
    }

    static byte[] resource(String name) throws IOException {
        try (InputStream input = PdfWriterTest.class.getResourceAsStream("/parity/" + name)) {
            return input.readAllBytes();
        }
    }

    static void assertSameObjects(byte[] expected, byte[] actual) throws IOException {
        List<String> left = PdfDump.of(expected);
        List<String> right = PdfDump.of(actual);
        Files.write(Path.of("target", "pdf-dump-net.txt"), left);
        Files.write(Path.of("target", "pdf-dump-java.txt"), right);
        for (int i = 0; i < Math.min(left.size(), right.size()); i++) {
            assertEquals(left.get(i), right.get(i), "object entry " + i);
        }
        assertEquals(left.size(), right.size(), "object count");
    }

    @Test
    void sampleMatchesDotNet() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().write(sample(), output);
        Files.write(Path.of("target", "pdf-sample.java.pdf"), output.toByteArray());
        String warnings = new String(resource("pdf-sample.net.pdf.warnings.txt"), StandardCharsets.UTF_8);
        StringBuilder actualWarnings = new StringBuilder();
        result.warnings().forEach(warning -> actualWarnings.append(warning.message()).append('\n'));
        assertEquals(warnings, actualWarnings.toString());
        assertSameObjects(resource("pdf-sample.net.pdf"), output.toByteArray());
        assertSameHtml("pdf-sample.net.pdf", sample(), null, null);
    }

    /** The paged HTML (writer*.cs.example write it next to the PDF) is byte-identical to .NET. */
    static void assertSameHtml(String name, PortableDocument document, PdfWriteOptions options, PdfHtmlOptions html) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().writeHtml(document, output, options, html);
        Files.write(Path.of("target", name + ".java.html"), output.toByteArray());
        StringBuilder warnings = new StringBuilder();
        result.warnings().forEach(warning -> warnings.append(warning.message()).append('\n'));
        assertEquals(new String(resource(name + ".html.warnings.txt"), StandardCharsets.UTF_8), warnings.toString());
        // The id token hashes the PDF bytes, and Java's Deflater compresses differently from .NET's zlib (the objects are equal).
        String token = "(" + Pattern.quote(html != null ? html.classPrefix() : PdfHtmlOptions.DEFAULT.classPrefix()) + ")[0-9a-f]{8}";
        assertEquals(new String(resource(name + ".html"), StandardCharsets.UTF_8).replaceAll(token, "$1TOKEN"), output.toString(StandardCharsets.UTF_8).replaceAll(token, "$1TOKEN"));
    }

    static FontFace system(String file) throws IOException {
        Path path = Path.of("/System/Library/Fonts/Supplemental", file);
        Assumptions.assumeTrue(Files.exists(path), "macOS font " + file);
        return FontFace.load(Files.readAllBytes(path));
    }

    /** tools/port/dotnet-ref/pdf/writer2.cs.example: embedded fonts, shaping, PDF/A-2b, annotations, viewer settings. */
    @Test
    void embeddedFontsMatchDotNet() throws IOException {
        FontCollection fonts = FontCollection.EMPTY.add("Arial", system("Arial.ttf"), false, false).add("Arial", system("Arial Bold.ttf"), true, false)
                .add("Times", system("Times New Roman.ttf"), false, false).addDefault(system("Arial.ttf"));
        PortableDocument document = new PortableDocument(
                new DocumentMetadata().withTitle("Schriften").withAuthor("Maik").withLanguage("de-DE").withCreated(OffsetDateTime.of(2026, 11, 27, 12, 0, 0, 0, ZoneOffset.UTC)),
                List.of(new Section(List.of(new Heading(HeadingLevel.LEVEL1, new TextRun("Eingebettete Schrift")),
                        new Paragraph(List.of(new TextRun("AVAT To Wa Ye fi fl ffi – „Anführung“ ").withFontFamily("Arial"),
                                new TextRun("fett AV").withFontFamily("Arial").withBold(true), new TextRun(" kursiv").withFontFamily("Arial").withItalic(true))),
                        new Paragraph(new TextRun("Times fi fl office AV To").withFontFamily("Times").withFontSize(Length.fromPoints(14))),
                        new Paragraph(new TextRun("مرحبا بالعالم (١٢٣) سلام").withFontFamily("Arial")).withStyle(new ParagraphStyle().withRightToLeft(true)),
                        new Paragraph(new TextRun("Hebräisch: שלום עולם [1] und weiter").withFontFamily("Arial")),
                        new Paragraph(new TextRun("Blocksatz ist ein Absatz mit vielen Wörtern, der über mehrere Zeilen läuft und dabei die Zwischenräume gleichmäßig verteilt, bis die Zeile voll ist.")
                                .withFontFamily("Arial")).withStyle(new ParagraphStyle().withAlignment(TextAlignment.JUSTIFY)),
                        new Paragraph(new TextRun("Ohne Schriftfamilie: Standardschrift aus AddDefault.")),
                        new TableBlock(List.of(new TableRow(new TableCell("Zelle eins"), new TableCell("Zelle zwei mit längerem Text")).withHeader(true),
                                new TableRow(new TableCell("a"), new TableCell("b"))))))));
        PdfWriteOptions options = PdfWriteOptions.DEFAULT.withFontCollection(fonts).withPdfA(PdfAConformance.PDF_A2B)
                .withViewerPreferences(PdfViewerPreferences.FIT_WINDOW.or(PdfViewerPreferences.CENTER_WINDOW)).withPageLayout(PdfPageLayout.TWO_COLUMN_LEFT)
                .withPageMode(PdfPageMode.USE_OUTLINES)
                .withAnnotations(List.of(new PdfAnnotation().withKind(PdfAnnotationKind.TEXT).withPage(1).withX(100).withY(700).withContent("Notiz").withAuthor("Maik").withIcon("Comment"),
                        new PdfAnnotation().withKind(PdfAnnotationKind.HIGHLIGHT).withPage(1).withX(72).withY(650).withWidth(200).withHeight(14).withColor(Color.fromHex("FFFF00")),
                        new PdfAnnotation().withKind(PdfAnnotationKind.FREE_TEXT).withPage(1).withX(300).withY(500).withWidth(150).withHeight(40).withContent("Freitext\nzweite Zeile"),
                        new PdfAnnotation().withKind(PdfAnnotationKind.STAMP).withPage(2).withX(10).withY(10).withIcon("Approved")));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().write(document, output, options);
        Files.write(Path.of("target", "pdf-fonts.java.pdf"), output.toByteArray());
        StringBuilder actualWarnings = new StringBuilder();
        result.warnings().forEach(warning -> actualWarnings.append(warning.message()).append('\n'));
        assertEquals(new String(resource("pdf-fonts.net.pdf.warnings.txt"), StandardCharsets.UTF_8), actualWarnings.toString());
        assertSameObjects(resource("pdf-fonts.net.pdf"), output.toByteArray());
        assertSameHtml("pdf-fonts.net.pdf", document, options, PdfHtmlOptions.DEFAULT.withOutput(HtmlOutput.FRAGMENT).withClassPrefix("x-"));
    }

    /** tools/port/dotnet-ref/pdf/svg.cs.example: parity/sample.svg as a block, in a cell and floating. */
    @Test
    void svgMatchesDotNet() throws IOException {
        byte[] svg = resource("sample.svg");
        PortableDocument document = new PortableDocument(new DocumentMetadata().withTitle("SVG"), List.of(new Section(List.of(
                new Paragraph(new TextRun("SVG als Block:")), new ImageBlock(svg, ImageMediaType.SVG).withAltText("Zeichnung"),
                new TableBlock(List.of(new TableRow(new TableCell(new ImageBlock(svg, ImageMediaType.SVG).withWidth(Length.fromPoints(150)).withHeight(Length.fromPoints(112.5))),
                        new TableCell("Zelle")))),
                new ImageBlock(svg, ImageMediaType.SVG).withWidth(Length.fromPoints(100)).withHeight(Length.fromPoints(75)).withWrap(ImageWrap.SQUARE),
                new Paragraph(new TextRun("Text neben dem schwebenden SVG, der ein wenig länger ist, damit er umbricht und neben dem Bild fließt."))))));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().write(document, output);
        Files.write(Path.of("target", "pdf-svg.java.pdf"), output.toByteArray());
        StringBuilder actualWarnings = new StringBuilder();
        result.warnings().forEach(warning -> actualWarnings.append(warning.message()).append('\n'));
        assertEquals(new String(resource("pdf-svg.net.pdf.warnings.txt"), StandardCharsets.UTF_8), actualWarnings.toString());
        assertSameObjects(resource("pdf-svg.net.pdf"), output.toByteArray());
    }
}
