package io.github.mrehder.reglet;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/** A heading of level 1 to 6. Internally it is mapped to a paragraph style ({@code Heading1} to {@code Heading6}). */
public final class Heading extends Block implements Cloneable {
    private ParagraphStyle style;

    private final HeadingLevel level;
    private final List<Inline> inlines;

    /** Creates a heading with exactly one inline element. */
    public Heading(HeadingLevel level, Inline inline) {
        this(level, List.of(inline));
    }

    /** Creates a heading with several inline elements. */
    public Heading(HeadingLevel level, Collection<? extends Inline> inlines) {
        this.level = Objects.requireNonNull(level, "level");
        this.inlines = List.copyOf(inlines);
        this.style = ParagraphStyle.DEFAULT.withStyleName(styleNameFor(level));
    }

    /** The heading level. */
    public HeadingLevel level() {
        return level;
    }

    /** The inline content of the heading. */
    public List<Inline> inlines() {
        return inlines;
    }

    /** Returns the internal paragraph style name for a level. */
    public static String styleNameFor(HeadingLevel level) {
        return "Heading" + level.value();
    }

    /** Paragraph style; by default {@code Heading1} to {@code Heading6}. */
    public ParagraphStyle style() {
        return style;
    }

    /** Returns a copy with {@link #style()} set. */
    public Heading withStyle(ParagraphStyle value) {
        Objects.requireNonNull(value, "style");
        Heading copy = copy();
        copy.style = value;
        return copy;
    }

    private Heading copy() {
        try {
            return (Heading) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
