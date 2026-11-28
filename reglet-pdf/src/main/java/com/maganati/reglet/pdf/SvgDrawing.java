package com.maganati.reglet.pdf;

/** A converted SVG: display size, user space size and the PDF operators (y pointing down in user space). */
record SvgDrawing(double width, double height, double userWidth, double userHeight, String content, boolean usesPatterns) {
    SvgDrawing(double width, double height, double userWidth, double userHeight, String content) {
        this(width, height, userWidth, userHeight, content, false);
    }
}
