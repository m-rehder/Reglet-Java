package io.github.mrehder.reglet;

/**
 * An alphabetical index of the {@link IndexEntry} marks of the document. DOCX writes an {@code INDEX}
 * field and ODT an alphabetical index, so the application fills in the page numbers; PDF renders the
 * sorted entries with page numbers and links.
 */
public final class AlphabeticalIndex extends Block implements Cloneable {
    private String title;

    /** Creates an index without title. */
    public AlphabeticalIndex() {}

    /** Optional title above the entries, or {@code null}. */
    public String title() {
        return title;
    }

    /** Returns a copy with the given title ({@code null} for none). */
    public AlphabeticalIndex withTitle(String title) {
        AlphabeticalIndex copy = copy();
        copy.title = title;
        return copy;
    }

    private AlphabeticalIndex copy() {
        try {
            return (AlphabeticalIndex) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
