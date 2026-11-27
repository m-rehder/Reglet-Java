package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.CellReference;
import java.util.Objects;

/**
 * A rectangular range of cells, such as {@code A1:C3}; all 1-based.
 *
 * @param firstRow the top row
 * @param firstColumn the left column
 * @param lastRow the bottom row
 * @param lastColumn the right column
 */
public record CellRange(int firstRow, int firstColumn, int lastRow, int lastColumn) {
    /**
     * Parses {@code A1:C3} (corners in any order) or a single cell {@code B2}.
     *
     * @throws IllegalArgumentException the text is not an A1 range
     */
    public static CellRange parse(String range) {
        Objects.requireNonNull(range, "range");
        String[] parts = range.split(":", -1);
        CellReference.Address first = parts.length == 1 || parts.length == 2 ? CellReference.tryParse(parts[0]) : null;
        CellReference.Address last = first == null ? null : CellReference.tryParse(parts[parts.length - 1]);
        if (last == null) {
            throw new IllegalArgumentException("'" + range + "' is not an A1 range.");
        }
        return new CellRange(Math.min(first.row(), last.row()), Math.min(first.column(), last.column()),
            Math.max(first.row(), last.row()), Math.max(first.column(), last.column()));
    }

    /** Whether the range is a single cell. */
    public boolean isSingleCell() {
        return firstRow == lastRow && firstColumn == lastColumn;
    }

    /** Whether the two ranges share a cell. */
    public boolean overlaps(CellRange other) {
        return firstRow <= other.lastRow && other.firstRow <= lastRow && firstColumn <= other.lastColumn && other.firstColumn <= lastColumn;
    }

    /** The range as {@code A1:C3} (a single cell as {@code B2}). */
    @Override
    public String toString() {
        return isSingleCell() ? CellReference.format(firstRow, firstColumn)
            : CellReference.format(firstRow, firstColumn) + ":" + CellReference.format(lastRow, lastColumn);
    }
}
