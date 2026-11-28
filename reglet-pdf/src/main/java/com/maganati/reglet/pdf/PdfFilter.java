package com.maganati.reglet.pdf;

/** A filter to apply to a stream, with optional /DecodeParms. */
record PdfFilter(String name, PdfDictionary params) {}
