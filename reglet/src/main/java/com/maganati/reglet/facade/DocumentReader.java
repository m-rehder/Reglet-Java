package com.maganati.reglet.facade;

import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.doc.DocDocumentReader;
import com.maganati.reglet.docx.DocxDocumentReader;
import com.maganati.reglet.doc.DocDocumentReader;
import com.maganati.reglet.docx.DocxReadOptions;
import com.maganati.reglet.html.HtmlDocumentReader;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.markdown.MarkdownDocumentReader;
import com.maganati.reglet.markdown.TextDocumentReader;
import com.maganati.reglet.rtf.RtfDocumentReader;
import com.maganati.reglet.odt.OdtDocumentReader;
import com.maganati.reglet.odt.OdtReadOptions;
import com.maganati.reglet.pdf.PdfDocumentReader;
import com.maganati.reglet.pdf.PdfReadOptions;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * Entry point of the library: reads a DOCX, ODT, PDF, HTML, Markdown, text, RTF or DOC file into an immutable {@link PortableDocument} content model.
 * The format is recognized from the extension of a path, or specified explicitly for a stream. Layout is not preserved.
 * Interrupting the thread cancels the read.
 */
public final class DocumentReader {
    private DocumentReader() {}

    /** Reads a file into the content model based on the file extension. */
    public static ReadResult read(Path path) throws IOException {
        Objects.requireNonNull(path, "path");
        DocumentFormat format = formatFromPath(path.toString());
        Cancellation.check();
        try (InputStream stream = ReaderGuard.open(path)) {
            return dispatch(stream, format);
        }
    }

    /** Reads a stream in the specified format into the content model; the stream is not closed. */
    public static ReadResult read(InputStream input, DocumentFormat format) throws IOException {
        Objects.requireNonNull(input, "input");
        Cancellation.check();
        return dispatch(input, format);
    }

    /**
     * Reads a stream in the specified format, opening an encrypted DOCX, ODT or PDF with {@code password}. An unencrypted
     * document ignores the password.
     *
     * @throws com.maganati.reglet.DocumentValidationException the password is wrong or the file is damaged
     */
    public static ReadResult read(InputStream input, DocumentFormat format, String password) throws IOException {
        Objects.requireNonNull(input, "input");
        Cancellation.check();
        return switch (Objects.requireNonNull(format, "format")) {
            case DOCX, FLAT_OPC -> new DocxDocumentReader().read(input, DocxReadOptions.DEFAULT.withPassword(password));
            case ODT -> new OdtDocumentReader().read(input, OdtReadOptions.DEFAULT.withPassword(password));
            case PDF -> new PdfDocumentReader().read(input, PdfReadOptions.DEFAULT.withPassword(password));
            case HTML, MARKDOWN, TEXT, RTF, DOC -> dispatch(input, format);
        };
    }

    /**
     * Determines the source format from a file extension (normalized).
     *
     * @throws com.maganati.reglet.UnsupportedFeatureException the extension is missing or not allowed
     */
    public static DocumentFormat formatFromPath(String path) {
        return DocumentFormat.fromPath(path);
    }

    /** Extracts the text of each page of a PDF, in document order. Layout is not reconstructed. */
    public static List<String> readPdfPages(InputStream input) throws IOException {
        return new PdfDocumentReader().readPageTexts(input);
    }

    /** Extracts the text of each page of a PDF and opens an encrypted file with {@code password}. */
    public static List<String> readPdfPages(InputStream input, String password) throws IOException {
        return new PdfDocumentReader().readPageTexts(input, PdfReadOptions.DEFAULT.withPassword(password));
    }

    private static ReadResult dispatch(InputStream input, DocumentFormat format) throws IOException {
        return switch (Objects.requireNonNull(format, "format")) {
            case DOCX, FLAT_OPC -> new DocxDocumentReader().read(input);
            case ODT -> new OdtDocumentReader().read(input);
            case PDF -> new PdfDocumentReader().read(input);
            case HTML -> new HtmlDocumentReader().read(input);
            case MARKDOWN -> new MarkdownDocumentReader().read(input);
            case TEXT -> new TextDocumentReader().read(input);
            case RTF -> new RtfDocumentReader().read(input);
            case DOC -> new DocDocumentReader().read(input);
        };
    }
}
