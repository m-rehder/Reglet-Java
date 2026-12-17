package com.maganati.reglet.pdf.internal;

/** Provides character widths and vertical layout metrics for text measurement (C# {@code IPdfFontMetrics}). */
public interface PdfFontMetrics {
    /** Width of a code point in 1000ths of an em. */
    public double width(int codePoint);

    /** Ascender in em: how far the baseline is below the line start. */
    public double ascentEm();

    /** Descender below the baseline in em, as a positive value. */
    public double descentEm();

    /** Line height relative to the font size (embedded fonts: the font file's metrics; default fonts: 1.2). */
    public double lineHeightEm();
}
