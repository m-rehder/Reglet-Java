package io.github.mrehder.reglet;

import java.util.Collection;
import java.util.List;

/** An ordered or unordered list that uses a numbering definition of the document. */
public final class ListBlock extends Block implements Cloneable {
    private int nestingLevel = 1;

    /** Maximum supported nesting depth. */
    public static final int MAX_NESTING_LEVEL = NumberingDefinition.MAX_LEVELS;

    private final String numberingName;
    private final List<ListItem> items;

    /**
     * Creates a list.
     *
     * @throws DocumentValidationException the numbering name is not a valid NCName
     */
    public ListBlock(String numberingName, Collection<ListItem> items) {
        if (!NumberingDefinition.isNcName(numberingName)) {
            throw new DocumentValidationException("The numbering name must be a valid NCName.", "numberingName");
        }
        this.numberingName = numberingName;
        this.items = List.copyOf(items);
    }

    /** Name of the numbering definition the list uses ({@link PortableDocument#numbering()}); later lists with the same name continue. */
    public String numberingName() {
        return numberingName;
    }

    /** The entries of the list. */
    public List<ListItem> items() {
        return items;
    }

    /** Minimum nesting depth (1 = top level). A list in a list item sits in DOCX and PDF automatically at least one level deeper than the surrounding list; ODT represents the level solely via the nesting. The depth selects the level of the numbering definition; a deeper list repeats the last defined level. */
    public int nestingLevel() {
        return nestingLevel;
    }

    /** Returns a copy with {@link #nestingLevel()} set. */
    public ListBlock withNestingLevel(int value) {
        if (value < 1 || value > MAX_NESTING_LEVEL) {
            throw new IllegalArgumentException("Nesting depth must be between 1 and " + MAX_NESTING_LEVEL + ": " + value);
        }
        ListBlock copy = copy();
        copy.nestingLevel = value;
        return copy;
    }

    private ListBlock copy() {
        try {
            return (ListBlock) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
