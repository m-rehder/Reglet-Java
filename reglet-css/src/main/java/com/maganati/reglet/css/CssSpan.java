package com.maganati.reglet.css;

import com.maganati.reglet.pdf.internal.PdfTag;

/** An inline element's part in the boxes of its text: its link and its background. */
final class CssSpan {
    final CssStyle style;
    final String link;
    final CssSpan parent;
    final int depth;

    /** The link element in the tagged PDF of the outermost span of a link. */
    PdfTag linkTag;

    CssSpan(CssStyle style, String link, CssSpan parent) {
        this.style = style;
        this.link = link != null || parent == null ? link : parent.link;
        this.parent = parent;
        depth = parent == null ? 0 : parent.depth + 1;
    }
}
