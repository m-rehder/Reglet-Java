package com.maganati.reglet.internal;

import com.maganati.reglet.RichText;
import java.text.DecimalFormatSymbols;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntFunction;

/**
 * Formats a cell value with an Excel number format code (Excel's TEXT of the value): sections and
 * conditions, digit placeholders with grouping and scaling, percent, scientific, fractions, dates and
 * times with elapsed time, text sections and literals. The digits are ASCII and the separators and names
 * come from the locale, as .NET takes them from the culture. Internal API.
 */
public final class CellFormatter {
    /** The kind of a format code token. Internal API (the ODS number formats). */
    public enum Kind { LITERAL, DIGITS, PERCENT, TEXT, DATE, AM_PM, GENERAL, CONDITION, EXPONENT }

    /**
     * A token of a format code; {@code quoted} marks a literal in quotes or after a backslash ({@code \/} is no fraction).
     * Internal API.
     */
    public record Token(Kind kind, String value, boolean quoted) {
        Token(Kind kind, String value) {
            this(kind, value, false);
        }
    }

    private record Fraction(long numerator, long denominator) {}

    private CellFormatter() {}

    public static String format(Object value, String code, Locale culture) {
        if (value == null) {
            return "";
        }
        if (value instanceof RichText rich) {
            return rich.toString();
        }
        if (value instanceof Boolean flag) {
            return flag ? "TRUE" : "FALSE";
        }
        if (value instanceof String text) {
            return formatText(text, code);
        }
        if (value instanceof LocalDateTime date) {
            return formatNumber(NetDate.toOADate(date), code != null ? code : defaultDateCode(date), culture);
        }
        if (value instanceof Double number) {
            return formatNumber(number, code, culture);
        }
        return value.toString();
    }

    public static boolean isDateFormat(String code) {
        return !isGeneral(code) && tokens(sections(code).get(0)).stream().anyMatch(token -> token.kind() == Kind.DATE);
    }

    public static String defaultDateCode(LocalDateTime date) {
        return date.toLocalTime().equals(LocalTime.MIDNIGHT) ? "m/d/yyyy" : "m/d/yyyy h:mm";
    }

    private static String formatText(String text, String code) {
        if (isGeneral(code)) {
            return text;
        }
        List<String> sections = sections(code);
        // The fourth section formats text; a single section with @ does too.
        String section = sections.size() >= 4 ? sections.get(3)
            : sections.size() == 1 && tokens(sections.get(0)).stream().anyMatch(token -> token.kind() == Kind.TEXT) ? sections.get(0) : null;
        if (section == null) {
            return text;
        }
        StringBuilder builder = new StringBuilder();
        for (Token token : tokens(section)) {
            builder.append(token.kind() == Kind.TEXT ? text : token.kind() == Kind.LITERAL ? token.value() : "");
        }
        return builder.toString();
    }

    private static String formatNumber(double number, String code, Locale culture) {
        if (isGeneral(code)) {
            return general(number, culture);
        }
        List<List<Token>> sections = new ArrayList<>();
        for (String section : sections(code)) {
            sections.add(tokens(section));
        }
        Integer index = chooseSection(sections, number);
        if (index == null) {
            // No section's condition matches and there is no default section.
            return "#".repeat(8);
        }
        List<Token> tokens = sections.get(index);
        // As Excel: the negative section and a conditional first section show no sign.
        boolean unsigned = index == 1 || (index == 0 && tokens.stream().anyMatch(token -> token.kind() == Kind.CONDITION));
        double value = Math.abs(number);
        String sign = number < 0 && !unsigned ? "-" : "";
        if (tokens.stream().allMatch(token -> token.kind() == Kind.CONDITION)) {
            return "";
        }
        if (tokens.stream().anyMatch(token -> token.kind() == Kind.DATE)) {
            return sign + formatDate(value, tokens, culture);
        }
        if (tokens.stream().anyMatch(token -> token.kind() == Kind.GENERAL) || tokens.stream().noneMatch(token -> token.kind() == Kind.DIGITS)) {
            // A section without digit placeholders shows the number as General among its literals.
            StringBuilder builder = new StringBuilder(sign);
            for (Token token : tokens) {
                builder.append(token.kind() == Kind.GENERAL || token.kind() == Kind.TEXT ? general(value, culture)
                    : token.kind() == Kind.LITERAL ? token.value() : "");
            }
            return builder.toString();
        }
        value *= Math.pow(100, tokens.stream().filter(token -> token.kind() == Kind.PERCENT).count());
        int exponent = indexOf(tokens, Kind.EXPONENT, null);
        if (exponent >= 0) {
            return sign + scientific(value, tokens, exponent, culture);
        }
        int slash = -1;
        for (int i = 0; i < tokens.size() && slash < 0; i++) {
            if (tokens.get(i).kind() == Kind.LITERAL && tokens.get(i).value().equals("/") && !tokens.get(i).quoted()) {
                slash = i;
            }
        }
        if (slash > 0 && tokens.get(slash - 1).kind() == Kind.DIGITS) {
            return sign + fraction(value, tokens, slash, culture);
        }
        return sign + distribute(value, tokens, culture);
    }

    private static int indexOf(List<Token> tokens, Kind kind, String value) {
        for (int i = 0; i < tokens.size(); i++) {
            if (tokens.get(i).kind() == kind && (value == null || tokens.get(i).value().equals(value))) {
                return i;
            }
        }
        return -1;
    }

    private static Integer chooseSection(List<List<Token>> sections, double number) {
        String first = condition(sections, 0);
        if (first != null) {
            if (matches(first, number)) {
                return 0;
            }
            if (sections.size() == 1) {
                return null;
            }
            String second = condition(sections, 1);
            if (second != null) {
                return matches(second, number) ? Integer.valueOf(1) : sections.size() >= 3 ? Integer.valueOf(2) : null;
            }
            return 1;
        }
        if (number > 0 || sections.size() == 1 || (sections.size() == 2 && number == 0)) {
            return 0;
        }
        return number < 0 ? 1 : sections.size() >= 3 ? 2 : 0;
    }

    private static String condition(List<List<Token>> sections, int index) {
        for (Token token : sections.get(index)) {
            if (token.kind() == Kind.CONDITION) {
                return token.value();
            }
        }
        return null;
    }

    private static boolean matches(String condition, double number) {
        int length = condition.startsWith("<=") || condition.startsWith(">=") || condition.startsWith("<>") ? 2 : 1;
        Double operand = NetFormat.tryParseDouble(condition.substring(length));
        if (operand == null) {
            return false;
        }
        return switch (condition.substring(0, length)) {
            case "<" -> number < operand;
            case ">" -> number > operand;
            case "=" -> number == operand;
            case "<=" -> number <= operand;
            case ">=" -> number >= operand;
            default -> number != operand;
        };
    }

    private static int placeholders(String run) {
        int count = 0;
        for (int i = 0; i < run.length(); i++) {
            char c = run.charAt(i);
            if (c == '0' || c == '#' || c == '?') {
                count++;
            }
        }
        return count;
    }

    private static String distribute(double value, List<Token> tokens, Locale culture) {
        List<Integer> runs = new ArrayList<>();
        StringBuilder patternBuilder = new StringBuilder();
        for (int index = 0; index < tokens.size(); index++) {
            if (tokens.get(index).kind() == Kind.DIGITS) {
                runs.add(index);
                patternBuilder.append(tokens.get(index).value());
            }
        }
        String text = renderNumber(value, patternBuilder.toString(), culture);
        if (runs.size() == 1) {
            int only = runs.get(0);
            return place(tokens, index -> index == only ? text : null);
        }
        String separator = String.valueOf(DecimalFormatSymbols.getInstance(culture).getDecimalSeparator());
        int pointRun = -1;
        for (int index : runs) {
            if (tokens.get(index).value().indexOf('.') >= 0) {
                pointRun = index;
                break;
            }
        }
        int split = pointRun < 0 ? -1 : text.lastIndexOf(separator);
        String integerText = split < 0 ? text : text.substring(0, split);
        String decimalText = split < 0 ? "" : text.substring(split + separator.length());
        Map<Integer, String> pieces = new HashMap<>();
        for (int index : runs) {
            pieces.put(index, "");
        }
        List<Integer> integerRuns = new ArrayList<>();
        for (int index : runs) {
            if (pointRun < 0 || index <= pointRun) {
                integerRuns.add(index);
            }
        }
        for (int position = integerRuns.size() - 1; position >= 0; position--) {
            int run = integerRuns.get(position);
            String portion = run == pointRun ? tokens.get(run).value().substring(0, tokens.get(run).value().indexOf('.')) : tokens.get(run).value();
            int take = position == 0 ? integerText.length() : Math.min(integerText.length(), placeholders(portion));
            pieces.put(run, integerText.substring(integerText.length() - take));
            integerText = integerText.substring(0, integerText.length() - take);
        }
        if (pointRun >= 0) {
            List<Integer> decimalRuns = new ArrayList<>();
            for (int index : runs) {
                if (index >= pointRun) {
                    decimalRuns.add(index);
                }
            }
            for (int position = 0; position < decimalRuns.size(); position++) {
                int run = decimalRuns.get(position);
                String portion = run == pointRun ? tokens.get(run).value().substring(tokens.get(run).value().indexOf('.') + 1) : tokens.get(run).value();
                int take = position == decimalRuns.size() - 1 ? decimalText.length() : Math.min(decimalText.length(), placeholders(portion));
                String piece = decimalText.substring(0, take);
                decimalText = decimalText.substring(take);
                pieces.put(run, position == 0 ? pieces.get(pointRun) + separator + piece : piece);
            }
        }
        return place(tokens, pieces::get);
    }

    private static String place(List<Token> tokens, IntFunction<String> replace) {
        StringBuilder builder = new StringBuilder();
        for (int index = 0; index < tokens.size(); index++) {
            Token token = tokens.get(index);
            String text = replace.apply(index);
            if (text != null) {
                builder.append(text);
                continue;
            }
            if (token.kind() == Kind.LITERAL) {
                builder.append(token.value());
            } else if (token.kind() == Kind.PERCENT) {
                builder.append('%');
            }
        }
        return builder.toString();
    }

    private static String scientific(double value, List<Token> tokens, int exponentAt, Locale culture) {
        StringBuilder mantissaBuilder = new StringBuilder();
        for (int i = 0; i < exponentAt; i++) {
            if (tokens.get(i).kind() == Kind.DIGITS) {
                mantissaBuilder.append(tokens.get(i).value());
            }
        }
        String mantissaPattern = mantissaBuilder.toString();
        String exponentDigits = exponentAt + 1 < tokens.size() && tokens.get(exponentAt + 1).kind() == Kind.DIGITS ? tokens.get(exponentAt + 1).value() : "0";
        int point = mantissaPattern.indexOf('.');
        String integerPattern = (point < 0 ? mantissaPattern : mantissaPattern.substring(0, point)).replace(",", "");
        int decimals = point < 0 ? 0 : placeholders(mantissaPattern.substring(point + 1));
        int places = Math.max(1, integerPattern.length());
        boolean engineering = integerPattern.indexOf('#') >= 0;
        int exponent = exponentOf(value, places, engineering);
        double mantissa = NetMath.roundAwayFromZero(value / Math.pow(10, exponent), decimals);
        if (value != 0 && mantissa >= Math.pow(10, places)) {
            exponent = exponentOf(mantissa * Math.pow(10, exponent), places, engineering);
            mantissa = NetMath.roundAwayFromZero(value / Math.pow(10, exponent), decimals);
        }
        String marker = tokens.get(exponentAt).value();
        int zeros = (int) exponentDigits.chars().filter(c -> c == '0').count();
        String exponentText = (exponent < 0 ? "-" : marker.charAt(1) == '+' ? "+" : "") + pad(Integer.toString(Math.abs(exponent)), zeros, '0');
        int firstDigits = indexOf(tokens, Kind.DIGITS, null);
        double shown = mantissa;
        String rendered = renderNumber(shown, mantissaPattern, culture);
        return place(tokens, index -> index == firstDigits && index < exponentAt ? rendered
            : index == exponentAt ? marker.charAt(0) + exponentText
            : tokens.get(index).kind() == Kind.DIGITS && (index < exponentAt || index == exponentAt + 1) ? "" : null);
    }

    private static int exponentOf(double magnitude, int places, boolean engineering) {
        if (magnitude == 0) {
            return 0;
        }
        int power = (int) Math.floor(Math.log10(magnitude));
        return engineering ? (int) Math.floor(power / (double) places) * places : power - (places - 1);
    }

    private static String fraction(double value, List<Token> tokens, int slash, Locale culture) {
        int numeratorAt = slash - 1;
        int integerAt = indexOf(tokens, Kind.DIGITS, null);
        boolean hasInteger = integerAt >= 0 && integerAt < numeratorAt;
        int denominatorEnd = slash + 1;
        StringBuilder fixedDenominator = new StringBuilder();
        String denominatorPattern;
        if (denominatorEnd < tokens.size() && tokens.get(denominatorEnd).kind() == Kind.DIGITS) {
            denominatorPattern = tokens.get(denominatorEnd).value();
            denominatorEnd++;
        } else {
            while (denominatorEnd < tokens.size() && tokens.get(denominatorEnd).kind() == Kind.LITERAL
                && !tokens.get(denominatorEnd).value().isEmpty() && tokens.get(denominatorEnd).value().chars().allMatch(c -> c >= '0' && c <= '9')) {
                fixedDenominator.append(tokens.get(denominatorEnd).value());
                denominatorEnd++;
            }
            denominatorPattern = fixedDenominator.toString();
        }
        double whole = hasInteger ? Math.floor(value) : 0;
        double rest = value - whole;
        long numerator;
        long denominator;
        Long fixedValue = fixedDenominator.isEmpty() ? null : parseUnsignedLong(denominatorPattern);
        if (fixedValue != null && fixedValue > 0) {
            denominator = fixedValue;
            numerator = (long) NetMath.roundAwayFromZero(rest * denominator);
        } else {
            long limit = (long) Math.pow(10, Math.clamp(denominatorPattern.length(), 1, 4)) - 1;
            Fraction approximated = approximate(rest, limit);
            numerator = approximated.numerator();
            denominator = approximated.denominator();
        }
        if (hasInteger && numerator == denominator && fixedDenominator.isEmpty()) {
            whole += 1;
            numerator = 0;
        }
        int numeratorWidth = tokens.get(numeratorAt).value().length();
        String integerPattern = hasInteger ? tokens.get(integerAt).value() : "";
        String integerText;
        String fractionText;
        if (numerator == 0) {
            integerText = hasInteger ? renderNumber(whole, integerPattern.indexOf('0') >= 0 || whole != 0 ? integerPattern : "0", culture) : "0";
            fractionText = hasInteger ? " ".repeat(numeratorWidth + 1 + denominatorPattern.length()) : "";
        } else {
            integerText = hasInteger ? (whole == 0 && integerPattern.indexOf('0') < 0 ? "" : renderNumber(whole, integerPattern, culture)) : "";
            fractionText = pad(Long.toString(numerator), numeratorWidth, ' ') + "/" + padRight(Long.toString(denominator), denominatorPattern.length());
        }
        long shownNumerator = numerator;
        String integerShown = integerText;
        String fractionShown = fractionText;
        int end = denominatorEnd;
        return place(tokens, index ->
            index == integerAt && hasInteger ? integerShown
            : index == numeratorAt ? (hasInteger || shownNumerator != 0 ? fractionShown : integerShown)
            : index >= slash && index < end ? ""
            : integerShown.isEmpty() && hasInteger && index > integerAt && index < numeratorAt && tokens.get(index).kind() == Kind.LITERAL
                ? " ".repeat(tokens.get(index).value().length())
            : null);
    }

    private static Long parseUnsignedLong(String digits) {
        if (digits.isEmpty() || !digits.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return null;
        }
        try {
            return Long.parseLong(digits);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The best fraction with a denominator up to the limit (continued fractions with a semiconvergent). */
    static Fraction approximate(double value, long limit) {
        if (!Double.isFinite(value) || value > 1e15) {
            // Beyond a long's exact range a fraction part is meaningless; the whole number stands alone.
            return new Fraction(Double.isFinite(value) ? (long) Math.min(value, Long.MAX_VALUE) : 0, 1);
        }
        long p0 = 0;
        long q0 = 1;
        long p1 = 1;
        long q1 = 0;
        double rest = value;
        for (int step = 0; step < 64; step++) {
            long whole = (long) Math.floor(rest);
            long q2 = q0 + (whole * q1);
            if (q2 > limit) {
                break;
            }
            long p2 = p0 + (whole * p1);
            p0 = p1;
            q0 = q1;
            p1 = p2;
            q1 = q2;
            double fraction = rest - whole;
            if (fraction < 1e-12) {
                break;
            }
            rest = 1 / fraction;
        }
        if (q1 == 0) {
            return new Fraction((long) NetMath.round(value), 1);
        }
        long k = (limit - q0) / q1;
        long semiNumerator = p0 + (k * p1);
        long semiDenominator = q0 + (k * q1);
        return Math.abs(value - ((double) p1 / q1)) <= Math.abs(value - ((double) semiNumerator / semiDenominator))
            ? new Fraction(p1, q1)
            : new Fraction(semiNumerator, semiDenominator);
    }

    private static boolean isGeneral(String code) {
        return code == null || code.isEmpty() || code.equalsIgnoreCase("General");
    }

    private static String general(double number, Locale culture) {
        double rounded = NetMath.round(number, 10);
        double magnitude = Math.abs(number);
        return magnitude >= 1e11 || (magnitude > 0 && magnitude < 1e-9) ? NetFormat.scientific(rounded, 5, culture)
            : NetFormat.general(rounded, 10, culture);
    }

    private static String renderNumber(double value, String pattern, Locale culture) {
        DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(culture);
        int point = pattern.indexOf('.');
        String integerPart = point < 0 ? pattern : pattern.substring(0, point);
        String decimalPart = point < 0 ? "" : pattern.substring(point + 1);
        // Commas right of the last integer placeholder divide by 1000 each; a comma between placeholders groups.
        String trimmed = integerPart;
        while (trimmed.endsWith(",")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        int scale = integerPart.length() - trimmed.length();
        boolean grouped = trimmed.indexOf(',') >= 0;
        integerPart = trimmed.replace(",", "");
        decimalPart = decimalPart.replace(",", "");
        value /= Math.pow(1000, scale);
        double rounded = NetMath.roundAwayFromZero(value, Math.min(15, decimalPart.length()));
        String fixedText = NetFormat.fixedPoint(rounded, decimalPart.length());
        int dot = fixedText.indexOf('.');
        String integerDigits = dot < 0 ? fixedText : fixedText.substring(0, dot);
        String decimalDigits = dot < 0 ? "" : fixedText.substring(dot + 1);
        int minimum = (int) integerPart.chars().filter(c -> c == '0').count();
        int spaced = (int) integerPart.chars().filter(c -> c == '?').count();
        int start = 0;
        while (start < integerDigits.length() && integerDigits.charAt(start) == '0') {
            start++;
        }
        integerDigits = integerDigits.substring(start);
        if (integerDigits.length() < minimum) {
            integerDigits = pad(integerDigits, minimum, '0');
        } else if (integerDigits.length() < minimum + spaced) {
            integerDigits = pad(integerDigits, minimum + spaced, ' ');
        }
        if (grouped) {
            integerDigits = group(integerDigits, String.valueOf(symbols.getGroupingSeparator()));
        }
        // Decimal placeholders: 0 always shows, # drops a trailing zero, ? turns it into a space.
        StringBuilder decimals = new StringBuilder(decimalDigits);
        for (int index = decimalPart.length() - 1; index >= 0 && decimals.charAt(index) == '0'; index--) {
            if (decimalPart.charAt(index) == '0') {
                break;
            }
            decimals.setCharAt(index, decimalPart.charAt(index) == '?' ? ' ' : '\0');
        }
        String decimalText = decimals.toString().replace("\0", "");
        return integerDigits + (point < 0 ? "" : symbols.getDecimalSeparator() + decimalText);
    }

    private static String group(String digits, String separator) {
        int start = 0;
        while (start < digits.length() && digits.charAt(start) == ' ') {
            start++;
        }
        StringBuilder builder = new StringBuilder(digits.substring(0, start));
        String body = digits.substring(start);
        for (int index = 0; index < body.length(); index++) {
            if (index > 0 && (body.length() - index) % 3 == 0) {
                builder.append(separator);
            }
            builder.append(body.charAt(index));
        }
        return builder.toString();
    }

    private static String formatDate(double serial, List<Token> tokens, Locale culture) {
        if (serial >= 2958466) {
            return "#".repeat(8);
        }
        DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(culture);
        // Excel rounds the time to the shown precision: whole seconds, or the fraction digits after ss (ss.00).
        int fractionDigits = 0;
        for (int index = 0; index < tokens.size(); index++) {
            if (isFraction(tokens, index)) {
                fractionDigits = Math.max(fractionDigits, (int) tokens.get(index).value().chars().filter(c -> c == '0').count());
            }
        }
        fractionDigits = Math.min(3, fractionDigits);
        double totalSeconds = NetMath.roundAwayFromZero(serial * 86400, fractionDigits);
        LocalDateTime date = addSeconds(LocalDateTime.of(1899, 12, 30, 0, 0), totalSeconds);
        boolean twelveHour = tokens.stream().anyMatch(token -> token.kind() == Kind.AM_PM);
        StringBuilder builder = new StringBuilder();
        for (int index = 0; index < tokens.size(); index++) {
            Token token = tokens.get(index);
            if (isFraction(tokens, index)) {
                double fraction = totalSeconds - Math.floor(totalSeconds);
                int digits = (int) token.value().chars().filter(c -> c == '0').count();
                String text = pad(Long.toString((long) NetMath.round(fraction * Math.pow(10, digits))), Math.max(1, digits), '0');
                builder.append(symbols.getDecimalSeparator()).append(text, 0, digits);
                continue;
            }
            // In a date, '.' and ',' are separators (dd.mm.yyyy), not digit placeholders.
            if (token.kind() == Kind.LITERAL || token.kind() == Kind.DIGITS) {
                builder.append(token.value());
                continue;
            }
            if (token.kind() == Kind.AM_PM) {
                boolean pm = date.getHour() >= 12;
                builder.append(token.value().equals("A/P") ? (pm ? "P" : "A") : pm ? "PM" : "AM");
                continue;
            }
            if (token.kind() != Kind.DATE) {
                continue;
            }
            String part = token.value().toLowerCase(Locale.ROOT);
            int length = part.length();
            if (part.charAt(0) == '[') {
                // Elapsed time: [h] counts hours past 24, [m] minutes, [s] seconds.
                double elapsed = Math.floor(switch (part.charAt(1)) {
                    case 'h' -> Math.floor(totalSeconds) / 3600;
                    case 'm' -> Math.floor(totalSeconds) / 60;
                    default -> totalSeconds;
                });
                builder.append(pad(NetFormat.fixed(elapsed, 0), length - 2, '0'));
                continue;
            }
            switch (part.charAt(0)) {
                case 'y' -> builder.append(length <= 2 ? pad(Integer.toString(date.getYear() % 100), 2, '0') : pad(Integer.toString(date.getYear()), 4, '0'));
                case 'd' -> builder.append(switch (length) {
                    case 1 -> Integer.toString(date.getDayOfMonth());
                    case 2 -> pad(Integer.toString(date.getDayOfMonth()), 2, '0');
                    case 3 -> name(date, "ccc", culture);
                    default -> name(date, "cccc", culture);
                });
                case 'h' -> {
                    int hour = twelveHour ? (date.getHour() % 12 == 0 ? 12 : date.getHour() % 12) : date.getHour();
                    builder.append(length == 1 ? Integer.toString(hour) : pad(Integer.toString(hour), 2, '0'));
                }
                case 's' -> builder.append(length == 1 ? Integer.toString(date.getSecond()) : pad(Integer.toString(date.getSecond()), 2, '0'));
                case 'm' -> {
                    if (isMinute(tokens, index)) {
                        builder.append(length == 1 ? Integer.toString(date.getMinute()) : pad(Integer.toString(date.getMinute()), 2, '0'));
                    } else {
                        int month = date.getMonthValue();
                        builder.append(switch (length) {
                            case 1 -> Integer.toString(month);
                            case 2 -> pad(Integer.toString(month), 2, '0');
                            case 3 -> name(date, "LLL", culture);
                            case 4 -> name(date, "LLLL", culture);
                            default -> name(date, "LLLL", culture).substring(0, 1);
                        });
                    }
                }
                default -> {
                }
            }
        }
        return builder.toString();
    }

    /**
     * A day or month name in the stand-alone form, which matches .NET's culture names (CLDR "Dez", not the
     * format form "Dez."). shortcut: Russian short day names are lower case here, capitalised in .NET.
     */
    private static String name(LocalDateTime date, String pattern, Locale culture) {
        return date.format(java.time.format.DateTimeFormatter.ofPattern(pattern, culture));
    }

    /** .NET {@code DateTime.AddSeconds}: whole seconds plus the fraction in ticks (100 ns), truncated. */
    private static LocalDateTime addSeconds(LocalDateTime start, double seconds) {
        double whole = seconds < 0 ? Math.ceil(seconds) : Math.floor(seconds);
        long fractionTicks = (long) ((seconds - whole) * 10_000_000L);
        return start.plusSeconds((long) whole).plusNanos(fractionTicks * 100);
    }

    private static boolean isFraction(List<Token> tokens, int index) {
        return tokens.get(index).kind() == Kind.DIGITS && tokens.get(index).value().startsWith(".")
            && index > 0 && tokens.get(index - 1).kind() == Kind.DATE && letter(tokens.get(index - 1)) == 's';
    }

    /** An {@code m} right after an hour or right before a second is minutes. Internal API. */
    public static boolean isMinute(List<Token> tokens, int index) {
        if (tokens.get(index).value().length() > 2) {
            return false;
        }
        Token before = null;
        for (int i = index - 1; i >= 0; i--) {
            if (tokens.get(i).kind() == Kind.DATE) {
                before = tokens.get(i);
                break;
            }
        }
        Token after = null;
        for (int i = index + 1; i < tokens.size(); i++) {
            if (tokens.get(i).kind() == Kind.DATE) {
                after = tokens.get(i);
                break;
            }
        }
        return before != null && letter(before) == 'h' || after != null && letter(after) == 's';
    }

    private static char letter(Token token) {
        return Character.toLowerCase(token.value().charAt(0) == '[' ? token.value().charAt(1) : token.value().charAt(0));
    }

    /** Splits a code at the semicolons outside quotes, escapes and brackets. Internal API. */
    public static List<String> sections(String code) {
        List<String> sections = new ArrayList<>();
        int start = 0;
        for (int index = 0; index < code.length(); index++) {
            switch (code.charAt(index)) {
                case '"' -> {
                    int close = code.indexOf('"', index + 1);
                    index = Math.max(index, close >= 0 ? close : code.length());
                }
                case '\\', '_', '*' -> index++;
                case '[' -> {
                    int end = code.indexOf(']', index);
                    index = end >= 0 ? end : code.length();
                }
                case ';' -> {
                    sections.add(code.substring(start, index));
                    start = index + 1;
                }
                default -> {
                }
            }
        }
        sections.add(start <= code.length() ? code.substring(Math.min(start, code.length())) : "");
        return sections;
    }

    /** The tokens of one section of a format code. Internal API. */
    public static List<Token> tokens(String section) {
        List<Token> tokens = new ArrayList<>();
        for (int index = 0; index < section.length(); index++) {
            char character = section.charAt(index);
            if (character == '"') {
                int close = section.indexOf('"', index + 1);
                int end = close < 0 ? section.length() : close;
                tokens.add(new Token(Kind.LITERAL, section.substring(index + 1, end), true));
                index = end;
            } else if (character == '\\' && index + 1 < section.length()) {
                tokens.add(new Token(Kind.LITERAL, String.valueOf(section.charAt(index + 1)), true));
                index++;
            } else if (character == '_' && index + 1 < section.length()) {
                // Space as wide as the next character: one space is the closest plain text.
                tokens.add(new Token(Kind.LITERAL, " "));
                index++;
            } else if (character == '*' && index + 1 < section.length()) {
                index++;
            } else if (character == '[') {
                int bracket = section.indexOf(']', index);
                String inner = bracket < 0 ? section.substring(index + 1) : section.substring(index + 1, bracket);
                char lead = inner.isEmpty() ? 0 : Character.toLowerCase(inner.charAt(0));
                if (!inner.isEmpty() && (lead == 'h' || lead == 'm' || lead == 's') && inner.chars().allMatch(letter -> Character.toLowerCase(letter) == lead)) {
                    tokens.add(new Token(Kind.DATE, "[" + inner + "]"));
                } else if (!inner.isEmpty() && (inner.charAt(0) == '<' || inner.charAt(0) == '>' || inner.charAt(0) == '=')) {
                    tokens.add(new Token(Kind.CONDITION, inner));
                } else if (inner.startsWith("$")) {
                    // [$€-407]: the symbol before the locale id.
                    int dash = inner.indexOf('-');
                    tokens.add(new Token(Kind.LITERAL, dash < 0 ? inner.substring(1) : inner.substring(1, dash)));
                }
                index = bracket < 0 ? section.length() : bracket;
            } else if (isDigitPlaceholder(character)) {
                int digitStart = index;
                while (index + 1 < section.length() && isDigitPlaceholder(section.charAt(index + 1))) {
                    index++;
                }
                tokens.add(new Token(Kind.DIGITS, section.substring(digitStart, index + 1)));
            } else if ((character == 'E' || character == 'e') && index + 1 < section.length()
                && (section.charAt(index + 1) == '+' || section.charAt(index + 1) == '-')) {
                tokens.add(new Token(Kind.EXPONENT, section.substring(index, index + 2)));
                index++;
            } else if (character == '%') {
                tokens.add(new Token(Kind.PERCENT, "%"));
            } else if (character == '@') {
                tokens.add(new Token(Kind.TEXT, "@"));
            } else if ("yYmMdDhHsS".indexOf(character) >= 0) {
                char lower = Character.toLowerCase(character);
                int runStart = index;
                while (index + 1 < section.length() && Character.toLowerCase(section.charAt(index + 1)) == lower) {
                    index++;
                }
                tokens.add(new Token(Kind.DATE, section.substring(runStart, index + 1)));
            } else if ((character == 'A' || character == 'a') && section.regionMatches(true, index, "AM/PM", 0, 5)) {
                tokens.add(new Token(Kind.AM_PM, "AM/PM"));
                index += 4;
            } else if ((character == 'A' || character == 'a') && section.regionMatches(true, index, "A/P", 0, 3)) {
                tokens.add(new Token(Kind.AM_PM, "A/P"));
                index += 2;
            } else if (character == '/' && index + 1 < section.length() && section.charAt(index + 1) >= '1' && section.charAt(index + 1) <= '9') {
                // A fixed denominator (# ?/16, # ?/100) is one literal; its zeros are no digit placeholders.
                int denominatorEnd = index + 1;
                while (denominatorEnd + 1 < section.length() && section.charAt(denominatorEnd + 1) >= '0' && section.charAt(denominatorEnd + 1) <= '9') {
                    denominatorEnd++;
                }
                tokens.add(new Token(Kind.LITERAL, "/"));
                tokens.add(new Token(Kind.LITERAL, section.substring(index + 1, denominatorEnd + 1)));
                index = denominatorEnd;
            } else if ((character == 'G' || character == 'g') && section.regionMatches(true, index, "General", 0, 7)) {
                tokens.add(new Token(Kind.GENERAL, "General"));
                index += 6;
            } else {
                tokens.add(new Token(Kind.LITERAL, String.valueOf(character)));
            }
        }
        return tokens;
    }

    private static boolean isDigitPlaceholder(char c) {
        return c == '0' || c == '#' || c == '?' || c == '.' || c == ',';
    }

    private static String pad(String text, int width, char fill) {
        return text.length() >= width ? text : String.valueOf(fill).repeat(width - text.length()) + text;
    }

    private static String padRight(String text, int width) {
        return text.length() >= width ? text : text + " ".repeat(width - text.length());
    }
}
