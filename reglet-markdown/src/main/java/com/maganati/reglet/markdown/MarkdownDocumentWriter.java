package com.maganati.reglet.markdown;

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
 * Writes a {@link PortableDocument} as Markdown (CommonMark with GFM tables and strikethrough, ADR-0053):
 * headings, paragraphs with bold, italic, strikethrough, code and links, lists, tables, code blocks (paragraphs set in a
 * monospaced font), images as {@code data:} URIs, footnotes in GFM syntax and page breaks as thematic breaks.
 */
public final class MarkdownDocumentWriter implements DocumentFormatWriter {
    /** Creates the writer. */
    public MarkdownDocumentWriter() {}

    @Override
    public WriteResult write(PortableDocument document, OutputStream output) throws IOException {
        return write(document, output, null);
    }

    /** Writes the document as UTF-8 Markdown to the stream; null options use {@link MarkdownWriteOptions#DEFAULT}. */
    public WriteResult write(PortableDocument document, OutputStream output, MarkdownWriteOptions options) throws IOException {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(output, "output");
        Cancellation.check();
        MarkdownWriteOptions effective = options != null ? options : MarkdownWriteOptions.DEFAULT;
        DocumentLimits.enforce(document, effective.limits());
        List<WriteWarning> warnings = new ArrayList<>();
        UnsupportedFeatureHandler handler = new UnsupportedFeatureHandler(effective.unsupportedContent(), warnings);
        return WriterOutput.write(output, stream -> {
            TableScan.reportEmptyTables(document, handler, "Markdown");
            stream.write(new MarkdownBuilder(document, effective, handler).build().getBytes(StandardCharsets.UTF_8));
            return null;
        }, warnings, effective);
    }
}
