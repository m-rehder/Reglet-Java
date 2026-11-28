package com.maganati.reglet.pdf;

/**
 * A piece of text (or a pseudo segment for an image, a rule or a path) at its position on the page: baseline origin,
 * size, end x and the font traits.
 */
record PdfTextSegment(double x, double y, double size, String text, boolean bold, boolean italic, boolean unmapped, double endX, int image, boolean rotated,
        boolean rule, boolean path) {
    PdfTextSegment(double x, double y, double size, String text, boolean bold, boolean italic, boolean unmapped, double endX) {
        this(x, y, size, text, bold, italic, unmapped, endX, -1, false, false, false);
    }

    static PdfTextSegment ruleOf(double x, double y, double size, double endX) {
        return new PdfTextSegment(x, y, size, "", false, false, false, endX, -1, false, true, false);
    }

    static PdfTextSegment pathOf(double x, double y, double size, String text, double endX) {
        return new PdfTextSegment(x, y, size, text, false, false, false, endX, -1, false, false, true);
    }

    PdfTextSegment withText(String value) {
        return new PdfTextSegment(x, y, size, value, bold, italic, unmapped, endX, image, rotated, rule, path);
    }
}
