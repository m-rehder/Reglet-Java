package io.github.mrehder.reglet;

import java.util.Objects;

/** One level of a {@link NumberingDefinition}: the kind, the number format, the start value and the formatting of the number or bullet. */
public final class NumberingLevel implements Cloneable {
    private ListKind kind = ListKind.NUMBER;
    private ListNumberFormat format = ListNumberFormat.DECIMAL;
    private int start = 1;
    private Color numberColor;
    private boolean numberBold;
    private ListSuffix suffix = ListSuffix.TAB;

    /** Creates an instance with default values. */
    public NumberingLevel() {}

    /** Bullet or numbered level (default: {@link ListKind#NUMBER}). */
    public ListKind kind() {
        return kind;
    }

    /** Returns a copy with {@link #kind()} set. */
    public NumberingLevel withKind(ListKind value) {
        Objects.requireNonNull(value, "kind");
        NumberingLevel copy = copy();
        copy.kind = value;
        return copy;
    }

    /** Number format of a numbered level (default: {@link ListNumberFormat#DECIMAL}). Ignored for bullet levels. */
    public ListNumberFormat format() {
        return format;
    }

    /** Returns a copy with {@link #format()} set. */
    public NumberingLevel withFormat(ListNumberFormat value) {
        Objects.requireNonNull(value, "format");
        NumberingLevel copy = copy();
        copy.format = value;
        return copy;
    }

    /** First number of a numbered level (default 1). Ignored for bullet levels. */
    public int start() {
        return start;
    }

    /** Returns a copy with {@link #start()} set. */
    public NumberingLevel withStart(int value) {
        if (value < 1) {
            throw new IllegalArgumentException("Start value must be at least 1: " + value);
        }
        NumberingLevel copy = copy();
        copy.start = value;
        return copy;
    }

    /** The color of the number or of the bullet (phase AJ, AJ04); null means the color of the text. The formats that have no list styles per list (ODT) report the value. */
    public Color numberColor() {
        return numberColor;
    }

    /** Returns a copy with {@link #numberColor()} set. */
    public NumberingLevel withNumberColor(Color value) {
        NumberingLevel copy = copy();
        copy.numberColor = value;
        return copy;
    }

    /** The number or the bullet is written in bold (phase AJ, AJ04); false means normal. */
    public boolean numberBold() {
        return numberBold;
    }

    /** Returns a copy with {@link #numberBold()} set. */
    public NumberingLevel withNumberBold(boolean value) {
        NumberingLevel copy = copy();
        copy.numberBold = value;
        return copy;
    }

    /** What follows the marker before the text: a tab (default), a space or nothing. DOCX ({@code w:suff}) and ODT ({@code text:label-followed-by}) keep it; the PDF always starts the text at the item indent. */
    public ListSuffix suffix() {
        return suffix;
    }

    /** Returns a copy with {@link #suffix()} set. */
    public NumberingLevel withSuffix(ListSuffix value) {
        Objects.requireNonNull(value, "suffix");
        NumberingLevel copy = copy();
        copy.suffix = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof NumberingLevel other && Objects.equals(kind, other.kind) && Objects.equals(format, other.format) && Objects.equals(start, other.start) && Objects.equals(numberColor, other.numberColor) && Objects.equals(numberBold, other.numberBold) && Objects.equals(suffix, other.suffix);
    }

    @Override
    public int hashCode() {
        return Objects.hash(kind, format, start, numberColor, numberBold, suffix);
    }

    private NumberingLevel copy() {
        try {
            return (NumberingLevel) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
