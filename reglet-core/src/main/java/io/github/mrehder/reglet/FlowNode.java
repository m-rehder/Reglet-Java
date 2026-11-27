package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.Guard;
import java.util.Objects;

/** A symbol of a {@link Diagram}: its look, text and place. */
public final class FlowNode implements Cloneable {
    private Color fill;
    private Color outline;
    private Color textColor;
    private Length fontSize = Length.fromPoints(10);

    private final String id;
    private final FlowNodeKind kind;
    private final String text;
    private final Length x;
    private final Length y;
    private final Length width;
    private final Length height;

    /**
     * Creates a node.
     *
     * @throws IllegalArgumentException the id is empty, the position is negative or the size not positive
     */
    public FlowNode(String id, FlowNodeKind kind, String text, Length x, Length y, Length width, Length height) {
        Guard.notBlank(id, "id");
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(kind, "kind");
        if (!Double.isFinite(x.points()) || !Double.isFinite(y.points()) || x.points() < 0 || y.points() < 0) {
            throw new IllegalArgumentException("A node position must be finite and not negative.");
        }
        if (!Double.isFinite(width.points()) || !Double.isFinite(height.points()) || width.points() <= 0 || height.points() <= 0) {
            throw new IllegalArgumentException("A node size must be finite and positive.");
        }
        this.id = id;
        this.kind = kind;
        this.text = text;
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
    }

    /** The identifier. */
    public String id() {
        return id;
    }

    /** The symbol. */
    public FlowNodeKind kind() {
        return kind;
    }

    /** The text. */
    public String text() {
        return text;
    }

    /** The left edge in the diagram. */
    public Length x() {
        return x;
    }

    /** The top edge in the diagram. */
    public Length y() {
        return y;
    }

    /** The width. */
    public Length width() {
        return width;
    }

    /** The height. */
    public Length height() {
        return height;
    }

    /** The fill; a light blue when null. */
    public Color fill() {
        return fill;
    }

    /** Returns a copy with {@link #fill()} set. */
    public FlowNode withFill(Color value) {
        FlowNode copy = copy();
        copy.fill = value;
        return copy;
    }

    /** The outline; a dark blue when null. */
    public Color outline() {
        return outline;
    }

    /** Returns a copy with {@link #outline()} set. */
    public FlowNode withOutline(Color value) {
        FlowNode copy = copy();
        copy.outline = value;
        return copy;
    }

    /** The text color; black when null. */
    public Color textColor() {
        return textColor;
    }

    /** Returns a copy with {@link #textColor()} set. */
    public FlowNode withTextColor(Color value) {
        FlowNode copy = copy();
        copy.textColor = value;
        return copy;
    }

    /** The font size of the text (default 10 points). */
    public Length fontSize() {
        return fontSize;
    }

    /** Returns a copy with {@link #fontSize()} set. */
    public FlowNode withFontSize(Length value) {
        Objects.requireNonNull(value, "fontSize");
        if (!Double.isFinite(value.points()) || value.points() <= 0) {
            throw new IllegalArgumentException("The font size must be positive.");
        }
        FlowNode copy = copy();
        copy.fontSize = value;
        return copy;
    }

    private FlowNode copy() {
        try {
            return (FlowNode) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
