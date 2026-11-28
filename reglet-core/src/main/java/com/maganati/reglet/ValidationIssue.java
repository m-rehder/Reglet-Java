package com.maganati.reglet;

import java.util.Objects;

/**
 * One finding of the document validator.
 *
 * @param severity error or warning
 * @param part where it is: a package part ({@code word/document.xml}), {@code [package]}, or a PDF object
 * @param line the line in the part, when it is XML and known, else null
 * @param message what is wrong
 */
public record ValidationIssue(ValidationSeverity severity, String part, Integer line, String message) {
    public ValidationIssue {
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(part, "part");
        Objects.requireNonNull(message, "message");
    }

    /** The finding as one line, such as {@code Error word/document.xml:12: …}. */
    @Override
    public String toString() {
        return severity + " " + part + (line != null ? ":" + line : "") + ": " + message;
    }
}
