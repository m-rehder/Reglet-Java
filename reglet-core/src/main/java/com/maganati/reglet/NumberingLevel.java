package com.maganati.reglet;

import java.util.Objects;

/** One level of a {@link NumberingDefinition}: the kind, the number format, the start value and the formatting of the number or bullet. */
public final class NumberingLevel implements Cloneable {
    private ListKind kind = ListKind.NUMBER;
    private ListNumberFormat format = ListNumberFormat.DECIMAL;
    private int start = 1;
    private Color numberColor;
    private boolean numberBold;
    private ListSuffix suffix = ListSuffix.TAB;
    private String label;
    private boolean legalNumbering;
    private Length leftIndent;
    private Length firstLineIndent;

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

    /** What follows the marker before the text: a tab (default), a space or nothing. DOCX ({@code w:suff}) and ODT ({@code text:label-followed-by}) keep it; the PDF starts the text after a tab at the item indent, else right after the marker. */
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

    /** The marker's text. For a numbered level a pattern in which {@code %1} to {@code %9} stand for the current numbers of levels 1 to 9, each in its own level's format: {@code "%1.%2"}, {@code "(%3)"}, {@code "Section %1.%2"}, {@code "ARTICLE %1."}. For a bullet level the bullet character. Null (default) means the level's number with a dot ({@code "%N."}), or the writer's own bullet. DOCX ({@code w:lvlText}) keeps any pattern; ODT keeps the text before and after the numbers and how many levels are shown, and any other pattern in LibreOffice's {@code loext:num-list-format}. */
    public String label() {
        return label;
    }

    /** Returns a copy with {@link #label()} set. */
    public NumberingLevel withLabel(String value) {
        NumberingLevel copy = copy();
        copy.label = value;
        return copy;
    }

    /** The numbers of the levels above this one in {@link #label()} are written as Arabic numerals, whatever their own format; this level's own number keeps its format, as Word shows it (Word's legal numbering, {@code w:isLgl}: "Section 1.01" under "ARTICLE I", the 01 being this level's zero-padded number). False (default) uses each level's format. ODT keeps it in LibreOffice's {@code loext:is-legal}. */
    public boolean legalNumbering() {
        return legalNumbering;
    }

    /** Returns a copy with {@link #legalNumbering()} set. */
    public NumberingLevel withLegalNumbering(boolean value) {
        NumberingLevel copy = copy();
        copy.legalNumbering = value;
        return copy;
    }

    /** Where the text of an item at this level starts, from the left edge of the text area (Word's {@code w:ind} of the level, ODT's {@code fo:margin-left} of the level). Null (default) means 0.5 inch per level (36 pt for the first level, 72 pt for the second …). The paragraph of an item adds its own {@link ParagraphStyle#leftIndent()} to it. */
    public Length leftIndent() {
        return leftIndent;
    }

    /** Returns a copy with {@link #leftIndent()} set. */
    public NumberingLevel withLeftIndent(Length value) {
        NumberingLevel copy = copy();
        copy.leftIndent = value;
        return copy;
    }

    /** Where the first line of an item starts, the marker with it, relative to {@link #leftIndent()}: negative hangs the marker to the left of the text (Word's hanging indent). Null (default) means −18 pt. The paragraph of an item can set its own {@link ParagraphStyle#firstLineIndent()}, which wins over this. */
    public Length firstLineIndent() {
        return firstLineIndent;
    }

    /** Returns a copy with {@link #firstLineIndent()} set. */
    public NumberingLevel withFirstLineIndent(Length value) {
        NumberingLevel copy = copy();
        copy.firstLineIndent = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof NumberingLevel other && Objects.equals(kind, other.kind) && Objects.equals(format, other.format) && Objects.equals(start, other.start) && Objects.equals(numberColor, other.numberColor) && Objects.equals(numberBold, other.numberBold) && Objects.equals(suffix, other.suffix) && Objects.equals(label, other.label) && Objects.equals(legalNumbering, other.legalNumbering) && Objects.equals(leftIndent, other.leftIndent) && Objects.equals(firstLineIndent, other.firstLineIndent);
    }

    @Override
    public int hashCode() {
        return Objects.hash(kind, format, start, numberColor, numberBold, suffix, label, legalNumbering, leftIndent, firstLineIndent);
    }

    private NumberingLevel copy() {
        try {
            return (NumberingLevel) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
