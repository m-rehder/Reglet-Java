package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.Guard;

/**
 * A zero-width mark for an entry of the {@link AlphabeticalIndex} at this position of the text. DOCX
 * writes an {@code XE} field, ODT an alphabetical index mark; PDF records the page.
 */
public final class IndexEntry extends Inline {
    private final String text;
    private final String subText;

    /** Creates an index entry. */
    public IndexEntry(String text) {
        this(text, null);
    }

    /**
     * Creates an index entry, optionally below a main entry.
     *
     * @throws IllegalArgumentException a text is empty or contains a control character
     */
    public IndexEntry(String text, String subText) {
        check(text, "text");
        if (subText != null) {
            check(subText, "subText");
        }
        this.text = text.strip();
        this.subText = subText == null ? null : subText.strip();
    }

    /** The entry; the main entry when {@link #subText()} is set. */
    public String text() {
        return text;
    }

    /** The entry below the main entry, or null. */
    public String subText() {
        return subText;
    }

    private static void check(String value, String name) {
        Guard.notBlank(value, name);
        if (value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("An index entry must not contain a control character.");
        }
    }
}
