package io.github.mrehder.reglet;

/** The expected value of a typed template placeholder. */
public enum TemplatePlaceholderType {
    /** Plain text. */
    TEXT,
    /** An ISO date (yyyy-MM-dd) or a date field with a value. */
    DATE,
    /** An invariant decimal number. */
    NUMBER,
    /** A single image block. */
    IMAGE,
    /** A single field inline. */
    FIELD,
}
