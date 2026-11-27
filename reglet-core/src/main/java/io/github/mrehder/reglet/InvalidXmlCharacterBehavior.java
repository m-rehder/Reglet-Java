package io.github.mrehder.reglet;

/** Behavior for characters that XML 1.0 does not allow. */
public enum InvalidXmlCharacterBehavior {
    /** Replace invalid characters with U+FFFD (default). */
    REPLACE,
    /** Throw an error. */
    FAIL,
}
