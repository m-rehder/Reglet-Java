package io.github.mrehder.reglet;

/** Wrapping of the text around a floating image. */
public enum ImageWrap {
    /** Inline (as character); the image is part of the text line. */
    NONE,
    /** Floating; the text wraps on both sides of the image. */
    SQUARE,
    /** Floating; the text stops above and continues below the image. */
    TOP_AND_BOTTOM,
    /** Floating; the text runs through the image (Word wraps tightly around its contour, the PDF and ODT wrap around the bounding box without reserving space). */
    THROUGH,
    /** Floating behind the text; the text is not moved. */
    BEHIND,
    /** Floating in front of the text; the text is not moved. */
    IN_FRONT,
}
