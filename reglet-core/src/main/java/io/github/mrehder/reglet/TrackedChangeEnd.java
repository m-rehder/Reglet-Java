package io.github.mrehder.reglet;

/**
 * The end of a tracked change; the {@link TrackedChange} with the same id marks the start (ADR-0027).
 */
public final class TrackedChangeEnd extends Inline {
    private final int id;

    /**
     * Creates the end of a tracked change.
     *
     * @param id the id of the change that starts the range
     * @throws IllegalArgumentException {@code id} is negative
     */
    public TrackedChangeEnd(int id) {
        if (id < 0) {
            throw new IllegalArgumentException("id must not be negative: " + id);
        }
        this.id = id;
    }

    /** The id of the change that starts the range. */
    public int id() {
        return id;
    }
}
