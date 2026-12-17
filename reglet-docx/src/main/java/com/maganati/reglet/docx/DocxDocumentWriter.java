package com.maganati.reglet.docx;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.DocumentFormatWriter;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.SourcePreservation;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.internal.WriterOutput;
import com.maganati.reglet.internal.ZipReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Writes a {@link PortableDocument} as DOCX directly according to ECMA-376 (OPC package with WordprocessingML). Uses
 * only the Java platform.
 */
public final class DocxDocumentWriter implements DocumentFormatWriter {
    /** Creates the writer. */
    public DocxDocumentWriter() {}

    @Override
    public WriteResult write(PortableDocument document, OutputStream output) throws IOException {
        return write(document, output, null);
    }

    /**
     * Writes the document as DOCX to the stream; the stream stays open.
     *
     * @param document the document to write
     * @param output the target stream
     * @param options writer options; null uses {@link DocxWriteOptions#DEFAULT}
     */
    public WriteResult write(PortableDocument document, OutputStream output, DocxWriteOptions options) throws IOException {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(output, "output");
        Cancellation.check();

        DocxWriteOptions effective = options != null ? options : DocxWriteOptions.DEFAULT;
        List<WriteWarning> warnings = new ArrayList<>();
        UnsupportedFeatureHandler handler = new UnsupportedFeatureHandler(effective.unsupportedContent(), warnings);

        // Flat OPC holds the parts as XML that a reader serializes again: neither encryption nor a signature over the part
        // bytes survives that.
        if (effective.flatOpc() && (effective.encryption() != null || effective.signature() != null)) {
            throw new DocumentValidationException("A Flat OPC file cannot be encrypted or signed; write a DOCX package for that.", "options");
        }

        // OF-E01/OF-E02: a signature and an encrypted container both need the whole package in memory, so it is built
        // there first (the signature is added before the encryption). So does Flat OPC.
        if (effective.encryption() != null || effective.signature() != null || effective.flatOpc()) {
            return WriterOutput.write(output, stream -> {
                ByteArrayOutputStream plaintext = new ByteArrayOutputStream();
                writePackage(document, plaintext, effective, handler);
                byte[] content = plaintext.toByteArray();
                if (effective.signature() != null) {
                    content = DocxSignatureWriter.sign(content, effective.signature());
                }

                if (effective.encryption() != null) {
                    DocxAgileEncryption.encrypt(content, effective.encryption(), stream);
                } else if (effective.flatOpc()) {
                    stream.write(DocxFlatOpc.fromPackage(content));
                } else {
                    stream.write(content);
                }
                return null;
            }, warnings, effective);
        }

        return WriterOutput.write(output, stream -> {
            writePackage(document, stream, effective, handler);
            return null;
        }, warnings, effective);
    }

    /** Writes the unencrypted package (the body of the writer, OF-E01 splits it out). */
    private static void writePackage(PortableDocument document, OutputStream stream, DocxWriteOptions effective, UnsupportedFeatureHandler handler)
            throws IOException {
        // Only a DOCX source may be reused; a document read from another format must be regenerated.
        byte[] bytes = document.sourcePackage();
        byte[] source = bytes != null && bytes.length > 0 && isDocxPackage(bytes) ? bytes : null;

        if (effective.template() == null && source != null && SourcePreservation.isPristine(document)
                && sameMacroProject(source, document) && !requiresSettingsPatch(effective)) {
            // AF07 (open+save): the unmodified instance the reader returned; the original package is the most faithful
            // output — byte-identical, all modelled and unmodelled content preserved.
            stream.write(source);
        } else if (effective.template() == null && source != null && preservesBody(document, effective, source)
                && (document.metadata().macroProject() == null || hasPart(source, DocxConstants.VBA_PROJECT_PART))) {
            // AF07 (body unchanged): only metadata/settings changed. Adopt the original package and patch those parts.
            DocxPreservedPackageWriter.build(document, source, stream, effective, handler);
        } else {
            // AF09: the body is regenerated from the model. Content the reader could not model is then lost, which
            // must not happen silently.
            if (source != null && document.sourceHasUnmodelledContent()) {
                String details = SourcePreservation.unmodelledContentDetails(document);
                handler.report("DOCX: the source document contains content the reader does not model"
                        + (details == null ? " (for example comments, text boxes, tracked changes or embedded objects)." : ": " + details)
                        + " It is not preserved when the document is changed; write the unmodified document to keep it.");
            }

            if (effective.template() != null) {
                DocxTemplateWriter.build(document, effective.template(), stream, effective, handler);
            } else {
                DocxPackageBuilder.build(document, stream, effective, handler);
            }
        }
    }

    /**
     * Whether only parts this writer patches changed. Settings options need a settings part to patch; without one the
     * package is rebuilt so the option is not lost silently.
     */
    private static boolean preservesBody(PortableDocument document, DocxWriteOptions options, byte[] source) {
        return SourcePreservation.isBodyUnchanged(document)
                && (!requiresSettingsPatch(options) || hasPart(source, DocxConstants.SETTINGS_PART));
    }

    /** Whether the model carries the same VBA project as the source (both none counts), ADR-0028. */
    private static boolean sameMacroProject(byte[] source, PortableDocument document) {
        try {
            ZipReader archive = new ZipReader(source);
            ZipReader.Entry entry = archive.entry(DocxConstants.VBA_PROJECT_PART);
            if (entry == null || document.metadata().macroProject() == null) {
                return entry == null && document.metadata().macroProject() == null;
            }

            try (InputStream content = ReaderGuard.openBounded(entry)) {
                return Arrays.equals(content.readAllBytes(), document.metadata().macroProject().data());
            }
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean requiresSettingsPatch(DocxWriteOptions options) {
        return options.protection() != DocxProtection.NONE || options.autoHyphenation();
    }

    private static boolean isDocxPackage(byte[] source) {
        return hasPart(source, DocxConstants.DOCUMENT_PART);
    }

    private static boolean hasPart(byte[] source, String partName) {
        try {
            return new ZipReader(source).entry(partName) != null;
        } catch (IOException e) {
            return false;
        }
    }
}
