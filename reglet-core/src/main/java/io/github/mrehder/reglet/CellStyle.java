package io.github.mrehder.reglet;

import java.util.Objects;

/** The formatting of a worksheet cell (ADR-0043); change it with the withers. */
public final class CellStyle implements Cloneable {
    private CellFont font = CellFont.DEFAULT;
    private Color fill;
    private CellBorders border = CellBorders.NONE;
    private CellHorizontalAlignment horizontalAlignment = CellHorizontalAlignment.GENERAL;
    private CellVerticalAlignment verticalAlignment = CellVerticalAlignment.BOTTOM;
    private boolean wrapText;
    private int indent;
    private String numberFormat;

    /** Creates an instance with default values. */
    public CellStyle() {}

    /** No formatting: the workbook's default font, no fill, no border, General format. */
    public static final CellStyle DEFAULT = new CellStyle();

    /** The font; {@link CellFont#DEFAULT} keeps the workbook's. */
    public CellFont font() {
        return font;
    }

    /** Returns a copy with {@link #font()} set. */
    public CellStyle withFont(CellFont value) {
        Objects.requireNonNull(value, "font");
        CellStyle copy = copy();
        copy.font = value;
        return copy;
    }

    /** A solid background; null means none. */
    public Color fill() {
        return fill;
    }

    /** Returns a copy with {@link #fill()} set. */
    public CellStyle withFill(Color value) {
        CellStyle copy = copy();
        copy.fill = value;
        return copy;
    }

    /** The borders of the cell's four sides. */
    public CellBorders border() {
        return border;
    }

    /** Returns a copy with {@link #border()} set. */
    public CellStyle withBorder(CellBorders value) {
        Objects.requireNonNull(value, "border");
        CellStyle copy = copy();
        copy.border = value;
        return copy;
    }

    /** Horizontal alignment; General aligns text left and numbers right. */
    public CellHorizontalAlignment horizontalAlignment() {
        return horizontalAlignment;
    }

    /** Returns a copy with {@link #horizontalAlignment()} set. */
    public CellStyle withHorizontalAlignment(CellHorizontalAlignment value) {
        Objects.requireNonNull(value, "horizontalAlignment");
        CellStyle copy = copy();
        copy.horizontalAlignment = value;
        return copy;
    }

    /** Vertical alignment; Excel's default is bottom. */
    public CellVerticalAlignment verticalAlignment() {
        return verticalAlignment;
    }

    /** Returns a copy with {@link #verticalAlignment()} set. */
    public CellStyle withVerticalAlignment(CellVerticalAlignment value) {
        Objects.requireNonNull(value, "verticalAlignment");
        CellStyle copy = copy();
        copy.verticalAlignment = value;
        return copy;
    }

    /** Wraps text onto several lines inside the cell. */
    public boolean wrapText() {
        return wrapText;
    }

    /** Returns a copy with {@link #wrapText()} set. */
    public CellStyle withWrapText(boolean value) {
        CellStyle copy = copy();
        copy.wrapText = value;
        return copy;
    }

    /** Indent in Excel's steps (about three characters each); 0 means none. Excel indents only left or right aligned cells, so the writer aligns an indented General cell to the left. */
    public int indent() {
        return indent;
    }

    /** Returns a copy with {@link #indent()} set. */
    public CellStyle withIndent(int value) {
        if (value < 0 || value > 250) {
            throw new IllegalArgumentException("An indent must be 0–250.");
        }
        CellStyle copy = copy();
        copy.indent = value;
        return copy;
    }

    /** An Excel number format code, such as {@code #,##0.00} or {@code m/d/yyyy}; null means General. */
    public String numberFormat() {
        return numberFormat;
    }

    /** Returns a copy with {@link #numberFormat()} set. */
    public CellStyle withNumberFormat(String value) {
        CellStyle copy = copy();
        copy.numberFormat = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof CellStyle other && Objects.equals(font, other.font) && Objects.equals(fill, other.fill) && Objects.equals(border, other.border) && Objects.equals(horizontalAlignment, other.horizontalAlignment) && Objects.equals(verticalAlignment, other.verticalAlignment) && Objects.equals(wrapText, other.wrapText) && Objects.equals(indent, other.indent) && Objects.equals(numberFormat, other.numberFormat);
    }

    @Override
    public int hashCode() {
        return Objects.hash(font, fill, border, horizontalAlignment, verticalAlignment, wrapText, indent, numberFormat);
    }

    private CellStyle copy() {
        try {
            return (CellStyle) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
