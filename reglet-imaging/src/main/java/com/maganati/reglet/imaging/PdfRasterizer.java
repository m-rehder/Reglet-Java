package com.maganati.reglet.imaging;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ReadWarning;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfPages;
import com.maganati.reglet.pdf.internal.PdfReference;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Draws PDF pages as PNG images with Reglet's own renderer: filled and stroked paths with anti-aliasing, the non-zero and
 * even-odd rules, line widths, caps, joins and dashes, clipping, form XObjects, annotation appearances, grey, RGB and CMYK
 * colours and constant opacity; text in embedded TrueType, CFF, Type 1 and Type 3 fonts, and in installed fonts for those
 * that are not embedded; images (JPEG, JPEG 2000, JBIG2 and fax images decoded) with their masks; shadings and tiling
 * patterns; spot colours through their tint transforms; blend modes, soft masks and transparency groups.
 *
 * <p>Interrupting the thread stops a long page. Damaged files are reported as {@link DocumentValidationException}, an image
 * past {@link com.maganati.reglet.ResourceLimits#maxImagePixels()} as {@link com.maganati.reglet.ImageException}.
 */
public final class PdfRasterizer {
    private PdfRasterizer() {}

    private record Loaded(PdfFile file, List<PdfPages.PageRef> pages) {}

    /** Counts the pages of a PDF. */
    public static int countPages(InputStream pdf) throws IOException {
        return countPages(pdf, null);
    }

    /** Counts the pages of a PDF; of the options (null for the defaults) only the password counts. */
    public static int countPages(InputStream pdf, PdfRasterOptions options) throws IOException {
        return load(pdf, options).pages.size();
    }

    /** Draws one page, counted from 1. */
    public static PdfPageImage renderPage(InputStream pdf, int pageNumber) throws IOException {
        return renderPage(pdf, pageNumber, null);
    }

    /** Draws one page, counted from 1, with the given options (null for the defaults). */
    public static PdfPageImage renderPage(InputStream pdf, int pageNumber, PdfRasterOptions options) throws IOException {
        var effective = options != null ? options : PdfRasterOptions.DEFAULT;
        checkResolution(effective);
        var loaded = load(pdf, effective);
        if (loaded.pages.isEmpty()) {
            throw new DocumentValidationException("PDF: the file has no pages.");
        }

        // Checked outside the guard, which takes argument errors for damage.
        if (pageNumber < 1 || pageNumber > loaded.pages.size()) {
            throw new IllegalArgumentException("pageNumber must be between 1 and " + loaded.pages.size() + ".");
        }

        return ReaderGuard.run("PDF", () -> render(loaded.file, loaded.pages.get(pageNumber - 1), effective));
    }

    /** Draws every page. */
    public static List<PdfPageImage> renderPages(InputStream pdf) throws IOException {
        return renderPages(pdf, null);
    }

    /** Draws every page with the given options (null for the defaults). */
    public static List<PdfPageImage> renderPages(InputStream pdf, PdfRasterOptions options) throws IOException {
        var effective = options != null ? options : PdfRasterOptions.DEFAULT;
        checkResolution(effective);
        var loaded = load(pdf, effective);
        return ReaderGuard.run("PDF", () -> loaded.pages.stream().map(page -> render(loaded.file, page, effective)).toList());
    }

    static void checkResolution(PdfRasterOptions options) {
        if (!(options.resolution() >= 1 && options.resolution() <= 2400)) {
            throw new IllegalArgumentException("The resolution must be between 1 and 2,400 pixels an inch.");
        }
    }

    private static Loaded load(InputStream pdf, PdfRasterOptions options) throws IOException {
        Objects.requireNonNull(pdf, "pdf");
        return ReaderGuard.run("PDF", () -> {
            var file = PdfFile.load(ReaderGuard.readAllBounded(pdf, "PDF"), options == null ? null : options.password());
            return new Loaded(file, PdfPages.collectPages(file));
        });
    }

    private static PdfPageImage render(PdfFile file, PdfPages.PageRef entry, PdfRasterOptions options) {
        Cancellation.check();
        var page = file.dictionary(new PdfReference(entry.page()));
        if (page == null) {
            throw new DocumentValidationException("PDF: a page object is missing.");
        }

        var warnings = new ArrayList<ReadWarning>();
        Consumer<String> warn = message -> {
            var warning = new ReadWarning(message);
            if (!warnings.contains(warning)) {
                warnings.add(warning);
            }
        };
        var frame = PageFrame.of(file, page, entry.inherited(), options.resolution() / 72, warn);
        var painter = new PdfPagePainter(file, frame.width(), frame.height(), SystemFonts.or(options.fontCollection()), warn, null);
        painter.run(PdfPages.readContents(file, page), file.dictionary(PageFrame.entry(page, entry.inherited(), "Resources")), frame.device());
        painter.drawAnnotations(page, frame.device());
        return new PdfPageImage(painter.toPng(), frame.width(), frame.height(), List.copyOf(warnings));
    }
}
