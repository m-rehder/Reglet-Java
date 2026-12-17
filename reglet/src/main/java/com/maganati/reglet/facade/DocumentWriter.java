package com.maganati.reglet.facade;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.DocumentWriteException;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.WriteOptions;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.docx.DocxDocumentWriter;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.html.HtmlDocumentWriter;
import com.maganati.reglet.html.HtmlWriteOptions;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.WriterOutput;
import com.maganati.reglet.markdown.MarkdownDocumentWriter;
import com.maganati.reglet.markdown.MarkdownWriteOptions;
import com.maganati.reglet.markdown.TextDocumentWriter;
import com.maganati.reglet.markdown.TextWriteOptions;
import com.maganati.reglet.rtf.RtfDocumentWriter;
import com.maganati.reglet.rtf.RtfWriteOptions;
import com.maganati.reglet.odt.OdtDocumentWriter;
import com.maganati.reglet.odt.OdtWriteOptions;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import java.util.UUID;

/**
 * Entry point of the library: writes an immutable {@link PortableDocument} to DOCX, ODT, PDF, HTML, Markdown, text or RTF. For a path the
 * format is recognized from the extension, or specified explicitly for a stream. Interrupting the thread cancels the write.
 */
public final class DocumentWriter {
    private DocumentWriter() {}

    /** Writes the document to a file based on the file extension. */
    public static WriteResult write(PortableDocument document, Path path) throws IOException {
        return write(document, path, null);
    }

    /**
     * Writes the document to a file based on the file extension, with options. The file is written next to the target and
     * moved over it at the end, so a failed write keeps an existing file intact.
     */
    public static WriteResult write(PortableDocument document, Path path, WriteOptions<?> options) throws IOException {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(path, "path");
        DocumentFormat format = formatFromPath(path.toString());
        validateOptions(format, options);
        Cancellation.check();
        Path fullPath = path.toAbsolutePath();
        Path temporary = fullPath.resolveSibling("." + fullPath.getFileName() + "." + UUID.randomUUID().toString().replace("-", "").substring(0, 8) + ".tmp");
        OutputStream stream;
        try {
            stream = WriterOutput.create(temporary);
        } catch (IOException | UnsupportedOperationException | SecurityException exception) {
            throw new DocumentWriteException("The file '" + path + "' could not be opened.", exception);
        }
        WriteResult result;
        try (stream) {
            result = dispatch(document, stream, format, options);
        } catch (IOException | RuntimeException | Error exception) {
            tryDelete(temporary);
            throw exception;
        }
        try {
            Files.move(temporary, fullPath, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | SecurityException exception) {
            tryDelete(temporary);
            throw new DocumentWriteException("The file '" + path + "' could not be written.", exception);
        }
        return result;
    }

    /** Writes the document in the specified format to a stream, which is not closed. */
    public static WriteResult write(PortableDocument document, OutputStream output, DocumentFormat format) throws IOException {
        return write(document, output, format, null);
    }

    /** Writes the document in the specified format to a stream, which is not closed. */
    public static WriteResult write(PortableDocument document, OutputStream output, DocumentFormat format, WriteOptions<?> options) throws IOException {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(output, "output");
        Cancellation.check();
        return dispatch(document, output, format, options);
    }

    /**
     * Determines the output format from a file extension (normalized).
     *
     * @throws com.maganati.reglet.UnsupportedFeatureException the extension is missing or not allowed
     */
    public static DocumentFormat formatFromPath(String path) {
        return DocumentFormat.fromPath(path);
    }

    private static void tryDelete(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException | SecurityException exception) {
            // The original exception is more meaningful than a cleanup error.
        }
    }

    private static WriteResult dispatch(PortableDocument document, OutputStream output, DocumentFormat format, WriteOptions<?> options) throws IOException {
        validateOptions(format, options);
        return switch (format) {
            case DOCX -> new DocxDocumentWriter().write(document, output, (DocxWriteOptions) options);
            case ODT -> new OdtDocumentWriter().write(document, output, (OdtWriteOptions) options);
            case PDF -> new PdfDocumentWriter().write(document, output, (PdfWriteOptions) options);
            case FLAT_OPC -> new DocxDocumentWriter().write(document, output, (options != null ? (DocxWriteOptions) options : DocxWriteOptions.DEFAULT).withFlatOpc(true));
            case HTML -> new HtmlDocumentWriter().write(document, output, (HtmlWriteOptions) options);
            case MARKDOWN -> new MarkdownDocumentWriter().write(document, output, (MarkdownWriteOptions) options);
            case TEXT -> new TextDocumentWriter().write(document, output, (TextWriteOptions) options);
            case RTF -> new RtfDocumentWriter().write(document, output, (RtfWriteOptions) options);
            case DOC -> throw readOnly();
        };
    }

    private static void validateOptions(DocumentFormat format, WriteOptions<?> options) {
        if (format == null) {
            throw new IllegalArgumentException("Unknown output format.");
        }
        if (format == DocumentFormat.DOC) {
            throw readOnly();
        }
        boolean mismatch = options != null && switch (format) {
            case DOCX, FLAT_OPC -> !(options instanceof DocxWriteOptions);
            case ODT -> !(options instanceof OdtWriteOptions);
            case PDF -> !(options instanceof PdfWriteOptions);
            case HTML -> !(options instanceof HtmlWriteOptions);
            case MARKDOWN -> !(options instanceof MarkdownWriteOptions);
            case TEXT -> !(options instanceof TextWriteOptions);
            case RTF -> !(options instanceof RtfWriteOptions);
            case DOC -> true;
        };
        if (mismatch) {
            throw new DocumentValidationException("The options do not match the format " + NAMES[format.ordinal()] + ".", "options");
        }
    }

    private static UnsupportedFeatureException readOnly() {
        return new UnsupportedFeatureException("DOC is read only (ADR-0053); write DOCX instead.");
    }

    /** The .NET names of the formats, for messages. */
    static final String[] NAMES = {"Docx", "Odt", "Pdf", "Html", "Markdown", "Text", "FlatOpc", "Rtf", "Doc"};
}
