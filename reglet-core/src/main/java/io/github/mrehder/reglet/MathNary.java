package io.github.mrehder.reglet;

/** A big operator (sum, product, integral, union, intersection) with limits and a body. */
public final class MathNary extends MathNode {
    /** The operators that are allowed. */
    public static final String OPERATORS = "∑∏∫∬∭∮⋃⋂";

    private final char operator;
    private final MathNode body;
    private final MathNode lower;
    private final MathNode upper;

    /**
     * Creates an operator.
     *
     * @param lower the lower limit; null for none
     * @param upper the upper limit; null for none
     * @throws IllegalArgumentException the operator is not one of {@link #OPERATORS}
     */
    public MathNary(char op, MathNode body, MathNode lower, MathNode upper) {
        super(need(body, "body"), lower, upper);
        if (OPERATORS.indexOf(op) < 0) {
            throw new IllegalArgumentException("The operator must be one of " + OPERATORS + ".");
        }
        this.operator = op;
        this.body = body;
        this.lower = lower;
        this.upper = upper;
    }

    /** The operator character. */
    public char operator() {
        return operator;
    }

    /** What the operator applies to. */
    public MathNode body() {
        return body;
    }

    /** The lower limit; null for none. */
    public MathNode lower() {
        return lower;
    }

    /** The upper limit; null for none. */
    public MathNode upper() {
        return upper;
    }

    /** Whether the limits stand above and below (sum, product, union, intersection) and not beside (integrals). */
    public boolean limitsAbove() {
        return operator == '∑' || operator == '∏' || operator == '⋃' || operator == '⋂';
    }
}
