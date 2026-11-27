package io.github.mrehder.reglet;

import java.util.Objects;

/**
 * A tab stop with position, alignment and optional leader.
 *
 * @param position the position from the left margin
 * @param alignment alignment
 * @param leader leader
 */
public record TabStop(Length position, TabStopAlignment alignment, TabStopLeader leader) {
    /**
     * Creates a tab stop.
     *
     * @throws IllegalArgumentException the position is negative
     */
    public TabStop {
        if (position.points() < 0) {
            throw new IllegalArgumentException("Tab stop position must not be negative.");
        }
        Objects.requireNonNull(alignment, "alignment");
        Objects.requireNonNull(leader, "leader");
    }

    /** A left tab stop without leader. */
    public TabStop(Length position) {
        this(position, TabStopAlignment.LEFT, TabStopLeader.NONE);
    }

    /** A tab stop without leader. */
    public TabStop(Length position, TabStopAlignment alignment) {
        this(position, alignment, TabStopLeader.NONE);
    }
}
