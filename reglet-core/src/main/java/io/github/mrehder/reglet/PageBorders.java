package io.github.mrehder.reglet;

import java.util.Objects;

/** The border of a page (phase AJ, AJ05): the four sides (optional) and the distance between the border and the text. A page border belongs to the section; the formats draw it around the text area of every page of the section. */
public final class PageBorders implements Cloneable {
    private ParagraphBorder top;
    private ParagraphBorder right;
    private ParagraphBorder bottom;
    private ParagraphBorder left;
    private Length offset;

    /** Creates an instance with default values. */
    public PageBorders() {}

    /** The top border; null means no border on this side. */
    public ParagraphBorder top() {
        return top;
    }

    /** Returns a copy with {@link #top()} set. */
    public PageBorders withTop(ParagraphBorder value) {
        PageBorders copy = copy();
        copy.top = value;
        return copy;
    }

    /** The right border; null means no border on this side. */
    public ParagraphBorder right() {
        return right;
    }

    /** Returns a copy with {@link #right()} set. */
    public PageBorders withRight(ParagraphBorder value) {
        PageBorders copy = copy();
        copy.right = value;
        return copy;
    }

    /** The bottom border; null means no border on this side. */
    public ParagraphBorder bottom() {
        return bottom;
    }

    /** Returns a copy with {@link #bottom()} set. */
    public PageBorders withBottom(ParagraphBorder value) {
        PageBorders copy = copy();
        copy.bottom = value;
        return copy;
    }

    /** The left border; null means no border on this side. */
    public ParagraphBorder left() {
        return left;
    }

    /** Returns a copy with {@link #left()} set. */
    public PageBorders withLeft(ParagraphBorder value) {
        PageBorders copy = copy();
        copy.left = value;
        return copy;
    }

    /** The distance between the border and the text (default: 24 points); null means the default. */
    public Length offset() {
        return offset;
    }

    /** Returns a copy with {@link #offset()} set. */
    public PageBorders withOffset(Length value) {
        PageBorders copy = copy();
        copy.offset = value;
        return copy;
    }

    /** Whether no side has a border. */
    public boolean isEmpty() {
        return top == null && right == null && bottom == null && left == null;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof PageBorders other && Objects.equals(top, other.top) && Objects.equals(right, other.right) && Objects.equals(bottom, other.bottom) && Objects.equals(left, other.left) && Objects.equals(offset, other.offset);
    }

    @Override
    public int hashCode() {
        return Objects.hash(top, right, bottom, left, offset);
    }

    private PageBorders copy() {
        try {
            return (PageBorders) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
