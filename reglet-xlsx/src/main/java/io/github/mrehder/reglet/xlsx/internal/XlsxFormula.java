package io.github.mrehder.reglet.xlsx.internal;

import io.github.mrehder.reglet.internal.CellReference;

/**
 * Moves the relative A1 references of a formula, as Excel does for the cells of a shared formula: {@code A2*B2} one
 * row down is {@code A3*B3}; {@code $A$2} stays. Text in quotes, quoted sheet names and bracketed parts are left alone.
 * Whole-column and whole-row references ({@code A:C}, {@code $1:$3}) move along their axis.
 */
public final class XlsxFormula {
    private XlsxFormula() {}

    private record Reference(boolean absoluteColumn, int column, boolean absoluteRow, int row, int length) {}

    private record Line(int end, boolean absolute, int value, boolean isColumn) {}

    public static String shift(String formula, int rows, int columns) {
        StringBuilder builder = new StringBuilder(formula.length() + 8);
        int index = 0;
        while (index < formula.length()) {
            char character = formula.charAt(index);
            if (character == '"' || character == '\'' || character == '[') {
                char close = character == '[' ? ']' : character;
                int end = index + 1;
                while (end < formula.length() && !(formula.charAt(end) == close
                        && (close == ']' || end + 1 >= formula.length() || formula.charAt(end + 1) != close))) {
                    end += formula.charAt(end) == close && close != ']' ? 2 : 1;
                }

                end = Math.min(end + 1, formula.length());
                builder.append(formula, index, end);
                index = end;
                continue;
            }

            boolean start = index == 0 || !isNameCharacter(formula.charAt(index - 1));
            String[] moved = new String[1];
            int lineLength = start ? lineRange(formula, index, rows, columns, moved) : 0;
            if (lineLength > 0) {
                builder.append(moved[0]);
                index += lineLength;
                continue;
            }

            Reference reference = start ? reference(formula, index) : null;
            if (reference != null) {
                builder.append(move(reference, rows, columns));
                index += reference.length();
                continue;
            }

            builder.append(character);
            index++;
        }

        return builder.toString();
    }

    /** A whole-column ({@code A:C}, {@code $A:$A}) or whole-row ({@code 1:3}) reference, moved; its length or 0. */
    private static int lineRange(String formula, int start, int rows, int columns, String[] moved) {
        Line first = line(formula, start);
        if (first == null || first.end() >= formula.length() || formula.charAt(first.end()) != ':') {
            return 0;
        }
        Line last = line(formula, first.end() + 1);
        if (last == null || last.isColumn() != first.isColumn()) {
            return 0;
        }
        int end = last.end();
        if (end < formula.length() && (isNameCharacter(formula.charAt(end)) || formula.charAt(end) == '(' || formula.charAt(end) == '!')) {
            return 0;
        }

        boolean isColumn = first.isColumn();
        int offset = isColumn ? columns : rows;
        int limit = isColumn ? CellReference.MAX_COLUMN : CellReference.MAX_ROW;
        int from = first.absolute() ? first.value() : first.value() + offset;
        int to = last.absolute() ? last.value() : last.value() + offset;
        if (from < 1 || to < 1 || from > limit || to > limit) {
            moved[0] = "#REF!";
        } else {
            moved[0] = text(first.absolute(), from, isColumn) + ":" + text(last.absolute(), to, isColumn);
        }
        return end - start;
    }

    private static String text(boolean absolute, int value, boolean isColumn) {
        return (absolute ? "$" : "") + (isColumn ? CellReference.columnName(value) : Integer.toString(value));
    }

    /** One side of a line range: {@code $?letters} (a column) or {@code $?digits} (a row), nothing else. */
    private static Line line(String formula, int start) {
        int end = start;
        int value = 0;
        boolean absolute = end < formula.length() && formula.charAt(end) == '$';
        if (absolute) {
            end++;
        }
        int begin = end;
        boolean isColumn = end < formula.length() && isAsciiLetter(formula.charAt(end));
        while (end < formula.length() && (isColumn ? isAsciiLetter(formula.charAt(end)) : isAsciiDigit(formula.charAt(end))) && end - begin < 7) {
            char c = formula.charAt(end);
            value = isColumn ? (value * 26) + (Character.toUpperCase(c) - 'A' + 1) : (value * 10) + (c - '0');
            end++;
        }

        int limit = isColumn ? CellReference.MAX_COLUMN : CellReference.MAX_ROW;
        boolean ok = end > begin && (!isColumn || end - begin <= 3) && value >= 1 && value <= limit
                && (end >= formula.length() || !isAsciiLetterOrDigit(formula.charAt(end)));
        return ok ? new Line(end, absolute, value, isColumn) : null;
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isAsciiLetterOrDigit(char c) {
        return isAsciiLetter(c) || isAsciiDigit(c);
    }

    private static boolean isNameCharacter(char c) {
        return isAsciiLetterOrDigit(c) || c == '_' || c == '.' || c == '$';
    }

    private static Reference reference(String formula, int start) {
        int index = start;
        boolean absoluteColumn = index < formula.length() && formula.charAt(index) == '$';
        if (absoluteColumn) {
            index++;
        }
        int letters = index;
        while (index < formula.length() && isAsciiLetter(formula.charAt(index)) && index - letters < 3) {
            index++;
        }
        if (index == letters) {
            return null;
        }
        String columnText = formula.substring(letters, index);
        boolean absoluteRow = index < formula.length() && formula.charAt(index) == '$';
        if (absoluteRow) {
            index++;
        }
        int digits = index;
        while (index < formula.length() && isAsciiDigit(formula.charAt(index))) {
            index++;
        }
        if (index == digits || (index < formula.length()
                && (isNameCharacter(formula.charAt(index)) || formula.charAt(index) == '(' || formula.charAt(index) == '!'))) {
            return null;
        }

        int column = 0;
        for (char letter : columnText.toCharArray()) {
            column = (column * 26) + (Character.toUpperCase(letter) - 'A' + 1);
        }

        // int.TryParse with NumberStyles.None: digits only, fails on overflow.
        int row;
        try {
            row = Integer.parseInt(formula.substring(digits, index));
        } catch (NumberFormatException overflow) {
            return null;
        }
        if (column > CellReference.MAX_COLUMN || row < 1 || row > CellReference.MAX_ROW) {
            return null;
        }

        return new Reference(absoluteColumn, column, absoluteRow, row, index - start);
    }

    private static String move(Reference reference, int rows, int columns) {
        int column = reference.absoluteColumn() ? reference.column() : reference.column() + columns;
        int row = reference.absoluteRow() ? reference.row() : reference.row() + rows;
        if (column < 1 || column > CellReference.MAX_COLUMN || row < 1 || row > CellReference.MAX_ROW) {
            return "#REF!";
        }

        return (reference.absoluteColumn() ? "$" : "") + CellReference.columnName(column)
                + (reference.absoluteRow() ? "$" : "") + row;
    }
}
