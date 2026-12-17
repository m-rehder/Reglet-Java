package com.maganati.reglet.doc;

import com.maganati.reglet.DocumentFormatReader;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.ReadWarning;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.CompoundFile;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.rtf.RtfDocumentReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Reads Word 97–2003 binary documents ({@code .doc}, MS-DOC) into a {@link com.maganati.reglet.PortableDocument}
 * (ADR-0053 phase 9): text with its character and paragraph formatting, styles and headings, lists, tables with merged
 * and nested cells, pictures, links and other fields with their result, bookmarks, footnotes and endnotes, comments,
 * tracked changes, headers, footers and sections, and the document properties. The file is translated into the RTF Word
 * would write for it and read as RTF. Encrypted documents and Word 6.0/95 files are refused; what the model cannot hold
 * is reported.
 */
public final class DocDocumentReader implements DocumentFormatReader {
    /** Creates the reader. */
    public DocDocumentReader() {}

    @Override
    public ReadResult read(InputStream input) throws IOException {
        Objects.requireNonNull(input, "input");
        Cancellation.check();
        byte[] bytes = ReaderGuard.readAllBounded(input, "DOC");
        return ReaderGuard.run("DOC", () -> {
            if (!CompoundFile.isCompoundFile(bytes)) {
                throw new DocumentValidationException("DOC: the file is not a Word 97–2003 document (no compound file).");
            }
            List<String> warnings = new ArrayList<>();
            byte[] rtf = DocRtf.translate(DocFile.load(bytes), warnings);
            ReadResult read = new RtfDocumentReader().read(new ByteArrayInputStream(rtf));
            for (ReadWarning warning : read.warnings()) {
                String message = warning.message();
                warnings.add(message.startsWith("RTF: ") ? "DOC: " + message.substring(5) : message);
            }
            return new ReadResult(read.document(), warnings.stream().distinct().map(ReadWarning::new).toList());
        });
    }
}
