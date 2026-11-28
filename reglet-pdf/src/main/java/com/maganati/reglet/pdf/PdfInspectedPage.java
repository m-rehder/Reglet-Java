package com.maganati.reglet.pdf;

import java.util.List;

/** A page of a {@link PdfInspection}: its size in points, fonts and images. */
public record PdfInspectedPage(double width, double height, List<PdfInspectedFont> fonts, List<PdfInspectedImage> images) {
    public PdfInspectedPage {
        fonts = List.copyOf(fonts);
        images = List.copyOf(images);
    }
}
