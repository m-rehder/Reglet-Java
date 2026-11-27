package com.maganati.reglet.docx;

import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import java.io.OutputStream;

/** Placeholder until the template writer is ported. */
final class DocxTemplateWriter {
    private DocxTemplateWriter() {}

    static void build(PortableDocument document, DocumentTemplate template, OutputStream output, DocxWriteOptions options, UnsupportedFeatureHandler handler) {
        throw new UnsupportedOperationException("not ported yet");
    }
}
