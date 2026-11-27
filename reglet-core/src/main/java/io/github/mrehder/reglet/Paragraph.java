package io.github.mrehder.reglet;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/** A paragraph with inline content and paragraph style. */
public final class Paragraph extends Block implements Cloneable {
    private ParagraphStyle style = ParagraphStyle.DEFAULT;
    private ParagraphStyle sourceStyleBase;

    private final List<Inline> inlines;

    /** Creates a paragraph with exactly one inline element. */
    public Paragraph(Inline inline) {
        this(List.of(inline));
    }

    /** Creates a paragraph with several inline elements. */
    public Paragraph(Collection<? extends Inline> inlines) {
        this.inlines = List.copyOf(inlines);
    }

    /** The inline content of the paragraph. */
    public List<Inline> inlines() {
        return inlines;
    }

    /** Paragraph style. */
    public ParagraphStyle style() {
        return style;
    }

    /** Returns a copy with {@link #style()} set. */
    public Paragraph withStyle(ParagraphStyle value) {
        Objects.requireNonNull(value, "style");
        Paragraph copy = copy();
        copy.style = value;
        return copy;
    }

    /** Internal API: the formatting the paragraph inherited from its named style when it was read, without its direct formatting (ADR-0011); null for a paragraph built from the model. */
    public ParagraphStyle sourceStyleBase() {
        return sourceStyleBase;
    }

    /** Returns a copy with {@link #sourceStyleBase()} set. */
    public Paragraph withSourceStyleBase(ParagraphStyle value) {
        Paragraph copy = copy();
        copy.sourceStyleBase = value;
        return copy;
    }

    private Paragraph copy() {
        try {
            return (Paragraph) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
