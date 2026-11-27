package io.github.mrehder.reglet;

/** A root: a square root, or a root with a degree. */
public final class MathRadical extends MathNode {
    private final MathNode radicand;
    private final MathNode degree;

    /** Creates a square root. */
    public MathRadical(MathNode radicand) {
        this(radicand, null);
    }

    /** Creates a root with a degree (null for a square root). */
    public MathRadical(MathNode radicand, MathNode degree) {
        super(need(radicand, "radicand"), degree);
        this.radicand = radicand;
        this.degree = degree;
    }

    /** The part under the sign. */
    public MathNode radicand() {
        return radicand;
    }

    /** The degree; null for a square root. */
    public MathNode degree() {
        return degree;
    }
}
