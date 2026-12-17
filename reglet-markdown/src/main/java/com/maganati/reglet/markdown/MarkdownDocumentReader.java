package com.maganati.reglet.markdown;

import com.maganati.reglet.DocumentFormatReader;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.ReadWarning;
import com.maganati.reglet.html.HtmlDocumentReader;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.ReaderGuard;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Reads Markdown into the content model (ADR-0053): CommonMark 0.31.2 with the GFM tables, strikethrough, task list
 * and autolink extensions. The Markdown is turned into HTML and read by the HTML reader, so both map alike: a thematic
 * break is a page break, a task list item starts with ☐ or ☑, images are read from {@code data:} URIs only (nothing is
 * fetched), raw HTML is read as the HTML reader reads it.
 */
public final class MarkdownDocumentReader implements DocumentFormatReader {
    /** Creates the reader. */
    public MarkdownDocumentReader() {}

    @Override
    public ReadResult read(InputStream input) throws IOException {
        Objects.requireNonNull(input, "input");
        Cancellation.check();
        byte[] bytes = ReaderGuard.readAllBounded(input, "Markdown");
        return ReaderGuard.run("Markdown", () -> {
            List<ReadWarning> warnings = new ArrayList<>();
            String html = toHtml(PlainText.decode(bytes, "Markdown", warnings), true);
            byte[] page = ("<!DOCTYPE html><html><head><meta charset=\"utf-8\"></head><body>" + html + "</body></html>").getBytes(StandardCharsets.UTF_8);
            ReadResult result = new HtmlDocumentReader().read(new ByteArrayInputStream(page));

            // The HTML reader's findings are about the Markdown the user wrote.
            for (ReadWarning warning : result.warnings()) {
                warnings.add(warning.message().startsWith("HTML: ") ? new ReadWarning("Markdown: " + warning.message().substring(6)) : warning);
            }
            return new ReadResult(result.document(), warnings);
        });
    }

    /** Markdown as HTML; not for reading it is as the CommonMark reference renderer writes it, without GFM's extended autolinks (for the spec tests). */
    static String toHtml(String markdown, boolean forReading) {
        if (markdown.length() > ReaderGuard.maxTextLength()) {
            throw new DocumentValidationException("The Markdown document is too long.", "input");
        }
        return MarkdownHtml.render(MarkdownBlockParser.parse(markdown, forReading), forReading);
    }
}
