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
}
