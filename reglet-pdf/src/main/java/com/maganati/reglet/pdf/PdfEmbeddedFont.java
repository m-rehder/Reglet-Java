package com.maganati.reglet.pdf;

import com.maganati.reglet.fonts.FontFace;
import com.maganati.reglet.fonts.internal.TrueTypeFont;
import com.maganati.reglet.internal.BidiData;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * An embedded TrueType style. The PDF objects are reserved when the font is first used and written at the end of the
 * document ({@code PdfTrueTypeFontManager.finish}): only then is known which glyphs were drawn, so the subset never
 * misses a glyph.
 */
final class PdfEmbeddedFont {
    private final Set<Integer> usedGlyphs = new HashSet<>();
    private final Map<Integer, String> glyphText = new HashMap<>();

    final FontFace face;
    final TrueTypeFont font;
    final OpenTypeLayout layout;
    final TextShaper shaper;
    final int fontFileObject;
    final int descriptorObject;
    final int cidFontObject;
    final int type0Object;
    final int toUnicodeObject;
    final String resourceName;

    PdfEmbeddedFont(FontFace face, TrueTypeFont font, OpenTypeLayout layout, TextShaper shaper, int fontFileObject, int descriptorObject,
            int cidFontObject, int type0Object, int toUnicodeObject, String resourceName) {
        this.face = face;
        this.font = font;
        this.layout = layout;
        this.shaper = shaper;
        this.fontFileObject = fontFileObject;
        this.descriptorObject = descriptorObject;
        this.cidFontObject = cidFontObject;
        this.type0Object = type0Object;
        this.toUnicodeObject = toUnicodeObject;
        this.resourceName = resourceName;
    }

    /** The glyphs written into content streams. */
    Set<Integer> usedGlyphs() {
        return Collections.unmodifiableSet(usedGlyphs);
    }

    /** The text each used glyph stands for (ToUnicode); ligatures map to several characters. */
    Map<Integer, String> glyphText() {
        return Collections.unmodifiableMap(glyphText);
    }

    /** Records a drawn glyph and the text it represents (the first mapping wins). */
    void record(int glyph, String text) {
        usedGlyphs.add(glyph);
        if (glyph != 0 && !text.isEmpty()) {
            glyphText.putIfAbsent(glyph, text);
        }
    }

    /** Records shaped glyphs: the first glyph of a cluster maps to the cluster's characters (a ligature to all of them). */
    void recordShaped(String text, List<ShapedGlyph> glyphs) {
        List<String> codePoints = new ArrayList<>(text.length());
        for (int codePoint : TextShaper.codePoints(text)) {
            codePoints.add(new String(Character.toChars(codePoint)));
        }

        TreeSet<Integer> clusterStarts = new TreeSet<>();
        for (ShapedGlyph glyph : glyphs) {
            clusterStarts.add(glyph.cluster());
        }
        Set<Integer> mapped = new HashSet<>();
        for (ShapedGlyph glyph : glyphs) {
            String clusterText = "";
            if (mapped.add(glyph.cluster()) && glyph.cluster() >= 0 && glyph.cluster() < codePoints.size()) {
                Integer higher = clusterStarts.higher(glyph.cluster());
                int next = higher != null ? higher : codePoints.size();
                clusterText = String.join("", codePoints.subList(glyph.cluster(), Math.min(codePoints.size(), glyph.cluster() + Math.max(1, next - glyph.cluster()))));

                // A mirrored glyph (UAX #9 L4: ")" drawn as "(") maps to its own character, so the same glyph in
                // left-to-right text does not copy as the opposite bracket.
                int source = clusterText.codePointAt(0);
                if (next - glyph.cluster() == 1 && BidiData.hasMirror(source) && font.glyphId(source) != glyph.glyphId()
                        && font.glyphId(BidiData.mirror(source)) == glyph.glyphId()) {
                    clusterText = new String(Character.toChars(BidiData.mirror(source)));
                }
            }
            record(glyph.glyphId(), clusterText);
        }
    }
}
