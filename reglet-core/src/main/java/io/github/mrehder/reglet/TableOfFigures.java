package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.Guard;

/** A list of the captions of one label, for example "Figure" or "Table" (a table of figures). A caption is a paragraph with a {@code SEQ} field of the label ({@link Field}, for example {@code SEQ Figure \* ARABIC}); its text is the entry. DOCX writes a {@code TOC \c} field and ODT an illustration or table index, so the application fills in the page numbers; PDF renders the entries with page numbers and links. */
public final class TableOfFigures extends Block implements Cloneable {
    private String title;
    private String label = "Figure";

    /** Creates an instance with default values. */
    public TableOfFigures() {}

    /** Optional title above the entries. */
    public String title() {
        return title;
    }

    /** Returns a copy with {@link #title()} set. */
    public TableOfFigures withTitle(String value) {
        TableOfFigures copy = copy();
        copy.title = value;
        return copy;
    }

    /** The label of the captions that are listed (default "Figure"). */
    public String label() {
        return label;
    }

    /** Returns a copy with {@link #label()} set. */
    public TableOfFigures withLabel(String value) {
        Guard.notBlank(value, "label");
        if (value.chars().anyMatch(c -> c == '"' || c == '\\' || Character.isISOControl(c))) {
            throw new IllegalArgumentException("The label must not contain a quotation mark, a backslash or a control character.");
        }
        TableOfFigures copy = copy();
        copy.label = value.strip();
        return copy;
    }

    private TableOfFigures copy() {
        try {
            return (TableOfFigures) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
