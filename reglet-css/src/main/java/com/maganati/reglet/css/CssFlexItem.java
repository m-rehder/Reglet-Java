package com.maganati.reglet.css;

/** An item of a flex container while its line is laid out. */
final class CssFlexItem {
    final CssBlock box;
    final CssStyle style;
    final CssEdges edges;

    /** Its place among the items in the document, the order they are laid out in. */
    final int index;

    /** How it is aligned across the line. */
    final String align;

    /** For an item aligned by its baseline: how far that lies below its margin box top. */
    Double ascent;

    /** Held to its max-height, so laid out at that height. */
    boolean clamped;

    /** In a row: the height of its margin box before it is stretched. */
    double natural;

    /** How far its content grows across page breaks: no free space to share out when it is a container itself. */
    double growth;

    /** Its forced breaks fell at the top of a page: they stay without effect where the item is aligned. */
    boolean unbroken;

    /** Borders, padding and margins along the main axis. */
    double extra;
    double base;
    double min;
    double max = Double.POSITIVE_INFINITY;

    /** The content size along the main axis: hypothetical, then resolved. */
    double target;
    boolean frozen;

    /** The content size along the cross axis. */
    double cross;

    CssFlexItem(CssBlock box, CssEdges edges, int index, String align) {
        this.box = box;
        this.edges = edges;
        this.index = index;
        this.align = align;
        style = box.style;
    }

    /** A size held within the item's min and max. */
    double clamp(double size) {
        return Math.max(min, Math.min(size, max));
    }
}
