package io.github.mrehder.reglet;

import java.util.Objects;

/** Inline placeholder for a cross-reference to a bookmark (PAGEREF). In DOCX/ODT the field is written (the application resolves the page number); the PDF shows the displayed page number of the bookmark. */
public final class PageRefField extends Inline {
    private final String bookmarkName;

    /**
     * Creates the field.
     *
     * @throws NullPointerException {@code bookmarkName} is null
     */
    public PageRefField(String bookmarkName) {
        this.bookmarkName = Objects.requireNonNull(bookmarkName, "bookmarkName");
    }

    /** Name of the referenced bookmark. */
    public String bookmarkName() {
        return bookmarkName;
    }
}
