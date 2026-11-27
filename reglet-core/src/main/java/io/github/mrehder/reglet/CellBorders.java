package io.github.mrehder.reglet;

import java.util.Objects;

/** The borders of a cell's four sides; a null side has none. */
public final class CellBorders implements Cloneable {
    private CellBorderLine top;
    private CellBorderLine bottom;
    private CellBorderLine left;
    private CellBorderLine right;

    /** Creates an instance with default values. */
    public CellBorders() {}

    /** No borders. */
    public static final CellBorders NONE = new CellBorders();

    /** The same line on all four sides. */
    public static CellBorders all(CellBorderLine line) {
        return NONE.withTop(line).withBottom(line).withLeft(line).withRight(line);
    }

    /** The top side. */
    public CellBorderLine top() {
        return top;
    }

    /** Returns a copy with {@link #top()} set. */
    public CellBorders withTop(CellBorderLine value) {
        CellBorders copy = copy();
        copy.top = value;
        return copy;
    }

    /** The bottom side. */
    public CellBorderLine bottom() {
        return bottom;
    }

    /** Returns a copy with {@link #bottom()} set. */
    public CellBorders withBottom(CellBorderLine value) {
        CellBorders copy = copy();
        copy.bottom = value;
        return copy;
    }

    /** The left side. */
    public CellBorderLine left() {
        return left;
    }

    /** Returns a copy with {@link #left()} set. */
    public CellBorders withLeft(CellBorderLine value) {
        CellBorders copy = copy();
        copy.left = value;
        return copy;
    }

    /** The right side. */
    public CellBorderLine right() {
        return right;
    }

    /** Returns a copy with {@link #right()} set. */
    public CellBorders withRight(CellBorderLine value) {
        CellBorders copy = copy();
        copy.right = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof CellBorders other && Objects.equals(top, other.top) && Objects.equals(bottom, other.bottom) && Objects.equals(left, other.left) && Objects.equals(right, other.right);
    }

    @Override
    public int hashCode() {
        return Objects.hash(top, bottom, left, right);
    }

    private CellBorders copy() {
        try {
            return (CellBorders) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
