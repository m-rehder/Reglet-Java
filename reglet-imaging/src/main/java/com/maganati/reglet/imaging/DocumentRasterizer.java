package com.maganati.reglet.imaging;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Objects;

/**
 * Draws the pages of a document (read from DOCX, ODT, HTML, RTF, Markdown or built in code) as PNG images, laid out as
 * {@link PdfDocumentWriter} lays them out and drawn by {@link PdfRasterizer}. The password of the raster options is not
 * used; encryption and a signature of the write options are ignored.
 */
public final class DocumentRasterizer {
    private DocumentRasterizer() {}

    private record Written(byte[] pdf, List<WriteWarning> warnings) {}

    /** Draws every page. */
    public static DocumentPageImages renderPages(PortableDocument document) throws IOException {
        return renderPages(document, null, null);
    }

    /** Draws every page with the given resolution, fonts and layout options (null for the defaults). */
    public static DocumentPageImages renderPages(PortableDocument document, PdfRasterOptions options, PdfWriteOptions writeOptions) throws IOException {
        var written = writePdf(document, options, writeOptions);
        return new DocumentPageImages(PdfRasterizer.renderPages(new ByteArrayInputStream(written.pdf), rasterOptions(options)), written.warnings);
    }

    /** Draws one page, counted from 1; the whole document is laid out to find it. */
    public static DocumentPageImages renderPage(PortableDocument document, int pageNumber) throws IOException {
        return renderPage(document, pageNumber, null, null);
    }

    /** Draws one page, counted from 1, with the given resolution, fonts and layout options (null for the defaults). */
    public static DocumentPageImages renderPage(PortableDocument document, int pageNumber, PdfRasterOptions options, PdfWriteOptions writeOptions) throws IOException {
        if (pageNumber < 1) {
            throw new IllegalArgumentException("pageNumber must be at least 1.");
        }

        var written = writePdf(document, options, writeOptions);
        return new DocumentPageImages(List.of(PdfRasterizer.renderPage(new ByteArrayInputStream(written.pdf), pageNumber, rasterOptions(options))), written.warnings);
    }

    private static Written writePdf(PortableDocument document, PdfRasterOptions options, PdfWriteOptions writeOptions) throws IOException {
        Objects.requireNonNull(document, "document");
        // Checked before the layout, which can take long.
        PdfRasterizer.checkResolution(options != null ? options : PdfRasterOptions.DEFAULT);

        // The images are drawn from the written PDF, which needs no password or signature for that.
        var layout = (writeOptions != null ? writeOptions : PdfWriteOptions.DEFAULT).withEncryption(null).withSignature(null);
        var pdf = new ByteArrayOutputStream();
        var result = new PdfDocumentWriter().write(document, pdf, layout);
        if (pdf.size() > ReaderGuard.MAX_INPUT_BYTES) {
            // Said here: the rasterizer's own message would speak of a PDF file the caller never gave.
            throw new DocumentValidationException("The document laid out as PDF is larger than 512 MB, more than the rasterizer reads.");
        }

        return new Written(pdf.toByteArray(), result.warnings());
    }

    private static PdfRasterOptions rasterOptions(PdfRasterOptions options) {
        return (options != null ? options : PdfRasterOptions.DEFAULT).withPassword(null);
    }
}
