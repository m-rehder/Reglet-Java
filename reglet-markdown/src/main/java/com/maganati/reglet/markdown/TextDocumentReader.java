package com.maganati.reglet.markdown;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentFormatReader;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.ReadWarning;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.ReaderGuard;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Reads plain text into the content model (ADR-0053): each line is a paragraph (an empty line an empty paragraph), a
 * form feed a page break. The character set comes from a byte order mark, else UTF-8, else Windows-1252.
 */
public final class TextDocumentReader implements DocumentFormatReader {
    /** Creates the reader. */
    public TextDocumentReader() {}

    @Override
    public ReadResult read(InputStream input) throws IOException {
        Objects.requireNonNull(input, "input");
        Cancellation.check();
        byte[] bytes = ReaderGuard.readAllBounded(input, "Text");
        List<ReadWarning> warnings = new ArrayList<>();
        String text = PlainText.decode(bytes, "Text", warnings);
        if (text.length() > ReaderGuard.maxTextLength()) {
            throw new DocumentValidationException("The text is too long.", "input");
        }

        // Line by line without splitting the whole text first (a file of line breaks would need many times its size).
        List<Block> blocks = new ArrayList<>();
        int start = 0;
        int lineNumber = 0;
        while (start < text.length()) {
            if ((++lineNumber & 1023) == 0) {
                Cancellation.check();
            }
            int end = start;
            while (end < text.length() && text.charAt(end) != '\r' && text.charAt(end) != '\n') {
                end++;
            }
            String[] pages = text.substring(start, end).split("\f", -1);
            start = end + (text.startsWith("\r\n", end) ? 2 : 1);
            for (int page = 0; page < pages.length; page++) {
                if (page > 0) {
                    blocks.add(new PageBreak());
                }
                // A form feed on a line of its own is only the page break, not an empty paragraph around it.
                if (!pages[page].isEmpty() || pages.length == 1) {
                    blocks.add(new Paragraph(new TextRun(pages[page])));
                }
            }
            if (blocks.size() > ResourceLimits.DEFAULT.maxBlocks()) {
                throw new DocumentValidationException("The text has too many lines.", "input");
            }
        }
        if (blocks.isEmpty()) {
            blocks.add(new Paragraph(new TextRun("")));
        }
        return new ReadResult(new PortableDocument(new DocumentMetadata(), new Section(blocks)), warnings);
    }
}
