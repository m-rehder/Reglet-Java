package com.maganati.reglet.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.fonts.internal.TrueTypeFont;
import com.maganati.reglet.pdf.internal.TrueTypeSubsetter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.InflaterInputStream;
import org.junit.jupiter.api.Test;

/** Port of SubsetChecks (P05): TrueType subsetting with a synthetic font (40 glyphs, glyph 5 a composite of 3). */
class TrueTypeSubsetterTest {
    private static int glyphLength(byte[] data, int glyph) {
        TrueTypeFont font = TrueTypeFont.load(data);
        ByteBuffer buffer = ByteBuffer.wrap(data);
        boolean longFormat = buffer.getShort(font.table("head").offset() + 50) != 0;
        int loca = font.table("loca").offset();
        java.util.function.IntUnaryOperator offset = id -> longFormat ? buffer.getInt(loca + id * 4) : (buffer.getShort(loca + id * 2) & 0xFFFF) * 2;
        return offset.applyAsInt(glyph + 1) - offset.applyAsInt(glyph);
    }

    private static int firstComponent(byte[] data, int glyph) {
        TrueTypeFont font = TrueTypeFont.load(data);
        ByteBuffer buffer = ByteBuffer.wrap(data);
        boolean longFormat = buffer.getShort(font.table("head").offset() + 50) != 0;
        int loca = font.table("loca").offset();
        int start = longFormat ? buffer.getInt(loca + glyph * 4) : (buffer.getShort(loca + glyph * 2) & 0xFFFF) * 2;
        return buffer.getShort(font.table("glyf").offset() + start + 12) & 0xFFFF;
    }

    @Test
    void subsetsToUsedGlyphs() {
        byte[] data = SyntheticFont.subset(false);
        TrueTypeFont font = TrueTypeFont.load(data);
        byte[] result = TrueTypeSubsetter.trySubset(font, Set.of(3, 5));
        assertNotNull(result);
        assertTrue(result.length < data.length);
        TrueTypeFont subset = TrueTypeFont.load(result);
        assertEquals(font.numGlyphs(), subset.numGlyphs(), "the glyph IDs are kept");
        assertTrue(subset.glyphId('A') == 3 && subset.glyphId('B') == 5 && subset.glyphId(0x1F600) == 0);
        assertTrue(glyphLength(result, 4) == 0 && glyphLength(result, 3) > 0);
        assertEquals(600, subset.advanceWidth(3), 1e-9);
        byte[] composite = TrueTypeSubsetter.trySubset(TrueTypeFont.load(data), Set.of(5));
        assertTrue(firstComponent(composite, 5) == 3 && glyphLength(composite, 3) > 0, "the component glyph stays");
    }

    @Test
    void handlesLayoutTablesAndNegativeOffsets() {
        byte[] result = TrueTypeSubsetter.trySubset(TrueTypeFont.load(SyntheticFont.subset(true)), Set.of(3));
        assertNotNull(result, "a font with GDEF is reduced");
        assertNull(TrueTypeFont.load(result).table("GDEF"), "the layout table is dropped");
        byte[] data = SyntheticFont.subset(false);
        TrueTypeFont.Table loca = TrueTypeFont.load(data).table("loca");
        for (int index = 0; index + 4 <= loca.length(); index += 4) {
            ByteBuffer.wrap(data).putInt(loca.offset() + index, 0x80000000);
        }
        assertNull(TrueTypeSubsetter.trySubset(TrueTypeFont.load(data), Set.of(3)), "negative glyph offsets embed the complete font");
    }

    private static byte[] embeddedFont(byte[] pdf) throws IOException {
        String text = new String(pdf, StandardCharsets.ISO_8859_1);
        Matcher match = Pattern.compile("/FontFile2 (\\d+) 0 R").matcher(text);
        assertTrue(match.find());
        int object = text.indexOf("\n" + match.group(1) + " 0 obj\n");
        int start = text.indexOf("stream\n", object) + "stream\n".length();
        int end = text.indexOf("\nendstream", start);
        try (InflaterInputStream zlib = new InflaterInputStream(new ByteArrayInputStream(pdf, start, end - start))) {
            return zlib.readAllBytes();
        }
    }

    private static byte[] write(PortableDocument document, byte[] font) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document, buffer, PdfWriteOptions.DEFAULT.withFonts(Map.of("F", font)));
        return buffer.toByteArray();
    }

    @Test
    void embedsTheUsedGlyphs() throws IOException {
        PortableDocument linked = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.of(new TextRun("A").withFontFamily("F"),
                new Hyperlink("https://example.com", List.of(new TextRun("B").withFontFamily("F")))))));
        byte[] embedded = embeddedFont(write(linked, SyntheticFont.subset(false)));
        assertTrue(glyphLength(embedded, 3) > 0 && glyphLength(embedded, 5) > 0 && glyphLength(embedded, 4) == 0, "glyphs of links are recorded too");
        byte[] font = SyntheticFont.subset(false);
        byte[] pdf = write(PortableDocument.create().paragraph(p -> p.span("A", false, false, false, null, null, "F")).build(), font);
        byte[] subset = embeddedFont(pdf);
        assertTrue(subset.length < font.length && glyphLength(subset, 3) > 0 && glyphLength(subset, 5) == 0);
        String text = new String(pdf, StandardCharsets.ISO_8859_1);
        assertTrue(text.contains("<0003> <0041>"), "ToUnicode maps glyph 3 to 'A'");
        assertTrue(Pattern.compile("/BaseFont /[A-Z]{6}\\+SubsetTest ").matcher(text).find(), "the subset name carries a six-letter tag");
    }

    /** Paged HTML (ADR-0039) embeds a collection font reduced to the glyphs of the written characters, with the cmap a browser needs. */
    @Test
    void embedsSubsetFontInPagedHtml() throws IOException {
        byte[] font = SyntheticFont.subset(false);
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().writeHtml(PortableDocument.create().paragraph(p -> p.span("AA", false, false, false, null, null, "F")).build(), buffer,
                PdfWriteOptions.DEFAULT.withFonts(Map.of("F", font)), PdfHtmlOptions.DEFAULT);
        Matcher match = Pattern.compile("data:font/ttf;base64,([^)]+)\\)").matcher(buffer.toString(StandardCharsets.UTF_8));
        assertTrue(match.find());
        byte[] embedded = java.util.Base64.getDecoder().decode(match.group(1));
        TrueTypeFont subset = TrueTypeFont.load(embedded);
        assertTrue(embedded.length < font.length, "the HTML embeds the reduced font (" + embedded.length + " of " + font.length + " bytes)");
        assertTrue(subset.glyphId('A') == 3 && subset.glyphId('B') == 0 && subset.glyphId(0x1F600) == 0, "the cmap keeps the written 'A' only");
        assertTrue(glyphLength(embedded, 3) > 0 && glyphLength(embedded, 5) == 0, "only the written glyph keeps its outline");
    }
}
