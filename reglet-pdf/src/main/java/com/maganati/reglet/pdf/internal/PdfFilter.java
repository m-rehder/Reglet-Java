package com.maganati.reglet.pdf.internal;

/** A filter to apply to a stream, with optional /DecodeParms. */
public record PdfFilter(String name, PdfDictionary params) {}
