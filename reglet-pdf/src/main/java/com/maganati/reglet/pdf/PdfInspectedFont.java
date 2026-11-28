package com.maganati.reglet.pdf;

/** A font of a {@link PdfInspectedPage}. */
public record PdfInspectedFont(String baseName, String subtype, boolean isEmbedded, boolean isSubset) {}
