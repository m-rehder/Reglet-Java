package io.github.mrehder.reglet.internal;

/** Math with the semantics of .NET {@code System.Math}. Internal API. */
public final class NetMath {
    private static final double[] POWERS = {1, 1e1, 1e2, 1e3, 1e4, 1e5, 1e6, 1e7, 1e8, 1e9, 1e10, 1e11, 1e12, 1e13, 1e14, 1e15};

    private NetMath() {}

    /** {@code Math.Round(value)}: to the nearest integer, ties to even. */
    public static double round(double value) {
        return Math.rint(value);
    }

    /**
     * {@code Math.Round(value, digits)} with {@code MidpointRounding.ToEven}, computed like .NET: scale,
     * round to even, scale back.
     */
    public static double round(double value, int digits) {
        if (digits < 0 || digits > 15) {
            throw new IllegalArgumentException("digits must be between 0 and 15: " + digits);
        }
        if (Math.abs(value) >= 1e16) {
            return value;
        }
        double power = POWERS[digits];
        return Math.rint(value * power) / power;
    }

    /** {@code Math.Round(value, MidpointRounding.AwayFromZero)}. */
    public static double roundAwayFromZero(double value) {
        double rounded = Math.floor(Math.abs(value) + 0.5);
        return Math.copySign(rounded, value);
    }
}
