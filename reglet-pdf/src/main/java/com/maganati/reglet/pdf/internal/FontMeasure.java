package com.maganati.reglet.pdf.internal;

/** A font as the PDF writer draws with it, for measuring text. */
public interface FontMeasure {
    /** The width of a text in points, kerning and ligatures included. */
    double measure(String text, double fontSize);

    PdfFontMetrics metrics();

    boolean isEmbedded();
}
