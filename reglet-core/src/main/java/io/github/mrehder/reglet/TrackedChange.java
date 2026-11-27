package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.Guard;
import java.time.OffsetDateTime;
import java.util.Objects;

/** The start of a tracked change (ADR-0027). The inlines up to the {@link TrackedChangeEnd} with the same {@link #id()} were inserted or deleted by {@link #author()}; the range may run across paragraphs. */
public final class TrackedChange extends Inline implements Cloneable {
    private OffsetDateTime date;

    private final int id;
    private final TrackedChangeKind kind;
    private final String author;

    /**
     * Creates the start of a tracked change.
     *
     * @throws IllegalArgumentException the id is negative or the author is empty
     */
    public TrackedChange(int id, TrackedChangeKind kind, String author) {
        if (id < 0) {
            throw new IllegalArgumentException("id must not be negative: " + id);
        }
        this.id = id;
        this.kind = Objects.requireNonNull(kind, "kind");
        this.author = Guard.notBlank(author, "author");
    }

    /** The id that ties the start to its {@link TrackedChangeEnd}. */
    public int id() {
        return id;
    }

    /** Whether the text was inserted or deleted. */
    public TrackedChangeKind kind() {
        return kind;
    }

    /** The author's name. */
    public String author() {
        return author;
    }

    /** When the change was made (default: unknown). */
    public OffsetDateTime date() {
        return date;
    }

    /** Returns a copy with {@link #date()} set. */
    public TrackedChange withDate(OffsetDateTime value) {
        TrackedChange copy = copy();
        copy.date = value;
        return copy;
    }

    private TrackedChange copy() {
        try {
            return (TrackedChange) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
