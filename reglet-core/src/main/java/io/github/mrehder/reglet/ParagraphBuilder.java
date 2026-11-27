package io.github.mrehder.reglet;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Fluent builder for a paragraph. */
public final class ParagraphBuilder {
    private final List<Inline> inlines = new ArrayList<>();
    private ParagraphStyle style = ParagraphStyle.DEFAULT;

    ParagraphBuilder() {}

    /** Appends a normal text run. */
    public ParagraphBuilder text(String text) {
        return add(new TextRun(text));
    }

    /** Appends a bold text run. */
    public ParagraphBuilder bold(String text) {
        return add(new TextRun(text).withBold(true));
    }

    /** Appends an italic text run. */
    public ParagraphBuilder italic(String text) {
        return add(new TextRun(text).withItalic(true));
    }

    /** Appends an underlined text run. */
    public ParagraphBuilder underline(String text) {
        return add(new TextRun(text).withUnderline(true));
    }

    /** Appends a text run with freely choosable formatting; null color, size or font mean the default. */
    public ParagraphBuilder span(String text, boolean bold, boolean italic, boolean underline, Color color, Length fontSize, String fontFamily) {
        return add(new TextRun(text).withBold(bold).withItalic(italic).withUnderline(underline)
            .withColor(color).withFontSize(fontSize).withFontFamily(fontFamily));
    }

    /** Appends a finished text run with full formatting. */
    public ParagraphBuilder run(TextRun run) {
        return add(Objects.requireNonNull(run, "run"));
    }

    /** Sets the horizontal alignment. */
    public ParagraphBuilder alignment(TextAlignment alignment) {
        style = style.withAlignment(alignment);
        return this;
    }

    /** Sets the spacing before the paragraph. */
    public ParagraphBuilder spaceBefore(Length length) {
        style = style.withSpaceBefore(length);
        return this;
    }

    /** Sets the spacing after the paragraph. */
    public ParagraphBuilder spaceAfter(Length length) {
        style = style.withSpaceAfter(length);
        return this;
    }

    /** Sets the left indent. */
    public ParagraphBuilder leftIndent(Length length) {
        style = style.withLeftIndent(length);
        return this;
    }

    /** Sets the right indent. */
    public ParagraphBuilder rightIndent(Length length) {
        style = style.withRightIndent(length);
        return this;
    }

    /** Sets a complete paragraph style. */
    public ParagraphBuilder style(ParagraphStyle style) {
        this.style = Objects.requireNonNull(style, "style");
        return this;
    }

    /** Creates the paragraph. */
    public Paragraph build() {
        return new Paragraph(inlines).withStyle(style);
    }

    private ParagraphBuilder add(Inline inline) {
        inlines.add(inline);
        return this;
    }
}
