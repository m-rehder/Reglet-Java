package com.maganati.reglet.facade;

import com.maganati.reglet.UnsupportedFeatureException;
import java.util.Locale;
import java.util.Objects;

/** Output format of a document. */
public enum DocumentFormat {
    /** WordprocessingML according to ECMA-376 ({@code .docx}). */
    DOCX,
    /** OpenDocument Text according to ODF 1.3 ({@code .odt}). */
    ODT,
    /** Portable Document Format according to ISO 32000-1 ({@code .pdf}). */
    PDF,
    /** HTML (a subset, ADR-0032). */
    HTML,
    /** Flat OPC: a DOCX package as one XML file, Word's "Word XML Document" ({@code .xml}, ADR-0053). */
    FLAT_OPC;

    /** Determines the format from a file extension (normalized); shared by reader and writer. */
    static DocumentFormat fromPath(String path) {
        Objects.requireNonNull(path, "path");
        if (path.isEmpty()) {
            throw new IllegalArgumentException("The value cannot be an empty string.");
        }
        // Path.GetExtension: the part from the last dot of the file name.
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        int dot = path.lastIndexOf('.');
        String extension = dot > slash && dot < path.length() - 1 ? path.substring(dot).toLowerCase(Locale.ROOT) : "";
        if (extension.isEmpty()) {
            throw new UnsupportedFeatureException("The file has no extension. Allowed are .docx, .odt, .pdf, .html and .xml.");
        }
        return switch (extension) {
            case ".docx" -> DOCX;
            case ".odt" -> ODT;
            case ".pdf" -> PDF;
            case ".html", ".htm" -> HTML;
            case ".xml" -> FLAT_OPC;
            default -> throw new UnsupportedFeatureException("Unknown file extension '" + extension + "'. Allowed are .docx, .odt, .pdf, .html and .xml.");
        };
    }
}
