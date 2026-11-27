package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.Guard;

/** A named target (bookmark) at a position in the text. DOCX and ODT write a zero-width bookmark; PDF records a named destination and adds it to the outline. */
public final class Bookmark extends Inline {
    private final String name;

    /**
     * Creates the element.
     *
     * @throws IllegalArgumentException the name is empty
     */
    public Bookmark(String name) {
        this.name = Guard.notBlank(name, "name");
    }

    /** The bookmark name (unique within the document). */
    public String name() {
        return name;
    }
}
