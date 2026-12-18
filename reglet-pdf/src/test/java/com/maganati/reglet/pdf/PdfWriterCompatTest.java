package com.maganati.reglet.pdf;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentDefaults;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.FontException;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ImageScaleMode;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageNumberField;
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
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.fonts.FontFace;
import com.maganati.reglet.fonts.internal.TrueTypeFont;
import com.maganati.reglet.pdf.internal.PdfStandardFontMetrics;
import com.maganati.reglet.pdf.internal.PdfStandardFonts;
import com.maganati.reglet.pdf.internal.PdfTokenWriter;
import com.maganati.reglet.pdf.internal.PdfWinAnsi;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.zip.InflaterInputStream;
import org.junit.jupiter.api.Test;

/**
 * Port of PdfWriterChecks (in reglet-pdf, the low-level writers are package-private). The two checks that also write
 * DOCX and ODT (KeepsCallerStreamOpen, ProducesDeterministicBytes) are in reglet-compat as PdfWriterFormatsTest.
 */
class PdfWriterCompatTest {
    // --- helpers ------------------------------------------------------------------------------------------------

    private record Written(byte[] bytes, WriteResult result) {
        String content() {
            return decompress(bytes);
        }

        String latin() {
            return new String(bytes, StandardCharsets.ISO_8859_1);
        }
    }

    private static Written pdf(PortableDocument document, PdfWriteOptions options) {
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            WriteResult result = new PdfDocumentWriter().write(document, buffer, options);
            return new Written(buffer.toByteArray(), result);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static Written pdf(PortableDocument document) {
        return pdf(document, PdfWriteOptions.DEFAULT);
    }

    /** All FlateDecode streams, inflated and joined (PdfStreams.Decompress). */
    private static String decompress(byte[] pdf) {
        String latin = new String(pdf, StandardCharsets.ISO_8859_1);
        StringBuilder result = new StringBuilder();
        int index = 0;
        while ((index = latin.indexOf("/Filter /FlateDecode", index)) >= 0) {
            int start = latin.indexOf("stream\n", index) + "stream\n".length();
            int end = latin.indexOf("\nendstream", start);
            result.append(new String(inflate(pdf, start, end - start), StandardCharsets.ISO_8859_1));
            index = end;
        }
        return result.toString();
    }

    private static byte[] inflate(byte[] data, int offset, int length) {
        try (InflaterInputStream zlib = new InflaterInputStream(new ByteArrayInputStream(data, offset, length))) {
            return zlib.readAllBytes();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static void contains(String text, String expected) {
        assertTrue(text.contains(expected), "Expected '" + expected + "' in: " + text);
    }

    private static int count(String text, String needle) {
        return text.split(Pattern.quote(needle), -1).length - 1;
    }

    private static Matcher find(String text, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(text);
        assertTrue(matcher.find(), regex);
        return matcher;
    }

    private static double number(String text) {
        return Double.parseDouble(text);
    }

    private static Section page(double width, double height, double margin, Block... blocks) {
        return new Section(List.of(blocks)).withPageSize(new PageSize(Length.fromPoints(width), Length.fromPoints(height))).withMargins(new PageMargins(Length.fromPoints(margin)));
    }

    private static PortableDocument document(Section section) {
        return new PortableDocument(new DocumentMetadata(), List.of(section));
    }

    private static byte[] font(int xMin, int yMin, int ascender, int descender, int lineGap, int hMetrics, int glyphs, String name, byte[] cmap, int... hmtx) {
        List<SyntheticFont.Table> tables = new ArrayList<>(List.of(SyntheticFont.table("head", SyntheticFont.head(1000, xMin, yMin, 500, 800)),
                SyntheticFont.table("hhea", SyntheticFont.hhea(ascender, descender, lineGap, hMetrics)), SyntheticFont.table("maxp", SyntheticFont.maxp(glyphs)),
                SyntheticFont.table("hmtx", SyntheticFont.hmtx(hmtx))));
        if (name != null) {
            tables.add(SyntheticFont.table("name", SyntheticFont.name(name)));
        }
        tables.add(SyntheticFont.table("cmap", cmap));
        return SyntheticFont.build(tables.toArray(SyntheticFont.Table[]::new));
    }

    /** The common one-glyph test font: 1000 units, hhea 800/-200, 5 glyphs, advance 500. */
    private static byte[] simpleFont(String name, byte[] cmap) {
        return font(0, 0, 800, -200, 0, 1, 5, name, cmap, 500, 0);
    }

    // --- low-level writers ------------------------------------------------------------------------------------------

    @Test
    void writesTokens() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PdfTokenWriter writer = new PdfTokenWriter(buffer);
        writer.writeDictionary(w -> {
            w.writeName("Type");
            w.writeName("Catalog");
            w.writeName("Pages");
            w.writeReference(2);
            w.writeName("Count");
            w.writeInteger(1);
            w.writeName("Ratio");
            w.writeNumber(0.5);
            w.writeName("Title");
            w.writeLiteralString("Example (Test)\\");
            w.writeName("Bytes");
            w.writeHexString(new byte[] {(byte) 0xDE, (byte) 0xAD});
            w.writeName("Items");
            w.writeArray(a -> {
                a.writeInteger(1);
                a.writeInteger(2);
            });
        });
        String text = buffer.toString(StandardCharsets.US_ASCII);
        for (String part : List.of("<<", "/Type /Catalog ", "/Pages 2 0 R ", "/Count 1 ", "/Ratio 0.5 ", "(Example \\(Test\\)\\\\) ", "<DEAD> ", "[1 2 ]", ">>")) {
            contains(text, part);
        }
        ByteArrayOutputStream unicodeBuffer = new ByteArrayOutputStream();
        PdfTokenWriter unicode = new PdfTokenWriter(unicodeBuffer);
        unicode.writeName("Munich");
        unicode.writeLiteralString("Greetings 🌍");
        String tokens = unicodeBuffer.toString(StandardCharsets.US_ASCII);
        contains(tokens, "/Munich ");
        contains(tokens, "<FEFF004700720065006500740069006E006700730020D83CDF0D> ");
    }

    @Test
    void managesObjectNumbers() {
        PdfObjectRegistry registry = new PdfObjectRegistry();
        assertEquals(1, registry.reserve());
        assertEquals(2, registry.reserve());
        assertEquals(3, registry.reserve());
        int[] created = {0};
        IntSupplier create = () -> {
            created[0]++;
            return registry.reserve();
        };
        int first = registry.getOrAdd("font:Helvetica", create);
        int second = registry.getOrAdd("font:Helvetica", create);
        assertEquals(first, second, "The same key yields the same number.");
        assertEquals(1, created[0], "The object is created only once.");
    }

    @Test
    void compressesStreams() {
        byte[] data = "a".repeat(1000).getBytes(StandardCharsets.US_ASCII);
        byte[] compressed = PdfStreamCompressor.compress(data);
        assertTrue(compressed.length < data.length, "Compressed data is smaller.");
        assertArrayEquals(data, inflate(compressed, 0, compressed.length), "Round trip yields the original data.");
    }

    private static List<Long> parseCrossReference(String text) {
        int start = text.indexOf("xref\n");
        int end = text.indexOf("trailer");
        String[] lines = text.substring(start + "xref\n".length(), end < 0 ? text.length() : end).split("\n");
        List<Long> result = new ArrayList<>();
        for (String line : java.util.Arrays.stream(lines).filter(line -> !line.isEmpty()).skip(1).toList()) {
            result.add(line.charAt(17) == 'n' ? Long.parseLong(line.substring(0, 10)) : -1L);
        }
        return result;
    }

    @Test
    void writesCrossReferenceTable() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PdfFileWriter file = new PdfFileWriter(buffer);
        int catalog = file.reserveObject();
        int pages = file.reserveObject();
        file.writeObject(catalog, w -> {
            w.writeName("Type");
            w.writeName("Catalog");
        });
        file.writeObject(pages, w -> {
            w.writeName("Type");
            w.writeName("Pages");
        });
        file.writeCrossReferenceTable();
        String text = buffer.toString(StandardCharsets.ISO_8859_1);
        contains(text, "xref\n0 3\n");
        List<Long> offsets = parseCrossReference(text);
        assertEquals(3, offsets.size(), "Three xref entries.");
        assertEquals(-1L, offsets.get(0), "First entry is free.");
        assertTrue(text.startsWith("1 0 obj", offsets.get(1).intValue()), "Offset of object 1 points to '1 0 obj'.");
        assertTrue(text.startsWith("2 0 obj", offsets.get(2).intValue()), "Offset of object 2 points to '2 0 obj'.");
    }

    @Test
    void writesTrailer() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PdfFileWriter file = new PdfFileWriter(buffer);
        int catalog = file.reserveObject();
        int info = file.reserveObject();
        file.writeObject(catalog, w -> {
            w.writeName("Type");
            w.writeName("Catalog");
        });
        file.writeObject(info, w -> {
            w.writeName("Producer");
            w.writeLiteralString("Reglet");
        });
        file.complete(catalog, info, null, null, null);
        String text = buffer.toString(StandardCharsets.ISO_8859_1);
        assertTrue(text.startsWith("%PDF-1.7"), "Header begins with %PDF-1.7.");
        for (String part : List.of("trailer\n", "/Size 3 ", "/Root 1 0 R ", "/Info 2 0 R ")) {
            contains(text, part);
        }
        assertTrue(text.stripTrailing().endsWith("%%EOF"), "File ends with %%EOF.");
        int startXrefIndex = text.lastIndexOf("startxref");
        long startXref = Long.parseLong(text.substring(startXrefIndex + "startxref".length()).trim().split("\n")[0]);
        assertTrue(text.startsWith("xref", (int) startXref), "startxref points to the xref table.");
    }

    @Test
    void writesPageTree() {
        String text = pdf(PortableDocument.create().paragraph("x").build()).latin();
        assertTrue(text.startsWith("%PDF-1.7"));
        for (String part : List.of("/Type /Catalog ", "/Type /Pages ", "/Type /Page ", "/Count 1 ", "/MediaBox", "/Producer")) {
            contains(text, part);
        }
    }

    @Test
    void writesResources() {
        PdfResourceManager manager = new PdfResourceManager();
        assertEquals("F1", manager.addFont("font:Helvetica", 10));
        assertEquals("F1", manager.addFont("font:Helvetica", 10), "The same font yields F1.");
        assertEquals("F2", manager.addFont("font:Times", 11));
        assertEquals("Im1", manager.addImage("image:1", 20));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        manager.write(new PdfTokenWriter(buffer));
        String text = buffer.toString(StandardCharsets.ISO_8859_1);
        for (String part : List.of("/Font", "/F1 10 0 R", "/F2 11 0 R", "/XObject", "/Im1 20 0 R")) {
            contains(text, part);
        }
        contains(pdf(PortableDocument.create().paragraph("x").build()).latin(), "/Resources");
    }

    @Test
    void writesContentOperators() {
        PdfContentWriter content = new PdfContentWriter();
        content.saveState().concatMatrix(1, 0, 0, 1, 0, 0).setStrokeColor(Color.fromHex("#FF0000")).setLineWidth(1).moveTo(10, 10).lineTo(100, 10).stroke()
                .rectangle(10, 20, 50, 30).setFillColor(Color.BLACK).fill().beginText().setFont("F1", 12).moveText(72, 700)
                .showText("Hello (World)".getBytes(StandardCharsets.US_ASCII)).endText().restoreState();
        String text = new String(content.toArray(), StandardCharsets.US_ASCII);
        for (String part : List.of("q\n1 0 0 1 0 0 cm\n", "1 0 0 RG\n", "1 w\n", "10 10 m\n", "100 10 l\n", "S\n", "10 20 50 30 re\n", "0 0 0 rg\n", "f\n",
                "BT\n/F1 12 Tf\n72 700 Td\n(Hello \\(World\\)) Tj\nET\n", "Q\n")) {
            contains(text, part);
        }
    }

    @Test
    void writesStandardFonts() {
        assertEquals((byte) 0xFC, PdfWinAnsi.encode("ü")[0], "ue becomes 0xFC.");
        assertEquals((byte) 0x96, PdfWinAnsi.encode("–")[0], "En dash becomes 0x96.");
        assertEquals((byte) 0x80, PdfWinAnsi.encode("€")[0], "Euro becomes 0x80.");
        assertEquals((byte) '?', PdfWinAnsi.encode("中")[0], "Non-WinAnsi becomes ?.");
        assertEquals("Times-Bold", PdfStandardFonts.resolve("Times New Roman", true, false));
        assertEquals("Helvetica", PdfStandardFonts.resolve(null, false, false));
        assertEquals("Courier-Oblique", PdfStandardFonts.resolve("Courier New", false, true));

        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PdfFileWriter file = new PdfFileWriter(buffer);
        PdfStandardFontManager fonts = new PdfStandardFontManager(file, new PdfResourceManager());
        assertEquals("F1", fonts.font("Helvetica"));
        assertEquals("F1", fonts.font("Helvetica"), "Helvetica remains F1.");
        String text = buffer.toString(StandardCharsets.ISO_8859_1);
        contains(text, "/BaseFont /Helvetica ");
        contains(text, "/Encoding /WinAnsiEncoding ");
    }

    // --- TrueType ---------------------------------------------------------------------------------------------------

    /** C# throws NotSupportedException for OTTO and ttcf; the Java port throws UnsupportedFeatureException. */
    @Test
    void readsTrueTypeDirectory() {
        byte[] font = SyntheticFont.build(SyntheticFont.table("head", SyntheticFont.head(1000, 0, 0, 0, 0)), SyntheticFont.table("hhea", new byte[36]),
                SyntheticFont.table("maxp", new byte[6]), SyntheticFont.table("hmtx", new byte[4]), SyntheticFont.table("cmap", SyntheticFont.cmap4()));
        TrueTypeFont parsed = TrueTypeFont.load(font);
        assertEquals(5, parsed.tableTags().size(), "Five tables read.");
        assertNotNull(parsed.table("head"), "head found.");
        assertEquals(54, parsed.table("head").length(), "head length read.");
        assertNull(parsed.table("glyf"), "glyf is not present.");
        assertThrows(UnsupportedFeatureException.class, () -> TrueTypeFont.load(SyntheticFont.withVersion(0x4F54544F)));
        assertThrows(UnsupportedFeatureException.class, () -> TrueTypeFont.load(SyntheticFont.withVersion(0x74746366)));
        assertThrows(FontException.class, () -> TrueTypeFont.load(new byte[4]));
        assertThrows(FontException.class, () -> TrueTypeFont.load(SyntheticFont.build(SyntheticFont.table("head", new byte[20]), SyntheticFont.table("hhea", new byte[36]),
                SyntheticFont.table("maxp", new byte[6]), SyntheticFont.table("hmtx", new byte[4]), SyntheticFont.table("cmap", SyntheticFont.cmap4()))));
        assertThrows(FontException.class, () -> TrueTypeFont.load(SyntheticFont.build(SyntheticFont.table("head", SyntheticFont.head(1000, 0, 0, 500, 800)),
                SyntheticFont.table("hhea", SyntheticFont.hhea(800, -200, 0, 2)), SyntheticFont.table("maxp", SyntheticFont.maxp(3)), SyntheticFont.table("hmtx", new byte[4]),
                SyntheticFont.table("cmap", SyntheticFont.cmap4()))));
    }

    @Test
    void readsTrueTypeMetrics() {
        TrueTypeFont parsed = TrueTypeFont.load(font(-10, -20, 750, -250, 50, 2, 3, "TestFont", SyntheticFont.cmap4(), 500, 0, 600, 0));
        assertEquals(1000, parsed.unitsPerEm());
        assertEquals(3, parsed.numGlyphs());
        assertEquals(750, parsed.ascender());
        assertEquals(-250, parsed.descender());
        assertEquals(50, parsed.lineGap());
        assertTrue(parsed.xMin() == -10 && parsed.yMax() == 800, "BoundingBox read.");
        assertEquals("TestFont", parsed.postScriptName());
        assertEquals(500, parsed.advanceWidth(0));
        assertEquals(600, parsed.advanceWidth(1));
        assertEquals(600, parsed.advanceWidth(2), "The last width continues to apply.");
    }

    @Test
    void readsTrueTypeCmap() {
        TrueTypeFont parsed4 = TrueTypeFont.load(simpleFont(null, SyntheticFont.cmap4()));
        assertEquals(3, parsed4.glyphId('A'), "Format 4 with idRangeOffset yields glyph 3.");
        assertEquals(0, parsed4.glyphId('B'), "An unknown character yields glyph 0.");
        TrueTypeFont parsed12 = TrueTypeFont.load(simpleFont(null, SyntheticFont.cmap12()));
        assertEquals(3, parsed12.glyphId('A'), "Format 12 yields glyph 3 for A.");
        assertEquals(4, parsed12.glyphId(0x1F600), "Format 12 yields glyph 4 for U+1F600.");
    }

    @Test
    void embedsTrueTypeFont() {
        byte[] fontData = font(-10, -20, 800, -200, 0, 1, 5, "TestFont", SyntheticFont.cmap4(), 500, 0);
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PdfFileWriter file = new PdfFileWriter(buffer);
        PdfTrueTypeFontManager manager = new PdfTrueTypeFontManager(file, new PdfResourceManager());
        FontFace face = FontFace.load(fontData);
        PdfEmbeddedFont embedded = manager.font("embedded:TestFont", face);
        assertTrue(embedded.descriptorObject > 0, "Descriptor was assigned.");
        assertSame(embedded, manager.font("embedded:TestFont", face), "Deduplication works.");
        embedded.record(embedded.font.glyphId('A'), "A");
        manager.finish();

        byte[] bytes = buffer.toByteArray();
        String text = new String(bytes, StandardCharsets.ISO_8859_1);
        for (String part : List.of("/Type /FontDescriptor ", "/FontName /TestFont ", "/FontFile2 ", "/Length1 ", "/Subtype /CIDFontType2 ", "/Encoding /Identity-H ",
                "/CIDToGIDMap /Identity ", "/DescendantFonts [", "/Registry (Adobe)", "/W [", "/ToUnicode ")) {
            contains(text, part);
        }
        assertEquals("F1", embedded.resourceName, "Font is registered as F1.");

        int toUnicodeStart = text.indexOf(embedded.toUnicodeObject + " 0 obj\n");
        int cmapStart = text.indexOf("stream\n", toUnicodeStart) + "stream\n".length();
        String cmap = text.substring(cmapStart, text.indexOf("\nendstream", cmapStart));
        contains(cmap, "beginbfchar");
        contains(cmap, "<0003> <0041>");

        int objectStart = text.indexOf(embedded.fontFileObject + " 0 obj\n");
        assertTrue(objectStart >= 0, "FontFile2 object found.");
        int streamStart = text.indexOf("stream\n", objectStart) + "stream\n".length();
        int streamEnd = text.indexOf("\nendstream", streamStart);
        assertArrayEquals(fontData, inflate(bytes, streamStart, streamEnd - streamStart), "FontFile2 contains the original bytes.");
    }

    @Test
    void measuresText() {
        PdfEmbeddedFontMetrics embedded = new PdfEmbeddedFontMetrics(TrueTypeFont.load(simpleFont(null, SyntheticFont.cmap4())));
        assertEquals(20, PdfTextMeasurer.measure(embedded, "AAAA", 10), 1e-9, "Four glyphs at 500 units at 10 pt yield 20 pt.");
        PdfEmbeddedFontMetrics unicode = new PdfEmbeddedFontMetrics(TrueTypeFont.load(simpleFont(null, SyntheticFont.cmap12())));
        assertEquals(5, PdfTextMeasurer.measure(unicode, "😀", 10), 1e-9, "A supplementary Unicode character is measured as one code point.");
        assertEquals(12, PdfTextMeasurer.measure(new PdfStandardFontMetrics("Courier"), "ii", 10), 1e-9, "Courier measures 600 units per character.");
        PdfStandardFontMetrics helvetica = new PdfStandardFontMetrics("Helvetica");
        assertEquals(222, helvetica.width('i'));
        assertEquals(278, helvetica.width(' '));
        assertEquals(667, helvetica.width('A'));
    }

    // --- page layout ------------------------------------------------------------------------------------------------

    @Test
    void laysOutPages() {
        Section section = new Section(new Paragraph(new TextRun("Content"))).withHeader(new HeaderFooter(new Paragraph(new TextRun("Header"))))
                .withFooter(new HeaderFooter(new Paragraph(List.<Inline>of(new TextRun("Page "), new PageNumberField()))));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PdfFileWriter file = new PdfFileWriter(buffer);
        int catalog = file.reserveObject();
        int pages = file.reserveObject();
        int info = file.reserveObject();
        int resourcesObject = file.reserveObject();
        PdfResourceManager resources = new PdfResourceManager();
        PdfFontCatalog fonts = new PdfFontCatalog(new PdfStandardFontManager(file, resources), new PdfTrueTypeFontManager(file, resources), null);
        PdfPageRenderer renderer = new PdfPageRenderer(file, resources, fonts, new PdfStructureTree(file), pages, resourcesObject, null);
        renderer.beginSection(section);
        assertEquals(72, renderer.contentLeft(), 1e-9, "Default margin left is 72 pt.");
        PdfFontHandle lineFont = fonts.font(null, false, false);
        for (int index = 0; index < 200; index++) {
            renderer.ensureSpace(12);
            renderer.writeLine(lineFont, "Row " + index, 10, Color.BLACK, renderer.contentLeft());
            renderer.advance(12);
        }
        List<Integer> pageObjects = renderer.finish();
        assertTrue(pageObjects.size() >= 2, "Several pages were produced.");
        file.writeObject(pages, tokens -> tokens.writeDictionary(p -> {
            p.writeName("Type");
            p.writeName("Pages");
            p.writeName("Count");
            p.writeInteger(pageObjects.size());
        }));
        file.writeObject(catalog, tokens -> tokens.writeDictionary(c -> {
            c.writeName("Type");
            c.writeName("Catalog");
        }));
        file.writeObject(resourcesObject, resources::write);
        file.complete(catalog, info, null, null, null);
        // Without a band renderer (the block layout draws the bands, see PdfBandChecks) the page renderer leaves the
        // header and footer empty and keeps the page margins.
        contains(decompress(buffer.toByteArray()), "Row 0");
    }

    @Test
    void numbersPagesAcrossSections() {
        HeaderFooter footer = new HeaderFooter(new Paragraph(List.<Inline>of(new TextRun("Page "), new PageNumberField())));
        String content = pdf(new PortableDocument(new DocumentMetadata(), List.of(new Section(new Paragraph(new TextRun("One"))).withFooter(footer),
                new Section(new Paragraph(new TextRun("Two"))).withFooter(footer)))).content();
        contains(content, "(1) Tj");
        contains(content, "(2) Tj");
    }

    @Test
    void rendersBlocks() {
        Written written = pdf(PortableDocument.create().heading("Title", 1).paragraph(p -> p.text("One ").bold("bold")).bulletList("one", "two").numberedList("first", "second")
                .table(t -> t.header("A", "B").row("1", "2")).pageBreak().paragraph("After the break").build());
        String content = written.content();
        for (String part : List.of("Title", "One", "bold", "one", "first", "After", "break")) {
            contains(content, part);
        }
        assertTrue(count(written.latin(), "/Type /Page ") >= 2, "The page break produces a second page.");
    }

    @Test
    void usesTypographyBaseline() {
        contains(pdf(PortableDocument.create().heading("Title", 2).paragraph("Text").build()).content(), "14 Tf");
    }

    @Test
    void usesSameRgbColors() {
        contains(pdf(PortableDocument.create().paragraph(p -> p.span("x", false, false, false, Color.fromHex("#1A2B3C"), null, null)).build()).content(), "0.102 0.169 0.235 rg");
    }

    @Test
    void usesSameImageScale() {
        contains(pdf(PortableDocument.create().image(TestImages.rgbPng(96, 48, 255, 0, 0), ImageMediaType.PNG).build()).content(), "72 0 0 36 ");
    }

    @Test
    void preservesParagraphSpacingAndHardBreaks() {
        String content = pdf(PortableDocument.create().paragraph(p -> p.text("A  ").bold("B\r\nC")).build()).content();
        contains(content, "(  ) Tj");
        contains(content, "(B) Tj");
        contains(content, "(C) Tj");
        double before = number(find(content, "[0-9.]+ ([0-9.]+) Td\n\\(B\\) Tj").group(1));
        double after = number(find(content, "[0-9.]+ ([0-9.]+) Td\n\\(C\\) Tj").group(1));
        assertTrue(after < before, "CRLF produces exactly one new PDF line.");
    }

    @Test
    void wrapsLongParagraphToken() {
        String word = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        String content = pdf(PortableDocument.create().page(new PageSize(Length.fromPoints(90), Length.fromPoints(200)), new PageMargins(Length.fromPoints(10)))
                .paragraph(word).build()).content();
        List<String> fragments = Pattern.compile("\\(([^)]*)\\) Tj").matcher(content).results().map(match -> match.group(1)).toList();
        assertTrue(fragments.size() > 1, "A long word is split into several PDF lines.");
        assertEquals(word, String.join("", fragments), "A long word remains complete.");
    }

    /** N05: underline is drawn as a line below the baseline. */
    @Test
    void drawsUnderlines() {
        Written written = pdf(PortableDocument.create().paragraph(p -> p.text("normal ").span("underlined", false, false, true, null, Length.fromPoints(10), null)).build());
        assertFalse(written.result().hasWarnings(), "Underlined text produces no warning.");
        String content = written.content();
        // 10 pt: stroke width 0.5 (0.05 em); the line lies 1 pt below the baseline (0.1 em).
        contains(content, "0.5 w\n");
        double baseline = number(find(content, "([0-9.]+) Td\\n\\(underlined\\) Tj").group(1));
        Matcher line = find(content, "([0-9.]+) ([0-9.]+) m\\n[0-9.]+ ([0-9.]+) l\\nS\\n");
        double lineY = number(line.group(2));
        assertEquals(baseline - 1, lineY, 0.01, "The line lies 0.1 em below the baseline.");
        assertEquals(lineY, number(line.group(3)), 0.01, "The line is horizontal.");
        assertFalse(pdf(PortableDocument.create().paragraph("without").build()).content().contains(" w\n"), "Non-underlined text draws no line.");
    }

    /** Line height and baseline of embedded fonts follow the hhea metrics; the standard fonts keep the factor 1.2. */
    @Test
    void usesEmbeddedFontVerticalMetrics() {
        byte[] fontData = simpleFont("MetrikFont", SyntheticFont.cmap4());
        // hheaAsc 800 / upm 1000 -> ascender 0.8 em; line height (800 + 200) / 1000 = 1.0 em. The paragraph mark is in the
        // same font, or its 11 pt default would raise the line.
        ParagraphStyle metricStyle = ParagraphStyle.DEFAULT.withFontFamily("Test").withFontSize(Length.fromPoints(10));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), List.of(new Section(List.<Block>of(
                new Paragraph(new TextRun("erst")).withStyle(metricStyle), new Paragraph(new TextRun("two")).withStyle(metricStyle)))));
        String content = pdf(document, PdfWriteOptions.DEFAULT.withFonts(Map.of("Test", fontData))).content();
        double top = PageSize.A4.height().points() - PageMargins.NORMAL.top().points();
        List<Double> baselines = Pattern.compile("[0-9.]+ ([0-9.]+) Td\\n").matcher(content).results().map(match -> number(match.group(1))).distinct()
                .sorted(Collections.reverseOrder()).limit(2).toList();
        assertEquals(2, baselines.size(), "Embedded font draws both lines (embedded fonts write hex strings).");
        assertEquals(top - 0.8 * 10, baselines.get(0), 0.01, "Baseline lies at the ascender.");
        assertEquals(1.0 * 10 + 6, baselines.get(0) - baselines.get(1), 0.01, "Line height from hhea (1.0 em) plus paragraph spacing.");
    }

    /** N06: left, right and first-line indent shift the start position and shorten the wrap. */
    @Test
    void rendersParagraphIndents() {
        ParagraphStyle style = ParagraphStyle.DEFAULT.withLeftIndent(Length.fromPoints(20)).withRightIndent(Length.fromPoints(10)).withFirstLineIndent(Length.fromPoints(5));
        Written written = pdf(document(new Section(new Paragraph(new TextRun("W".repeat(44))).withStyle(style))));
        assertFalse(written.result().hasWarnings(), "Paragraph indents produce no warning.");
        String content = written.content();
        // 20 pt left indent + 5 pt first-line indent to the right of the default margin (72 pt).
        assertEquals(PageMargins.NORMAL.left().points() + 20 + 5, number(find(content, "([0-9.]+) ([0-9.]+) Td\\n\\(W+\\) Tj").group(1)), 0.01,
                "First line starts after the left indent plus first-line indent.");
        // At 11 pt Helvetica 44 W fit without indents; with the 30 pt indents they wrap into several fragments.
        assertTrue(Pattern.compile("\\(W+\\) Tj").matcher(content).results().count() > 1, "Right and left indent shorten the wrap width.");
    }

    /** The paragraph formatting of DocumentDefaults.ParagraphStyle reaches a built document. */
    @Test
    void appliesDocumentParagraphDefaults() {
        DocumentDefaults defaults = DocumentDefaults.DEFAULT.withParagraphStyle(ParagraphStyle.DEFAULT.withAlignment(TextAlignment.CENTER).withLeftIndent(Length.fromPoints(36)));
        String content = pdf(document(new Section(new Paragraph(new TextRun("centered")))).withDefaults(defaults)).content();
        double x = number(find(content, "([0-9.]+) [0-9.]+ Td\n\\(centered\\) Tj").group(1));
        assertTrue(x > 200, "PDF: the document paragraph defaults are applied (x = " + x + ").");
    }

    /** N07: justification distributes the extra width across the word gaps (last line left). */
    @Test
    void justifiesParagraphLines() {
        Paragraph paragraph = new Paragraph(new TextRun("aaaa bbbb cccc dddd eeee ffff gggg hhhh iiii jjjj").withFontFamily("Courier New").withFontSize(Length.fromPoints(10)))
                .withStyle(ParagraphStyle.DEFAULT.withAlignment(TextAlignment.JUSTIFY));
        Written written = pdf(document(page(200, 200, 10, paragraph)));
        assertFalse(written.result().hasWarnings(), "Justification produces no warning.");
        String content = written.content();
        // Courier 10 pt: 6 pt per character; 180 pt wrap width -> line 1 is "aaaa ... ffff" (174 pt), ffff its last word.
        // The right limit is 10 + 180 = 190; ffff (24 pt) ends there, so it starts at 166.
        assertEquals(166, number(find(content, "([0-9.]+) ([0-9.]+) Td\\n\\(ffff\\) Tj").group(1)), 0.01, "Line 1 is justified up to the right limit.");
        assertEquals(10, number(find(content, "([0-9.]+) ([0-9.]+) Td\\n\\(gggg\\) Tj").group(1)), 0.01, "The last line remains left-aligned.");

        // As in Word, a line with a tab widens only the gaps after it, from the tab stop (36 pt from the margin) to the limit:
        // "aa", a tab to 46, then six words of 18 pt and five gaps of 6 pt, 1.2 pt wider each.
        String tabbed = pdf(document(page(200, 200, 10, new Paragraph(new TextRun("aa\tbbb ccc ddd eee fff ggg hhh iii").withFontFamily("Courier New")
                .withFontSize(Length.fromPoints(10))).withStyle(ParagraphStyle.DEFAULT.withAlignment(TextAlignment.JUSTIFY))))).content();
        assertEquals(46, number(find(tabbed, "([0-9.]+) [0-9.]+ Td\\n\\(bbb\\) Tj").group(1)), 0.01, "The text after the tab starts at its stop.");
        assertEquals(190, number(find(tabbed, "([0-9.]+) [0-9.]+ Td\\n\\(ggg\\) Tj").group(1)) + 18, 0.01, "A justified line with a tab ends at the limit.");
        assertEquals(10, number(find(tabbed, "([0-9.]+) [0-9.]+ Td\\n\\(hhh\\) Tj").group(1)), 0.01, "The next line starts at the margin.");
    }

    private static Paragraph courierParagraph(TextAlignment alignment) {
        return new Paragraph(new TextRun("aaaa bbbb cccc dddd eeee ffff gggg hhhh end").withFontFamily("Courier New").withFontSize(Length.fromPoints(10)))
                .withStyle(ParagraphStyle.DEFAULT.withAlignment(alignment));
    }

    private static double tableTextX(TextAlignment alignment, String word, boolean withTail) {
        Paragraph paragraph = courierParagraph(alignment);
        TableCell cell = withTail ? new TableCell(List.<Block>of(paragraph, new Paragraph(new TextRun("tail")))) : new TableCell(paragraph);
        String content = pdf(document(page(200, 200, 10, new TableBlock(List.of(new TableRow(cell)))))).content();
        return number(find(content, "([0-9.]+) [0-9.]+ Td\\n\\(" + word + "\\) Tj").group(1));
    }

    /** OF-B05: justification also fills the line width inside a table cell. */
    @Test
    void justifiesTableCells() {
        assertTrue(tableTextX(TextAlignment.JUSTIFY, "eeee", false) > tableTextX(TextAlignment.LEFT, "eeee", false) + 1, "A justified table cell line fills the cell width.");
        assertEquals(tableTextX(TextAlignment.LEFT, "end", true), tableTextX(TextAlignment.JUSTIFY, "end", true), 0.1, "The last line of a cell paragraph stays left-aligned.");
    }

    private static double bandTextX(TextAlignment alignment, String word, boolean footer, boolean withTail) {
        Paragraph paragraph = courierParagraph(alignment);
        HeaderFooter band = new HeaderFooter(withTail ? List.<Block>of(paragraph, new Paragraph(new TextRun("tail"))) : List.<Block>of(paragraph));
        Section section = page(200, 200, 10, new Paragraph(new TextRun("body")));
        Written written = pdf(document(footer ? section.withFooter(band) : section.withHeader(band)));
        assertFalse(written.result().hasWarnings(), "A justified band paragraph produces no warning.");
        return number(find(written.content(), "([0-9.]+) [0-9.]+ Td\\n\\(" + word + "\\) Tj").group(1));
    }

    /** OF-B05: justification also fills the line width in a header and in a footer. */
    @Test
    void justifiesBandText() {
        assertTrue(bandTextX(TextAlignment.JUSTIFY, "ffff", true, false) > bandTextX(TextAlignment.LEFT, "ffff", true, false) + 1, "A justified footer line fills the band width.");
        assertTrue(bandTextX(TextAlignment.JUSTIFY, "ffff", false, false) > bandTextX(TextAlignment.LEFT, "ffff", false, false) + 1, "A justified header line fills the band width.");
        // The last line of the paragraph is not stretched, as in the body text.
        assertEquals(bandTextX(TextAlignment.LEFT, "end", true, true), bandTextX(TextAlignment.JUSTIFY, "end", true, true), 0.1, "The last line of a band paragraph stays left-aligned.");
    }

    /** N13: language and creation time land in the catalog (/Lang) and info (/CreationDate). */
    @Test
    void writesMetadataLanguageAndCreationDate() {
        String text = pdf(PortableDocument.create().metadata(null, null, null, null, "de-DE", OffsetDateTime.of(2026, 9, 24, 14, 30, 5, 0, ZoneOffset.ofHours(2)))
                .paragraph("x").build()).latin();
        contains(text, "/Lang (de-DE) ");
        contains(text, "/CreationDate (D:20260924143005+02'00') ");
        // Without language and creation time the output remains unchanged.
        String plain = pdf(PortableDocument.create().paragraph("x").build()).latin();
        assertFalse(plain.contains("/Lang "), "Without a language no /Lang.");
        assertFalse(plain.contains("/CreationDate "), "Without a creation time no /CreationDate.");
        Map<String, String> custom = new HashMap<>(Map.of("Department", "Engineering", "Review", "OK"));
        String customText = pdf(PortableDocument.create().paragraph("x").build().withMetadata(new DocumentMetadata().withCustomProperties(custom))).latin();
        contains(customText, "/Department (Engineering) ");
        contains(customText, "/Review (OK) ");
        PortableDocument reserved = PortableDocument.create().paragraph("x").build().withMetadata(new DocumentMetadata().withCustomProperties(Map.of("Title", "reserved")));
        assertThrows(DocumentValidationException.class, () -> pdf(reserved));
    }

    /** Q01/Q02: an image is tagged as a /Figure structure element with /Alt (marked content /Figure <</MCID>> BDC … EMC). */
    @Test
    void writesImageAltTextAsMarkedContent() {
        byte[] png = TestImages.rgbPng(4, 2, 255, 0, 0);
        Written written = pdf(PortableDocument.create().image(png, ImageMediaType.PNG, "Chart", null, null, ImageScaleMode.ORIGINAL).build());
        assertFalse(written.result().hasWarnings(), "Image alternative text produces no warning.");
        String content = written.content();
        contains(content, "/Figure <</MCID 0>> BDC\n");
        contains(content, "EMC\n");
        int bdc = content.indexOf("BDC");
        int emc = content.indexOf("EMC");
        int draw = content.indexOf("/Im1 Do");
        assertTrue(bdc >= 0 && emc > bdc && draw > bdc && draw < emc, "The image lies within the marked content.");
        contains(written.latin(), "/S /Figure ");
        contains(written.latin(), "/Alt (Chart)");
        // Without alternative text the image stays tagged but carries no /Alt.
        Written plain = pdf(PortableDocument.create().image(png, ImageMediaType.PNG).build());
        assertTrue(plain.content().contains("/Figure"), "Image without alternative text stays tagged.");
        assertFalse(plain.latin().contains("/Alt ("), "Without alternative text no /Alt.");
    }

    /** N09: a page number field in the body is resolved in the PDF to the current page. */
    @Test
    void rendersBodyPageNumberField() {
        Written written = pdf(document(new Section(new Paragraph(List.<Inline>of(new TextRun("Page "), new PageNumberField())))));
        assertFalse(written.result().hasWarnings(), "Page number field in the body produces no warning.");
        contains(written.content(), "(Page) Tj");
        contains(written.content(), "(1) Tj");
        // On the second page the field yields page 2.
        List<Block> fill = new ArrayList<>(IntStream.range(0, 60).mapToObj(index -> (Block) new Paragraph(new TextRun("Filler text"))).toList());
        fill.add(new Paragraph(List.<Inline>of(new TextRun("Sheet "), new PageNumberField())));
        contains(pdf(document(new Section(fill))).content(), "(2) Tj");
    }

    /** N10: the PDF draws the table borders (0.5 pt rectangles per cell). */
    @Test
    void drawsTableBorders() {
        String content = pdf(PortableDocument.create().table(t -> t.header("A", "B").row("1", "2")).build()).content();
        contains(content, "0.5 w\n");
        assertTrue(count(content, " re\n") >= 4, "Each cell gets a border (re).");
        contains(content, "S\n");
    }

    /** N11: embedded fonts are synthetically bold (render mode 2) and italic (slant). */
    @Test
    void synthesizesBoldAndItalicForEmbeddedFonts() {
        byte[] fontData = simpleFont("SyntheticFont", SyntheticFont.cmap4());
        Written written = pdf(PortableDocument.create().paragraph(p -> p.span("A", true, false, false, null, null, "Test"))
                .paragraph(p -> p.span("A", false, true, false, null, null, "Test")).build(), PdfWriteOptions.DEFAULT.withFonts(Map.of("Test", fontData)));
        assertFalse(written.result().hasWarnings(), "Synthetic variants produce no warning.");
        contains(written.content(), "2 Tr\n");
        contains(written.content(), "0.176 0 1 0 0 cm");
    }

    @Test
    void embedsImages() {
        byte[] png = TestImages.rgbPng(4, 2, 255, 0, 0);
        PdfImageData decoded = PdfPngDecoder.decode(png);
        assertTrue(decoded.width() == 4 && decoded.height() == 2, "PNG dimensions decoded.");
        assertEquals("/DeviceRGB", decoded.colorSpace(), "PNG colour space DeviceRGB.");
        assertEquals(4 * 2 * 3, decoded.samples().length, "PNG samples complete.");
        assertTrue(decoded.samples()[0] == (byte) 255 && decoded.samples()[1] == 0, "First pixel is red.");
        Written written = pdf(PortableDocument.create().image(png, ImageMediaType.PNG).build());
        for (String part : List.of("/Subtype /Image ", "/ColorSpace /DeviceRGB ", "/Filter /FlateDecode ")) {
            contains(written.latin(), part);
        }
        contains(written.content(), "/Im1 Do");
    }

    @Test
    void fitsOversizedImageOnPage() {
        String content = pdf(PortableDocument.create().page(new PageSize(Length.fromPoints(100), Length.fromPoints(100)), new PageMargins(Length.fromPoints(10)))
                .image(TestImages.rgbPng(4, 2, 255, 0, 0), ImageMediaType.PNG, null, Length.fromPoints(300), Length.fromPoints(300), ImageScaleMode.ORIGINAL).build()).content();
        Matcher matrix = find(content, "([0-9.]+) 0 0 ([0-9.]+) ([0-9.]+) ([0-9.]+) cm\n/Im1 Do");
        assertTrue(number(matrix.group(1)) <= 80 && number(matrix.group(2)) <= 80, "Image fits into the content area.");
    }

    @Test
    void wrapsLongTableCells() {
        // 44 pt minus 2 × cell padding leaves room for exactly one word per line.
        String content = pdf(PortableDocument.create().page(new PageSize(Length.fromPoints(200), Length.fromPoints(200)), new PageMargins(Length.fromPoints(10)))
                .table(t -> t.row("AAAA BBBB CCCC DDDD").columnWidths(Length.fromPoints(44))).build()).content();
        Map<String, Double> positions = new HashMap<>();
        Pattern.compile("([0-9.]+) ([0-9.]+) Td\n\\(([^)]*)\\) Tj").matcher(content).results().forEach(match -> positions.put(match.group(3), number(match.group(2))));
        List<String> words = List.of("AAAA", "BBBB", "CCCC", "DDDD");
        assertTrue(positions.keySet().containsAll(words), "Every cell word was drawn: " + positions.keySet());
        assertTrue(words.stream().map(positions::get).distinct().count() > 1, "Long cell content is wrapped to several lines.");
    }

    @Test
    void splitsTallTableRowsAcrossPages() {
        List<String> words = IntStream.rangeClosed(1, 30).mapToObj(index -> String.format("W%02d", index)).toList();
        Written written = pdf(PortableDocument.create().page(new PageSize(Length.fromPoints(100), Length.fromPoints(100)), new PageMargins(Length.fromPoints(10)))
                .table(table -> table.row(String.join(" ", words)).columnWidths(Length.fromPoints(50))).build());
        String content = written.content();
        assertTrue(count(written.latin(), "/Type /Page ") > 1, "A tall table row is distributed over several pages.");
        for (String word : words) {
            contains(content, "(" + word + ") Tj");
        }
        assertTrue(Pattern.compile("[0-9.]+ ([0-9.]+) Td\n").matcher(content).results().allMatch(match -> number(match.group(1)) >= 10),
                "Table content does not extend below the page margin.");
    }

    @Test
    void respectsTableCellParagraphsAndFontSizes() {
        TableCell firstCell = new TableCell(List.<Block>of(new Paragraph(new TextRun("First")), new Paragraph(new TextRun("Second").withFontSize(Length.fromPoints(24)))));
        String content = pdf(document(new Section(new TableBlock(List.of(new TableRow(firstCell), new TableRow(new TableCell("After"))))))).content();
        double first = number(find(content, "[0-9.]+ ([0-9.]+) Td\n\\(First\\) Tj").group(1));
        double second = number(find(content, "[0-9.]+ ([0-9.]+) Td\n\\(Second\\) Tj").group(1));
        double next = number(find(content, "[0-9.]+ ([0-9.]+) Td\n\\(After\\) Tj").group(1));
        assertTrue(first > second && second > next, "Cell paragraphs and the following row stand one below the other.");
    }

    /** C# expects an ArgumentException; the Java DocumentValidationException is an IllegalArgumentException. */
    @Test
    void rejectsPagesWithoutContentArea() {
        assertThrows(IllegalArgumentException.class, () -> pdf(document(page(100, 100, 60, new Paragraph(new TextRun("Text"))))));
    }
}
