package com.maganati.reglet.odt;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.maganati.reglet.*;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;

/** The ODT writer against the .NET reference ({@code parity/odt-sample.net.txt}, made by the same sample in C#). */
class OdtWriterTest {
    static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAIAAAABCAYAAAD0In+KAAAAEUlEQVR4nGP4z8DwHwQZGBgAJPIF+08CpZgAAAAASUVORK5CYII=");

    static PortableDocument sample() {
        PortableDocument built = PortableDocument.create()
                .heading("Titel")
                .paragraph(p -> p.text("Normal ").bold("fett ").italic("kursiv"))
                .bulletList("Eins", "Zwei")
                .numberedList("Erstens", "Zweitens")
                .table(t -> t.header("A", "B").row("1", "2"))
                .image(PNG, ImageMediaType.PNG)
                .pageBreak()
                .build();
        Section section = built.sections().get(0);
        List<Block> extra = List.of(
                new TableOfContents(),
                new Paragraph(List.of(
                        new TextRun("rot").withColor(Color.fromHex("FF0000")).withFontFamily("Arial").withFontSize(Length.fromPoints(14)),
                        new TextRun(" gelb").withHighlight(Color.fromHex("FFFF00")),
                        new TextRun(" schatten").withHighlight(Color.fromHex("123456")),
                        new Bookmark("Ziel"),
                        new TextRun("  zwei  Leer\tTab\nZeile"),
                        new BookmarkEnd("Ziel"),
                        new Hyperlink("https://example.com/a?b=1&c=2", "Link"),
                        new Hyperlink("#Ziel", "intern"),
                        new Footnote(new Paragraph(new TextRun("Fußnote"))),
                        new Footnote(new Paragraph(new TextRun("Endnote"))).withKind(NoteKind.ENDNOTE),
                        new PageRefField("Ziel"),
                        new Comment(1, "Maik", "Ein Kommentar").withDate(OffsetDateTime.of(2026, 11, 27, 10, 0, 0, 0, ZoneOffset.UTC)),
                        new TextRun("kommentiert"),
                        new CommentEnd(1),
                        new TrackedChange(1, TrackedChangeKind.INSERTION, "Maik").withDate(OffsetDateTime.of(2026, 11, 27, 11, 0, 0, 0, ZoneOffset.UTC)),
                        new TextRun("eingefügt"),
                        new TrackedChangeEnd(1),
                        new Field("DOCPROPERTY Title"))),
                new Paragraph(new TextRun("Stil")).withStyle(new ParagraphStyle().withAlignment(TextAlignment.CENTER)
                        .withSpaceBefore(Length.fromPoints(12)).withLeftIndent(Length.fromPoints(18)).withFirstLineIndent(Length.fromPoints(-9))
                        .withKeepWithNext(true).withLineSpacing(LineSpacing.multiple(1.5)).withEastAsianLatinSpacing(false)),
                new DrawingShape(ShapeKind.TEXT_BOX, Length.fromPoints(120), Length.fromPoints(40), List.of(new Paragraph(new TextRun("Box"))), null)
                        .withFill(Color.fromHex("EEEEEE")).withOutline(Color.fromHex("000000")),
                new Equation(new MathFraction(new MathText("a"), new MathText("b"))),
                new Chart(ChartKind.COLUMN, List.of(new ChartSeries("S", List.of(1.0, 2.5, 3.0))), List.of("x", "y", "z")).withTitle("Diagramm"),
                new FormField(FormFieldKind.CHECK_BOX, "ok").withChecked(true),
                new FormField(FormFieldKind.TEXT, "name"),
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
                        .withFirstHeader(new HeaderFooter(new Paragraph(new TextRun("Erste"))))))
                .withNumbering(built.numbering());
    }

    /** The dump the C# program writes: the warnings, then every part (XML as text, the rest as Base64), sorted by name. */
    static Map<String, String> dump(byte[] odt, List<WriteWarning> warnings) throws IOException {
        Map<String, String> parts = new TreeMap<>();
        StringBuilder messages = new StringBuilder();
        for (WriteWarning warning : warnings) {
            messages.append(warning.message()).append('\n');
        }
        parts.put("!!!", messages.toString());
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(odt))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                byte[] bytes = zip.readAllBytes();
                String name = entry.getName();
                parts.put(name, name.endsWith(".xml") || name.equals("mimetype")
                        ? new String(bytes, StandardCharsets.UTF_8) : Base64.getEncoder().encodeToString(bytes));
            }
        }
        return parts;
    }

    static Map<String, String> reference(String resource) throws IOException {
        Map<String, String> parts = new TreeMap<>();
        StringBuilder messages = new StringBuilder();
        try (InputStream input = OdtWriterTest.class.getResourceAsStream("/parity/" + resource)) {
            String name = null;
            for (String line : new String(input.readAllBytes(), StandardCharsets.UTF_8).split("\n", -1)) {
                if (line.startsWith("!!! ")) {
                    messages.append(line.substring(4)).append('\n');
                } else if (line.startsWith("=== ")) {
                    name = line.substring(4);
                } else if (name != null) {
                    parts.put(name, line);
                    name = null;
                }
            }
        }
        parts.put("!!!", messages.toString());
        return parts;
    }

    @Test
    void sampleMatchesDotNet() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        WriteResult result = new OdtDocumentWriter().write(sample(), output);
        Map<String, String> expected = reference("odt-sample.net.txt");
        Map<String, String> actual = dump(output.toByteArray(), result.warnings());
        assertEquals(11, expected.size(), "10 parts and the warnings");
        assertEquals(expected.keySet(), actual.keySet());
        for (String name : expected.keySet()) {
            assertEquals(expected.get(name), actual.get(name), name);
        }
    }

    @Test
    void broadSampleMatchesDotNet() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        WriteResult result = new OdtDocumentWriter().write(OdtWriterSample2.create(), output, OdtWriteOptions.DEFAULT.withAutoHyphenation(true));
        Map<String, String> expected = reference("odt-sample2.net.txt");
        Map<String, String> actual = dump(output.toByteArray(), result.warnings());
        assertEquals(13, expected.size(), "12 parts and the warnings");
        assertEquals(expected.keySet(), actual.keySet());
        for (String name : expected.keySet()) {
            assertEquals(expected.get(name), actual.get(name), name);
        }
    }
}
