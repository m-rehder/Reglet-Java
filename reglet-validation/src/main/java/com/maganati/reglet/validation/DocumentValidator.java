package com.maganati.reglet.validation;

import com.maganati.reglet.internal.IssueList;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.ZipReader;
import com.maganati.reglet.pdf.PdfValidator;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.zip.ZipException;

/**
 * Checks a document file for what Word, Excel, LibreOffice or a PDF reader would reject or offer to repair (ADR-0044).
 * The format is recognised from the content: DOCX, XLSX and other Office Open XML packages (package structure and the
 * ECMA-376 Transitional schemas, with markup compatibility as Office 2019 understands it), ODF packages (mimetype,
 * manifest, well-formed XML, the ODF RELAX NG schemas) and PDF (header, cross-references, trailer, catalog, structure).
 * Cancellation: interrupt the thread.
 */
public final class DocumentValidator {
    /** The most findings one report collects. */
    public static final int MAX_ISSUES = IssueList.MAX_ISSUES;

    /** Creates a validator; it keeps no state between validations. */
    public DocumentValidator() {}

    /**
     * Validates the file in the stream; the stream stays open.
     *
     * @throws com.maganati.reglet.DocumentValidationException the input exceeds the reader limits
     */
    public ValidationReport validate(InputStream input) throws IOException {
        Objects.requireNonNull(input, "input");
        byte[] data = ReaderGuard.readAllBounded(input, "The document");
        IssueList issues = new IssueList();
        String format;
        try {
            if (data.length >= 4 && (data[0] & 0xFF) == 0xD0 && (data[1] & 0xFF) == 0xCF && data[2] == 0x11 && (data[3] & 0xFF) == 0xE0) {
                format = encrypted(issues);
            } else if (data.length >= 2 && data[0] == 'P' && data[1] == 'K') {
                format = validatePackage(data, issues);
            } else if (PdfValidator.looksLikePdf(data)) {
                format = PdfValidator.validate(data, issues);
            } else {
                format = unknown(issues);
            }
        } catch (IssueList.FullException full) {
            format = issues.format() != null ? issues.format() : "unknown";
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException | IOException | StackOverflowError exception) {
            // A validator answers with a report: whatever stops a check is a finding, not a crash of the caller.
            format = issues.format() != null ? issues.format() : "unknown";
            issues.tryError("[file]", null, "The check stopped: " + exception.getMessage());
        }
        return new ValidationReport(issues.format() != null ? issues.format() : format, issues.items(), issues.truncated());
    }

    private static String validatePackage(byte[] data, IssueList issues) throws IOException {
        ZipReader zip;
        try {
            zip = new ZipReader(data);
        } catch (ZipException exception) {
            issues.error("[package]", null, "The ZIP container cannot be read: " + exception.getMessage());
            return "ZIP";
        }
        if (zip.entry("[Content_Types].xml") != null) {
            return OoxmlValidator.validate(zip, issues);
        }
        if (zip.entry("mimetype") != null || zip.entry("META-INF/manifest.xml") != null) {
            return OdfValidator.validate(data, zip, issues);
        }
        issues.error("[package]", null, "The ZIP container is neither an Office Open XML package ([Content_Types].xml) nor an ODF package (mimetype).");
        return "ZIP";
    }

    private static String encrypted(IssueList issues) {
        issues.warning("[package]", null, "The file is an encrypted Office document (compound file); its content cannot be validated without decrypting it.");
        return "OOXML";
    }

    private static String unknown(IssueList issues) {
        issues.error("[package]", null, "The file is neither a ZIP package nor a PDF.");
        return "unknown";
    }
}
