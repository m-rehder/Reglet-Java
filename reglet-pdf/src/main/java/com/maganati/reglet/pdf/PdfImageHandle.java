package com.maganati.reglet.pdf;

/** A placed image in the PDF (resource name and display size in points). */
record PdfImageHandle(String resourceName, double width, double height) {}
