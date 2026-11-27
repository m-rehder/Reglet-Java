package io.github.mrehder.reglet;

import java.util.Objects;

/** A display equation (ADR-0031): a formula in a paragraph of its own. DOCX and ODT store it as an editable formula (OMML, MathML); the PDF draws it. */
public final class Equation extends Block implements Cloneable {
    private TextAlignment alignment;
    private String altText;

    private final MathNode root;

    /** Creates an equation. */
    public Equation(MathNode root) {
        this.root = Objects.requireNonNull(root, "root");
    }

    /** The formula. */
    public MathNode root() {
        return root;
    }

    /** Alignment of the formula; null means centred. */
    public TextAlignment alignment() {
        return alignment;
    }

    /** Returns a copy with {@link #alignment()} set. */
    public Equation withAlignment(TextAlignment value) {
        Equation copy = copy();
        copy.alignment = value;
        return copy;
    }

    /** Alternative text for accessibility. */
    public String altText() {
        return altText;
    }

    /** Returns a copy with {@link #altText()} set. */
    public Equation withAltText(String value) {
        Equation copy = copy();
        copy.altText = value;
        return copy;
    }

    private Equation copy() {
        try {
            return (Equation) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
