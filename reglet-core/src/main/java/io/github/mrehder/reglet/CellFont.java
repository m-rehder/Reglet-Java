package io.github.mrehder.reglet;

import java.util.Objects;

/** The font of a cell or of a rich-text run; a null property keeps the workbook's default. */
public final class CellFont implements Cloneable {
    private String name;
    private Double size;
    private boolean bold;
    private boolean italic;
    private Color color;

    /** Creates an instance with default values. */
    public CellFont() {}

    /** The workbook's default font (Calibri 11 when written). */
    public static final CellFont DEFAULT = new CellFont();

    /** The font family; null keeps the default. */
    public String name() {
        return name;
    }

    /** Returns a copy with {@link #name()} set. */
    public CellFont withName(String value) {
        CellFont copy = copy();
        copy.name = value;
        return copy;
    }

    /** The size in points; null keeps the default. */
    public Double size() {
        return size;
    }

    /** Returns a copy with {@link #size()} set. */
    public CellFont withSize(Double value) {
        if (value != null && (value < 1 || value > 409)) {
            throw new IllegalArgumentException("A font size must be 1–409 points.");
        }
        CellFont copy = copy();
        copy.size = value;
        return copy;
    }

    /** Bold. */
    public boolean bold() {
        return bold;
    }

    /** Returns a copy with {@link #bold()} set. */
    public CellFont withBold(boolean value) {
        CellFont copy = copy();
        copy.bold = value;
        return copy;
    }

    /** Italic. */
    public boolean italic() {
        return italic;
    }

    /** Returns a copy with {@link #italic()} set. */
    public CellFont withItalic(boolean value) {
        CellFont copy = copy();
        copy.italic = value;
        return copy;
    }

    /** The text colour; null keeps the default (automatic). */
    public Color color() {
        return color;
    }

    /** Returns a copy with {@link #color()} set. */
    public CellFont withColor(Color value) {
        CellFont copy = copy();
        copy.color = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof CellFont other && Objects.equals(name, other.name) && Objects.equals(size, other.size) && Objects.equals(bold, other.bold) && Objects.equals(italic, other.italic) && Objects.equals(color, other.color);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, size, bold, italic, color);
    }

    private CellFont copy() {
        try {
            return (CellFont) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
