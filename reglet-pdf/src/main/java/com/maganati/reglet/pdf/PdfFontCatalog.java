package com.maganati.reglet.pdf;

import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.fonts.FontMatch;
import com.maganati.reglet.fonts.internal.TrueTypeFont;
import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Resolves fonts: caller-provided TrueType fonts are embedded (matching style from the {@link FontCollection}, missing
 * attributes synthetic), otherwise the default fonts with WinAnsi are used.
 */
final class PdfFontCatalog {
    private final PdfStandardFontManager standardFonts;
    private final PdfTrueTypeFontManager embeddedFonts;
    private final FontCollection embeddedSources;
    private final boolean requireEmbeddedFonts;
    private final String defaultFamily;
    private final Map<String, PdfFontHandle> handles = new HashMap<>();

    PdfFontCatalog(PdfStandardFontManager standardFonts, PdfTrueTypeFontManager embeddedFonts, FontCollection embeddedSources) {
        this(standardFonts, embeddedFonts, embeddedSources, false, null);
    }

    PdfFontCatalog(PdfStandardFontManager standardFonts, PdfTrueTypeFontManager embeddedFonts, FontCollection embeddedSources,
            boolean requireEmbeddedFonts, String defaultFamily) {
        this.standardFonts = Objects.requireNonNull(standardFonts, "standardFonts");
        this.embeddedFonts = embeddedFonts;
        this.embeddedSources = embeddedSources;
        this.requireEmbeddedFonts = requireEmbeddedFonts;
        this.defaultFamily = defaultFamily;
    }

    /** The fallback families of the embedded fonts. */
    List<String> fallbackFamilies() {
        return embeddedFonts != null && embeddedSources != null ? embeddedSources.fallbackFamilies() : List.of();
    }

    PdfFontHandle font(String family, boolean bold, boolean italic) {
        if (embeddedFonts != null && embeddedSources != null) {
            // Without its own family, the default font is searched under the key "" (e.g. headers in PDF/A); text
            // without its own family uses the document's default family if nothing was registered under "".
            String lookup = family == null || family.isEmpty() ? "" : family;
            if (lookup.isEmpty() && !embeddedSources.contains(lookup) && defaultFamily != null && !defaultFamily.isEmpty()) {
                lookup = defaultFamily;
            }
            FontMatch match = embeddedSources.match(lookup, bold, italic);
            if (match != null) {
                // N11: the matching style (variant file) is embedded; only missing attributes are synthetic.
                String embeddedKey = "embedded:" + lookup.toUpperCase(Locale.ROOT) + ":" + (bold ? "b" : "-") + (italic ? "i" : "-");
                PdfFontHandle handle = handles.get(embeddedKey);
                if (handle == null) {
                    PdfEmbeddedFont embedded = embeddedFonts.font(lookup, match.face());
                    handle = new PdfFontHandle(() -> embedded.resourceName, new PdfEmbeddedFontMetrics(embedded.font), true,
                            text -> encodeGlyphs(embedded, text), text -> canEncodeGlyphs(embedded.font, text), match.syntheticBold(),
                            match.syntheticItalic(), embedded.shaper, embedded::recordShaped, requireEmbeddedFonts);
                    handles.put(embeddedKey, handle);
                }
                return handle;
            }
        }

        if (requireEmbeddedFonts) {
            throw new UnsupportedFeatureException(
                    "PDF/A: text without an embedded font is not supported; provide the font family in PdfWriteOptions.Fonts or PdfWriteOptions.FontCollection (empty key for the default font).");
        }

        String baseFont = PdfStandardFonts.resolve(family == null || family.isEmpty() ? defaultFamily : family, bold, italic);
        return handles.computeIfAbsent("standard:" + baseFont, key -> new PdfFontHandle(() -> standardFonts.font(baseFont),
                new PdfStandardFontMetrics(baseFont), false, PdfWinAnsi::encode, PdfWinAnsi::canEncode));
    }

    private static byte[] encodeGlyphs(PdfEmbeddedFont embedded, String text) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(text.length() * 2);
        for (int codePoint : TextShaper.codePoints(text)) {
            int glyph = embedded.font.glyphId(codePoint);
            embedded.record(glyph, new String(Character.toChars(codePoint)));
            bytes.write(glyph >> 8);
            bytes.write(glyph & 0xFF);
        }
        return bytes.toByteArray();
    }

    private static boolean canEncodeGlyphs(TrueTypeFont font, String text) {
        for (int codePoint : TextShaper.codePoints(text)) {
            if (font.glyphId(codePoint) == 0) {
                return false;
            }
        }
        return true;
    }
}
