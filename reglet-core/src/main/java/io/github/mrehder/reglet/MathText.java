package io.github.mrehder.reglet;

import java.util.Objects;

/** A run of characters in a formula. */
public final class MathText extends MathNode {
    private final String text;
    private final MathTextStyle style;

    /** Creates a run; letters only are set italic, anything else upright. */
    public MathText(String text) {
        this(text, null);
    }

    /**
     * Creates a run.
     *
     * @param style the style; null chooses italic for letters only, else upright
     * @throws IllegalArgumentException the text is empty
     */
    public MathText(String text, MathTextStyle style) {
        super();
        if (Objects.requireNonNull(text, "text").isEmpty()) {
            throw new IllegalArgumentException("text must not be empty.");
        }
        this.text = text;
        this.style = style != null ? style : text.chars().allMatch(c -> Character.isLetter((char) c)) ? MathTextStyle.ITALIC : MathTextStyle.NORMAL;
    }

    /** The characters. */
    public String text() {
        return text;
    }

    /** How the text is set (never null: the automatic choice is resolved). */
    public MathTextStyle style() {
        return style;
    }
}
