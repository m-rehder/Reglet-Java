package com.maganati.reglet.rtf;

import com.maganati.reglet.DocumentFormatReader;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.ReaderGuard;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

/**
 * Reads RTF into a {@link com.maganati.reglet.PortableDocument} (ADR-0053 phase 5): paragraphs and headings with their
 * character and paragraph formatting, lists (list table and the older {@code \pn} lists), tables with merged and nested
 * cells, PNG and JPEG pictures, links, bookmarks, fields with their result, footnotes and endnotes, comments, tracked
 * changes, headers and footers, sections and document properties. What the model cannot hold is reported as a warning.
 */
public final class RtfDocumentReader implements DocumentFormatReader {
    /** Creates the reader. */
    public RtfDocumentReader() {}

    @Override
    public ReadResult read(InputStream input) throws IOException {
        Objects.requireNonNull(input, "input");
        Cancellation.check();
        byte[] bytes = ReaderGuard.readAllBounded(input, "RTF");
        return ReaderGuard.run("RTF", () -> RtfReader.read(bytes));
    }
}
