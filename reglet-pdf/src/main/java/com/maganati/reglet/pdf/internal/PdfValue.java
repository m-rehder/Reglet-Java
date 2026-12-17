package com.maganati.reglet.pdf.internal;

/** Values of the PDF object model (subset): null, booleans, numbers, strings, names, arrays, dictionaries, indirect references and streams. */
public abstract class PdfValue {
    public static final PdfValue NULL = new PdfNull();

    public PdfValue() {}
}
