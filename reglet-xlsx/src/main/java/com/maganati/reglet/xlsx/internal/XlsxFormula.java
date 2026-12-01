package com.maganati.reglet.xlsx.internal;

import com.maganati.reglet.internal.CellReference;
import java.util.Locale;
import java.util.Set;

/**
 * Moves the relative A1 references of a formula, as Excel does for the cells of a shared formula: {@code A2*B2} one
 * row down is {@code A3*B3}; {@code $A$2} stays. Text in quotes, quoted sheet names and bracketed parts are left alone.
 * Whole-column and whole-row references ({@code A:C}, {@code $1:$3}) move along their axis. Also adds and removes the
 * {@code _xlfn.} prefix of Excel's newer functions, which the file needs and the model does not.
 */
public final class XlsxFormula {
    /**
     * Functions newer than Excel 2007, which the file stores with the {@code _xlfn.} prefix (Excel's "future functions");
     * without it Excel and LibreOffice's XLSX import show #NAME?. FILTER and SORT also carry {@code _xlws.}.
     */
    // shortcut: the list is Excel's as known (Microsoft's page with the table was not reachable), checked against
    // LibreOffice 26.8's XLSX import: it reads NETWORKDAYS.INTL, WORKDAY.INTL, ISO.CEILING and the IM* hyperbolic
    // functions only without the prefix, so they are left out. LET/LAMBDA parameter names do not get _xlpm.
    private static final Set<String> FUTURE_FUNCTIONS = Set.of(
        "ACOT", "ACOTH", "AGGREGATE", "ARABIC", "ARRAYTOTEXT", "BASE", "BETA.DIST", "BETA.INV", "BINOM.DIST",
        "BINOM.DIST.RANGE", "BINOM.INV", "BITAND", "BITLSHIFT", "BITOR", "BITRSHIFT", "BITXOR", "BYCOL", "BYROW",
        "CEILING.MATH", "CEILING.PRECISE", "CHISQ.DIST", "CHISQ.DIST.RT", "CHISQ.INV", "CHISQ.INV.RT", "CHISQ.TEST",
        "CHOOSECOLS", "CHOOSEROWS", "COMBINA", "CONCAT", "CONFIDENCE.NORM", "CONFIDENCE.T", "COT", "COTH",
        "COVARIANCE.P", "COVARIANCE.S", "CSC", "CSCH", "DAYS", "DECIMAL", "DROP", "ERF.PRECISE", "ERFC.PRECISE",
        "EXPAND", "EXPON.DIST", "F.DIST", "F.DIST.RT", "F.INV", "F.INV.RT", "F.TEST", "FILTER", "FILTERXML",
        "FLOOR.MATH", "FLOOR.PRECISE", "FORECAST.ETS", "FORECAST.ETS.CONFINT", "FORECAST.ETS.SEASONALITY",
        "FORECAST.ETS.STAT", "FORECAST.LINEAR", "FORMULATEXT", "GAMMA", "GAMMA.DIST", "GAMMA.INV", "GAMMALN.PRECISE",
        "GAUSS", "GROUPBY", "HSTACK", "HYPGEOM.DIST", "IFNA", "IFS", "IMAGE", "ISFORMULA", "ISOMITTED", "ISOWEEKNUM",
        "LAMBDA", "LET", "LOGNORM.DIST", "LOGNORM.INV", "MAKEARRAY", "MAP", "MAXIFS", "MINIFS", "MODE.MULT",
        "MODE.SNGL", "MUNIT", "NEGBINOM.DIST", "NORM.DIST", "NORM.INV", "NORM.S.DIST", "NORM.S.INV", "NUMBERVALUE",
        "PDURATION", "PERCENTILE.EXC", "PERCENTILE.INC", "PERCENTOF", "PERCENTRANK.EXC", "PERCENTRANK.INC",
        "PERMUTATIONA", "PHI", "PIVOTBY", "POISSON.DIST", "QUARTILE.EXC", "QUARTILE.INC", "RANDARRAY", "RANK.AVG",
        "RANK.EQ", "REDUCE", "REGEXEXTRACT", "REGEXREPLACE", "REGEXTEST", "RRI", "SCAN", "SEC", "SECH", "SEQUENCE",
        "SHEET", "SHEETS", "SINGLE", "SKEW.P", "SORT", "SORTBY", "STDEV.P", "STDEV.S", "STOCKHISTORY", "SWITCH",
        "T.DIST", "T.DIST.2T", "T.DIST.RT", "T.INV", "T.INV.2T", "T.TEST", "TAKE", "TEXTAFTER", "TEXTBEFORE",
        "TEXTJOIN", "TEXTSPLIT", "TOCOL", "TOROW", "TRIMRANGE", "UNICHAR", "UNICODE", "UNIQUE", "VALUETOTEXT",
        "VAR.P", "VAR.S", "VSTACK", "WEBSERVICE", "WEIBULL.DIST", "WRAPCOLS", "WRAPROWS", "XLOOKUP", "XMATCH", "XOR",
        "Z.TEST");

    private static final String FUTURE_PREFIX = "_xlfn.";
    private static final String WORKSHEET_PREFIX = "_xlws.";

    private XlsxFormula() {}

    /** The formula as the file stores it: each future function called with {@code _xlfn.} (and {@code _xlws.}). */
    public static String toFile(String formula) {
        return prefixes(formula, true);
    }

    /** The formula as the model keeps it: the {@code _xlfn.} and {@code _xlws.} prefixes of function calls removed. */
    public static String fromFile(String formula) {
        return prefixes(formula, false);
    }

    private static boolean isFuture(String function) {
        return FUTURE_FUNCTIONS.contains(function.toUpperCase(Locale.ROOT));
    }

    private static String prefixes(String formula, boolean add) {
        if (!add && !formula.toLowerCase(Locale.ROOT).contains("_xl")) {
            return formula;
        }

        StringBuilder builder = new StringBuilder(formula.length() + 16);
        int index = 0;
        while (index < formula.length()) {
            char character = formula.charAt(index);
            if (character == '"' || character == '\'' || character == '[') {
                int end = quotedEnd(formula, index);
                builder.append(formula, index, end);
                index = end;
                continue;
            }

            if ((isAsciiLetter(character) || character == '_') && (index == 0 || !isNameCharacter(formula.charAt(index - 1)))) {
                int end = index;
                while (end < formula.length() && (Character.isLetterOrDigit(formula.charAt(end)) || formula.charAt(end) == '_' || formula.charAt(end) == '.')) {
                    end++;
                }

                String name = formula.substring(index, end);
                if (end < formula.length() && formula.charAt(end) == '(') {
                    String function = name;
                    for (String prefix : new String[] {FUTURE_PREFIX, WORKSHEET_PREFIX}) {
                        if (function.regionMatches(true, 0, prefix, 0, prefix.length())) {
                            function = function.substring(prefix.length());
                        }
                    }

                    if (add && isFuture(function)) {
                        builder.append(FUTURE_PREFIX);
                        if (function.equalsIgnoreCase("FILTER") || function.equalsIgnoreCase("SORT")) {
                            builder.append(WORKSHEET_PREFIX);
                        }
                    }

                    name = add && !isFuture(function) ? name : function;
                }

                builder.append(name);
                index = end;
                continue;
            }

            builder.append(character);
            index++;
        }

        return builder.toString();
    }

    /** The index after a string ({@code "…"}), a quoted sheet name ({@code '…'}) or a bracketed part starting at {@code start}. */
    private static int quotedEnd(String formula, int start) {
        if (formula.charAt(start) == '[') {
            // Structured references nest ([[#This Row],[Col]]) and escape a bracket with an apostrophe ([Q']A]).
            int depth = 0;
            for (int index = start; index < formula.length(); index++) {
                if (formula.charAt(index) == '\'') {
                    index++;
                } else if (formula.charAt(index) == '[') {
                    depth++;
                } else if (formula.charAt(index) == ']' && --depth == 0) {
                    return index + 1;
                }
            }

            return formula.length();
        }

        char close = formula.charAt(start);
        int end = start + 1;
        while (end < formula.length() && !(formula.charAt(end) == close
                && (end + 1 >= formula.length() || formula.charAt(end + 1) != close))) {
            end += formula.charAt(end) == close ? 2 : 1;
        }

        return Math.min(end + 1, formula.length());
    }

    private record Reference(boolean absoluteColumn, int column, boolean absoluteRow, int row, int length) {}

    private record Line(int end, boolean absolute, int value, boolean isColumn) {}

    public static String shift(String formula, int rows, int columns) {
        StringBuilder builder = new StringBuilder(formula.length() + 8);
        int index = 0;
        while (index < formula.length()) {
            char character = formula.charAt(index);
            if (character == '"' || character == '\'' || character == '[') {
                int end = quotedEnd(formula, index);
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

    // Any letter: a name such as Umsätze2024 must not end in what looks like a reference (TZE2024).
    private static boolean isNameCharacter(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '.' || c == '$';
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
