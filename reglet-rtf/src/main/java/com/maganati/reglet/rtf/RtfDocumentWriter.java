package com.maganati.reglet.rtf;

import com.maganati.reglet.DocumentFormatWriter;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.DocumentLimits;
import com.maganati.reglet.internal.TableScan;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.internal.WriterOutput;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Writes a {@link PortableDocument} as RTF 1.9 (ADR-0053 phase 4): sections with page size, margins, columns,
 * headers and footers; paragraphs and headings with their formatting and named styles; lists through the list table;
 * tables with merged and nested cells; PNG and JPEG pictures; links, bookmarks, fields, footnotes and endnotes,
 * comments and tracked changes. Text outside the ANSI range is escaped as Unicode.
 */
public final class RtfDocumentWriter implements DocumentFormatWriter {
    /** Creates the writer. */
    public RtfDocumentWriter() {}

    @Override
    public WriteResult write(PortableDocument document, OutputStream output) throws IOException {
        return write(document, output, null);
    }

    /** Writes the document as RTF to the stream; null options use {@link RtfWriteOptions#DEFAULT}. */
    public WriteResult write(PortableDocument document, OutputStream output, RtfWriteOptions options) throws IOException {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(output, "output");
        Cancellation.check();
        RtfWriteOptions effective = options != null ? options : RtfWriteOptions.DEFAULT;
        DocumentLimits.enforce(document, effective.limits());
        List<WriteWarning> warnings = new ArrayList<>();
        UnsupportedFeatureHandler handler = new UnsupportedFeatureHandler(effective.unsupportedContent(), warnings);
        return WriterOutput.write(output, stream -> {
            TableScan.reportEmptyTables(document, handler, "RTF");

            // Every character is ASCII: the rest is escaped.
            stream.write(new RtfBuilder(document, effective, handler).build().getBytes(StandardCharsets.US_ASCII));
            return null;
        }, warnings, effective);
    }
}
