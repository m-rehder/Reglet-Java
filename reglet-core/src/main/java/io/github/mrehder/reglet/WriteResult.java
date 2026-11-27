package io.github.mrehder.reglet;

import java.util.Collection;
import java.util.List;

/** Result of a write operation with the collected warnings. */
public final class WriteResult implements Cloneable {
    private WriteMetrics metrics;

    /** Result without warnings. */
    public static final WriteResult EMPTY = new WriteResult(List.of());

    private final List<WriteWarning> warnings;

    /** Creates a result from a snapshot of the warnings. */
    public WriteResult(Collection<WriteWarning> warnings) {
        this.warnings = List.copyOf(warnings);
    }

    /** Immutable snapshot of the warnings. */
    public List<WriteWarning> warnings() {
        return warnings;
    }

    /** True if at least one warning was collected. */
    public boolean hasWarnings() {
        return !warnings.isEmpty();
    }

    /** Optional metrics; {@code null} if {@link WriteOptions#collectMetrics()} is not set. */
    public WriteMetrics metrics() {
        return metrics;
    }

    /** Returns a copy with {@link #metrics()} set. */
    public WriteResult withMetrics(WriteMetrics value) {
        WriteResult copy = copy();
        copy.metrics = value;
        return copy;
    }

    private WriteResult copy() {
        try {
            return (WriteResult) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
