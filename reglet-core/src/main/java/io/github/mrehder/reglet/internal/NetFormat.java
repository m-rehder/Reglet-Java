package io.github.mrehder.reglet.internal;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.regex.Pattern;

/**
 * Number formatting that matches .NET with {@code CultureInfo.InvariantCulture}, so that the files
 * written by this port are byte-identical to the C# original. Internal API.
 */
public final class NetFormat {
    private static final MathContext DOUBLE_DIGITS = new MathContext(15, RoundingMode.HALF_EVEN);

    private static final Pattern FLOAT = Pattern.compile("[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?");

    private NetFormat() {}

    /**
     * Formats like .NET {@code value.ToString("0.###")} with {@code maxDecimals} '#' places: .NET first
     * rounds a double to 15 significant digits, then rounds half away from zero to the decimals and
     * keeps the sign of a negative value that rounds to zero ("-0").
     */
    public static String fixed(double value, int maxDecimals) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("Value must be finite: " + value);
        }
        BigDecimal rounded = new BigDecimal(value).round(DOUBLE_DIGITS)
                .setScale(maxDecimals, RoundingMode.HALF_UP);
        String text = rounded.signum() == 0 ? "0" : rounded.stripTrailingZeros().toPlainString();
        boolean negative = value < 0 || (value == 0 && 1 / value < 0);
        return negative && rounded.signum() == 0 ? "-0" : text;
    }

    /**
     * .NET {@code double.ToString("R")} (and {@code ToString()} since .NET Core 3.0): the shortest text
     * that round-trips, in scientific form {@code 1E+20} / {@code 1E-07} when the exponent is at least 15
     * or below -5.
     */
    public static String roundTrip(double value) {
        if (Double.isNaN(value)) {
            return "NaN";
        }
        if (Double.isInfinite(value)) {
            return value > 0 ? "∞" : "-∞";
        }
        if (value == 0) {
            return 1 / value < 0 ? "-0" : "0";
        }
        // Since JDK 19 Double.toString yields the shortest round-tripping digits.
        BigDecimal exact = new BigDecimal(Double.toString(value)).stripTrailingZeros();
        String digits = exact.unscaledValue().abs().toString();
        int exponent = digits.length() - 1 - exact.scale();
        String sign = value < 0 ? "-" : "";
        if (exponent >= 15 || exponent < -5) {
            String mantissa = digits.length() == 1 ? digits : digits.charAt(0) + "." + digits.substring(1);
            String exp = String.format("%02d", Math.abs(exponent));
            return sign + mantissa + "E" + (exponent < 0 ? "-" : "+") + exp;
        }
        return sign + exact.abs().toPlainString();
    }

    /** .NET {@code XmlConvert.ToString(double)}: like {@link #roundTrip} with {@code INF}/{@code -INF}. */
    public static String xmlDouble(double value) {
        if (Double.isInfinite(value)) {
            return value > 0 ? "INF" : "-INF";
        }
        return roundTrip(value);
    }

    /**
     * .NET {@code double.TryParse(text, NumberStyles.Float, InvariantCulture)}: optional white space and
     * sign, digits with an optional decimal point and exponent, or {@code NaN}/{@code Infinity}; null when
     * the text is not a number. Too large values give infinity, as in .NET Core 3.0 and later.
     */
    public static Double tryParseDouble(String text) {
        if (text == null) {
            return null;
        }
        String value = trimNetWhite(text);
        if (FLOAT.matcher(value).matches()) {
            return Double.parseDouble(value);
        }
        return switch (value.toLowerCase(java.util.Locale.ROOT)) {
            case "nan", "+nan", "-nan" -> Double.NaN;
            case "infinity", "+infinity", "\u221e", "+\u221e" -> Double.POSITIVE_INFINITY;
            case "-infinity", "-\u221e" -> Double.NEGATIVE_INFINITY;
            default -> null;
        };
    }

    /** {@code NumberStyles.AllowLeadingWhite | AllowTrailingWhite}: U+0009–U+000D and space. */
    private static String trimNetWhite(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && isNetWhite(text.charAt(start))) {
            start++;
        }
        while (end > start && isNetWhite(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(start, end);
    }

    private static boolean isNetWhite(char c) {
        return c == ' ' || (c >= '\t' && c <= '\r');
    }

    /** .NET {@code int.TryParse(text, NumberStyles.Integer, InvariantCulture)}: optional white space and sign; null on failure or overflow. */
    public static Integer tryParseInt(String text) {
        if (text == null) {
            return null;
        }
        String value = trimNetWhite(text);
        if (!value.matches("[+-]?[0-9]+")) {
            return null;
        }
        try {
            return Integer.parseInt(value.startsWith("+") ? value.substring(1) : value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * .NET {@code ToString("F" + decimals)} (exact digits since .NET Core 3.0, half away from zero), with
     * {@code .} as separator and {@code -} as sign.
     */
    public static String fixedPoint(double value, int decimals) {
        BigDecimal rounded = new BigDecimal(value).setScale(decimals, RoundingMode.HALF_UP);
        boolean negative = value < 0 || (value == 0 && 1 / value < 0);
        return (negative ? "-" : "") + rounded.abs().toPlainString();
    }

    /**
     * .NET {@code ToString("G" + precision, culture)}: the exact value to {@code precision} significant
     * digits, trailing zeros dropped, scientific ({@code 1.5E+15}) when the exponent is at least the
     * precision or below -5.
     */
    public static String general(double value, int precision, java.util.Locale locale) {
        java.text.DecimalFormatSymbols symbols = java.text.DecimalFormatSymbols.getInstance(locale);
        if (value == 0) {
            return 1 / value < 0 ? symbols.getMinusSign() + "0" : "0";
        }
        BigDecimal exact = new BigDecimal(value).round(new MathContext(precision, RoundingMode.HALF_UP)).stripTrailingZeros();
        String digits = exact.unscaledValue().abs().toString();
        int exponent = digits.length() - 1 - exact.scale();
        String sign = value < 0 ? String.valueOf(symbols.getMinusSign()) : "";
        String separator = String.valueOf(symbols.getDecimalSeparator());
        if (exponent >= precision || exponent < -5) {
            String mantissa = digits.length() == 1 ? digits : digits.charAt(0) + separator + digits.substring(1);
            return sign + mantissa + "E" + (exponent < 0 ? symbols.getMinusSign() : "+") + String.format(java.util.Locale.ROOT, "%02d", Math.abs(exponent));
        }
        return sign + exact.abs().toPlainString().replace(".", separator);
    }

    /**
     * .NET {@code ToString("0." + '#' * decimals + "E+00", culture)}: 15 significant digits first, then a
     * mantissa with one integer digit and up to {@code decimals} decimals (half away from zero), exponent
     * with sign and at least two digits.
     */
    public static String scientific(double value, int decimals, java.util.Locale locale) {
        java.text.DecimalFormatSymbols symbols = java.text.DecimalFormatSymbols.getInstance(locale);
        String sign = value < 0 ? String.valueOf(symbols.getMinusSign()) : "";
        if (value == 0) {
            return sign + "0E+00";
        }
        BigDecimal fifteen = new BigDecimal(Math.abs(value)).round(DOUBLE_DIGITS);
        BigDecimal mantissa = fifteen.round(new MathContext(decimals + 1, RoundingMode.HALF_UP)).stripTrailingZeros();
        String digits = mantissa.unscaledValue().toString();
        int exponent = digits.length() - 1 - mantissa.scale();
        String text = digits.length() == 1 ? digits : digits.charAt(0) + String.valueOf(symbols.getDecimalSeparator()) + digits.substring(1);
        return sign + text + "E" + (exponent < 0 ? symbols.getMinusSign() : "+") + String.format(java.util.Locale.ROOT, "%02d", Math.abs(exponent));
    }
}
