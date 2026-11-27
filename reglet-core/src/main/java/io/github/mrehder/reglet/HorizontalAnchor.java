package io.github.mrehder.reglet;

/** What the horizontal position of a floating image or shape counts from. */
public enum HorizontalAnchor {
    /** The text column (the default). */
    COLUMN,
    /** The left edge of the page. */
    PAGE,
    /** The left page margin. */
    MARGIN,
    /** The anchor character; the PDF writer places a block-level object like {@link #COLUMN}. */
    CHARACTER,
}
