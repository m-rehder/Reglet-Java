package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.CellRange;
import io.github.mrehder.reglet.FormulaException;
import io.github.mrehder.reglet.Worksheet;
import io.github.mrehder.reglet.WorksheetCell;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Calculates worksheet formulas in a deliberately small scope (ADR-0046): numbers, cell references with an
 * optional sheet, ranges inside {@code SUM} and {@code PRODUCT}, {@code + - * / ^}, a sign, {@code %} and
 * parentheses, with Excel's precedence (a sign binds tighter than {@code ^}). A circle, too deep a chain,
 * a division by zero, a text that is no number and anything outside the scope throw a
 * {@link FormulaException}. Internal API.
 */
public final class FormulaEvaluator {
    /** The longest chain of formula cells referring to each other that is followed. */
    private static final int MAX_DEPTH = 500;

    private final Set<WorksheetCell> active = Collections.newSetFromMap(new IdentityHashMap<>());
    // Each formula cell is calculated once per evaluation.
    private final Map<WorksheetCell, Double> results = new IdentityHashMap<>();

    private FormulaEvaluator() {}

    public static double evaluate(WorksheetCell cell) {
        return new FormulaEvaluator().value(cell);
    }

    /** The number of a cell: its formula calculated, or its value. */
    private double value(WorksheetCell cell) {
        String formula = cell.formula();
        if (formula == null) {
            return number(cell.value(), cell);
        }
        Double known = results.get(cell);
        if (known != null) {
            return known;
        }
        if (!active.add(cell)) {
            throw new FormulaException(name(cell) + " refers to itself through its formula (a circular reference).");
        }
        if (active.size() > MAX_DEPTH) {
            throw new FormulaException("The formulas refer to each other more than " + MAX_DEPTH + " cells deep.");
        }
        try {
            double result = new Parser(formula, cell.sheet(), this).parseFormula();
            results.put(cell, result);
            return result;
        } catch (StackOverflowError error) {
            throw new FormulaException("The formulas refer to each other too deep.", error);
        } finally {
            active.remove(cell);
        }
    }

    /** A cell value in arithmetic: empty is 0, a boolean 1 or 0, a date its serial, a text only when it is a number. */
    private static double number(Object value, WorksheetCell cell) {
        if (value == null) {
            return 0;
        }
        if (value instanceof Double number) {
            return number;
        }
        if (value instanceof Boolean flag) {
            return flag ? 1 : 0;
        }
        if (value instanceof LocalDateTime date) {
            return NetDate.toOADate(date);
        }
        if (value instanceof String text) {
            Double parsed = NetFormat.tryParseDouble(text);
            if (parsed != null) {
                return parsed;
            }
        }
        throw new FormulaException(name(cell) + " holds the text '" + shorten(value.toString()) + "', which is no number (#VALUE!).");
    }

    private static String name(WorksheetCell cell) {
        return cell.sheet().name() + "!" + cell.reference();
    }

    private static String shorten(String text) {
        return text.length() > 40 ? text.substring(0, 40) + "…" : text;
    }

    /** A number, or a reference (a single cell is its number in arithmetic and a one-cell range in SUM and PRODUCT). */
    private record Operand(double number, Worksheet sheet, CellRange range) {
        Operand(double number) {
            this(number, null, null);
        }
    }

    /** A recursive-descent parser that calculates while it parses. */
    private static final class Parser {
        private static final int MAX_NESTING = 200;
        private final String formula;
        private final Worksheet sheet;
        private final FormulaEvaluator evaluator;
        private int position;
        private int nesting;

        Parser(String formula, Worksheet sheet, FormulaEvaluator evaluator) {
            this.formula = formula;
            this.sheet = sheet;
            this.evaluator = evaluator;
        }

        double parseFormula() {
            Operand result = additive();
            skipSpaces();
            if (position != formula.length()) {
                throw error("unexpected '" + formula.substring(position, Math.min(formula.length(), position + 10)) + "'");
            }
            return scalar(result);
        }

        private Operand additive() {
            Operand left = multiplicative();
            while (true) {
                if (accept('+')) {
                    left = new Operand(scalar(left) + scalar(multiplicative()));
                } else if (accept('-')) {
                    left = new Operand(scalar(left) - scalar(multiplicative()));
                } else {
                    return left;
                }
            }
        }

        private Operand multiplicative() {
            Operand left = power();
            while (true) {
                if (accept('*')) {
                    left = new Operand(scalar(left) * scalar(power()));
                } else if (accept('/')) {
                    double dividend = scalar(left);
                    double divisor = scalar(power());
                    if (divisor == 0) {
                        throw error("division by zero (#DIV/0!)");
                    }
                    left = new Operand(dividend / divisor);
                } else {
                    return left;
                }
            }
        }

        private Operand power() {
            Operand left = unary();
            while (accept('^')) {
                double base = scalar(left);
                double result = Math.pow(base, scalar(unary()));
                if (!Double.isFinite(result)) {
                    throw error("a power without a number result (#NUM!)");
                }
                left = new Operand(result);
            }
            return left;
        }

        private Operand unary() {
            if (accept('-')) {
                return new Operand(-scalar(nested(this::unary)));
            }
            if (accept('+')) {
                return nested(this::unary);
            }
            Operand value = primary();
            while (accept('%')) {
                value = new Operand(scalar(value) / 100);
            }
            return value;
        }

        private Operand primary() {
            skipSpaces();
            if (position >= formula.length()) {
                throw error("the formula ends too early");
            }
            char character = formula.charAt(position);
            if (character == '(') {
                position++;
                Operand inner = nested(this::additive);
                if (!accept(')')) {
                    throw error("a parenthesis is not closed");
                }
                return inner;
            }
            if ((character >= '0' && character <= '9') || character == '.') {
                return new Operand(numberLiteral());
            }
            if (character == '"') {
                throw error("text in a formula is not supported");
            }
            // A function name, or a reference with an optional sheet.
            int start = position;
            String sheetName = sheetPrefix();
            if (sheetName == null) {
                String name = word();
                skipSpaces();
                if (!name.isEmpty() && position < formula.length() && formula.charAt(position) == '(') {
                    position++;
                    return function(name);
                }
                position = start;
            }
            return reference(sheetName);
        }

        private Operand function(String name) {
            String upper = name.toUpperCase(Locale.ROOT);
            if (!upper.equals("SUM") && !upper.equals("PRODUCT")) {
                throw error("the function " + upper + " is not supported (only SUM and PRODUCT)");
            }
            List<Double> numbers = new ArrayList<>();
            if (!accept(')')) {
                do {
                    Operand argument = nested(this::additive);
                    if (argument.range() != null) {
                        numbers.addAll(rangeNumbers(argument.sheet(), argument.range()));
                    } else {
                        numbers.add(argument.number());
                    }
                } while (accept(','));
                if (!accept(')')) {
                    throw error(upper + "( is not closed");
                }
            }
            // Excel: PRODUCT of no numbers is 0, like SUM.
            double result;
            if (upper.equals("SUM")) {
                result = 0;
                for (double number : numbers) {
                    result += number;
                }
            } else if (numbers.isEmpty()) {
                result = 0;
            } else {
                result = 1.0;
                for (double number : numbers) {
                    result *= number;
                }
            }
            return new Operand(result);
        }

        /** The numbers of a range as SUM and PRODUCT take them: text, booleans and empty cells are left out. */
        private List<Double> rangeNumbers(Worksheet target, CellRange range) {
            List<Double> numbers = new ArrayList<>();
            for (WorksheetCell cell : new ArrayList<>(target.cells())) {
                if (cell.row() < range.firstRow() || cell.row() > range.lastRow() || cell.column() < range.firstColumn()
                    || cell.column() > range.lastColumn()) {
                    continue;
                }
                if (cell.formula() != null) {
                    numbers.add(evaluator.value(cell));
                } else if (cell.value() instanceof Double || cell.value() instanceof LocalDateTime) {
                    numbers.add(number(cell.value(), cell));
                }
            }
            return numbers;
        }

        private Operand reference(String sheetName) {
            Worksheet target = sheet;
            if (sheetName != null) {
                target = sheet.workbook().worksheets().stream().filter(candidate -> candidate.name().equalsIgnoreCase(sheetName))
                    .findFirst().orElseThrow(() -> error("there is no sheet '" + sheetName + "' (#REF!)"));
            }
            CellReference.Address first = cellAddress();
            if (accept(':')) {
                CellReference.Address second = cellAddress();
                return new Operand(0, target, new CellRange(Math.min(first.row(), second.row()), Math.min(first.column(), second.column()),
                    Math.max(first.row(), second.row()), Math.max(first.column(), second.column())));
            }
            return new Operand(0, target, new CellRange(first.row(), first.column(), first.row(), first.column()));
        }

        private CellReference.Address cellAddress() {
            skipSpaces();
            int start = position;
            while (position < formula.length() && (isAsciiLetterOrDigit(formula.charAt(position)) || formula.charAt(position) == '$')) {
                position++;
            }
            String text = formula.substring(start, position);
            CellReference.Address address = CellReference.tryParse(text.replace("$", ""));
            if (address == null) {
                throw error(text.isEmpty() ? "a cell reference is missing"
                    : "'" + text + "' is not a cell reference or is not supported (names, whole columns and rows are not)");
            }
            return address;
        }

        /** A sheet prefix: {@code Name!} or {@code 'Quoted name'!}; null when there is none. */
        private String sheetPrefix() {
            skipSpaces();
            int start = position;
            if (position < formula.length() && formula.charAt(position) == '\'') {
                StringBuilder name = new StringBuilder();
                position++;
                while (position < formula.length()) {
                    if (formula.charAt(position) == '\'') {
                        if (position + 1 < formula.length() && formula.charAt(position + 1) == '\'') {
                            name.append('\'');
                            position += 2;
                            continue;
                        }
                        position++;
                        break;
                    }
                    name.append(formula.charAt(position++));
                }
                if (!accept('!')) {
                    throw error("a quoted sheet name is not followed by '!'");
                }
                return name.toString();
            }
            String word = word();
            if (!word.isEmpty() && position < formula.length() && formula.charAt(position) == '!') {
                position++;
                return word;
            }
            position = start;
            return null;
        }

        private String word() {
            int start = position;
            while (position < formula.length() && (Character.isLetterOrDigit(formula.charAt(position))
                || formula.charAt(position) == '_' || formula.charAt(position) == '.')) {
                position++;
            }
            return formula.substring(start, position);
        }

        private double numberLiteral() {
            int start = position;
            while (position < formula.length() && ((formula.charAt(position) >= '0' && formula.charAt(position) <= '9') || formula.charAt(position) == '.')) {
                position++;
            }
            if (position < formula.length() && (formula.charAt(position) == 'e' || formula.charAt(position) == 'E')) {
                position++;
                if (position < formula.length() && (formula.charAt(position) == '+' || formula.charAt(position) == '-')) {
                    position++;
                }
                while (position < formula.length() && formula.charAt(position) >= '0' && formula.charAt(position) <= '9') {
                    position++;
                }
            }
            Double number = NetFormat.tryParseDouble(formula.substring(start, position));
            if (number == null) {
                throw error("'" + formula.substring(start, position) + "' is not a number");
            }
            return number;
        }

        private double scalar(Operand operand) {
            if (operand.range() == null) {
                return operand.number();
            }
            CellRange range = operand.range();
            if (range.isSingleCell()) {
                WorksheetCell cell = operand.sheet().find(range.firstRow(), range.firstColumn());
                return cell != null ? evaluator.value(cell) : 0;
            }
            throw error("a range stands outside SUM or PRODUCT (#VALUE!)");
        }

        private Operand nested(Supplier<Operand> parse) {
            if (++nesting > MAX_NESTING) {
                throw error("the formula is nested deeper than " + MAX_NESTING + " levels");
            }
            try {
                return parse.get();
            } finally {
                nesting--;
            }
        }

        private boolean accept(char expected) {
            skipSpaces();
            if (position < formula.length() && formula.charAt(position) == expected) {
                position++;
                return true;
            }
            return false;
        }

        private void skipSpaces() {
            while (position < formula.length() && " \n\r\t".indexOf(formula.charAt(position)) >= 0) {
                position++;
            }
        }

        private static boolean isAsciiLetterOrDigit(char c) {
            return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
        }

        private FormulaException error(String what) {
            return new FormulaException(sheet.name() + ": the formula '=" + shorten(formula) + "' cannot be calculated: " + what + ".");
        }
    }
}
