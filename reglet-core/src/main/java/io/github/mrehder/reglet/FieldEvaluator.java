package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.FieldCasing;
import io.github.mrehder.reglet.internal.NetChar;
import io.github.mrehder.reglet.internal.NetFormat;
import io.github.mrehder.reglet.internal.NetText;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Calculates the fields of a document (phase AJ, AJ02). Supported field codes: {@code IF},
 * {@code MERGEFIELD}, {@code SEQ}, {@code REF}, {@code DOCPROPERTY}, {@code DOCVARIABLE}, {@code PAGE},
 * {@code NUMPAGES}, {@code DATE}, {@code TIME} and {@code QUOTE}. Nested fields (a field code in braces)
 * are calculated first. Names are compared case-insensitively; {@code IF} compares numerically when both
 * operands are numbers and otherwise as case-insensitive text. A field whose value cannot be resolved
 * returns null.
 */
public final class FieldEvaluator {
    /** Maximum depth of nested fields; a deeper field cannot be calculated. */
    private static final int MAX_NESTING_DEPTH = 64;

    private record Token(String text, boolean quoted) {}

    private record Expanded(String text, boolean[] literal) {}

    private FieldEvaluator() {}

    /** Calculates a field. */
    public static String evaluate(Field field, FieldContext context) {
        return evaluate(field.instruction(), context);
    }

    /** Calculates a field code; null when the value cannot be resolved. */
    public static String evaluate(String instruction, FieldContext context) {
        Objects.requireNonNull(instruction, "instruction");
        Objects.requireNonNull(context, "context");
        return evaluate(instruction, context, 0);
    }

    private static String evaluate(String instruction, FieldContext context, int depth) {
        if (depth > MAX_NESTING_DEPTH) {
            return null;
        }
        // A field code that consists of nothing but a nested field is that field.
        String trimmed = NetText.trim(instruction);
        if (trimmed.length() > 1 && trimmed.charAt(0) == '{' && trimmed.charAt(trimmed.length() - 1) == '}'
            && findClosingBrace(trimmed, 0) == trimmed.length() - 1) {
            return evaluate(trimmed.substring(1, trimmed.length() - 1), context, depth + 1);
        }
        Expanded expanded = expandNested(instruction, context, depth);
        List<Token> tokens = tokenize(expanded.text(), expanded.literal());
        if (tokens.isEmpty()) {
            return null;
        }
        return switch (tokens.get(0).text().toUpperCase(Locale.ROOT)) {
            case "IF" -> evaluateIf(tokens);
            case "MERGEFIELD" -> evaluateLookup(tokens, context.mergeValues());
            case "DOCPROPERTY" -> evaluateLookup(tokens, context.properties());
            case "DOCVARIABLE" -> evaluateLookup(tokens, context.variables());
            case "REF" -> evaluateLookup(tokens, context.bookmarks());
            case "SEQ" -> evaluateSequence(tokens, context);
            case "PAGE" -> context.pageNumber() == null ? null : context.pageNumber().toString();
            case "NUMPAGES" -> context.totalPages() == null ? null : context.totalPages().toString();
            case "DATE", "TIME" -> evaluateDate(tokens, context.now(), context);
            case "SECTIONPAGES" -> context.sectionPages() == null ? null : context.sectionPages().toString();
            case "CREATEDATE" -> context.created() != null ? evaluateDate(tokens, context.created(), context) : null;
            case "SAVEDATE" -> context.saved() != null ? evaluateDate(tokens, context.saved(), context) : null;
            case "PRINTDATE" -> context.printed() != null ? evaluateDate(tokens, context.printed(), context) : null;
            case "QUOTE" -> String.join(" ", tokens.subList(1, tokens.size()).stream().map(Token::text).toList());
            default -> null;
        };
    }

    /** The value of a name (case-insensitive), or null when the name is not set. */
    private static String evaluateLookup(List<Token> tokens, Map<String, String> values) {
        if (tokens.size() < 2) {
            return null;
        }
        String value = lookup(values, tokens.get(1).text());
        return value == null ? null : applyTextSwitch(value, tokens);
    }

    /** The {@code IF} field: {@code IF left operator right true-text false-text}; without texts the result is empty. */
    private static String evaluateIf(List<Token> tokens) {
        if (tokens.size() < 4) {
            return null;
        }
        if (!compare(tokens.get(1).text(), tokens.get(2).text(), tokens.get(3).text())) {
            return tokens.size() > 5 ? tokens.get(5).text() : "";
        }
        return tokens.size() > 4 ? tokens.get(4).text() : "";
    }

    /** The {@code SEQ} field: {@code SEQ name [\* format] [\r number] [\c]}. */
    private static String evaluateSequence(List<Token> tokens, FieldContext context) {
        if (tokens.size() < 2) {
            return null;
        }
        String name = tokens.get(1).text();
        boolean repeat = false;
        Integer reset = null;
        for (int i = 2; i < tokens.size(); i++) {
            String token = tokens.get(i).text();
            if (token.equals("\\*") && i + 1 < tokens.size()) {
                continue;
            }
            if (token.equalsIgnoreCase("\\r") && i + 1 < tokens.size()) {
                Integer start = NetFormat.tryParseInt(tokens.get(i + 1).text());
                if (start != null) {
                    reset = start;
                    i++;
                    continue;
                }
            }
            if (token.equalsIgnoreCase("\\c")) {
                repeat = true;
            }
        }
        int value = repeat ? context.peekSequenceValue(name)
            : reset != null ? context.resetSequenceValue(name, reset) : context.nextSequenceValue(name);
        String format = switchValue(tokens, "\\*");
        return format == null ? Integer.toString(value) : formatNumber(value, format);
    }

    /** The date fields: the picture comes from the {@code \@} switch (for example {@code DATE \@ "dd.MM.yyyy"}). */
    private static String evaluateDate(List<Token> tokens, OffsetDateTime value, FieldContext context) {
        OffsetDateTime time = value != null ? value : context.now() != null ? context.now() : OffsetDateTime.now();
        String picture = switchValue(tokens, "\\@");
        return picture == null ? time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)) : formatDate(picture, time);
    }

    /** Compares two operands as in Word: numeric when both are numbers, otherwise text. */
    private static boolean compare(String left, String op, String right) {
        Double leftValue = NetFormat.tryParseDouble(left);
        Double rightValue = NetFormat.tryParseDouble(right);
        int comparison;
        if (leftValue != null && rightValue != null) {
            // .NET double.CompareTo orders NaN below every number.
            comparison = leftValue.isNaN() || rightValue.isNaN()
                ? Boolean.compare(!leftValue.isNaN(), !rightValue.isNaN())
                : Double.compare(leftValue == 0 ? 0.0 : leftValue, rightValue == 0 ? 0.0 : rightValue);
        } else {
            comparison = String.CASE_INSENSITIVE_ORDER.compare(left, right);
        }
        return switch (op) {
            case "=", "==" -> comparison == 0;
            case "<>", "!=" -> comparison != 0;
            case "<" -> comparison < 0;
            case ">" -> comparison > 0;
            case "<=" -> comparison <= 0;
            case ">=" -> comparison >= 0;
            default -> false;
        };
    }

    /** The value of a switch (the token after the switch marker), or null. */
    private static String switchValue(List<Token> tokens, String marker) {
        for (int i = 0; i < tokens.size() - 1; i++) {
            if (tokens.get(i).text().equals(marker)) {
                return tokens.get(i + 1).text();
            }
        }
        return null;
    }

    /** Applies the text format switch ({@code \* Upper}, {@code \* Lower}, …). */
    private static String applyTextSwitch(String value, List<Token> tokens) {
        String format = switchValue(tokens, "\\*");
        if (format == null) {
            return value;
        }
        return switch (format.toUpperCase(Locale.ROOT)) {
            case "UPPER" -> value.toUpperCase(Locale.ROOT);
            case "LOWER" -> value.toLowerCase(Locale.ROOT);
            case "CAPS" -> FieldCasing.caps(value);
            case "FIRSTCAP" -> FieldCasing.firstCap(value);
            default -> value;
        };
    }

    /** Formats a number as the {@code SEQ} format switch demands. */
    private static String formatNumber(int value, String format) {
        return switch (format.toUpperCase(Locale.ROOT)) {
            case "ROMAN" -> toRoman(value);
            case "ROMANL", "ROMANLOWER" -> toRoman(value).toLowerCase(Locale.ROOT);
            case "ALPHABETIC" -> toAlphabetic(value);
            case "ALPHABETICLOWER" -> toAlphabetic(value).toLowerCase(Locale.ROOT);
            default -> Integer.toString(value);
        };
    }

    /** The roman number of a value (1 = I, 4 = IV). */
    private static String toRoman(int value) {
        if (value <= 0 || value > 3999) {
            return Integer.toString(value);
        }
        int[] numbers = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        String[] symbols = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};
        StringBuilder builder = new StringBuilder();
        int rest = value;
        for (int i = 0; i < numbers.length; i++) {
            while (rest >= numbers[i]) {
                builder.append(symbols[i]);
                rest -= numbers[i];
            }
        }
        return builder.toString();
    }

    /** The alphabetic number of a value (1 = a, 26 = z, 27 = aa). */
    private static String toAlphabetic(int value) {
        if (value <= 0) {
            return Integer.toString(value);
        }
        StringBuilder builder = new StringBuilder();
        int rest = value;
        while (rest > 0) {
            rest--;
            builder.insert(0, (char) ('a' + (rest % 26)));
            rest /= 26;
        }
        return builder.toString();
    }

    /**
     * Internal API: formats a date with a Word date picture ({@code yyyy}, {@code MM}, {@code dd}, {@code HH},
     * {@code mm}, {@code ss}, {@code MMM}, {@code MMMM}, {@code ddd}, {@code dddd}, {@code t}); invariant
     * (English) names.
     */
    public static String formatDate(String picture, OffsetDateTime value) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < picture.length(); i++) {
            char c = picture.charAt(i);
            if (c == '\'') {
                // Text in apostrophes is literal, for example 'Uhr'.
                int close = picture.indexOf('\'', i + 1);
                close = close < 0 ? picture.length() : close;
                builder.append(picture, i + 1, close);
                i = close;
                continue;
            }
            if (!isDatePictureChar(c)) {
                builder.append(c);
                continue;
            }
            int length = 1;
            while (i + length < picture.length() && picture.charAt(i + length) == c) {
                length++;
            }
            i += length - 1;
            builder.append(formatDatePart(c, length, value));
        }
        return builder.toString();
    }

    private static boolean isDatePictureChar(char c) {
        return c == 'y' || c == 'M' || c == 'd' || c == 'H' || c == 'h' || c == 'm' || c == 's' || c == 't';
    }

    private static String formatDatePart(char c, int length, OffsetDateTime value) {
        String pattern = switch (c) {
            case 'y' -> length >= 3 ? "yyyy" : "yy";
            case 'M' -> length >= 4 ? "MMMM" : length == 3 ? "MMM" : length == 2 ? "MM" : "M";
            case 'd' -> length >= 4 ? "EEEE" : length == 3 ? "EEE" : length == 2 ? "dd" : "d";
            case 'H' -> length >= 2 ? "HH" : "H";
            case 'h' -> length >= 2 ? "hh" : "h";
            case 'm' -> length >= 2 ? "mm" : "m";
            case 's' -> length >= 2 ? "ss" : "s";
            default -> null;
        };
        if (c == 't') {
            return value.getHour() < 12 ? "AM" : "PM";
        }
        if (c == 'y' && length >= 3) {
            // .NET "yyyy" pads to four digits; Java's "yyyy" would print a sign-less year the same for 1–9999.
            return String.format(Locale.ROOT, "%04d", value.getYear());
        }
        return pattern == null ? "" : value.format(DateTimeFormatter.ofPattern(pattern, Locale.US));
    }

    /** Replaces the nested fields with their calculated value; the mask marks inserted characters as data. */
    private static Expanded expandNested(String instruction, FieldContext context, int depth) {
        if (instruction.indexOf('{') < 0) {
            return new Expanded(instruction, null);
        }
        List<int[]> values = new ArrayList<>();
        StringBuilder builder = new StringBuilder();
        int index = 0;
        while (index < instruction.length()) {
            int open = instruction.indexOf('{', index);
            if (open < 0) {
                builder.append(instruction, index, instruction.length());
                break;
            }
            builder.append(instruction, index, open);
            int close = findClosingBrace(instruction, open);
            if (close < 0) {
                // An unbalanced brace: the rest is literal text.
                builder.append(instruction, open, instruction.length());
                break;
            }
            String value = evaluate(instruction.substring(open + 1, close), context, depth + 1);
            value = value == null ? "" : value;
            values.add(new int[] {builder.length(), value.length()});
            builder.append(value);
            index = close + 1;
        }
        boolean[] literal = new boolean[builder.length()];
        for (int[] value : values) {
            Arrays.fill(literal, value[0], value[0] + value[1], true);
        }
        return new Expanded(builder.toString(), literal);
    }

    /** The position of the brace that closes the one at {@code open}, or -1. */
    private static int findClosingBrace(String text, int open) {
        int depth = 0;
        for (int i = open; i < text.length(); i++) {
            if (text.charAt(i) == '{') {
                depth++;
            } else if (text.charAt(i) == '}') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    /** Splits a field code into tokens; a quoted text stays one token without its quotes. */
    private static List<Token> tokenize(String text, boolean[] literal) {
        List<Token> tokens = new ArrayList<>();
        int index = 0;
        while (index < text.length()) {
            while (index < text.length() && isSpace(text, literal, index)) {
                index++;
            }
            if (index >= text.length()) {
                break;
            }
            if (isQuote(text, literal, index)) {
                int close = index + 1;
                while (close < text.length() && !isQuote(text, literal, close)) {
                    close++;
                }
                if (close >= text.length()) {
                    tokens.add(new Token(text.substring(index), false));
                    break;
                }
                tokens.add(new Token(text.substring(index + 1, close), true));
                index = close + 1;
                continue;
            }
            int start = index;
            while (index < text.length() && !isSpace(text, literal, index)) {
                index++;
            }
            tokens.add(new Token(text.substring(start, index), false));
        }
        return tokens;
    }

    private static boolean isSpace(String text, boolean[] literal, int position) {
        return NetChar.isWhiteSpace(text.charAt(position)) && (literal == null || !literal[position]);
    }

    private static boolean isQuote(String text, boolean[] literal, int position) {
        return text.charAt(position) == '"' && (literal == null || !literal[position]);
    }

    /** The value of a name in a map (exact first, then case-insensitive), or null. */
    private static String lookup(Map<String, String> values, String name) {
        String value = values.get(name);
        if (value != null) {
            return value;
        }
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return null;
    }
}
