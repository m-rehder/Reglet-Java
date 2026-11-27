package io.github.mrehder.reglet;

/** The conditional formatting of a table area (a header row, a banded row, the first or last column, the last row). A table style can define an area per {@link TableStyle}; the direct values of the table and the cells win. */
public final class TableStyleArea implements Cloneable {
    private ParagraphBorder border;
    private Boolean bold;
    private Boolean italic;
    private Color textColor;

    /** Creates an instance with default values. */
    public TableStyleArea() {}

    /** The border of the cells in the area; null means no border. */
    public ParagraphBorder border() {
        return border;
    }

    /** Returns a copy with {@link #border()} set. */
    public TableStyleArea withBorder(ParagraphBorder value) {
        TableStyleArea copy = copy();
        copy.border = value;
        return copy;
    }

    /** Bold text; null means unchanged. */
    public Boolean bold() {
        return bold;
    }

    /** Returns a copy with {@link #bold()} set. */
    public TableStyleArea withBold(Boolean value) {
        TableStyleArea copy = copy();
        copy.bold = value;
        return copy;
    }

    /** Italic text; null means unchanged. */
    public Boolean italic() {
        return italic;
    }

    /** Returns a copy with {@link #italic()} set. */
    public TableStyleArea withItalic(Boolean value) {
        TableStyleArea copy = copy();
        copy.italic = value;
        return copy;
    }

    /** The text color; null means unchanged. */
    public Color textColor() {
        return textColor;
    }

    /** Returns a copy with {@link #textColor()} set. */
    public TableStyleArea withTextColor(Color value) {
        TableStyleArea copy = copy();
        copy.textColor = value;
        return copy;
    }

    private TableStyleArea copy() {
        try {
            return (TableStyleArea) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
