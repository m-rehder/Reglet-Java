package com.maganati.reglet.pdf.internal;

import java.util.Locale;

/** Chooses one of the 14 PDF standard fonts (Helvetica, Times, Courier). */
public final class PdfStandardFonts {
    private PdfStandardFonts() {}

    public static String resolve(String fontFamily, boolean bold, boolean italic) {
        String family = fontFamily != null ? fontFamily.toLowerCase(Locale.ROOT) : "";
        if (family.contains("courier") || family.contains("mono")) {
            return bold ? italic ? "Courier-BoldOblique" : "Courier-Bold" : italic ? "Courier-Oblique" : "Courier";
        }
        // "sans-serif", "Microsoft Sans Serif" etc. contain "serif", but are sans-serif.
        if (!family.contains("sans") && (family.contains("times") || family.contains("serif"))) {
            return bold ? italic ? "Times-BoldItalic" : "Times-Bold" : italic ? "Times-Italic" : "Times-Roman";
        }
        return bold ? italic ? "Helvetica-BoldOblique" : "Helvetica-Bold" : italic ? "Helvetica-Oblique" : "Helvetica";
    }
}
