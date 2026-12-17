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
    /** Markdown, CommonMark with GitHub tables ({@code .md}, {@code .markdown}; ADR-0053). */
    MARKDOWN,
    /** Plain text ({@code .txt}; ADR-0053). */
    TEXT,
    /** Flat OPC: a DOCX package as one XML file, Word's "Word XML Document" ({@code .xml}, ADR-0053). */
    FLAT_OPC,
    /** Rich Text Format ({@code .rtf}; ADR-0053). */
    RTF,
    /** Word 97–2003 ({@code .doc}); read only (ADR-0053). */
    DOC;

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
            throw new UnsupportedFeatureException("The file has no extension. Allowed are .docx, .odt, .pdf, .html, .md, .txt, .xml, .rtf and .doc (read only).");
        }
        return switch (extension) {
            case ".docx" -> DOCX;
            case ".odt" -> ODT;
            case ".pdf" -> PDF;
            case ".html", ".htm" -> HTML;
            case ".md", ".markdown" -> MARKDOWN;
            case ".txt" -> TEXT;
            case ".rtf" -> RTF;
            case ".doc" -> DOC;
            case ".xml" -> FLAT_OPC;
            default -> throw new UnsupportedFeatureException("Unknown file extension '" + extension + "'. Allowed are .docx, .odt, .pdf, .html, .md, .txt, .xml, .rtf and .doc (read only).");
        };
    }
}
