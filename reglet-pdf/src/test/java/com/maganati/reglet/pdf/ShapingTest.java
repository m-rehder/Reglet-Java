package com.maganati.reglet.pdf;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.FontException;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBuilder;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.fonts.FontFace;
import com.maganati.reglet.fonts.internal.TrueTypeFont;
import com.maganati.reglet.internal.BidiAlgorithm;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.InflaterInputStream;
import org.junit.jupiter.api.Test;

/**
 * Port of ShapingChecks (phase P): OpenType layout (P01), text shaping and bidi (P02 to P04). The fonts are synthetic;
 * the layout tables are assembled in the test. In reglet-pdf because the shaping types are package-private.
 */
class ShapingTest {
    private static TrueTypeFont loadFont(byte[] gsub, byte[] gpos, byte[] gdef, byte[] cmap) {
        return TrueTypeFont.load(fontBytes(gsub, gpos, gdef, cmap));
    }

    private static byte[] fontBytes(byte[] gsub, byte[] gpos, byte[] gdef, byte[] cmap) {
        List<SyntheticFont.Table> tables = new ArrayList<>(List.of(SyntheticFont.table("head", SyntheticFont.head(1000, 0, 0, 500, 800)),
                SyntheticFont.table("hhea", SyntheticFont.hhea(800, -200, 0, 6)), SyntheticFont.table("maxp", SyntheticFont.maxp(6)),
                SyntheticFont.table("hmtx", SyntheticFont.hmtx(500, 0, 500, 0, 500, 0, 600, 0, 300, 0, 700, 0)), SyntheticFont.table("name", SyntheticFont.name("ShapingTest")),
                SyntheticFont.table("cmap", cmap != null ? cmap : SyntheticFont.cmap4())));
        if (gsub != null) {
            tables.add(SyntheticFont.table("GSUB", gsub));
        }
        if (gpos != null) {
            tables.add(SyntheticFont.table("GPOS", gpos));
        }
        if (gdef != null) {
            tables.add(SyntheticFont.table("GDEF", gdef));
        }
        return SyntheticFont.build(tables.toArray(SyntheticFont.Table[]::new));
    }

    private static int[] map(int code, int glyph) {
        return new int[] {code, glyph};
    }

    private static byte[] pdf(PortableDocument document, PdfWriteOptions options) {
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            new PdfDocumentWriter().write(document, buffer, options);
            return buffer.toByteArray();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static PdfWriteOptions hebrew(byte[] font) {
        return PdfWriteOptions.DEFAULT.withFonts(Map.of("Heb", font));
    }

    /** All FlateDecode streams, inflated and joined (PdfStreams.Decompress). */
    private static String decompress(byte[] pdf) {
        String latin = new String(pdf, StandardCharsets.ISO_8859_1);
        StringBuilder result = new StringBuilder();
        int index = 0;
        while ((index = latin.indexOf("/Filter /FlateDecode", index)) >= 0) {
            int start = latin.indexOf("stream\n", index) + "stream\n".length();
            int end = latin.indexOf("\nendstream", start);
            try (InflaterInputStream zlib = new InflaterInputStream(new ByteArrayInputStream(pdf, start, end - start))) {
                result.append(new String(zlib.readAllBytes(), StandardCharsets.ISO_8859_1));
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            }
            index = end;
        }
        return result.toString();
    }

    private static List<Integer> glyphIds(List<ShapedGlyph> glyphs) {
        return glyphs.stream().map(ShapedGlyph::glyphId).toList();
    }

    // --- P01: layout tables ---------------------------------------------------------------------------------------

    /** P01: GSUB with single and ligature lookup is detected and applied. */
    @Test
    void parsesAndAppliesLigatureSubstitution() {
        OpenTypeLayout layout = OpenTypeLayout.tryCreate(loadFont(gsub("latn", "liga", 4, ligatureSubtable(3, 4, 5)), null, null, null));
        assertNotNull(layout);
        assertTrue(layout.hasGsub());
        assertEquals(List.of(0), layout.featureLookups(false, OpenTypeLayout.tag("latn"), OpenTypeLayout.tag("liga")), "Ligature lookup found.");
        List<Integer> glyphs = List.of(3, 4, 4);
        assertArrayEquals(new int[] {5, 2}, layout.ligature(glyphs, 0, 0), "The ligature replaces 3+4 with 5.");
        assertNull(layout.ligature(glyphs, 1, 0), "No ligature at position 1.");
    }

    /** P01: GPOS pair adjustment (kerning) is detected and applied. */
    @Test
    void parsesAndAppliesKerningPairs() {
        OpenTypeLayout layout = OpenTypeLayout.tryCreate(loadFont(null, gpos("latn", "kern", pairPosSubtable(3, 4, -80, 5)), null, null));
        assertNotNull(layout);
        assertTrue(layout.hasGpos());
        assertEquals(List.of(0), layout.featureLookups(true, OpenTypeLayout.tag("latn"), OpenTypeLayout.tag("kern")), "Kerning lookup found.");
        OpenTypeLayout.Adjustment adjustment = layout.kern(0, 3, 4);
        assertNotNull(adjustment, "Kerning applied.");
        assertEquals(-80, adjustment.x(), 1e-9, "XAdvance = -80.");
        assertEquals(5, adjustment.y(), 1e-9, "XPlacement = 5.");
        assertNull(layout.kern(0, 4, 3), "No kerning for the reversed pair.");
    }

    /** P01: glyph classes from GDEF are read. */
    @Test
    void readsGlyphClassesFromGdef() {
        OpenTypeLayout layout = OpenTypeLayout.tryCreate(loadFont(null, null, gdef(new int[] {3, 1}, new int[] {4, 3}), null));
        assertNotNull(layout);
        assertTrue(layout.hasGlyphClasses());
        assertEquals(1, layout.glyphClass(3), "Glyph 3 is a base.");
        assertEquals(3, layout.glyphClass(4), "Glyph 4 is a mark.");
        assertEquals(0, layout.glyphClass(5), "Glyph 5 without a class.");
    }

    /** A GDEF range ending at 0xFFFF must terminate (a ushort counter wrapped around forever). */
    @Test
    void readsGdefRangeUpToLastGlyph() {
        ByteBuffer gdef = ByteBuffer.allocate(22).putShort(0, (short) 1).putShort(4, (short) 12).putShort(12, (short) 2).putShort(14, (short) 1)
                .putShort(18, (short) 0xFFFF).putShort(20, (short) 1);
        TrueTypeFont font = loadFont(null, null, gdef.array(), null);
        OpenTypeLayout layout = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> OpenTypeLayout.tryCreate(font), "GDEF range up to 0xFFFF terminates.");
        assertEquals(1, layout.glyphClass(0xFFFF), "The last glyph of the range has its class.");
    }

    /** P01: damaged tables are reported as FontException. */
    @Test
    void rejectsMalformedLayoutTable() {
        // Header points to a ScriptList beyond the table.
        byte[] broken = ByteBuffer.allocate(10).putInt(0, 0x00010000).putShort(4, (short) 0xFFFF).array();
        assertThrows(FontException.class, () -> OpenTypeLayout.tryCreate(loadFont(broken, null, null, null)));
    }

    /** P01: a font without layout tables yields no layout. */
    @Test
    void reportsMissingLayoutTables() {
        assertNull(OpenTypeLayout.tryCreate(loadFont(null, null, null, null)));
    }

    // --- P02/P03: shaping -------------------------------------------------------------------------------------------

    /** P02/P03: ligature and kerning are applied during shaping. */
    @Test
    void shapesLatinLigatureAndKerning() {
        TrueTypeFont font = loadFont(gsub("latn", "liga", 4, ligatureSubtable(3, 4, 5)), gpos("latn", "kern", pairPosSubtable(3, 3, -80, 0)), null,
                SyntheticFont.cmap12(map('f', 3), map('i', 4), map('A', 3)));
        OpenTypeLayout layout = OpenTypeLayout.tryCreate(font);
        assertEquals(1, layout.featureLookups(true, OpenTypeLayout.SCRIPT_LATIN, OpenTypeLayout.FEATURE_KERN).size(), "Kerning lookup for latn/kern.");
        assertEquals(-80, layout.kern(0, 3, 3).x(), 1e-9, "Direct kerning -80.");
        TextShaper shaper = new TextShaper(font, layout);

        List<ShapedGlyph> ligature = shaper.shape("fi");
        assertEquals(List.of(5), glyphIds(ligature), "fi becomes ligature 5.");

        // Clusters index the source code points (a ligature keeps its first component), so the ToUnicode map gets the
        // full text of every glyph.
        List<ShapedGlyph> clustered = shaper.shape("Afi");
        assertEquals(List.of(0, 1), clustered.stream().map(ShapedGlyph::cluster).toList(), "Clusters are source code point indices.");
        PdfEmbeddedFont embedded = new PdfEmbeddedFont(null, font, null, null, 0, 0, 0, 0, 0, "F1");
        embedded.recordShaped("Afi", clustered);
        assertTrue("fi".equals(embedded.glyphText().get(5)) && "A".equals(embedded.glyphText().get(3)), "A ligature glyph maps to all its characters.");

        List<ShapedGlyph> kerned = shaper.shape("AA");
        assertEquals(2, kerned.size(), "AA remains two glyphs.");
        assertEquals(-80, kerned.get(0).kern(), 1e-9, "Kerning -80 after the first A.");
    }

    private static double startOf(byte[] bytes, Length threshold) {
        Paragraph paragraph = new Paragraph(new TextRun("AA").withFontFamily("Test").withFontSize(Length.fromPoints(10)).withKerning(threshold))
                .withStyle(ParagraphStyle.DEFAULT.withAlignment(TextAlignment.RIGHT));
        String content = decompress(pdf(new PortableDocument(new DocumentMetadata(), List.of(new Section(paragraph))), PdfWriteOptions.DEFAULT.withFonts(Map.of("Test", bytes))));
        Matcher match = Pattern.compile("(-?[\\d.]+) (-?[\\d.]+) Td").matcher(content);
        assertTrue(match.find());
        return Double.parseDouble(match.group(1));
    }

    /** N6: kerning and standard ligatures can be switched off, for the writer and per run below its threshold. */
    @Test
    void kerningAndLigaturesCanBeSwitchedOff() {
        byte[] bytes = fontBytes(gsub("latn", "liga", 4, ligatureSubtable(3, 4, 5)), gpos("latn", "kern", pairPosSubtable(3, 3, -80, 0)), null,
                SyntheticFont.cmap12(map('f', 3), map('i', 4), map('A', 3)));
        TrueTypeFont font = TrueTypeFont.load(bytes);
        OpenTypeLayout layout = OpenTypeLayout.tryCreate(font);
        List<ShapedGlyph> plain = new TextShaper(font, layout, false, true).shape("AA");
        assertTrue(plain == null || plain.stream().allMatch(glyph -> glyph.kern() == 0), "No kerning when it is off.");
        List<ShapedGlyph> split = new TextShaper(font, layout, true, false).shape("fi");
        assertTrue(split == null || split.size() == 2, "No ligature when it is off.");
        assertNull(new TextShaper(font, layout, false, false).shape("fiAA"), "With both off a Latin text takes the fast path.");

        PdfWriteOptions defaults = PdfWriteOptions.DEFAULT.withFonts(Map.of("Test", bytes));
        PdfCanvasFont test = new PdfCanvasFont("Test", false, false);
        assertEquals(11.2, new PdfCanvas(defaults).measureText("AA", test, 10), 1e-6);
        assertEquals(12, new PdfCanvas(defaults.withKerning(false)).measureText("AA", test, 10), 1e-6, "Kerning = false sets the pair at its advances.");
        assertEquals(7, new PdfCanvas(defaults).measureText("fi", test, 10), 1e-6);
        assertEquals(9, new PdfCanvas(defaults.withLigatures(false)).measureText("fi", test, 10), 1e-6, "Ligatures = false keeps f and i apart.");

        // A run below its kerning threshold: a right-aligned "AA" ends at the margin either way, so unkerned it starts 0.8 pt earlier.
        double kerned = startOf(bytes, null);
        assertEquals(0.8, kerned - startOf(bytes, Length.fromPoints(12)), 0.01, "TextRun.kerning turns kerning off below its threshold.");
        assertEquals(kerned, startOf(bytes, Length.fromPoints(8)), 0.01, "Above the threshold the run is kerned.");
    }

    /** Right to left, the kerning of a pair sits between exactly those two glyphs. */
    @Test
    void kernsRightToLeftPairs() {
        // Hebrew alef, bet, gimel; only the pair alef-bet is kerned.
        TrueTypeFont font = loadFont(null, gpos("hebr", "kern", pairPosSubtable(3, 4, -80, 0)), null, SyntheticFont.cmap12(map(0x05D0, 3), map(0x05D1, 4), map(0x05D2, 5)));
        List<ShapedGlyph> visual = new TextShaper(font, OpenTypeLayout.tryCreate(font)).shape("אבג");
        assertEquals(List.of(5, 4, 3), glyphIds(visual), "Hebrew is laid out right to left.");
        assertEquals(0, visual.get(0).kern(), "No kerning between gimel and bet.");
        assertTrue(visual.get(1).kern() < 0, "The alef-bet kerning sits after bet, before alef (got " + visual.get(1).kern() + ").");
        assertEquals(0, visual.get(2).kern(), "Nothing is kerned after the last glyph.");
    }

    /** P03: Arabic contextual forms are chosen via the joining analysis. */
    @Test
    void appliesArabicContextForms() {
        // BEH (dual) at the word end gets the final form (feature 'fina').
        TrueTypeFont font = loadFont(gsub("arab", "fina", 1, singleSubtable(3, 7)), null, null, SyntheticFont.cmap12(map(0x0628, 3)));
        List<ShapedGlyph> glyphs = new TextShaper(font, OpenTypeLayout.tryCreate(font)).shape("بب");
        // Visual order (RTL): the final form stands on the left, the initial form on the right.
        assertEquals(List.of(7, 3), glyphIds(glyphs));
        // Shape analysis directly: initial, final, isolated.
        assertArrayEquals(new ArabicJoining.ContextForm[] {ArabicJoining.ContextForm.INITIAL, ArabicJoining.ContextForm.FINAL, ArabicJoining.ContextForm.ISOLATED},
                ArabicJoining.resolveForms(new int[] {0x0628, 0x0627, 0x0628}));
        assertEquals(ArabicJoining.ContextForm.ISOLATED, ArabicJoining.resolveForms(new int[] {0x0628})[0], "Single BEH isolated.");
    }

    /** P02: measurement uses the ligature width instead of the individual glyphs. */
    @Test
    void measuresShapedTextWithLigature() {
        TrueTypeFont font = loadFont(gsub("latn", "liga", 4, ligatureSubtable(3, 4, 5)), null, null, SyntheticFont.cmap12(map('f', 3), map('i', 4)));
        TextShaper shaper = new TextShaper(font, OpenTypeLayout.tryCreate(font));
        // hmtx: f=600, i=300, ligature=700 -> with the ligature 700, without 900.
        PdfFontHandle handle = new PdfFontHandle(() -> "F1", new PdfEmbeddedFontMetrics(font), true, text -> new byte[0], text -> true, false, false, shaper, null, false);
        assertEquals(700, handle.measure("fi", 1000), 1e-9, "Ligature width 700.");
        assertEquals(900, handle.measure("if", 1000), 1e-9, "Without ligature 600+300.");
    }

    /** P02: shaped glyphs are written as a TJ array with kerning. */
    @Test
    void writesShapedGlyphsAsTextArray() {
        PdfContentWriter content = new PdfContentWriter();
        content.beginText().setFont("F1", 12).moveText(72, 700).showShapedGlyphs(List.of(new ShapedGlyph(5, 700, 0, 0, 0, 0), new ShapedGlyph(9, 600, -80, 0, 0, 1))).endText();
        assertTrue(new String(content.toArray(), StandardCharsets.US_ASCII).contains("[ <0005> <0009> 80 ] TJ\n"), "TJ array with kerning 80.");
    }

    // --- P04: bidi ------------------------------------------------------------------------------------------------

    /** P04: basic cases of the bidi resolution and visual order. */
    @Test
    void bidiResolvesCommonCases() {
        assertEquals(1, BidiAlgorithm.paragraphLevel(new int[] {0x05D0}), "Hebrew is RTL.");
        assertEquals(1, BidiAlgorithm.paragraphLevel(new int[] {0x0628}), "Arabic is RTL.");
        assertEquals(0, BidiAlgorithm.paragraphLevel(new int[] {0x0041}), "Latin is LTR.");
        // LTR paragraph with a Hebrew word: levels 0 around the word, 1 in the word.
        BidiAlgorithm.Result result = BidiAlgorithm.resolve(new int[] {0x0041, 0x0020, 0x05D0, 0x05D1, 0x0020, 0x0042}, 0);
        assertTrue(result.levels()[0] == 0 && result.levels()[5] == 0, "Latin characters at level 0.");
        assertTrue(result.levels()[2] == 1 && result.levels()[3] == 1, "Hebrew word at level 1.");
        int[] visual = BidiAlgorithm.reorderVisual(result.levels());
        assertTrue(visual[2] == 3 && visual[3] == 2, "Hebrew run is reversed.");
        // A ZWNJ inside a Persian word must not split the right-to-left run (X9 retained).
        int[] persian = {0x0041, 0x0020, 0x0645, 0x06CC, 0x200C, 0x062E, 0x0648};
        assertArrayEquals(new int[] {0, 1, 6, 5, 4, 3, 2}, BidiAlgorithm.reorderVisual(BidiAlgorithm.resolve(persian, 0).levels()), "ZWNJ keeps the word whole.");
        // P2: isolated text does not decide the paragraph direction.
        assertEquals(0, BidiAlgorithm.paragraphLevel(new int[] {0x2068, 0x05D0, 0x2069, 0x0041}), "An isolated Hebrew name keeps an LTR paragraph.");
        assertEquals(0, BidiAlgorithm.paragraphLevel(new int[] {0x2067, 0x05D0}), "An unmatched isolate runs to the end of the paragraph.");
    }

    /** Joining types follow ArabicShaping.txt, including Arabic Supplement. */
    @Test
    void joiningTypesFollowUnicode() {
        assertEquals(ArabicJoining.JoiningType.D, ArabicJoining.joiningType(0x063B), "U+063B KEHEH WITH TWO DOTS joins both sides.");
        assertEquals(ArabicJoining.JoiningType.D, ArabicJoining.joiningType(0x0750), "Arabic Supplement letters join.");
        assertEquals(ArabicJoining.JoiningType.R, ArabicJoining.joiningType(0x0759), "U+0759 DAL WITH TWO DOTS joins to the right only.");
        assertEquals(ArabicJoining.JoiningType.U, ArabicJoining.joiningType(0x0600), "The prepended number sign does not join.");
    }

    /** A font without GSUB/GPOS/GDEF still gets the bidi order of a right-to-left word. */
    @Test
    void reordersRightToLeftWithoutLayoutTables() {
        TextShaper shaper = new TextShaper(loadFont(null, null, null, SyntheticFont.cmap12(map(0x05D0, 3), map(0x05D1, 4))), null);
        assertEquals(List.of(4, 3), glyphIds(shaper.shape("אב")), "The Hebrew word is reversed without layout tables.");
        assertNull(shaper.shape("ab"), "Latin text keeps the fast path.");
        // L4: right to left "(" takes the glyph of ")".
        TextShaper mirroring = new TextShaper(loadFont(null, null, null, SyntheticFont.cmap12(map(0x05D0, 3), map(0x05D1, 4), map('(', 5), map(')', 2))), null);
        assertEquals(List.of(4, 2, 3), glyphIds(mirroring.shape("א(ב")), "A parenthesis in RTL text is mirrored.");
    }

    private record Piece(double x, String glyphs) {}

    /** The x position and glyphs of every text piece written for the paragraph. */
    private static List<Piece> textPositions(byte[] font, Consumer<ParagraphBuilder> paragraph) {
        String content = decompress(pdf(PortableDocument.create().paragraph(paragraph).build(), hebrew(font)));
        Matcher matcher = Pattern.compile("(?<x>-?[\\d.]+) -?[\\d.]+ Td(?:(?!Td).)*?\\[(?<g>[^\\]]*)\\] TJ", Pattern.DOTALL).matcher(content);
        List<Piece> pieces = new ArrayList<>();
        while (matcher.find()) {
            pieces.add(new Piece(Double.parseDouble(matcher.group("x")), matcher.group("g")));
        }
        return pieces;
    }

    private static Piece single(List<Piece> pieces, String glyphs) {
        List<Piece> found = pieces.stream().filter(piece -> piece.glyphs().contains(glyphs)).toList();
        assertEquals(1, found.size(), glyphs);
        return found.get(0);
    }

    /** The PDF writer places the words of a right-to-left line from the right. */
    @Test
    void writesRightToLeftWordsInVisualOrder() {
        byte[] font = fontBytes(null, gpos("hebr", "kern", pairPosSubtable(5, 5, -10, 0)), null, SyntheticFont.cmap12(map(0x05D0, 3), map(0x05D1, 4)));
        String content = decompress(pdf(PortableDocument.create().paragraph(p -> p.run(new TextRun("אא בב").withFontFamily("Heb"))).build(), hebrew(font)));
        int first = content.indexOf("<0003> <0003>");
        int second = content.indexOf("<0004> <0004>");
        assertTrue(first >= 0 && second >= 0, "Both Hebrew words are written.");
        assertTrue(second < first, "The second Hebrew word is placed left of the first (written first).");
    }

    /** A right-to-left paragraph is mirrored: start alignment is the right edge, end the left, tab segments run from the right. */
    @Test
    void mirrorsRightToLeftParagraphs() {
        byte[] font = fontBytes(null, null, null, SyntheticFont.cmap12(map(0x05D0, 3), map(0x05D1, 4)));
        ParagraphStyle rtl = ParagraphStyle.DEFAULT.withRightToLeft(true);
        List<Piece> start = textPositions(font, p -> p.style(rtl).run(new TextRun("אא").withFontFamily("Heb")));
        assertTrue(start.size() == 1 && start.get(0).x() > 300, "Start alignment of an RTL paragraph is the right edge: " + start);
        List<Piece> end = textPositions(font, p -> p.style(rtl.withAlignment(TextAlignment.RIGHT)).run(new TextRun("אא").withFontFamily("Heb")));
        assertTrue(end.size() == 1 && Math.abs(end.get(0).x() - 72) < 1, "End alignment of an RTL paragraph is the left edge: " + end);
        List<Piece> tabbed = textPositions(font, p -> p.style(rtl).run(new TextRun("אא\tבב").withFontFamily("Heb")));
        assertTrue(single(tabbed, "<0003>").x() > single(tabbed, "<0004>").x(), "In an RTL paragraph the text before the tab is on the right.");
        List<Piece> words = textPositions(font, p -> p.run(new TextRun("אא בב\tא").withFontFamily("Heb"))).stream()
                .filter(piece -> piece.glyphs().contains("<0003> <0003>") || piece.glyphs().contains("<0004> <0004>")).toList();
        assertTrue(words.size() == 2 && words.get(0).glyphs().contains("<0004>"), "Hebrew words before a tab are ordered visually as well.");
    }

    /** A word is shaped with the levels of its line: in an RTL paragraph "abc." at the end has its period on the left. */
    @Test
    void shapesWordsWithLineLevels() {
        byte[] font = fontBytes(null, null, null, SyntheticFont.cmap12(map('a', 3), map('.', 4), map(0x05D0, 5)));
        String word = single(textPositions(font, p -> p.style(ParagraphStyle.DEFAULT.withRightToLeft(true)).run(new TextRun("א a.").withFontFamily("Heb"))), "<0003>").glyphs();
        assertTrue(word.indexOf("<0004>") < word.indexOf("<0003>"), "The final period of an RTL line sits left of the Latin word (" + word.trim() + ").");
    }

    /** A mirrored bracket glyph copies as the bracket it shows, also where the glyph is used in LTR text. */
    @Test
    void mapsMirroredGlyphsToTheirOwnCharacter() throws IOException {
        byte[] font = fontBytes(null, null, null, SyntheticFont.cmap12(map(0x05D0, 3), map('(', 4), map(')', 5)));
        PortableDocument document = PortableDocument.create()
                .paragraph(p -> p.style(ParagraphStyle.DEFAULT.withRightToLeft(true)).run(new TextRun("א(א)").withFontFamily("Heb")))
                .paragraph(p -> p.run(new TextRun("()").withFontFamily("Heb"))).build();
        String[] lines = new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(pdf(document, hebrew(font)))).get(0).split("\n");
        assertEquals("()", lines[lines.length - 1].trim(), "An LTR bracket pair copies unchanged after mirrored use.");
    }

    /** A right-to-left list item has its marker on the right, read in the paragraph direction. */
    @Test
    void mirrorsRightToLeftListMarkers() {
        assertEquals(".1", PdfBlockRenderer.visualText("1.", true), "An RTL number marker reads \".1\".");
        assertEquals("1.", PdfBlockRenderer.visualText("1.", false));
        assertEquals("(1", PdfBlockRenderer.visualText("1)", true), "An RTL marker mirrors its parenthesis (L4).");

        byte[] font = fontBytes(null, null, null, SyntheticFont.cmap12(map(0x05D0, 3)));
        Paragraph item = new Paragraph(new TextRun("א").withFontFamily("Heb")).withStyle(ParagraphStyle.DEFAULT.withRightToLeft(true));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), List.of(new Section(new ListBlock("Num", List.of(new ListItem(item))))))
                .withNumbering(List.of(new NumberingDefinition("Num", List.of(new NumberingLevel().withKind(ListKind.NUMBER)))));
        String content = decompress(pdf(document, hebrew(font)));
        Matcher matcher = Pattern.compile("(?<x>-?[\\d.]+) -?[\\d.]+ Td(?:(?!Td).)*?(?<show>\\[[^\\]]*\\] TJ|\\([^)]*\\) Tj|<[0-9A-F]+> Tj)", Pattern.DOTALL).matcher(content);
        List<Piece> positions = new ArrayList<>();
        while (matcher.find()) {
            positions.add(new Piece(Double.parseDouble(matcher.group("x")), matcher.group("show")));
        }
        double text = single(positions, "<0003>").x();
        List<Piece> markers = positions.stream().filter(position -> !position.glyphs().contains("<0003>")).toList();
        assertEquals(1, markers.size());
        double marker = markers.get(0).x();
        assertTrue(marker > text && marker > 450, "The marker of an RTL item is right of its text (marker " + marker + ", text " + text + ").");
    }

    /** A level-2 bullet is ◦ as in DOCX/ODT when the font has it; the WinAnsi standard fonts keep •. */
    @Test
    void usesLevelBulletsWhenTheFontHasThem() {
        NumberingDefinition outer = new NumberingDefinition("Outer", List.of(new NumberingLevel().withKind(ListKind.BULLET)));
        NumberingDefinition inner = new NumberingDefinition("Inner", List.of(new NumberingLevel().withKind(ListKind.BULLET)));
        ListBlock nested = new ListBlock("Inner", List.of(new ListItem(new Paragraph(new TextRun("b"))))).withNestingLevel(2);
        PortableDocument document = new PortableDocument(new DocumentMetadata(), List.of(new Section(new ListBlock("Outer",
                List.of(new ListItem(List.of(new Paragraph(new TextRun("a")), nested))))))).withNumbering(List.of(outer, inner));

        FontFace face = FontFace.load(fontBytes(null, null, null, SyntheticFont.cmap12(map(0x2022, 3), map(0x25E6, 4))));
        assertTrue(decompress(pdf(document, PdfWriteOptions.DEFAULT.withFontCollection(FontCollection.EMPTY.addDefault(face)))).contains("<0004>"),
                "With an embedded font level 2 uses ◦.");
        String content = decompress(pdf(document, PdfWriteOptions.DEFAULT));
        assertTrue(Pattern.compile("\\(\\\\225\\) Tj").matcher(content).results().count() == 2 && !content.contains("(?) Tj"), "Standard fonts keep • on every level.");
    }

    /** P04: check against an excerpt from BidiCharacterTest.txt (UAX #9); REGLET_BIDI_TEST may name the complete UCD file. */
    @Test
    void bidiCharacterConformance() throws IOException {
        String path = System.getenv("REGLET_BIDI_TEST");
        List<String> lines;
        if (path != null && !path.isEmpty()) {
            lines = java.nio.file.Files.readAllLines(java.nio.file.Path.of(path));
        } else {
            try (InputStream input = ShapingTest.class.getResourceAsStream("/bidi/BidiCharacterTest.txt")) {
                lines = new String(input.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
            }
        }
        int total = 0;
        List<String> failures = new ArrayList<>();
        for (String raw : lines) {
            String line = raw.split("#", -1)[0].trim();
            if (line.isEmpty()) {
                continue;
            }
            String[] fields = line.split(";");
            int[] cps = Arrays.stream(fields[0].trim().split(" +")).mapToInt(value -> Integer.parseInt(value, 16)).toArray();
            int direction = Integer.parseInt(fields[1]);
            int paragraphLevel = Integer.parseInt(fields[2]);
            int[] expectedLevels = Arrays.stream(fields[3].trim().split(" +")).mapToInt(token -> token.equalsIgnoreCase("x") ? -1 : Integer.parseInt(token)).toArray();
            int[] expectedOrder = fields[4].isBlank() ? new int[0] : Arrays.stream(fields[4].trim().split(" +")).mapToInt(Integer::parseInt).toArray();
            total++;
            if (direction == 2 && BidiAlgorithm.paragraphLevel(cps) != paragraphLevel) {
                failures.add("P2/P3: " + line);
                continue;
            }
            byte[] levels = BidiAlgorithm.resolve(cps, paragraphLevel).levels();
            int[] visual = Arrays.stream(BidiAlgorithm.reorderVisual(levels)).filter(index -> expectedLevels[index] >= 0).toArray();
            boolean levelsOk = true;
            for (int index = 0; index < cps.length; index++) {
                if (expectedLevels[index] >= 0 && levels[index] != expectedLevels[index]) {
                    levelsOk = false;
                    break;
                }
            }
            if (!levelsOk || !Arrays.equals(visual, expectedOrder)) {
                failures.add(line);
            }
        }
        assertTrue(total > 0);
        assertTrue(failures.isEmpty(), "Bidi conformance: " + failures.size() + " of " + total + " cases incorrect, e.g. " + failures.subList(0, Math.min(5, failures.size())));
    }

    // --- synthetic layout tables ------------------------------------------------------------------------------------

    private static byte[] gsub(String script, String feature, int lookupType, byte[] lookupData) {
        return layoutTable(script, feature, lookupType, lookupData);
    }

    private static byte[] gpos(String script, String feature, byte[] lookupData) {
        return layoutTable(script, feature, 2, lookupData);
    }

    /** Builds a GSUB/GPOS table with a script, a feature and a lookup. */
    private static byte[] layoutTable(String script, String feature, int lookupType, byte[] lookupData) {
        OtBuilder b = new OtBuilder();
        b.u32(0x00010000);
        int pScript = b.u16(0);
        int pFeature = b.u16(0);
        int pLookup = b.u16(0);

        // ScriptList
        b.patch(pScript, b.position());
        int scriptList = b.position();
        b.u16(1);
        b.tag(script);
        int pScriptOff = b.u16(0);
        b.patch(pScriptOff, b.position() - scriptList);

        // Script
        int scriptTable = b.position();
        int pDefault = b.u16(0);
        b.u16(0);
        b.patch(pDefault, b.position() - scriptTable);

        // LangSys: lookupOrder, requiredFeatureIndex, featureCount, featureIndex[1]
        b.u16(0);
        b.u16(0xFFFF);
        b.u16(1);
        b.u16(0);

        // FeatureList
        b.patch(pFeature, b.position());
        int featureList = b.position();
        b.u16(1);
        b.tag(feature);
        int pFeatureOff = b.u16(0);
        b.patch(pFeatureOff, b.position() - featureList);

        // Feature: featureParams, lookupCount, lookupIndex[1]
        b.u16(0);
        b.u16(1);
        b.u16(0);

        // LookupList
        b.patch(pLookup, b.position());
        int lookupList = b.position();
        b.u16(1);
        int pLookupOff = b.u16(0);
        b.patch(pLookupOff, b.position() - lookupList);

        // Lookup
        int lookup = b.position();
        b.u16(lookupType);
        b.u16(0);
        b.u16(1);
        int pSubtable = b.u16(0);
        b.patch(pSubtable, b.position() - lookup);
        b.bytes(lookupData);
        return b.toArray();
    }

    /** LigatureSubst (GSUB 4) for exactly one pair. */
    private static byte[] ligatureSubtable(int first, int second, int ligature) {
        OtBuilder b = new OtBuilder();
        int subtable = b.position();
        b.u16(1);
        int pCoverage = b.u16(0);
        b.u16(1);
        int pSet = b.u16(0);
        b.patch(pCoverage, b.position() - subtable);
        b.u16(1);
        b.u16(1);
        b.u16(first);
        b.patch(pSet, b.position() - subtable);
        int set = b.position();
        b.u16(1);
        int pLigature = b.u16(0);
        b.patch(pLigature, b.position() - set);
        b.u16(ligature);
        b.u16(2);
        b.u16(second);
        return b.toArray();
    }

    /** SingleSubst (GSUB 1, format 2) for exactly one glyph. */
    private static byte[] singleSubtable(int from, int to) {
        OtBuilder b = new OtBuilder();
        int subtable = b.position();
        b.u16(2);
        int pCoverage = b.u16(0);
        b.u16(1);
        b.u16(to);
        b.patch(pCoverage, b.position() - subtable);
        b.u16(1);
        b.u16(1);
        b.u16(from);
        return b.toArray();
    }

    /** PairPos (GPOS 2, format 1) for exactly one pair. */
    private static byte[] pairPosSubtable(int first, int second, int xAdvance, int xPlacement) {
        OtBuilder b = new OtBuilder();
        int subtable = b.position();
        b.u16(1);
        int pCoverage = b.u16(0);
        b.u16(0x0005); // ValueFormat1: XPlacement + XAdvance
        b.u16(0x0000);
        b.u16(1);
        int pPairSet = b.u16(0);
        b.patch(pCoverage, b.position() - subtable);
        b.u16(1);
        b.u16(1);
        b.u16(first);
        b.patch(pPairSet, b.position() - subtable);
        b.u16(1);
        b.u16(second);
        b.u16(xPlacement);
        b.u16(xAdvance);
        return b.toArray();
    }

    /** GDEF with a GlyphClassDef (format 1) of glyph/class pairs. */
    private static byte[] gdef(int[]... classes) {
        OtBuilder b = new OtBuilder();
        b.u16(1);
        b.u16(0);
        int pClassDef = b.u16(0);
        b.u16(0);
        b.u16(0);
        b.u16(0);
        b.patch(pClassDef, b.position());
        int maxGlyph = Arrays.stream(classes).mapToInt(entry -> entry[0]).max().orElseThrow();
        b.u16(1);
        b.u16(0);
        b.u16(maxGlyph + 1);
        for (int glyph = 0; glyph <= maxGlyph; glyph++) {
            int current = glyph;
            b.u16(Arrays.stream(classes).filter(entry -> entry[0] == current).mapToInt(entry -> entry[1]).findFirst().orElse(0));
        }
        return b.toArray();
    }

    /** Small big-endian buffer with offset patches for the table assembly. */
    private static final class OtBuilder {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        int position() {
            return bytes.size();
        }

        int u16(int value) {
            int position = bytes.size();
            bytes.write(value >> 8);
            bytes.write(value);
            return position;
        }

        void u32(long value) {
            u16((int) (value >> 16));
            u16((int) value);
        }

        void tag(String tag) {
            bytes.writeBytes(tag.getBytes(StandardCharsets.US_ASCII));
        }

        void bytes(byte[] data) {
            bytes.writeBytes(data);
        }

        void patch(int position, int value) {
            byte[] current = bytes.toByteArray();
            current[position] = (byte) (value >> 8);
            current[position + 1] = (byte) value;
            bytes.reset();
            bytes.writeBytes(current);
        }

        byte[] toArray() {
            return bytes.toByteArray();
        }
    }
}
