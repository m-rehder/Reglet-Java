package io.github.mrehder.reglet;

import java.util.Objects;

/** Line spacing of a paragraph: a multiple or a fixed minimum/line height. */
public final class LineSpacing {
    private final LineSpacingRule rule;
    private final double factor;
    private final Length height;

    private LineSpacing(LineSpacingRule rule, double factor, Length height) {
        this.rule = rule;
        this.factor = factor;
        this.height = height;
    }

    /** Rule of the line spacing. */
    public LineSpacingRule rule() {
        return rule;
    }

    /** Multiple (only for {@link LineSpacingRule#MULTIPLE}). */
    public double factor() {
        return factor;
    }

    /** Height (only for {@link LineSpacingRule#AT_LEAST} or {@link LineSpacingRule#EXACTLY}). */
    public Length height() {
        return height;
    }

    /**
     * Creates a line spacing as a multiple of a single line.
     *
     * @throws IllegalArgumentException the multiple is not positive or finite
     */
    public static LineSpacing multiple(double factor) {
        if (!Double.isFinite(factor) || factor <= 0) {
            throw new IllegalArgumentException("Multiple must be positive and finite: " + factor);
        }
        return new LineSpacing(LineSpacingRule.MULTIPLE, factor, Length.ZERO);
    }

    /**
     * Creates a line spacing with a minimum height.
     *
     * @throws IllegalArgumentException the height is not positive
     */
    public static LineSpacing atLeast(Length height) {
        return new LineSpacing(LineSpacingRule.AT_LEAST, 1, positive(height));
    }

    /**
     * Creates a fixed line spacing.
     *
     * @throws IllegalArgumentException the height is not positive
     */
    public static LineSpacing exactly(Length height) {
        return new LineSpacing(LineSpacingRule.EXACTLY, 1, positive(height));
    }

    private static Length positive(Length height) {
        if (height.points() <= 0) {
            throw new IllegalArgumentException("Height must be positive.");
        }
        return height;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof LineSpacing other && rule == other.rule
            && Double.compare(factor, other.factor) == 0 && height.equals(other.height);
    }

    @Override
    public int hashCode() {
        return Objects.hash(rule, factor, height);
    }
}
