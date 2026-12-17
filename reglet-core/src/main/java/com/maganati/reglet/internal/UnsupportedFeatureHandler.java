package com.maganati.reglet.internal;

import com.maganati.reglet.UnsupportedContentBehavior;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.WriteWarning;
import java.util.ArrayList;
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

    /** A handler that reports as this one would, into its own list; {@link #adopt} takes its reports over. */
    public UnsupportedFeatureHandler fork() {
        UnsupportedFeatureHandler fork = new UnsupportedFeatureHandler(behavior, new ArrayList<>());
        fork.reported.addAll(reported);
        return fork;
    }

    /** Takes over the reports of a {@link #fork}, as if they had been made here. */
    public void adopt(UnsupportedFeatureHandler fork) {
        warnings.addAll(fork.warnings);
        reported.addAll(fork.reported);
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
