package io.github.mrehder.reglet;

import java.util.Objects;

/** Borders of a paragraph (per side optional). */
public final class ParagraphBorders implements Cloneable {
    private ParagraphBorder top;
    private ParagraphBorder right;
    private ParagraphBorder bottom;
    private ParagraphBorder left;

    /** Creates an instance with default values. */
    public ParagraphBorders() {}

    /**
     * The explicit empty border set (no borders on any side). A {@code null}
     * {@link ParagraphStyle#borders()} means "not set" and inherits; this instance removes an inherited border.
     */
    public static final ParagraphBorders NONE = new ParagraphBorders();

    /** Creates borders on all four sides. */
    public static ParagraphBorders all(ParagraphBorder border) {
        Objects.requireNonNull(border, "border");
        return new ParagraphBorders().withTop(border).withRight(border).withBottom(border).withLeft(border);
    }

    /** Top border. */
    public ParagraphBorder top() {
        return top;
    }

    /** Returns a copy with {@link #top()} set. */
    public ParagraphBorders withTop(ParagraphBorder value) {
        ParagraphBorders copy = copy();
        copy.top = value;
        return copy;
    }

    /** Right border. */
    public ParagraphBorder right() {
        return right;
    }

    /** Returns a copy with {@link #right()} set. */
    public ParagraphBorders withRight(ParagraphBorder value) {
        ParagraphBorders copy = copy();
        copy.right = value;
        return copy;
    }

    /** Bottom border. */
    public ParagraphBorder bottom() {
        return bottom;
    }

    /** Returns a copy with {@link #bottom()} set. */
    public ParagraphBorders withBottom(ParagraphBorder value) {
        ParagraphBorders copy = copy();
        copy.bottom = value;
        return copy;
    }

    /** Left border. */
    public ParagraphBorder left() {
        return left;
    }

    /** Returns a copy with {@link #left()} set. */
    public ParagraphBorders withLeft(ParagraphBorder value) {
        ParagraphBorders copy = copy();
        copy.left = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof ParagraphBorders other && Objects.equals(top, other.top) && Objects.equals(right, other.right) && Objects.equals(bottom, other.bottom) && Objects.equals(left, other.left);
    }

    @Override
    public int hashCode() {
        return Objects.hash(top, right, bottom, left);
    }

    private ParagraphBorders copy() {
        try {
            return (ParagraphBorders) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
