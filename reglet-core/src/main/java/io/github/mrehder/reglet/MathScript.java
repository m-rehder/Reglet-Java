package io.github.mrehder.reglet;

/** A base with a superscript, a subscript or both. */
public final class MathScript extends MathNode {
    private final MathNode base;
    private final MathNode superscript;
    private final MathNode subscript;

    /**
     * Creates a script.
     *
     * @param superscript the raised part; null for none
     * @param subscript the lowered part; null for none
     * @throws IllegalArgumentException both scripts are null
     */
    public MathScript(MathNode baseNode, MathNode superscript, MathNode subscript) {
        super(need(baseNode, "baseNode"), superscript, subscript);
        if (superscript == null && subscript == null) {
            throw new IllegalArgumentException("A script needs a superscript or a subscript.");
        }
        this.base = baseNode;
        this.superscript = superscript;
        this.subscript = subscript;
    }

    /** The part the scripts belong to. */
    public MathNode base() {
        return base;
    }

    /** The raised part; null for none. */
    public MathNode superscript() {
        return superscript;
    }

    /** The lowered part; null for none. */
    public MathNode subscript() {
        return subscript;
    }
}
