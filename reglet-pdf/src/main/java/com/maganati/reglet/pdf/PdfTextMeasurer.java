package com.maganati.reglet.pdf;

import com.maganati.reglet.pdf.internal.PdfFontMetrics;
import java.util.Objects;

/** Measures text widths based on the font metrics. */
final class PdfTextMeasurer {
    private PdfTextMeasurer() {}

    /** Width of a text in points at the given font size; an unpaired surrogate counts as U+FFFD (C# {@code EnumerateRunes}). */
    static double measure(PdfFontMetrics metrics, String text, double fontSize) {
        Objects.requireNonNull(metrics, "metrics");
        Objects.requireNonNull(text, "text");
        double units = 0.0;
        for (int index = 0; index < text.length();) {
            int codePoint = text.codePointAt(index);
            index += Character.charCount(codePoint);
            units += metrics.width(Character.isSurrogate((char) codePoint) && codePoint <= 0xFFFF ? 0xFFFD : codePoint);
        }
        return units * fontSize / 1000.0;
    }
}
