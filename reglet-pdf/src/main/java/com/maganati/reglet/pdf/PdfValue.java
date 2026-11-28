package com.maganati.reglet.pdf;

/** Values of the PDF object model (subset): null, booleans, numbers, strings, names, arrays, dictionaries, indirect references and streams. */
abstract class PdfValue {
    static final PdfValue NULL = new PdfNull();

    PdfValue() {}
}
