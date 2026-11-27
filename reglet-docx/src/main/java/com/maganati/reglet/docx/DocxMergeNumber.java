package com.maganati.reglet.docx;

import com.maganati.reglet.internal.NetChar;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Set;
import java.util.TreeSet;

/**
 * Applies a Word {@code \#} numeric picture. Which of {@code .} and {@code ,} is the decimal symbol follows from the
 * text where that is unambiguous; otherwise the document language decides.
 */
final class DocxMergeNumber {
    // shortcut: a language list instead of locale data (as in .NET, which has none in invariant mode); extend it when a language is missing.
    private static final Set<String> DECIMAL_COMMA_LANGUAGES = caseInsensitive(
            "bg", "ca", "cs", "da", "de", "el", "es", "et", "fi", "fr", "hr", "hu", "id", "it", "lt", "lv", "nb", "nl", "nn", "no",
            "pl", "pt", "ro", "ru", "sk", "sl", "sr", "sv", "tr", "uk", "vi");

    private static final Set<String> DECIMAL_POINT_REGIONS = caseInsensitive("de-CH", "de-LI", "es-MX", "es-US", "it-CH");

    private DocxMergeNumber() {}

    private static Set<String> caseInsensitive(String... values) {
        Set<String> set = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        set.addAll(java.util.List.of(values));
        return set;
    }

    /** Whether the language writes a decimal comma; null when no language is known. */
    private static Boolean usesDecimalComma(String language) {
        if (NetChar.isNullOrWhiteSpace(language)) {
            return null;
        }
        return !DECIMAL_POINT_REGIONS.contains(language) && DECIMAL_COMMA_LANGUAGES.contains(language.split("[-_]", -1)[0]);
    }

    /** Formats a text with a picture; null when the value or the picture cannot be read safely. */
    static String tryFormat(String text, String picture, String language) {
        Boolean comma = usesDecimalComma(language);
        BigDecimal value = tryParseValue(text, comma);
        if (value == null) {
            return null;
        }

        picture = picture.strip();
        boolean quoted = false;
        int first = -1;
        int last = -1;
        for (int index = 0; index < picture.length(); index++) {
            char c = picture.charAt(index);
            if (c == '\'') {
                quoted = !quoted;
            } else if (!quoted && (c == '0' || c == '#')) {
                first = first < 0 ? index : first;
                last = index;
            }
        }

        if (first < 0) {
            return null;
        }

        String core = picture.substring(first, last + 1);
        if (!core.chars().allMatch(c -> c == '0' || c == '#' || c == '.' || c == ',')) {
            return null;
        }
        char decimalSymbol = findDecimal(core, comma != null && comma);
        if (decimalSymbol == 0) {
            return null;
        }

        char groupSymbol = decimalSymbol == ',' ? '.' : ',';
        StringBuilder net = new StringBuilder();
        for (char c : core.toCharArray()) {
            net.append(c == decimalSymbol ? '.' : c == groupSymbol ? ',' : c);
        }
        String formatted = formatDecimal(value, net.toString());

        StringBuilder localized = new StringBuilder();
        for (char c : formatted.toCharArray()) {
            localized.append(c == '.' ? decimalSymbol : c == ',' ? groupSymbol : c);
        }
        return picture.substring(0, first).replace("'", "") + localized + picture.substring(last + 1).replace("'", "");
    }

    /**
     * {@code decimal.ToString(format, InvariantCulture)} for a format of {@code 0}, {@code #}, {@code .} and
     * {@code ,}: a comma between integer placeholders groups by three, a comma right before the decimal point (or at the
     * end of the integer part) divides by 1000; the value is rounded half away from zero, as .NET rounds a decimal.
     */
    static String formatDecimal(BigDecimal value, String format) {
        int point = format.indexOf('.');
        String integerPart = point < 0 ? format : format.substring(0, point);
        String fractionPart = point < 0 ? "" : format.substring(point + 1).replace(",", "");

        // Trailing commas of the integer part scale; commas between placeholders group.
        int scale = 0;
        int endOfDigits = integerPart.length();
        while (endOfDigits > 0 && integerPart.charAt(endOfDigits - 1) == ',') {
            scale++;
            endOfDigits--;
        }
        String integerDigits = integerPart.substring(0, endOfDigits);
        boolean group = integerDigits.indexOf(',') >= 0;
        integerDigits = integerDigits.replace(",", "");
        BigDecimal scaled = value.movePointLeft(3 * scale);

        int fractionDigits = fractionPart.length();
        int minimumFraction = fractionPart.lastIndexOf('0') + 1;
        int firstZero = integerDigits.indexOf('0');
        int minimumInteger = firstZero < 0 ? 0 : integerDigits.length() - firstZero;

        BigDecimal rounded = scaled.setScale(fractionDigits, RoundingMode.HALF_UP);
        boolean negative = rounded.signum() < 0;
        String plain = rounded.abs().toPlainString();
        String whole = plain;
        String fraction = "";
        int dot = plain.indexOf('.');
        if (dot >= 0) {
            whole = plain.substring(0, dot);
            fraction = plain.substring(dot + 1);
        }
        if (whole.equals("0")) {
            whole = "";
        }
        while (whole.length() < minimumInteger) {
            whole = "0" + whole;
        }
        while (fraction.length() > minimumFraction && fraction.endsWith("0")) {
            fraction = fraction.substring(0, fraction.length() - 1);
        }
        if (group && whole.length() > 3) {
            StringBuilder grouped = new StringBuilder();
            int lead = whole.length() % 3 == 0 ? 3 : whole.length() % 3;
            grouped.append(whole, 0, lead);
            for (int index = lead; index < whole.length(); index += 3) {
                grouped.append(',').append(whole, index, index + 3);
            }
            whole = grouped.toString();
        }
        String result = fraction.isEmpty() ? whole : whole + "." + fraction;
        return negative ? "-" + result : result;
    }

    private static BigDecimal tryParseValue(String text, Boolean comma) {
        text = text.strip();
        String digits = text.startsWith("-") || text.startsWith("+") ? text.substring(1) : text;
        if (digits.isEmpty() || !digits.chars().allMatch(c -> (c >= '0' && c <= '9') || c == '.' || c == ',')
                || !isDigit(digits.charAt(0)) || !isDigit(digits.charAt(digits.length() - 1))) {
            return null;
        }

        long dots = digits.chars().filter(c -> c == '.').count();
        long commas = digits.chars().filter(c -> c == ',').count();
        Character decimalSymbol;
        if (dots > 0 && commas > 0) {
            decimalSymbol = digits.lastIndexOf('.') > digits.lastIndexOf(',') ? '.' : ',';
            if ((decimalSymbol == '.' ? dots : commas) != 1) {
                return null;
            }
        } else if (dots + commas == 0 || dots > 1 || commas > 1) {
            decimalSymbol = null; // only digits, or a repeated separator that can only group
        } else {
            char separator = dots == 1 ? '.' : ',';
            int position = digits.indexOf(separator);
            boolean couldGroup = digits.length() - position - 1 == 3 && position >= 1 && position <= 3 && digits.charAt(0) != '0';
            if (couldGroup) {
                if (comma == null) {
                    return null; // "1,234" is 1234 or 1.234 depending on the language
                }
                decimalSymbol = comma == (separator == ',') ? separator : null;
            } else {
                decimalSymbol = separator;
            }
        }

        String whole = digits;
        String fraction = "";
        if (decimalSymbol != null) {
            int position = digits.lastIndexOf(decimalSymbol);
            whole = digits.substring(0, position);
            fraction = digits.substring(position + 1);
        }

        String[] groups = whole.split("[.,]", -1);
        if (groups.length > 1) {
            if (groups[0].isEmpty() || groups[0].length() > 3) {
                return null;
            }
            for (int i = 1; i < groups.length; i++) {
                if (groups[i].length() != 3) {
                    return null;
                }
            }
        }

        String normalized = (text.charAt(0) == '-' ? "-" : "") + String.join("", groups) + (fraction.isEmpty() ? "" : "." + fraction);
        try {
            BigDecimal value = new BigDecimal(normalized);
            // decimal holds at most 28-29 significant digits; a longer value does not parse in .NET.
            return value.precision() > 29 ? null : value;
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    /** Finds the decimal symbol of a picture ('.' or ',', even when the picture has neither); 0 when it is ambiguous. */
    private static char findDecimal(String core, boolean comma) {
        long dots = core.chars().filter(c -> c == '.').count();
        long commas = core.chars().filter(c -> c == ',').count();
        char decimalSymbol = comma ? ',' : '.';
        if (dots > 0 && commas > 0) {
            decimalSymbol = core.lastIndexOf('.') > core.lastIndexOf(',') ? '.' : ',';
            return (decimalSymbol == '.' ? dots : commas) == 1 ? decimalSymbol : 0;
        }

        if (dots + commas != 1) {
            // Only placeholders, or one separator repeated: that one groups.
            if (dots > 1) {
                decimalSymbol = ',';
            } else if (commas > 1) {
                decimalSymbol = '.';
            }
            return decimalSymbol;
        }

        char separator = dots == 1 ? '.' : ',';
        if (core.length() - core.indexOf(separator) - 1 == 3) {
            return decimalSymbol; // three places after it: the language decides, without one "," groups
        }
        return separator;
    }
}
