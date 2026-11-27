package io.github.mrehder.reglet;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/** A table row. */
public final class TableRow implements Cloneable {
    private boolean isHeader;
    private Length height;
    private TableRowHeightRule heightRule = TableRowHeightRule.AUTO;
    private boolean keepTogether;

    private List<TableCell> cells;

    /** Creates a row from cells. */
    public TableRow(Collection<TableCell> cells) {
        this.cells = List.copyOf(cells);
    }

    /** Creates a row from individual cells. */
    public TableRow(TableCell... cells) {
        this(List.of(cells));
    }

    /** The cells of the row. */
    public List<TableCell> cells() {
        return cells;
    }

    /** Internal API: a copy with other cells and every other property kept (used by the tree rebuilds). */
    public TableRow withCells(Collection<TableCell> cells) {
        TableRow copy = copy();
        copy.cells = List.copyOf(cells);
        return copy;
    }

    /** Marks the row as a header row. */
    public boolean isHeader() {
        return isHeader;
    }

    /** Returns a copy with {@link #isHeader()} set. */
    public TableRow withHeader(boolean value) {
        TableRow copy = copy();
        copy.isHeader = value;
        return copy;
    }

    /** Row height; null means automatic. As in Word, a minimum height is for the content (the cells' padding and the grid above the row come on top of it), an exact height ({@link TableRowHeightRule#EXACTLY}) includes both. */
    public Length height() {
        return height;
    }

    /** Returns a copy with {@link #height()} set. */
    public TableRow withHeight(Length value) {
        if (value != null && value.points() <= 0) {
            throw new IllegalArgumentException("Row height must be positive.");
        }
        TableRow copy = copy();
        copy.height = value;
        return copy;
    }

    /** Rule for the row height. */
    public TableRowHeightRule heightRule() {
        return heightRule;
    }

    /** Returns a copy with {@link #heightRule()} set. */
    public TableRow withHeightRule(TableRowHeightRule value) {
        Objects.requireNonNull(value, "heightRule");
        TableRow copy = copy();
        copy.heightRule = value;
        return copy;
    }

    /** Keeps the row on one page (Word's {@code w:cantSplit}, ODT's {@code fo:keep-together}): a row that does not fit at the bottom of a page moves whole to the next one. A row taller than a page is still split. */
    public boolean keepTogether() {
        return keepTogether;
    }

    /** Returns a copy with {@link #keepTogether()} set. */
    public TableRow withKeepTogether(boolean value) {
        TableRow copy = copy();
        copy.keepTogether = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof TableRow other && Objects.equals(isHeader, other.isHeader) && Objects.equals(height, other.height) && Objects.equals(heightRule, other.heightRule) && Objects.equals(keepTogether, other.keepTogether);
    }

    @Override
    public int hashCode() {
        return Objects.hash(isHeader, height, heightRule, keepTogether);
    }

    private TableRow copy() {
        try {
            return (TableRow) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
