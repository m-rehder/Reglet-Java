package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.Guard;

/** The end of a bookmark range. A {@link Bookmark} marks the start; the text between the two is the content of the bookmark, which is what a {@code REF} field shows. Without an end the bookmark is a zero-width target (a jump destination). */
public final class BookmarkEnd extends Inline {
    private final String name;

    /**
     * Creates the element.
     *
     * @throws IllegalArgumentException the name is empty
     */
    public BookmarkEnd(String name) {
        this.name = Guard.notBlank(name, "name");
    }

    /** The name of the bookmark that starts the range. */
    public String name() {
        return name;
    }
}
