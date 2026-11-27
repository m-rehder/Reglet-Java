package io.github.mrehder.reglet;

import java.util.Collection;
import java.util.List;

/** A table with rows and optional column widths. */
public final class TableBlock extends Block implements Cloneable {
    private List<Length> columnWidths;
    private List<Double> columnWidthPercents;
    private ParagraphBorder border;
    private Length cornerRadius;
    private Length cellPadding;
    private Length cellPaddingHorizontal;
    private Length cellPaddingVertical;
    private Length leftIndent;
    private boolean fixedColumnWidths;
    private boolean autoFit;
    private Double widthPercent;
    private TableStyle style;

    /** Internal API: the largest {@link #widthPercent()}, Word's limit. */
    public static final double MAX_WIDTH_PERCENT = 600;

    private List<TableRow> rows;

    /** Creates a table from rows. */
    public TableBlock(Collection<TableRow> rows) {
        this.rows = List.copyOf(rows);
    }

    /** The rows of the table (header rows are marked). */
    public List<TableRow> rows() {
        return rows;
    }

    /** Internal API: a copy with other rows and every other property kept (used by the tree rebuilds). */
    public TableBlock withRows(Collection<TableRow> rows) {
        TableBlock copy = copy();
        copy.rows = List.copyOf(rows);
        return copy;
    }

    /** Optional column widths; null means automatic widths. */
    public List<Length> columnWidths() {
        return columnWidths;
    }

    /** Returns a copy with {@link #columnWidths()} set. */
    public TableBlock withColumnWidths(List<Length> value) {
        List<Length> widths = value == null ? null : List.copyOf(value);
        if (widths != null && widths.stream().anyMatch(width -> width.points() <= 0)) {
            throw new IllegalArgumentException("Column widths must be positive.");
        }
        TableBlock copy = copy();
        copy.columnWidths = widths;
        return copy;
    }

    /** Column widths in percent of the table width (Word's {@code w:tcW w:type="pct"}); null means none. When set, it replaces {@link #columnWidths()}: the writers turn it into widths from the section's text width (times {@link #widthPercent()}). Columns past the list share what is left of 100 percent equally; a full list that sums to less than 100 is stretched in proportion, as Word does. */
    public List<Double> columnWidthPercents() {
        return columnWidthPercents;
    }

    /** Returns a copy with {@link #columnWidthPercents()} set. */
    public TableBlock withColumnWidthPercents(List<Double> value) {
        List<Double> percents = value == null ? null : List.copyOf(value);
        if (percents != null && (percents.stream().anyMatch(percent -> !Double.isFinite(percent) || percent <= 0)
            || sum(percents) > 100 + 1e-9)) {
            throw new IllegalArgumentException("Column percents must be positive and sum to at most 100.");
        }
        TableBlock copy = copy();
        copy.columnWidthPercents = percents;
        return copy;
    }

    /** Borders of the table (all grid lines); null means the default thin black grid (0.5 pt), {@link ParagraphBorder#NONE} means no borders. */
    public ParagraphBorder border() {
        return border;
    }

    /** Returns a copy with {@link #border()} set. */
    public TableBlock withBorder(ParagraphBorder value) {
        TableBlock copy = copy();
        copy.border = value;
        return copy;
    }

    /** Radius of the corners of the table outline (OF-B04); null means square corners. The PDF draws the background and the outer border of the table with rounded corners; DOCX and ODT have no rounded table corners and report the value. */
    public Length cornerRadius() {
        return cornerRadius;
    }

    /** Returns a copy with {@link #cornerRadius()} set. */
    public TableBlock withCornerRadius(Length value) {
        if (value != null && value.points() < 0) {
            throw new IllegalArgumentException("The corner radius must not be negative.");
        }
        TableBlock copy = copy();
        copy.cornerRadius = value;
        return copy;
    }

    /** Uniform cell padding; null means the default spacing. */
    public Length cellPadding() {
        return cellPadding;
    }

    /** Returns a copy with {@link #cellPadding()} set. */
    public TableBlock withCellPadding(Length value) {
        if (value != null && value.points() < 0) {
            throw new IllegalArgumentException("Cell padding must not be negative.");
        }
        TableBlock copy = copy();
        copy.cellPadding = value;
        return copy;
    }

    /** Left and right padding of the cells; overrides {@link #cellPadding()} on those sides. */
    public Length cellPaddingHorizontal() {
        return cellPaddingHorizontal;
    }

    /** Returns a copy with {@link #cellPaddingHorizontal()} set. */
    public TableBlock withCellPaddingHorizontal(Length value) {
        if (value != null && value.points() < 0) {
            throw new IllegalArgumentException("Cell padding must not be negative.");
        }
        TableBlock copy = copy();
        copy.cellPaddingHorizontal = value;
        return copy;
    }

    /** Top and bottom padding of the cells; overrides {@link #cellPadding()} on those sides. */
    public Length cellPaddingVertical() {
        return cellPaddingVertical;
    }

    /** Returns a copy with {@link #cellPaddingVertical()} set. */
    public TableBlock withCellPaddingVertical(Length value) {
        if (value != null && value.points() < 0) {
            throw new IllegalArgumentException("Cell padding must not be negative.");
        }
        TableBlock copy = copy();
        copy.cellPaddingVertical = value;
        return copy;
    }

    /** Moves the table and its borders from the left margin (Word's table indent); negative moves it into the margin. Null means 0. */
    public Length leftIndent() {
        return leftIndent;
    }

    /** Returns a copy with {@link #leftIndent()} set. */
    public TableBlock withLeftIndent(Length value) {
        TableBlock copy = copy();
        copy.leftIndent = value;
        return copy;
    }

    /** Keeps a full set of {@link #columnWidths()} even when it is wider than the text area, so the table runs into the right margin (Word's fixed table layout, {@code w:tblLayout w:type="fixed"}). False, the default, shrinks such a table in proportion and, as Word's automatic layout, widens a column to its longest word. */
    public boolean fixedColumnWidths() {
        return fixedColumnWidths;
    }

    /** Returns a copy with {@link #fixedColumnWidths()} set. */
    public TableBlock withFixedColumnWidths(boolean value) {
        TableBlock copy = copy();
        copy.fixedColumnWidths = value;
        return copy;
    }

    /** Distributes the columns by their content (Word's AutoFit to contents) when the table has neither {@link #columnWidths()} nor {@link #columnWidthPercents()}; ignored otherwise. DOCX writes Word's automatic layout, the PDF measures the cells, ODT reports it and writes equal columns. False, the default, gives equal columns. */
    public boolean autoFit() {
        return autoFit;
    }

    /** Returns a copy with {@link #autoFit()} set. */
    public TableBlock withAutoFit(boolean value) {
        TableBlock copy = copy();
        copy.autoFit = value;
        return copy;
    }

    /** Table width in percent of the available width, up to 600 as in Word (above 100 the table runs into the right margin); null means full width. */
    public Double widthPercent() {
        return widthPercent;
    }

    /** Returns a copy with {@link #widthPercent()} set. */
    public TableBlock withWidthPercent(Double value) {
        if (value != null && (!Double.isFinite(value) || value <= 0 || value > MAX_WIDTH_PERCENT)) {
            throw new IllegalArgumentException("Table width must be between 0 and 600 percent.");
        }
        TableBlock copy = copy();
        copy.widthPercent = value;
        return copy;
    }

    /** Reusable table style (phase Y, Y05). Its borders and cell padding apply where the table has no direct value; header and banded-row backgrounds are conditional formats. */
    public TableStyle style() {
        return style;
    }

    /** Returns a copy with {@link #style()} set. */
    public TableBlock withStyle(TableStyle value) {
        TableBlock copy = copy();
        copy.style = value;
        return copy;
    }

    private TableBlock copy() {
        try {
            return (TableBlock) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }

    // Plain loop: DoubleStream.sum() compensates and would differ from .NET's Sum().
    private static double sum(List<Double> values) {
        double total = 0;
        for (double value : values) {
            total += value;
        }
        return total;
    }
}
