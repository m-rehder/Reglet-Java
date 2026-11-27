package io.github.mrehder.reglet;

import java.io.IOException;
import java.io.OutputStream;

/**
 * Contract for a format writer (C# {@code IDocumentWriter}). The writer reads the immutable model and
 * writes it into the specified stream, which is not closed. Writing is synchronous, as in the C#
 * original; interrupting the thread cancels it.
 */
public interface DocumentFormatWriter {
    /** Writes the document to the stream and returns collected warnings. */
    WriteResult write(PortableDocument document, OutputStream output) throws IOException;
}
