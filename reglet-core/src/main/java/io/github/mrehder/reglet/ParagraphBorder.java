package io.github.mrehder.reglet;

import java.util.Objects;

/**
 * A border (line style, width, color).
 *
 * @param style line style
 * @param width line width; {@code null} in the constructor means 0.5 points
 * @param color line color; {@code null} in the constructor means black
 */
public record ParagraphBorder(BorderStyle style, Length width, Color color) {
    /** No border; on a {@link TableBlock} it removes the default grid. */
    public static final ParagraphBorder NONE = new ParagraphBorder(BorderStyle.NONE);

    /**
     * Creates a border with style, width and color.
     *
     * @throws IllegalArgumentException the width is not positive
     */
    public ParagraphBorder {
        Objects.requireNonNull(style, "style");
        if (width != null && width.points() <= 0) {
            throw new IllegalArgumentException("Border width must be positive.");
        }
        width = width != null ? width : Length.fromPoints(0.5);
        color = color != null ? color : Color.BLACK;
    }

    /** A single black line of 0.5 points. */
    public ParagraphBorder() {
        this(BorderStyle.SINGLE, null, null);
    }

    /** A black line of 0.5 points in the given style. */
    public ParagraphBorder(BorderStyle style) {
        this(style, null, null);
    }
}
