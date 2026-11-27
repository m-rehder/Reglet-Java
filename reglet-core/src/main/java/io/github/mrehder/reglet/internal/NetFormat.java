package io.github.mrehder.reglet.internal;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * Number formatting that matches .NET with {@code CultureInfo.InvariantCulture}, so that the files
 * written by this port are byte-identical to the C# original. Internal API.
 */
public final class NetFormat {
    private static final MathContext DOUBLE_DIGITS = new MathContext(15, RoundingMode.HALF_EVEN);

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
}
