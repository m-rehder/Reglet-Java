package com.maganati.reglet.pdf;

import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.UnsupportedContentBehavior;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Writes a document as paged HTML (ADR-0039): it is laid out as PDF and every page is drawn as SVG. */
final class PdfHtmlWriter {
    private PdfHtmlWriter() {}

    static WriteResult write(PortableDocument document, OutputStream output, PdfWriteOptions pdfOptions, PdfHtmlOptions settings) throws IOException {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(output, "output");
        Objects.requireNonNull(settings, "settings");
        // Encryption and a signature protect the file, not the layout; the preview needs neither.
        PdfWriteOptions pdf = (pdfOptions != null ? pdfOptions : PdfWriteOptions.DEFAULT).withEncryption(null).withSignature(null);
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().write(document, buffer, pdf);
        List<WriteWarning> warnings = new ArrayList<>(result.warnings());
        FontCollection fonts = PdfDocumentBuilder.resolveFonts(pdf, new UnsupportedFeatureHandler(UnsupportedContentBehavior.WARN, new ArrayList<>()));
        String html = PdfHtmlPages.pagesToHtml(buffer.toByteArray(), document.metadata(), fonts, settings, new UnsupportedFeatureHandler(pdf.unsupportedContent(), warnings));
        output.write(html.getBytes(StandardCharsets.UTF_8));
        Map<String, WriteWarning> distinct = new LinkedHashMap<>();
        for (WriteWarning warning : warnings) {
            distinct.putIfAbsent(warning.message(), warning);
        }
        return new WriteResult(distinct.values());
    }
}
