package com.maganati.reglet.odt;

import com.maganati.reglet.DocumentFormatWriter;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.internal.AlignmentTabs;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.DocumentLimits;
import com.maganati.reglet.internal.ListIndents;
import com.maganati.reglet.internal.SourcePreservation;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.internal.WriterOutput;
import com.maganati.reglet.internal.ZipReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Writes a {@link PortableDocument} as ODT directly according to ODF 1.3 (ZIP package with ODF XML). Uses only the Java platform. */
public final class OdtDocumentWriter implements DocumentFormatWriter {
    /** Creates the writer. */
    public OdtDocumentWriter() {}

    @Override
    public WriteResult write(PortableDocument document, OutputStream output) throws IOException {
        return write(document, output, null);
    }

    /**
     * Writes the document as ODT to the stream; the stream stays open.
     *
     * @param document the document to write
     * @param output the target stream
     * @param options writer options; null uses {@link OdtWriteOptions#DEFAULT}
     */
    public WriteResult write(PortableDocument document, OutputStream output, OdtWriteOptions options) throws IOException {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(output, "output");
        Cancellation.check();
        OdtWriteOptions effective = options != null ? options : OdtWriteOptions.DEFAULT;
        // Checked before the walks below, which recurse as deep as the document nests.
        DocumentLimits.enforce(document, effective.limits());
        // ODF's paragraph indent replaces the list level's: the list paragraphs' own indents are stated whole.
        PortableDocument expanded = ListIndents.whole(AlignmentTabs.expand(document));

        List<WriteWarning> warnings = new ArrayList<>();
        UnsupportedFeatureHandler handler = new UnsupportedFeatureHandler(effective.unsupportedContent(), warnings);
        return WriterOutput.write(output, stream -> {
            if (effective.signature() != null) {
                // A signature covers the finished package; build it in memory first, then add the signature part (which
                // stays unencrypted even over an encrypted package).
                ByteArrayOutputStream packageBytes = new ByteArrayOutputStream();
                buildPackage(expanded, packageBytes, effective, handler);
                stream.write(OdtSignatureWriter.sign(packageBytes.toByteArray(), effective.signature()));
            } else {
                buildPackage(expanded, stream, effective, handler);
            }
            return null;
        }, warnings, effective);
    }

    @SuppressWarnings("try") // the scope only ends the diagram layout of this write
    private static void buildPackage(PortableDocument document, OutputStream target, OdtWriteOptions effective, UnsupportedFeatureHandler handler)
            throws IOException {
        byte[] source = document.sourcePackage();
        boolean odtSource = source != null && source.length > 0 && isOdtPackage(source);
        if (effective.template() != null) {
            if (effective.encryption() != null) {
                throw new UnsupportedFeatureException("ODT templates and encryption cannot be combined.");
            }
            OdtTemplateWriter.build(document, effective.template(), target, effective, handler);
        } else if (odtSource && SourcePreservation.isPristine(document) && effective.encryption() == null && !effective.autoHyphenation()) {
            // AF11 (open+save): the document is the unmodified instance the reader returned, so the original package is
            // the most faithful output — byte-identical, all modelled and unmodelled content preserved. A source of
            // another format (DOCX→ODT) is ignored.
            target.write(source);
        } else if (odtSource && SourcePreservation.isBodyUnchanged(document) && effective.encryption() == null && !effective.autoHyphenation()) {
            // AF12 (body unchanged): only the metadata changed. Adopt the original package and patch meta.xml, so
            // content.xml, styles and unmodelled parts survive.
            OdtPreservedPackageWriter.build(document, source, target, effective, handler);
        } else {
            if (source != null && source.length > 0 && document.sourceHasUnmodelledContent()) {
                String details = SourcePreservation.unmodelledContentDetails(document);
                handler.report("ODT: the source document contains content the reader does not model" + (details == null ? "." : ": " + details)
                        + " It is not preserved when the document is changed; write the unmodified document to keep it.");
            }

            try (OdtDiagrams.Scope diagrams = OdtDiagrams.use(document)) {
                OdtPackageBuilder.build(document, target, effective, handler);
            }
        }
    }

    private static boolean isOdtPackage(byte[] source) {
        try {
            return new ZipReader(source).entry("content.xml") != null;
        } catch (IOException e) {
            return false;
        }
    }
}
