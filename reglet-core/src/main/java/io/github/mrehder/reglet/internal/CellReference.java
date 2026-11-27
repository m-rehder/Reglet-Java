package io.github.mrehder.reglet.internal;

/** A1 cell references: parsing, formatting and Excel's limits. Internal API. */
public final class CellReference {
    public static final int MAX_ROW = 1_048_576;
    public static final int MAX_COLUMN = 16_384;

    /** A parsed reference. */
    public record Address(int row, int column) {}

    private CellReference() {}

    public static void check(int row, int column) {
        if (row < 1 || row > MAX_ROW) {
            throw new IllegalArgumentException("row must be between 1 and " + MAX_ROW + ": " + row);
        }
        if (column < 1 || column > MAX_COLUMN) {
            throw new IllegalArgumentException("column must be between 1 and " + MAX_COLUMN + ": " + column);
        }
    }

    public static String columnName(int column) {
        StringBuilder name = new StringBuilder();
        for (; column > 0; column = (column - 1) / 26) {
            name.insert(0, (char) ('A' + ((column - 1) % 26)));
        }
        return name.toString();
    }

    public static String format(int row, int column) {
        return columnName(column) + row;
    }

    /**
     * Parses {@code B3} or {@code $B$3}.
     *
     * @throws IllegalArgumentException the text is not an A1 cell reference
     */
    public static Address parse(String reference) {
        Address address = tryParse(reference);
        if (address == null) {
            throw new IllegalArgumentException("'" + reference + "' is not an A1 cell reference.");
        }
        return address;
    }

    /** Parses {@code B3} or {@code $B$3}; null when it is no reference. */
    public static Address tryParse(String reference) {
        if (reference == null || reference.isEmpty()) {
            return null;
        }
        int index = 0;
        int column = 0;
        if (reference.charAt(index) == '$') {
            index++;
        }
        while (index < reference.length() && isAsciiLetter(reference.charAt(index)) && column <= MAX_COLUMN) {
            column = (column * 26) + (Character.toUpperCase(reference.charAt(index)) - 'A' + 1);
            index++;
        }
        if (index < reference.length() && reference.charAt(index) == '$') {
            index++;
        }
        if (column < 1 || column > MAX_COLUMN || index >= reference.length() || !isDigit(reference.charAt(index))) {
            return null;
        }
        String digits = reference.substring(index);
        if (!digits.chars().allMatch(c -> c >= '0' && c <= '9') || digits.length() > 10) {
            return null;
        }
        long row = Long.parseLong(digits);
        return row >= 1 && row <= MAX_ROW ? new Address((int) row, column) : null;
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }
}
