package com.maganati.reglet.pdf;

/** A stream: dictionary plus raw (still encoded) bytes. */
final class PdfStreamValue extends PdfValue {
    private final PdfDictionary dictionary;
    private final byte[] raw;

    PdfStreamValue(PdfDictionary dictionary, byte[] raw) {
        this.dictionary = dictionary;
        this.raw = raw;
    }

    PdfDictionary dictionary() {
        return dictionary;
    }

    byte[] raw() {
        return raw;
    }
}
