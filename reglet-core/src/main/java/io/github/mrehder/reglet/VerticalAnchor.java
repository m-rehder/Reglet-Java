package io.github.mrehder.reglet;

/** What the vertical position of a floating image or shape counts from. */
public enum VerticalAnchor {
    /** The top of the anchor paragraph (the default). */
    PARAGRAPH,
    /** The top edge of the page. */
    PAGE,
    /** The top page margin. */
    MARGIN,
    /** The anchor line; the PDF writer places a block-level object like {@link #PARAGRAPH}. */
    LINE,
}
