package com.maganati.reglet.pdf.internal;

public enum PdfTokenKind {
    INTEGER,
    REAL,
    STRING,
    NAME,
    ARRAY_OPEN,
    ARRAY_CLOSE,
    DICTIONARY_OPEN,
    DICTIONARY_CLOSE,
    KEYWORD,
    END_OF_FILE,
}
