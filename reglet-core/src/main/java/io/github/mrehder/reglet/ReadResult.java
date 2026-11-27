package io.github.mrehder.reglet;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * Result of a read operation: content model plus collected warnings.
 *
 * @param document the read content model
 * @param warnings immutable snapshot of the warnings
 */
public record ReadResult(PortableDocument document, List<ReadWarning> warnings) {
    /** Creates a read result from the model and a snapshot of the warnings. */
    public ReadResult {
        Objects.requireNonNull(document, "document");
        warnings = List.copyOf(warnings);
    }

    /** Creates a read result from any collection of warnings. */
    public static ReadResult of(PortableDocument document, Collection<ReadWarning> warnings) {
        return new ReadResult(document, List.copyOf(warnings));
    }

    /** Result without warnings. */
    public static ReadResult create(PortableDocument document) {
        return new ReadResult(document, List.of());
    }

    /** True if at least one warning arose when reading. */
    public boolean hasWarnings() {
        return !warnings.isEmpty();
    }
}
