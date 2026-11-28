package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentFormatWriter;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.docx.DocxDocumentWriter;
import com.maganati.reglet.odt.OdtDocumentWriter;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The two cross-format checks of PdfWriterChecks; the rest is reglet-pdf PdfWriterCompatTest. */
class PdfWriterFormatsTest {
    private static final List<DocumentFormatWriter> WRITERS = List.of(new PdfDocumentWriter(), new OdtDocumentWriter(), new DocxDocumentWriter());

    private static byte[] write(DocumentFormatWriter writer, PortableDocument document) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        writer.write(document, buffer);
        return buffer.toByteArray();
    }

    @Test
    void keepsCallerStreamOpen() throws IOException {
        PortableDocument document = PortableDocument.create().paragraph("x").build();
        for (DocumentFormatWriter writer : WRITERS) {
            boolean[] closed = {false};
            ByteArrayOutputStream stream = new ByteArrayOutputStream() {
                @Override
                public void close() throws IOException {
                    closed[0] = true;
                    super.close();
                }
            };
            writer.write(document, stream);
            assertFalse(closed[0], writer.getClass().getSimpleName() + ": the foreign stream remains open.");
            assertTrue(stream.size() > 0, writer.getClass().getSimpleName() + ": bytes were written.");
        }
    }

    @Test
    void producesDeterministicBytes() throws IOException {
        PortableDocument document = PortableDocument.create().metadata("Deterministic", "Author").heading("Title", 1).paragraph("One paragraph").bulletList("a", "b").build();
        for (DocumentFormatWriter writer : WRITERS) {
            assertArrayEquals(write(writer, document), write(writer, document), writer.getClass().getSimpleName() + ": identical input produces identical bytes.");
        }
    }
}
