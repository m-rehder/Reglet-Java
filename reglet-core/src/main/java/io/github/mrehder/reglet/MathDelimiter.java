package io.github.mrehder.reglet;

import java.util.Collection;
import java.util.List;

/** Brackets around one or more parts separated by commas. */
public final class MathDelimiter extends MathNode {
    /** The characters that are allowed as opening or closing bracket. */
    public static final String BRACKETS = "()[]{}|‖⌊⌋⌈⌉⟨⟩";

    private final Character open;
    private final Character close;
    private final List<MathNode> items;

    /**
     * Creates a bracketed group.
     *
     * @param open the opening bracket; null for none
     * @param close the closing bracket; null for none
     * @throws IllegalArgumentException a bracket is not one of {@link #BRACKETS} or there is no part
     */
    public MathDelimiter(Character open, Character close, Collection<? extends MathNode> items) {
        this(open, close, List.<MathNode>copyOf(items));
    }

    private MathDelimiter(Character open, Character close, List<MathNode> items) {
        super(MathRow.nonEmpty(items, "A group needs at least one part.").toArray(MathNode[]::new));
        for (Character bracket : new Character[] {open, close}) {
            if (bracket != null && BRACKETS.indexOf(bracket) < 0) {
                throw new IllegalArgumentException("The bracket must be one of " + BRACKETS + ".");
            }
        }
        this.open = open;
        this.close = close;
        this.items = items;
    }

    /** The opening bracket; null for none. */
    public Character open() {
        return open;
    }

    /** The closing bracket; null for none. */
    public Character close() {
        return close;
    }

    /** The parts, set apart by commas. */
    public List<MathNode> items() {
        return items;
    }
}
