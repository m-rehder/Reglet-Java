package io.github.mrehder.reglet;

/** The command of a {@link ShapePathStep}. */
public enum ShapePathCommand {
    /** Starts a new sub path at the point. */
    MOVE_TO,
    /** A straight line to the point. */
    LINE_TO,
    /** A cubic Bézier curve to the point with two control points. */
    CUBIC_TO,
    /** Closes the current sub path; the points are ignored. */
    CLOSE,
}
