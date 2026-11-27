package io.github.mrehder.reglet;

/** What a tracked change did to the text between its markers (ADR-0027). */
public enum TrackedChangeKind {
    /** The text was inserted. */
    INSERTION,
    /** The text was deleted; it is still in the document until the change is accepted. */
    DELETION,
}
