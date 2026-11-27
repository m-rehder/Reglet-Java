package io.github.mrehder.reglet;

import java.util.Objects;

/**
 * One border line of a cell.
 *
 * @param style the weight
 * @param color the colour; null means automatic
 */
public record CellBorderLine(CellBorderStyle style, Color color) {
    public CellBorderLine {
        Objects.requireNonNull(style, "style");
    }

    /** A line in the automatic colour. */
    public CellBorderLine(CellBorderStyle style) {
        this(style, null);
    }
}
