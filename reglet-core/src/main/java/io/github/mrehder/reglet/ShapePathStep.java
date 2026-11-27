package io.github.mrehder.reglet;

import java.util.Objects;

/**
 * One step of the path of a freeform. Coordinates are measured from the top left corner of the bounding
 * box of the shape.
 *
 * @param command the command
 * @param x target x
 * @param y target y
 * @param x1 first control point x (curves)
 * @param y1 first control point y (curves)
 * @param x2 second control point x (curves)
 * @param y2 second control point y (curves)
 */
public record ShapePathStep(ShapePathCommand command, Length x, Length y, Length x1, Length y1, Length x2, Length y2) {
    /** Missing lengths are zero (C# {@code default}). */
    public ShapePathStep {
        Objects.requireNonNull(command, "command");
        x = x != null ? x : Length.ZERO;
        y = y != null ? y : Length.ZERO;
        x1 = x1 != null ? x1 : Length.ZERO;
        y1 = y1 != null ? y1 : Length.ZERO;
        x2 = x2 != null ? x2 : Length.ZERO;
        y2 = y2 != null ? y2 : Length.ZERO;
    }

    /** A step without control points. */
    public ShapePathStep(ShapePathCommand command, Length x, Length y) {
        this(command, x, y, null, null, null, null);
    }
}
