package com.maganati.reglet.pdf;

import com.maganati.reglet.fonts.internal.TrueTypeFont;
import com.maganati.reglet.pdf.internal.PdfFontMetrics;
import java.util.Objects;

/**
 * Metrics of an embedded TrueType font: widths from hmtx, vertical metrics from hhea. An East Asian font takes Word's
 * single line instead: 1.3 times its Windows ascent and descent, the extra room half above and half below the text.
 */
final class PdfEmbeddedFontMetrics implements PdfFontMetrics {
    /** The share of the Windows height Word adds above and below the text of an East Asian font. */
    private static final double EAST_ASIAN_EXTRA = 0.15;

    private final TrueTypeFont font;
    private final double scale;

    PdfEmbeddedFontMetrics(TrueTypeFont font) {
        this.font = Objects.requireNonNull(font, "font");
        this.scale = 1000.0 / font.unitsPerEm();
    }

    @Override
    public double width(int codePoint) {
        return font.advanceWidth(font.glyphId(codePoint)) * scale;
    }

    private boolean eastAsianLine() {
        return font.isEastAsian() && font.winAscent() + font.winDescent() > 0;
    }

    @Override
    public double ascentEm() {
        return eastAsianLine() ? (font.winAscent() + (EAST_ASIAN_EXTRA * (font.winAscent() + font.winDescent()))) / font.unitsPerEm()
                : (double) font.ascender() / font.unitsPerEm();
    }

    @Override
    public double descentEm() {
        return eastAsianLine() ? (font.winDescent() + (EAST_ASIAN_EXTRA * (font.winAscent() + font.winDescent()))) / font.unitsPerEm()
                : -(double) font.descender() / font.unitsPerEm();
    }

    @Override
    public double lineHeightEm() {
        return eastAsianLine() ? (1 + (2 * EAST_ASIAN_EXTRA)) * (font.winAscent() + font.winDescent()) / font.unitsPerEm()
                : (double) (font.ascender() - font.descender() + font.lineGap()) / font.unitsPerEm();
    }
}
