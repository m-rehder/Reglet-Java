package com.maganati.reglet.css;

import com.maganati.reglet.pdf.internal.PdfTag;

/** The marker of a list item. */
final class CssMarker {
    final String type;
    final int ordinal;
    final boolean inside;
    final CssStyle style;

    /** Its label element ({@code Lbl}) in the tagged PDF. */
    PdfTag tag;

    CssMarker(String type, int ordinal, boolean inside, CssStyle style) {
        this.type = type;
        this.ordinal = ordinal;
        this.inside = inside;
        this.style = style;
    }
}
