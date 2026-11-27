package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.Guard;

/** A reusable table style (phase Y, Y05): borders, cell padding, a header row background and a banded-row background. The direct values on {@link TableBlock} override the style. */
public final class TableStyle implements Cloneable {
    private ParagraphBorder border;
    private Length cellPadding;
    private Color headerBackground;
    private Color bandBackground;
    private Color firstColumnBackground;
    private Color lastColumnBackground;
    private Color lastRowBackground;
    private TableStyleArea headerRow;
    private TableStyleArea bandRow;
    private TableStyleArea firstColumn;
    private TableStyleArea lastColumn;
    private TableStyleArea lastRow;

    private final String name;

    /** Creates a table style. */
    public TableStyle(String name) {
        this.name = Guard.notBlank(name, "name");
    }

    /** Style name; used as the DOCX style ID and the ODT style name. */
    public String name() {
        return name;
    }

    /** Borders of the grid; null means the default thin black grid (a border of style NONE removes it). */
    public ParagraphBorder border() {
        return border;
    }

    /** Returns a copy with {@link #border()} set. */
    public TableStyle withBorder(ParagraphBorder value) {
        TableStyle copy = copy();
        copy.border = value;
        return copy;
    }

    /** Cell padding; null means the default spacing. */
    public Length cellPadding() {
        return cellPadding;
    }

    /** Returns a copy with {@link #cellPadding()} set. */
    public TableStyle withCellPadding(Length value) {
        if (value != null && value.points() < 0) {
            throw new IllegalArgumentException("Cell padding must not be negative.");
        }
        TableStyle copy = copy();
        copy.cellPadding = value;
        return copy;
    }

    /** Background of the header rows; null means none. */
    public Color headerBackground() {
        return headerBackground;
    }

    /** Returns a copy with {@link #headerBackground()} set. */
    public TableStyle withHeaderBackground(Color value) {
        TableStyle copy = copy();
        copy.headerBackground = value;
        return copy;
    }

    /** Background of the banded (alternating) rows; null means none. */
    public Color bandBackground() {
        return bandBackground;
    }

    /** Returns a copy with {@link #bandBackground()} set. */
    public TableStyle withBandBackground(Color value) {
        TableStyle copy = copy();
        copy.bandBackground = value;
        return copy;
    }

    /** Background of the first column; null means none. */
    public Color firstColumnBackground() {
        return firstColumnBackground;
    }

    /** Returns a copy with {@link #firstColumnBackground()} set. */
    public TableStyle withFirstColumnBackground(Color value) {
        TableStyle copy = copy();
        copy.firstColumnBackground = value;
        return copy;
    }

    /** Background of the last column; null means none. */
    public Color lastColumnBackground() {
        return lastColumnBackground;
    }

    /** Returns a copy with {@link #lastColumnBackground()} set. */
    public TableStyle withLastColumnBackground(Color value) {
        TableStyle copy = copy();
        copy.lastColumnBackground = value;
        return copy;
    }

    /** Background of the last row; null means none. */
    public Color lastRowBackground() {
        return lastRowBackground;
    }

    /** Returns a copy with {@link #lastRowBackground()} set. */
    public TableStyle withLastRowBackground(Color value) {
        TableStyle copy = copy();
        copy.lastRowBackground = value;
        return copy;
    }

    /** The conditional formatting of the header rows; null means none. */
    public TableStyleArea headerRow() {
        return headerRow;
    }

    /** Returns a copy with {@link #headerRow()} set. */
    public TableStyle withHeaderRow(TableStyleArea value) {
        TableStyle copy = copy();
        copy.headerRow = value;
        return copy;
    }

    /** The conditional formatting of the banded (alternating) rows; null means none. */
    public TableStyleArea bandRow() {
        return bandRow;
    }

    /** Returns a copy with {@link #bandRow()} set. */
    public TableStyle withBandRow(TableStyleArea value) {
        TableStyle copy = copy();
        copy.bandRow = value;
        return copy;
    }

    /** The conditional formatting of the first column; null means none. */
    public TableStyleArea firstColumn() {
        return firstColumn;
    }

    /** Returns a copy with {@link #firstColumn()} set. */
    public TableStyle withFirstColumn(TableStyleArea value) {
        TableStyle copy = copy();
        copy.firstColumn = value;
        return copy;
    }

    /** The conditional formatting of the last column; null means none. */
    public TableStyleArea lastColumn() {
        return lastColumn;
    }

    /** Returns a copy with {@link #lastColumn()} set. */
    public TableStyle withLastColumn(TableStyleArea value) {
        TableStyle copy = copy();
        copy.lastColumn = value;
        return copy;
    }

    /** The conditional formatting of the last row; null means none. */
    public TableStyleArea lastRow() {
        return lastRow;
    }

    /** Returns a copy with {@link #lastRow()} set. */
    public TableStyle withLastRow(TableStyleArea value) {
        TableStyle copy = copy();
        copy.lastRow = value;
        return copy;
    }

    private TableStyle copy() {
        try {
            return (TableStyle) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
