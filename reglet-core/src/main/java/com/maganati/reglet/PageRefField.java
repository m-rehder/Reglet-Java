package com.maganati.reglet;

import java.util.Objects;

/** Inline placeholder for a cross-reference to a bookmark (PAGEREF). In DOCX/ODT the field is written (the application resolves the page number); the PDF shows the displayed page number of the bookmark. */
public final class PageRefField extends Inline implements Cloneable {
    private final String bookmarkName;
    private String result;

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

    /** The page number the source document showed (the field's cached result), kept until the application updates the field. Null: no cached result. */
    public String result() {
        return result;
    }

    /** Returns a copy with {@link #result()} set. */
    public PageRefField withResult(String value) {
        try {
            PageRefField copy = (PageRefField) super.clone();
            copy.result = value;
            return copy;
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
