package com.maganati.reglet.css;

import com.maganati.reglet.pdf.internal.PdfTag;
import java.util.ArrayList;
import java.util.List;

/** A block box: either block children or inline content (an anonymous block holds the inline runs between blocks). */
final class CssBlock {
    final CssStyle style;
    final List<CssBlock> children = new ArrayList<>();

    /** The inline content when the box holds no block children. */
    List<CssInline> inlines;

    /** The {@code id} of the element, a named destination for links to it. */
    String id;
    CssMarker marker;

    /** A replaced element shown as a block ({@code img} with {@code display: block}). */
    CssImage image;

    /** The element of the box, or null for an anonymous box. */
    String element;

    /** The table when the box is a table wrapper ({@code display: table}). */
    CssTable table;

    /** Its structure element in the tagged PDF; null for a box that has none of its own ({@code html}, {@code body}). */
    PdfTag tag;

    /** Its {@code string-set} assignments, recorded where the box starts; null without any. */
    List<CssStringSet> strings;

    /**
     * The second part of a box split over a change of page width: without a top edge, it still keeps its children's margins
     * inside.
     */
    boolean continued;

    CssBlock(CssStyle style) {
        this.style = style;
    }

    /**
     * In a flex or grid container, a box that is no item: an anonymous box holding only out-of-flow boxes, anchors and
     * collapsible white space (css-flexbox-1, 4: absolutely positioned children are not items).
     */
    boolean outsideFlex() {
        return element == null && inlines != null && inlines.stream().allMatch(inline -> inline instanceof CssInline.OutOfFlow || inline instanceof CssInline.Anchor
            || inline instanceof CssInline.Text text && documentWhiteSpace(text.text));
    }

    /** White space as CSS means it (space, tab, line feed, carriage return, form feed): a no-break space is text. */
    static boolean documentWhiteSpace(String text) {
        return text.chars().allMatch(c -> c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f');
    }
}
