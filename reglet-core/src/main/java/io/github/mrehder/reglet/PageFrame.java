package io.github.mrehder.reglet;

import java.util.Objects;

/** A frame at the paper edge (phase S). The frame lies {@link #inset()} from the paper edge and is drawn with {@link #width()}. */
public final class PageFrame implements Cloneable {
    private Length width = Length.fromPoints(1);
    private Length inset = Length.fromPoints(18);
    private Color color = Color.BLACK;

    /** Creates an instance with default values. */
    public PageFrame() {}

    /** Line width of the border. Default is 1 point. */
    public Length width() {
        return width;
    }

    /** Returns a copy with {@link #width()} set. */
    public PageFrame withWidth(Length value) {
        Objects.requireNonNull(value, "width");
        if (value.points() <= 0) {
            throw new IllegalArgumentException("Border width must be positive.");
        }
        PageFrame copy = copy();
        copy.width = value;
        return copy;
    }

    /** Distance of the frame from the paper edge. Default is 18 points. */
    public Length inset() {
        return inset;
    }

    /** Returns a copy with {@link #inset()} set. */
    public PageFrame withInset(Length value) {
        Objects.requireNonNull(value, "inset");
        if (value.points() < 0) {
            throw new IllegalArgumentException("Border spacing must not be negative.");
        }
        PageFrame copy = copy();
        copy.inset = value;
        return copy;
    }

    /** Border color. Default is black. */
    public Color color() {
        return color;
    }

    /** Returns a copy with {@link #color()} set. */
    public PageFrame withColor(Color value) {
        Objects.requireNonNull(value, "color");
        PageFrame copy = copy();
        copy.color = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof PageFrame other && Objects.equals(width, other.width) && Objects.equals(inset, other.inset) && Objects.equals(color, other.color);
    }

    @Override
    public int hashCode() {
        return Objects.hash(width, inset, color);
    }

    private PageFrame copy() {
        try {
            return (PageFrame) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
