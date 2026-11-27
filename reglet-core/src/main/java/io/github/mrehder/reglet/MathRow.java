package io.github.mrehder.reglet;

import java.util.Collection;
import java.util.List;

/** A sequence of parts, set side by side. */
public final class MathRow extends MathNode {
    private final List<MathNode> items;

    /**
     * Creates a row.
     *
     * @throws IllegalArgumentException there is no part
     */
    public MathRow(Collection<? extends MathNode> items) {
        this(List.<MathNode>copyOf(items));
    }

    private MathRow(List<MathNode> items) {
        super(nonEmpty(items, "A row needs at least one part.").toArray(MathNode[]::new));
        this.items = items;
    }

    static List<MathNode> nonEmpty(List<MathNode> items, String message) {
        if (items.isEmpty()) {
            throw new IllegalArgumentException(message);
        }
        return items;
    }

    /** The parts. */
    public List<MathNode> items() {
        return items;
    }
}
