package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.CellFormatter;
import io.github.mrehder.reglet.internal.CellReference;
import io.github.mrehder.reglet.internal.FormulaEvaluator;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Objects;

/** A cell of a worksheet: a value or a formula, and a style. */
public final class WorksheetCell {
    /** Excel's limit of characters in a cell. */
    private static final int MAX_TEXT = 32_767;

    private final int row;
    private final int column;
    private final Worksheet sheet;
    private Object value;
    private String formula;
    private CellStyle style = CellStyle.DEFAULT;

    WorksheetCell(int row, int column, Worksheet sheet) {
        this.row = row;
        this.column = column;
        this.sheet = sheet;
    }

    /** Internal API: the sheet the cell belongs to. */
    public Worksheet sheet() {
        return sheet;
    }

    /**
     * Calculates the cell (ADR-0046): the formula when there is one, otherwise the value as a number. The
     * formula may use numbers, cell references (also {@code Sheet2!B3} and {@code 'My sheet'!$B$3}),
     * {@code SUM} and {@code PRODUCT}, {@code + - * / ^}, a sign, {@code %} and parentheses; an empty cell
     * counts as 0. Meant for checking a workbook in tests.
     *
     * @throws FormulaException the formula cannot be calculated
     */
    public double evaluate() {
        return FormulaEvaluator.evaluate(this);
    }

    /** The 1-based row. */
    public int row() {
        return row;
    }

    /** The 1-based column. */
    public int column() {
        return column;
    }

    /** The A1 reference, such as {@code B3}. */
    public String reference() {
        return CellReference.format(row, column);
    }

    /**
     * The value: null, a {@link String}, {@link RichText}, a number (stored as {@link Double}), a
     * {@link LocalDateTime} (a {@link LocalDate} becomes one) or a {@link Boolean}. A read formula cell
     * carries the value Excel cached, if any.
     */
    public Object value() {
        return value;
    }

    /**
     * Sets the value and clears the formula.
     *
     * @throws IllegalArgumentException the value is of another type, not finite or longer than 32,767 characters
     */
    public void setValue(Object value) {
        this.value = normalize(value, true);
        this.formula = null;
    }

    /** A formula without the leading {@code =}, such as {@code SUM(A1:A3)}; null means none. */
    public String formula() {
        return formula;
    }

    /** Sets a formula (a leading {@code =} is dropped) and clears the value. */
    public void setFormula(String value) {
        this.formula = value == null ? null : value.startsWith("=") ? value.substring(1) : value;
        this.value = null;
    }

    /** The style; {@link CellStyle#DEFAULT} means none. */
    public CellStyle style() {
        return style;
    }

    /** Replaces the style. */
    public void setStyle(CellStyle value) {
        style = Objects.requireNonNull(value, "value");
    }

    /** The value as Excel shows it with the cell's number format, in the default locale. */
    public String formattedText() {
        return formattedText(Locale.getDefault(Locale.Category.FORMAT));
    }

    /** The value as Excel shows it with the cell's number format (Excel's TEXT of the value) in the locale. */
    public String formattedText(Locale locale) {
        return CellFormatter.format(value, style.numberFormat(), locale);
    }

    /** Internal API: sets the formula and the value Excel cached for it (used by the reader). */
    public void setFormulaResult(String formula, Object cached) {
        this.formula = formula;
        this.value = normalize(cached, false);
    }

    /** Internal API: sets a value read from a file, also a text longer than Excel's limit (used by the reader). */
    public void setReadValue(Object value) {
        this.value = normalize(value, false);
        this.formula = null;
    }

    /** Internal API: whether the value is a text longer than Excel's 32,767 characters (possible only for read cells). */
    public boolean isTooLong() {
        return value instanceof String text && text.length() > MAX_TEXT || value instanceof RichText rich && rich.toString().length() > MAX_TEXT;
    }

    private static Object normalize(Object value, boolean checkLength) {
        if (value == null || value instanceof Boolean || value instanceof LocalDateTime) {
            return value;
        }
        if (value instanceof String text) {
            if (checkLength && text.length() > MAX_TEXT) {
                throw new IllegalArgumentException("A cell holds at most " + MAX_TEXT + " characters.");
            }
            return text;
        }
        if (value instanceof RichText rich) {
            if (checkLength && rich.toString().length() > MAX_TEXT) {
                throw new IllegalArgumentException("A cell holds at most " + MAX_TEXT + " characters.");
            }
            return rich;
        }
        if (value instanceof LocalDate date) {
            return date.atStartOfDay();
        }
        if (value instanceof Double || value instanceof Float) {
            double number = ((Number) value).doubleValue();
            if (!Double.isFinite(number)) {
                throw new IllegalArgumentException("A cell number must be finite.");
            }
            return number;
        }
        if (value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte
            || value instanceof BigInteger || value instanceof BigDecimal) {
            return ((Number) value).doubleValue();
        }
        throw new IllegalArgumentException("A cell cannot hold a " + value.getClass().getSimpleName() + ".");
    }
}
