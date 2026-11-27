package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.UnsupportedContentBehavior;
import io.github.mrehder.reglet.UnsupportedFeatureException;
import io.github.mrehder.reglet.WriteWarning;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Reports unsupported features according to {@link UnsupportedContentBehavior}: either collected as a
 * warning or raised as an error. Silent data loss is thereby excluded. Internal API.
 */
public final class UnsupportedFeatureHandler {
    private final UnsupportedContentBehavior behavior;
    private final List<WriteWarning> warnings;
    private final Set<String> reported = new HashSet<>();

    public UnsupportedFeatureHandler(UnsupportedContentBehavior behavior, List<WriteWarning> warnings) {
        this.behavior = behavior;
        this.warnings = Objects.requireNonNull(warnings, "warnings");
    }

    public UnsupportedContentBehavior behavior() {
        return behavior;
    }

    public void report(String message) {
        if (behavior == UnsupportedContentBehavior.FAIL) {
            throw new UnsupportedFeatureException(message);
        }
        warnings.add(new WriteWarning(message));
    }

    /** Reports a message once, however often the writer meets the same thing (one per run, cell, …). */
    public void reportOnce(String message) {
        if (reported.add(message)) {
            report(message);
        }
    }
}
