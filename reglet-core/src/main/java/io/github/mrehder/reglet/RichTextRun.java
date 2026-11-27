package io.github.mrehder.reglet;

import java.util.Objects;

/**
 * A run of rich text.
 *
 * @param text the text
 * @param font the font; null keeps the cell's
 */
public record RichTextRun(String text, CellFont font) {
    public RichTextRun {
        Objects.requireNonNull(text, "text");
    }

    /** A run in the cell's font. */
    public RichTextRun(String text) {
        this(text, null);
    }
}
