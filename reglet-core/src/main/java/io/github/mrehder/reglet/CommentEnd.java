package io.github.mrehder.reglet;

/**
 * The end of a commented range. A {@link Comment} marks the start; the text between the two is what
 * the comment refers to. Without an end the comment is a point in the text.
 */
public final class CommentEnd extends Inline {
    private final int id;

    /**
     * Creates the end of a commented range.
     *
     * @param id the id of the comment that starts the range
     * @throws IllegalArgumentException {@code id} is negative
     */
    public CommentEnd(int id) {
        if (id < 0) {
            throw new IllegalArgumentException("id must not be negative: " + id);
        }
        this.id = id;
    }

    /** The id of the comment that starts the range. */
    public int id() {
        return id;
    }
}
