package io.github.mrehder.reglet;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/** A table cell. */
public final class TableCell implements Cloneable {
    private TextAlignment alignment = TextAlignment.LEFT;
    private TableCellVerticalAlignment verticalAlignment = TableCellVerticalAlignment.TOP;
    private int columnSpan = 1;
    private int rowSpan = 1;
    private Color background;
    private Length padding;
    private Length paddingHorizontal;
    private Length paddingVertical;
    private ParagraphBorders borders;

    /**
     * The largest column or row span (1000). The writers lay out a span cell by cell, so an unbounded
     * span from a file kept them busy indefinitely; real tables stay far below (Word has at most 63 columns).
     */
    public static final int MAX_SPAN = 1000;

    private List<Block> blocks;

    /** Creates a cell with a paragraph from the specified text. */
    public TableCell(String text) {
        this(new Paragraph(new TextRun(text)));
    }

    /** Creates a cell with exactly one block. */
    public TableCell(Block block) {
        this(List.of(block));
    }

    /** Creates a cell with several blocks. */
    public TableCell(Collection<? extends Block> blocks) {
        this.blocks = List.copyOf(blocks);
    }

    /** The blocks of the cell. */
    public List<Block> blocks() {
        return blocks;
    }

    /** Internal API: a copy with other blocks and every other property kept (used by the tree rebuilds). */
    public TableCell withBlocks(Collection<? extends Block> blocks) {
        TableCell copy = copy();
        copy.blocks = List.copyOf(blocks);
        return copy;
    }

    /** Horizontal alignment of the cell content. */
    public TextAlignment alignment() {
        return alignment;
    }

    /** Returns a copy with {@link #alignment()} set. */
    public TableCell withAlignment(TextAlignment value) {
        Objects.requireNonNull(value, "alignment");
        TableCell copy = copy();
        copy.alignment = value;
        return copy;
    }

    /** Vertical alignment of the cell content. */
    public TableCellVerticalAlignment verticalAlignment() {
        return verticalAlignment;
    }

    /** Returns a copy with {@link #verticalAlignment()} set. */
    public TableCell withVerticalAlignment(TableCellVerticalAlignment value) {
        Objects.requireNonNull(value, "verticalAlignment");
        TableCell copy = copy();
        copy.verticalAlignment = value;
        return copy;
    }

    /** Number of spanned columns (default 1, at most {@link #MAX_SPAN}). */
    public int columnSpan() {
        return columnSpan;
    }

    /** Returns a copy with {@link #columnSpan()} set. */
    public TableCell withColumnSpan(int value) {
        if (value < 1 || value > MAX_SPAN) {
            throw new IllegalArgumentException("Column span must be between 1 and 1000.");
        }
        TableCell copy = copy();
        copy.columnSpan = value;
        return copy;
    }

    /** Number of spanned rows (default 1, at most {@link #MAX_SPAN}). */
    public int rowSpan() {
        return rowSpan;
    }

    /** Returns a copy with {@link #rowSpan()} set. */
    public TableCell withRowSpan(int value) {
        if (value < 1 || value > MAX_SPAN) {
            throw new IllegalArgumentException("Row span must be between 1 and 1000.");
        }
        TableCell copy = copy();
        copy.rowSpan = value;
        return copy;
    }

    /** Background color of the cell; null means none. */
    public Color background() {
        return background;
    }

    /** Returns a copy with {@link #background()} set. */
    public TableCell withBackground(Color value) {
        TableCell copy = copy();
        copy.background = value;
        return copy;
    }

    /** Padding of the cell; null means the table spacing. */
    public Length padding() {
        return padding;
    }

    /** Returns a copy with {@link #padding()} set. */
    public TableCell withPadding(Length value) {
        if (value != null && value.points() < 0) {
            throw new IllegalArgumentException("Cell padding must not be negative.");
        }
        TableCell copy = copy();
        copy.padding = value;
        return copy;
    }

    /** Left and right padding of this cell; overrides {@link #padding()} on those sides. */
    public Length paddingHorizontal() {
        return paddingHorizontal;
    }

    /** Returns a copy with {@link #paddingHorizontal()} set. */
    public TableCell withPaddingHorizontal(Length value) {
        if (value != null && value.points() < 0) {
            throw new IllegalArgumentException("Cell padding must not be negative.");
        }
        TableCell copy = copy();
        copy.paddingHorizontal = value;
        return copy;
    }

    /** Top and bottom padding of this cell; overrides {@link #padding()} on those sides. */
    public Length paddingVertical() {
        return paddingVertical;
    }

    /** Returns a copy with {@link #paddingVertical()} set. */
    public TableCell withPaddingVertical(Length value) {
        if (value != null && value.points() < 0) {
            throw new IllegalArgumentException("Cell padding must not be negative.");
        }
        TableCell copy = copy();
        copy.paddingVertical = value;
        return copy;
    }

    /** Custom cell borders; null means the table borders. */
    public ParagraphBorders borders() {
        return borders;
    }

    /** Returns a copy with {@link #borders()} set. */
    public TableCell withBorders(ParagraphBorders value) {
        TableCell copy = copy();
        copy.borders = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof TableCell other && Objects.equals(alignment, other.alignment) && Objects.equals(verticalAlignment, other.verticalAlignment) && Objects.equals(columnSpan, other.columnSpan) && Objects.equals(rowSpan, other.rowSpan) && Objects.equals(background, other.background) && Objects.equals(padding, other.padding) && Objects.equals(paddingHorizontal, other.paddingHorizontal) && Objects.equals(paddingVertical, other.paddingVertical) && Objects.equals(borders, other.borders);
    }

    @Override
    public int hashCode() {
        return Objects.hash(alignment, verticalAlignment, columnSpan, rowSpan, background, padding, paddingHorizontal, paddingVertical, borders);
    }

    private TableCell copy() {
        try {
            return (TableCell) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
