package com.maganati.reglet.pdf;

import java.time.Duration;
import com.maganati.reglet.DocumentFormatWriter;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.WriteMetrics;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.internal.AlignmentTabs;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.SourcePreservation;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.internal.WriterOutput;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Writes a document as PDF 1.7 (tagged, optionally PDF/A, encrypted or signed). */
public final class PdfDocumentWriter implements DocumentFormatWriter {
    /** Creates the writer. */
    public PdfDocumentWriter() {}

    @Override
    public WriteResult write(PortableDocument document, OutputStream output) throws IOException {
        return write(document, output, null);
    }

    /** Writes the document with the given options (null for the defaults). */
    public WriteResult write(PortableDocument document, OutputStream output, PdfWriteOptions options) throws IOException {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(output, "output");
        Cancellation.check();
        PortableDocument expanded = AlignmentTabs.expand(document);
        PdfWriteOptions effective = options != null ? options : PdfWriteOptions.DEFAULT;
        PortableDocument revised = PdfRevisions.apply(expanded, effective.revisions(), effective.limits());
        List<WriteWarning> warnings = new ArrayList<>();
        UnsupportedFeatureHandler handler = new UnsupportedFeatureHandler(effective.unsupportedContent(), warnings);
        if (revised.sourcePackage() != null && revised.sourcePackage().length > 0 && revised.sourceHasUnmodelledContent()) {
            String details = SourcePreservation.unmodelledContentDetails(revised);
            handler.report("PDF: the source document contains content that is not represented in the model" + (details == null ? "." : ": " + details)
                    + " It is not written to the PDF.");
        }
        try {
            if (effective.signature() != null) {
                // BJ02: the signature covers the written bytes, so the document is built in memory, signed and transferred.
                long started = System.nanoTime();
                SeekableBuffer buffer = new SeekableBuffer();
                int pages = PdfDocumentBuilder.build(revised, buffer, effective, handler);
                buffer.writeTo(output);
                output.flush();
                WriteResult result = new WriteResult(warnings);
                return effective.collectMetrics() ? result.withMetrics(new WriteMetrics().withDuration(Duration.ofNanos(System.nanoTime() - started)).withPages(pages).withBytes((long) buffer.size())) : result;
            }
            return WriterOutput.write(output, stream -> {
                BufferedOutputStream buffered = new BufferedOutputStream(stream, 65536);
                int pages = PdfDocumentBuilder.build(revised, buffered, effective, handler);
                buffered.flush();
                return pages;
            }, warnings, effective);
        } catch (UncheckedIOException exception) {
            throw exception.getCause();
        }
    }

    /** Writes the pages as paged HTML (ADR-0039). */
    public WriteResult writeHtml(PortableDocument document, OutputStream output, PdfWriteOptions options, PdfHtmlOptions html) throws IOException {
        return PdfHtmlWriter.write(document, output, options, html != null ? html : PdfHtmlOptions.DEFAULT);
    }
}
