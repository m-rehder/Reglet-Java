package com.maganati.reglet.css;

import com.maganati.reglet.Length;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.util.Objects;

/**
 * Options of {@link HtmlPdfWriter}.
 *
 * @param pageSize the paper when the document has no {@code @page} rule with a {@code size}; A4 by default
 * @param margins the page margins when the document's {@code @page} rule sets none; 10 mm on each side by default, as Chrome prints
 * @param pdf the PDF options: fonts ({@link PdfWriteOptions#fontCollection()}), PDF/A, encryption and the others
 */
public record HtmlPdfOptions(PageSize pageSize, PageMargins margins, PdfWriteOptions pdf) {
    /** The options with their defaults: A4, 10 mm margins, the default PDF options. */
    public static final HtmlPdfOptions DEFAULT = new HtmlPdfOptions(PageSize.A4, new PageMargins(Length.fromMillimeters(10)), PdfWriteOptions.DEFAULT);

    /** Creates the options. */
    public HtmlPdfOptions {
        Objects.requireNonNull(pageSize, "pageSize");
        Objects.requireNonNull(margins, "margins");
        Objects.requireNonNull(pdf, "pdf");
    }

    /** These options with another paper. */
    public HtmlPdfOptions withPageSize(PageSize value) {
        return new HtmlPdfOptions(value, margins, pdf);
    }

    /** These options with other page margins. */
    public HtmlPdfOptions withMargins(PageMargins value) {
        return new HtmlPdfOptions(pageSize, value, pdf);
    }

    /** These options with other PDF options. */
    public HtmlPdfOptions withPdf(PdfWriteOptions value) {
        return new HtmlPdfOptions(pageSize, margins, value);
    }
}
