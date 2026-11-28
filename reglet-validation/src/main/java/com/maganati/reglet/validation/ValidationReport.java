package com.maganati.reglet.validation;

import com.maganati.reglet.ValidationIssue;
import com.maganati.reglet.ValidationSeverity;
import java.util.List;
import java.util.Objects;

/**
 * The result of a validation (ADR-0044).
 *
 * @param format the detected format: DOCX, XLSX, PPTX, OOXML, ODT, ODS, ODP, ODG, ODF or PDF
 * @param issues the findings, in the order they were found
 * @param truncated whether the validator stopped collecting at its limit (more findings exist)
 */
public record ValidationReport(String format, List<ValidationIssue> issues, boolean truncated) {
    public ValidationReport {
        Objects.requireNonNull(format, "format");
        issues = List.copyOf(Objects.requireNonNull(issues, "issues"));
    }

    /** Creates a report that was not truncated. */
    public ValidationReport(String format, List<ValidationIssue> issues) {
        this(format, issues, false);
    }

    /** Whether there is no error (warnings allowed). */
    public boolean isValid() {
        return issues.stream().noneMatch(issue -> issue.severity() == ValidationSeverity.ERROR);
    }

    /** The errors only. */
    public List<ValidationIssue> errors() {
        return issues.stream().filter(issue -> issue.severity() == ValidationSeverity.ERROR).toList();
    }
}
