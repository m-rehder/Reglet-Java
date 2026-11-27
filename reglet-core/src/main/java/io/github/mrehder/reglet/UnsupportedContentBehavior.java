package io.github.mrehder.reglet;

/** Behavior for unsupported features. */
public enum UnsupportedContentBehavior {
    /** Collect a warning and omit the feature (default). */
    WARN,
    /** Throw an error. */
    FAIL,
}
