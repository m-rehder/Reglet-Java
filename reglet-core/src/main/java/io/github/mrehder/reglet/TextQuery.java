package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.Guard;

/**
 * The criteria of a search in the document model (phase AH). The search runs over the text of the text
 * runs; a text that is spread over several runs is not found.
 */
public final class TextQuery implements Cloneable {
    private final String text;
    private boolean matchCase;
    private boolean wholeWord;
    private boolean isRegex;

    /**
     * Creates a search query.
     *
     * @throws IllegalArgumentException the text is empty
     */
    public TextQuery(String text) {
        this.text = Guard.notBlank(text, "text");
    }

    /** The search text; with {@link #isRegex()} a regular expression (Java syntax, which differs from .NET in details). */
    public String text() {
        return text;
    }

    /** Whether the search distinguishes upper and lower case (default: no). */
    public boolean matchCase() {
        return matchCase;
    }

    /** Returns a copy with {@link #matchCase()} set. */
    public TextQuery withMatchCase(boolean value) {
        TextQuery copy = copy();
        copy.matchCase = value;
        return copy;
    }

    /** Whether only whole words match (default: no). */
    public boolean wholeWord() {
        return wholeWord;
    }

    /** Returns a copy with {@link #wholeWord()} set. */
    public TextQuery withWholeWord(boolean value) {
        TextQuery copy = copy();
        copy.wholeWord = value;
        return copy;
    }

    /** Whether {@link #text()} is a regular expression (default: no). */
    public boolean isRegex() {
        return isRegex;
    }

    /** Returns a copy with {@link #isRegex()} set. */
    public TextQuery withRegex(boolean value) {
        TextQuery copy = copy();
        copy.isRegex = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof TextQuery other && text.equals(other.text) && matchCase == other.matchCase
            && wholeWord == other.wholeWord && isRegex == other.isRegex;
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(text, matchCase, wholeWord, isRegex);
    }

    private TextQuery copy() {
        try {
            return (TextQuery) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
