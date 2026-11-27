package io.github.mrehder.reglet;

/** The kind of a {@link DrawingShape} (ADR-0022). */
public enum ShapeKind {
    /** A straight line from the top left to the bottom right corner of the bounding box. */
    LINE,
    /** A rectangle. */
    RECTANGLE,
    /** A rectangle with rounded corners. */
    ROUND_RECTANGLE,
    /** An ellipse (a circle for equal width and height). */
    ELLIPSE,
    /** A free path of {@link ShapePathStep}s. */
    FREEFORM,
    /** A rectangle that holds paragraphs. */
    TEXT_BOX,
}
