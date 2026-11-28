package com.maganati.reglet.internal;

import com.maganati.reglet.ValidationIssue;
import com.maganati.reglet.ValidationSeverity;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Collects validation findings up to {@link #MAX_ISSUES}, then stops the validation. Internal API. */
public final class IssueList {
    /** The most findings one report collects. */
    public static final int MAX_ISSUES = 1000;

    private final List<ValidationIssue> items = new ArrayList<>();
    private boolean truncated;
    private String format;

    public List<ValidationIssue> items() {
        return Collections.unmodifiableList(items);
    }

    public boolean truncated() {
        return truncated;
    }

    /** The format, once known (kept when the list fills up before the validator returns). */
    public String format() {
        return format;
    }

    public void setFormat(String format) {
        this.format = format;
    }

    public void error(String part, Integer line, String message) {
        add(new ValidationIssue(ValidationSeverity.ERROR, part, line, message));
    }

    public void warning(String part, Integer line, String message) {
        add(new ValidationIssue(ValidationSeverity.WARNING, part, line, message));
    }

    /** Adds an error unless the list is full (for the last finding of a stopped check). */
    public void tryError(String part, Integer line, String message) {
        try {
            error(part, line, message);
        } catch (FullException full) {
            // the report is complete as it is
        }
    }

    private void add(ValidationIssue issue) {
        if (items.size() >= MAX_ISSUES) {
            truncated = true;
            throw new FullException();
        }
        items.add(issue);
    }

    /** Thrown when the list is full; it ends the validation. */
    public static final class FullException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        FullException() {
            super(null, null, false, false);
        }
    }
}
