package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentDefaults;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.UnsupportedContentBehavior;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.fonts.FontFace;
import com.maganati.reglet.fonts.internal.TrueTypeFont;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Ported from the PDF checks of FontChecks and the PDF, DOCX and ODT checks of EastAsianFontChecks (the rest is in reglet-fonts FontsTest). */
class FontsInPdfTest {
    // ---- FontChecks -----------------------------------------------------------------------------------------------

    private static FontCollection probeWithBold() {
        return FontCollection.EMPTY.add(FontFace.load(font("Probe", "Regular", 400, 0x40, 0))).add(FontFace.load(font("Probe", "Bold", 700, 0x20, 0)));
    }

    @Test
    void embedsRealBoldVariant() throws IOException {
        PortableDocument document = PortableDocument.create()
                .paragraph(p -> p.span("AB", false, false, false, null, null, "Probe").span("BA", true, false, false, null, null, "Probe")).build();
        Pdf pdf = writePdf(document, PdfWriteOptions.DEFAULT.withFontCollection(probeWithBold()));
        assertEquals(2, count(pdf.text, "/FontFile2 "), "Normal and bold file are embedded separately.");
        assertTrue(Pattern.compile("/FontName /([A-Z]{6}\\+)?Probe-Bold ").matcher(pdf.text).find(), "The bold file is embedded.");
        assertFalse(pdf.content.contains(" Tr\n"), "No synthetic bold when a bold file is present.");
    }

    @Test
    void synthesizesOnlyMissingStyle() throws IOException {
        PortableDocument document = PortableDocument.create().paragraph(p -> p.span("AB", true, true, false, null, null, "Probe")).build();
        Pdf pdf = writePdf(document, PdfWriteOptions.DEFAULT.withFontCollection(probeWithBold()));
        assertFalse(pdf.content.contains(" Tr\n"), "Bold comes from the file.");
        assertTrue(pdf.content.contains(" 0 1 0 0 cm"), "Italic is synthetically slanted.");
    }

    @Test
    void legacyFontsStaySynthetic() throws IOException {
        PortableDocument document = PortableDocument.create().paragraph(p -> p.span("AB", true, false, false, null, null, "Probe")).build();
        Pdf pdf = writePdf(document, PdfWriteOptions.DEFAULT.withFonts(Map.of("Probe", font("Probe", "Regular", 400, 0x40, 0))));
        assertTrue(pdf.content.contains("2 Tr\n"), "Fonts (one file per family): bold stays synthetic.");
    }

    @Test
    void rejectsFamilyInBothOptions() {
        PortableDocument document = PortableDocument.create().paragraph("AB").build();
        PdfWriteOptions options = PdfWriteOptions.DEFAULT.withFonts(Map.of("probe", font("Probe", "Regular", 400, 0x40, 0)))
                .withFontCollection(FontCollection.EMPTY.add(FontFace.load(font("Probe", "Regular", 400, 0x40, 0))));
        assertThrows(DocumentValidationException.class, () -> writePdf(document, options));
    }

    @Test
    void reportsRestrictedFont() throws IOException {
        FontCollection collection = FontCollection.EMPTY.add(FontFace.load(font("Probe", "Regular", 400, 0x40, 0x0002)));
        PortableDocument document = PortableDocument.create().paragraph(p -> p.span("AB", false, false, false, null, null, "Probe")).build();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().write(document, buffer, PdfWriteOptions.DEFAULT.withFontCollection(collection));
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("fsType")), "A restricted license is warned about.");
        assertFalse(buffer.toString(StandardCharsets.ISO_8859_1).contains("/FontFile2"), "A font whose license forbids embedding is not embedded.");
        assertThrows(UnsupportedFeatureException.class, () -> writePdf(document,
                PdfWriteOptions.DEFAULT.withFontCollection(collection).withUnsupportedContent(UnsupportedContentBehavior.FAIL)));
    }

    @Test
    void reportsRestrictedFontOnlyWhenAskedFor() throws IOException {
        // A restricted font the document does not ask for (one of many in a font directory) is not reported, also not
        // in fail mode; a restricted bold style is reported when bold text of the family is drawn with its regular style.
        FontCollection collection = FontCollection.EMPTY.add(FontFace.load(font("Probe", "Regular", 400, 0x40, 0x0002)));
        PortableDocument unused = PortableDocument.create().paragraph("AB").build();
        assertTrue(write(unused, PdfWriteOptions.DEFAULT.withFontCollection(collection).withUnsupportedContent(UnsupportedContentBehavior.FAIL)).warnings().isEmpty(),
                "an unused restricted font is not reported");
        FontCollection mixed = FontCollection.EMPTY.add(FontFace.load(font("Mix", "Regular", 400, 0x40, 0)))
                .add(FontFace.load(font("Mix", "Bold", 700, 0x20, 0x0002)));
        PortableDocument regular = PortableDocument.create().paragraph(p -> p.span("AB", false, false, false, null, null, "Mix")).build();
        assertTrue(write(regular, PdfWriteOptions.DEFAULT.withFontCollection(mixed)).warnings().isEmpty(), "regular text does not touch the restricted bold");
        PortableDocument bold = PortableDocument.create().paragraph(p -> p.span("AB", true, false, false, null, null, "Mix"))
                .paragraph(p -> p.span("CD", true, false, false, null, null, "Mix")).build();
        assertEquals(1, write(bold, PdfWriteOptions.DEFAULT.withFontCollection(mixed)).warnings().stream()
                .filter(warning -> warning.message().contains("fsType")).count(), "bold text reports the restricted bold once");
    }

    private static WriteResult write(PortableDocument document, PdfWriteOptions options) throws IOException {
        return new PdfDocumentWriter().write(document, new ByteArrayOutputStream(), options);
    }

    @Test
    void keepsFullFontWhenSubsettingIsForbidden() throws IOException {
        byte[] fontData = font("Probe", "Regular", 400, 0x40, 0x0100);
        PortableDocument document = PortableDocument.create().paragraph(p -> p.span("A", false, false, false, null, null, "Probe")).build();
        Pdf pdf = writePdf(document, PdfWriteOptions.DEFAULT.withFontCollection(FontCollection.EMPTY.add(FontFace.load(fontData))));
        String full = new String(fontData, StandardCharsets.ISO_8859_1);
        assertTrue(pdf.streams.stream().anyMatch(full::equals), "fsType bit 8: the font is embedded completely.");
    }

    @Test
    void subsetKeepsDefaultFontAndHeadingGlyphs() throws IOException {
        List<Block> blocks = List.of(
                new Heading(HeadingLevel.LEVEL1, new TextRun("A")),
                new Paragraph(new TextRun("B")),
                new Paragraph(new TextRun("C").withFontFamily("Named")),
                new Heading(HeadingLevel.LEVEL2, new TextRun("D").withFontFamily("Named")),
                Lists.list(ListKind.BULLET, List.of(new ListItem(new Paragraph(new TextRun("B"))))));
        Pdf pdf = writePdf(Lists.document(blocks),
                PdfWriteOptions.DEFAULT.withFontCollection(FontCollection.EMPTY.addDefault(FontFace.load(font("Probe", "Regular", 400, 0x40, 0)))));
        List<TrueTypeFont> fonts = new ArrayList<>();
        for (String stream : pdf.streams) {
            try {
                fonts.add(TrueTypeFont.load(stream.getBytes(StandardCharsets.ISO_8859_1)));
            } catch (RuntimeException notAFont) {
                // content and other streams
            }
        }
        assertEquals(1, fonts.size());
        TrueTypeFont subset = fonts.get(0);
        assertTrue(subset.glyphId('A') != 0 && subset.glyphId('B') != 0 && subset.glyphId('•') != 0,
                "The embedded subset of the default font contains text, heading and marker glyphs.");
    }

    // ---- EastAsianFontChecks --------------------------------------------------------------------------------------

    private static final String JAPANESE = "日本";

    private static FontFace latin() {
        return FontFace.load(SyntheticFont.glyphFont("LatinSans", null, new int[] {'H', 3}, new int[] {'a', 4}, new int[] {'e', 4}, new int[] {'l', 5}, new int[] {'o', 6}));
    }

    private static FontFace kanji() {
        return FontFace.load(SyntheticFont.glyphFont("KanjiSans", null, new int[] {'日', 1}, new int[] {'本', 2}, new int[] {'o', 6}, new int[] {'　', 3}, new int[] {' ', 3}));
    }

    private static FontFace asia(long codePages) {
        return FontFace.load(SyntheticFont.glyphFont("AsiaSans", codePages, new int[] {'日', 1}, new int[] {'本', 2}));
    }

    /** The font resources the page's text shows use. */
    private static List<String> fontsUsed(PortableDocument document, FontCollection fonts) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document, buffer, PdfWriteOptions.DEFAULT.withFontCollection(fonts).withUnsupportedContent(UnsupportedContentBehavior.FAIL));
        Matcher matcher = Pattern.compile("/(F\\d+) [\\d.]+ Tf").matcher(PdfStreams.decompressPages(buffer.toByteArray()).get(0));
        List<String> used = new ArrayList<>();
        while (matcher.find()) {
            if (!used.contains(matcher.group(1))) {
                used.add(matcher.group(1));
            }
        }
        return used;
    }

    private static PortableDocument document(TextRun run, DocumentDefaults defaults) {
        return new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(run)))
                .withDefaults(defaults == null ? DocumentDefaults.DEFAULT.withFontFamily("LatinSans") : defaults);
    }

    /** The coordinates (group 1 x, group 2 y) of each Td on the first page. */
    private static List<Double> td(byte[] pdf, String pattern, int group) {
        Matcher matcher = Pattern.compile(pattern).matcher(PdfStreams.decompressPages(pdf).get(0));
        List<Double> values = new ArrayList<>();
        while (matcher.find()) {
            values.add(Double.parseDouble(matcher.group(group)));
        }
        return values;
    }

    private static byte[] pdf(PortableDocument document, FontCollection fonts) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document, buffer, PdfWriteOptions.DEFAULT.withFontCollection(fonts));
        return buffer.toByteArray();
    }

    @Test
    void pdfTakesTheEastAsianFont() throws IOException {
        FontCollection fonts = FontCollection.EMPTY.add(latin()).add(kanji());
        assertEquals(2, fontsUsed(document(new TextRun("Hello" + JAPANESE).withEastAsianFontFamily("KanjiSans"), null), fonts).size(),
                "The run's East Asian font draws the Japanese characters.");
        assertEquals(2, fontsUsed(document(new TextRun("Hello" + JAPANESE),
                DocumentDefaults.DEFAULT.withFontFamily("LatinSans").withEastAsianFontFamily("KanjiSans")), fonts).size(), "The document's East Asian font as well.");
        // "o" is in both fonts: a Latin character stays with the run's font.
        assertEquals(1, fontsUsed(document(new TextRun("Hello").withEastAsianFontFamily("KanjiSans"), null), fonts).size(), "Latin text keeps its font.");
        assertThrows(UnsupportedFeatureException.class, () -> fontsUsed(document(new TextRun("Hello" + JAPANESE), null), fonts),
                "Without an East Asian or fallback font the glyphs are missing.");
    }

    @Test
    void pdfTakesAFallbackFont() throws IOException {
        FontCollection fonts = FontCollection.EMPTY.add(latin()).addFallback(kanji());
        assertEquals(1, fonts.fallbackFamilies().size(), "The fallback family is listed.");
        assertEquals(2, fontsUsed(document(new TextRun("Hello" + JAPANESE), null), fonts).size(), "The fallback font draws what the run's font lacks.");
    }

    @Test
    void spacesTakeAFontThatHasThem() throws IOException {
        // Word draws the ideographic space U+3000 with the East Asian font; the Latin font here has no U+3000 either.
        FontCollection fonts = FontCollection.EMPTY.add(latin()).add(kanji());
        assertEquals(2, fontsUsed(document(new TextRun("Hello　" + JAPANESE).withEastAsianFontFamily("KanjiSans").withBold(true), null), fonts).size(),
                "U+3000 between Latin and Japanese text takes the East Asian font, not .notdef.");
        // A space the run's font lacks goes through the fallback fonts like any other character.
        assertEquals(2, fontsUsed(document(new TextRun("Hel lo"), null), FontCollection.EMPTY.add(latin()).addFallback(kanji())).size(),
                "U+2009 the run's font lacks takes the fallback font.");
        assertThrows(UnsupportedFeatureException.class, () -> fontsUsed(document(new TextRun("Hel lo"), null), FontCollection.EMPTY.add(latin())),
                "Without a font that has it, the space is still reported.");
    }

    private static double pitch(long codePages) throws IOException {
        ParagraphStyle tight = ParagraphStyle.DEFAULT.withSpaceBefore(Length.ZERO).withSpaceAfter(Length.ZERO);
        List<Block> blocks = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            blocks.add(new Paragraph(new TextRun(JAPANESE).withEastAsianFontFamily("AsiaSans")).withStyle(tight));
        }
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(blocks))
                .withDefaults(DocumentDefaults.DEFAULT.withFontFamily("LatinSans").withFontSize(Length.fromPoints(10)));
        List<Double> ys = td(pdf(document, FontCollection.EMPTY.add(latin()).add(asia(codePages))), "(-?[\\d.]+) (-?[\\d.]+) Td", 2);
        return ys.get(0) - ys.get(1);
    }

    @Test
    void eastAsianLinesAreAsHighAsInWord() throws IOException {
        // Word: a line set in an East Asian font (a CJK code page in OS/2) is 1.3 times the font's Windows ascent and
        // descent high (here 1.3 × 1200/1000 × 10 pt = 15.6 pt); without the code page the font keeps its hhea line.
        assertEquals(15.6, pitch(1L << 18), 0.01, "An East Asian font's line is 1.3 times its Windows height.");
        assertEquals(10, pitch(1L), 0.01, "Without a CJK code page the font keeps its hhea line.");
    }

    @Test
    void latinLinesBesideEastAsianCellsKeepTheirHeight() throws IOException {
        // Word: each line takes its height from the fonts of its own text; Latin lines in a cell keep the Latin height
        // beside a cell of Japanese text in a taller East Asian font (here 1.0 em against 1.56 em).
        ParagraphStyle plain = ParagraphStyle.DEFAULT.withSpaceBefore(Length.ZERO).withSpaceAfter(Length.ZERO);
        TableRow row = new TableRow(new TableCell(new Paragraph(new TextRun("Hello\nHello")).withStyle(plain)),
                new TableCell(new Paragraph(new TextRun(JAPANESE).withEastAsianFontFamily("AsiaSans")).withStyle(plain)));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new TableBlock(List.of(row))))
                .withDefaults(DocumentDefaults.DEFAULT.withFontFamily("LatinSans").withFontSize(Length.fromPoints(10)).withEastAsianFontFamily("AsiaSans"));
        List<Double> ys = td(pdf(document, FontCollection.EMPTY.add(latin()).add(asia(1L << 18))), "(-?[\\d.]+) (-?[\\d.]+) Td\\s*\\[?<0003", 2);
        assertEquals(2, ys.size(), ys.toString());
        assertEquals(10, ys.get(0) - ys.get(1), 0.01, "The Latin lines are 10 pt apart, not 15.6.");
    }

    private static double start(ParagraphStyle style, String latinText) throws IOException {
        FontCollection fonts = FontCollection.EMPTY.add(FontFace.load(SyntheticFont.glyphFont("LatinSans", null,
                new int[] {'H', 3}, new int[] {'e', 4}, new int[] {'l', 5}, new int[] {'o', 6}, new int[] {'1', 3}))).add(kanji());
        PortableDocument document = document(new TextRun(latinText), null)
                .withSections(List.of(new Section(new Paragraph(new TextRun(JAPANESE + latinText).withEastAsianFontFamily("KanjiSans")).withStyle(style))));
        List<Double> xs = td(pdf(document, fonts), "(-?[\\d.]+) (-?[\\d.]+) Td", 1);
        return xs.get(1) - xs.get(0);
    }

    @Test
    void eastAsianTextIsSpacedFromLatinAndDigits() throws IOException {
        // Word (autoSpaceDE/autoSpaceDN on unless switched off): a quarter of the size between East Asian text and
        // Latin letters or digits. "日本" is 11 pt wide here (11 pt text), so "Hello" starts 13.75 pt after it, or 11 without.
        assertEquals(13.75, start(ParagraphStyle.DEFAULT, "Hello"), 0.01, "A quarter of the size between Japanese and Latin text.");
        assertEquals(11, start(ParagraphStyle.DEFAULT.withEastAsianLatinSpacing(false), "Hello"), 0.01, "Off with autoSpaceDE = 0.");
        assertEquals(13.75, start(ParagraphStyle.DEFAULT, "1"), 0.01, "Also before a digit.");
        assertEquals(11, start(ParagraphStyle.DEFAULT.withEastAsianDigitSpacing(false), "1"), 0.01, "Off with autoSpaceDN = 0.");

        PortableDocument off = document(new TextRun("x"), null).withSections(List.of(new Section(new Paragraph(new TextRun("x"))
                .withStyle(ParagraphStyle.DEFAULT.withEastAsianLatinSpacing(false).withEastAsianDigitSpacing(false)))));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            ParagraphStyle style = ((Paragraph) Packages.read(Packages.write(off, format), format).sections().get(0).blocks().get(0)).style();
            assertTrue(Boolean.FALSE.equals(style.eastAsianLatinSpacing()) && Boolean.FALSE.equals(style.eastAsianDigitSpacing()), format + ": switched off is read back.");
            ParagraphStyle plain = ((Paragraph) Packages.read(Packages.write(document(new TextRun("x"), null), format), format).sections().get(0).blocks().get(0)).style();
            assertNull(plain.eastAsianLatinSpacing(), format + ": the default stays unset.");
            assertNull(plain.eastAsianDigitSpacing(), format + ": the default stays unset.");
        }
    }

    private static PortableDocument gothic() {
        return document(new TextRun("Hello" + JAPANESE).withEastAsianFontFamily("MS Gothic"),
                DocumentDefaults.DEFAULT.withFontFamily("Arial").withEastAsianFontFamily("Microsoft JhengHei"));
    }

    @Test
    void docxKeepsTheEastAsianFont() {
        byte[] docx = Packages.write(gothic(), DocumentFormat.DOCX);
        assertTrue(Packages.readText(docx, "word/document.xml").contains("w:eastAsia=\"MS Gothic\""), "DOCX: the run's w:rFonts names the East Asian font.");
        keepsTheEastAsianFont(Packages.read(docx, DocumentFormat.DOCX));
    }

    @Test
    void odtKeepsTheEastAsianFont() {
        keepsTheEastAsianFont(Packages.read(Packages.write(gothic(), DocumentFormat.ODT), DocumentFormat.ODT));
    }

    private static void keepsTheEastAsianFont(PortableDocument read) {
        TextRun run = (TextRun) ((Paragraph) read.sections().get(0).blocks().get(0)).inlines().get(0);
        assertEquals("MS Gothic", run.eastAsianFontFamily());
        assertEquals("Microsoft JhengHei", read.defaults().eastAsianFontFamily());
    }

    // ---- Helpers --------------------------------------------------------------------------------------------------

    private record Pdf(String text, String content, List<String> streams) {}

    /** Writes a PDF and unpacks all FlateDecode streams (content and fonts) as Latin-1 text. */
    private static Pdf writePdf(PortableDocument document, PdfWriteOptions options) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document, buffer, options);
        List<String> streams = PdfStreams.streams(buffer.toByteArray());
        return new Pdf(buffer.toString(StandardCharsets.ISO_8859_1), String.join("\n", streams), streams);
    }

    private static int count(String text, String part) {
        int count = 0;
        for (int index = text.indexOf(part); index >= 0; index = text.indexOf(part, index + 1)) {
            count++;
        }
        return count;
    }

    /** FontChecks.BuildFont: 40 empty glyphs (glyf, long loca); cmap 'A'–'D' → 3–6, '0'–'9' → 10–19, '.' → 20, '•' → 21. */
    private static byte[] font(String family, String style, int weight, int fsSelection, int fsType) {
        int glyphs = 40;
        ByteBuffer loca = ByteBuffer.allocate((glyphs + 1) * 4);
        for (int i = 1; i <= glyphs; i++) {
            loca.putInt(i * 4, (i - 1) * 12);
        }
        byte[] head = SyntheticFont.head(1000, 0, -200, 600, 800);
        ByteBuffer.wrap(head).putShort(50, (short) 1);
        int[] metrics = new int[glyphs * 2];
        for (int i = 0; i < glyphs; i++) {
            metrics[i * 2] = 500;
        }
        TreeMap<Integer, Integer> mappings = new TreeMap<>(Map.of((int) 'A', 3, (int) 'B', 4, (int) 'C', 5, (int) 'D', 6, (int) '.', 20, (int) '•', 21));
        for (int digit = 0; digit < 10; digit++) {
            mappings.put('0' + digit, 10 + digit);
        }
        ByteBuffer os2 = ByteBuffer.allocate(78);
        os2.putShort(4, (short) weight).putShort(8, (short) fsType).putShort(62, (short) fsSelection);
        return SyntheticFont.build(
                SyntheticFont.table("head", head),
                SyntheticFont.table("hhea", SyntheticFont.hhea(800, -200, 0, glyphs)),
                SyntheticFont.table("maxp", SyntheticFont.maxp(glyphs)),
                SyntheticFont.table("hmtx", SyntheticFont.hmtx(metrics)),
                SyntheticFont.table("name", names(family, style)),
                SyntheticFont.table("cmap", SyntheticFont.cmap12(mappings.entrySet().stream().map(e -> new int[] {e.getKey(), e.getValue()}).toArray(int[][]::new))),
                SyntheticFont.table("glyf", new byte[(glyphs - 1) * 12]),
                SyntheticFont.table("loca", loca.array()),
                SyntheticFont.table("OS/2", os2.array()));
    }

    /** name table with family (1), style (2) and PostScript name (6), Windows/Unicode. */
    private static byte[] names(String family, String style) {
        String postScript = family.replace(" ", "") + (style.equals("Regular") ? "" : "-" + style.replace(" ", ""));
        byte[][] texts = {family.getBytes(StandardCharsets.UTF_16BE), style.getBytes(StandardCharsets.UTF_16BE), postScript.getBytes(StandardCharsets.UTF_16BE)};
        int[] ids = {1, 2, 6};
        int storage = 6 + texts.length * 12;
        ByteBuffer header = ByteBuffer.allocate(storage);
        header.putShort(2, (short) texts.length).putShort(4, (short) storage);
        ByteArrayOutputStream strings = new ByteArrayOutputStream();
        for (int i = 0; i < texts.length; i++) {
            int record = 6 + i * 12;
            header.putShort(record, (short) 3).putShort(record + 2, (short) 1).putShort(record + 4, (short) 0x409)
                    .putShort(record + 6, (short) ids[i]).putShort(record + 8, (short) texts[i].length).putShort(record + 10, (short) strings.size());
            strings.writeBytes(texts[i]);
        }
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        result.writeBytes(header.array());
        result.writeBytes(strings.toByteArray());
        return result.toByteArray();
    }
}
