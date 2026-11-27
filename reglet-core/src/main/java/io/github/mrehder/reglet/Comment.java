package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.Guard;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** A review comment, anchored in the text. The comment starts here; a {@link CommentEnd} with the same {@link #id()} ends the commented range. Without an end the comment is a point. A reply is a comment in {@link #replies()}; it has no anchor of its own. The body is plain text (ADR-0026); the writers drop character formatting and report it. */
public final class Comment extends Inline implements Cloneable {
    private String initials;
    private OffsetDateTime date;
    private boolean resolved;
    private List<Comment> replies = List.of();

    private final int id;
    private final String author;
    private final List<String> paragraphs;

    /** Creates a comment with a single paragraph of text. */
    public Comment(int id, String author, String text) {
        this(id, author, List.of(text));
    }

    /**
     * Creates a comment with several paragraphs of text.
     *
     * @throws IllegalArgumentException the id is negative, the author is empty or there is no paragraph
     */
    public Comment(int id, String author, Collection<String> paragraphs) {
        if (id < 0) {
            throw new IllegalArgumentException("id must not be negative: " + id);
        }
        Guard.notBlank(author, "author");
        List<String> snapshot = List.copyOf(paragraphs);
        if (snapshot.isEmpty()) {
            throw new IllegalArgumentException("A comment needs at least one paragraph.");
        }
        this.id = id;
        this.author = author;
        this.paragraphs = snapshot;
    }

    /** The id that ties the comment to its {@link CommentEnd}; unique within the document. */
    public int id() {
        return id;
    }

    /** The author's name. */
    public String author() {
        return author;
    }

    /** The paragraphs of the comment text. */
    public List<String> paragraphs() {
        return paragraphs;
    }

    /** The author's initials (default: none). */
    public String initials() {
        return initials;
    }

    /** Returns a copy with {@link #initials()} set. */
    public Comment withInitials(String value) {
        Comment copy = copy();
        copy.initials = value;
        return copy;
    }

    /** When the comment was written (default: unknown). */
    public OffsetDateTime date() {
        return date;
    }

    /** Returns a copy with {@link #date()} set. */
    public Comment withDate(OffsetDateTime value) {
        Comment copy = copy();
        copy.date = value;
        return copy;
    }

    /** Whether the comment is marked as done (resolved). */
    public boolean resolved() {
        return resolved;
    }

    /** Returns a copy with {@link #resolved()} set. */
    public Comment withResolved(boolean value) {
        Comment copy = copy();
        copy.resolved = value;
        return copy;
    }

    /** The replies, oldest first. A reply has no replies of its own, and the ids of all replies must differ. */
    public List<Comment> replies() {
        return replies;
    }

    /** Returns a copy with {@link #replies()} set. */
    public Comment withReplies(List<Comment> value) {
        List<Comment> replies = List.copyOf(value);
        Set<Integer> ids = new HashSet<>();
        ids.add(id);
        for (Comment reply : replies) {
            if (!reply.replies().isEmpty()) {
                throw new IllegalArgumentException("A reply cannot have replies.");
            }
            if (!ids.add(reply.id())) {
                throw new IllegalArgumentException("Comment ids must be unique.");
            }
        }
        Comment copy = copy();
        copy.replies = replies;
        return copy;
    }

    private Comment copy() {
        try {
            return (Comment) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
