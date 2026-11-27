package io.github.mrehder.reglet;

import java.io.IOException;
import java.io.InputStream;

/**
 * Contract for a format reader (C# {@code IDocumentReader}). The reader reads a file (stream) into a
 * {@link PortableDocument} content model. Layout is not preserved; the reader represents only a
 * documented subset. The passed stream is not closed. Interrupting the thread cancels the read.
 */
public interface DocumentFormatReader {
    /** Reads a document from the stream into the content model. */
    ReadResult read(InputStream input) throws IOException;
}
