package io.github.mrehder.reglet;

/** A fraction. */
public final class MathFraction extends MathNode {
    private final MathNode numerator;
    private final MathNode denominator;

    /** Creates a fraction. */
    public MathFraction(MathNode numerator, MathNode denominator) {
        super(need(numerator, "numerator"), need(denominator, "denominator"));
        this.numerator = numerator;
        this.denominator = denominator;
    }

    /** The part above the bar. */
    public MathNode numerator() {
        return numerator;
    }

    /** The part below the bar. */
    public MathNode denominator() {
        return denominator;
    }
}
