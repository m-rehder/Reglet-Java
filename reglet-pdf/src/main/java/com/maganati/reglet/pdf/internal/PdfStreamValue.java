package com.maganati.reglet.pdf.internal;

/** A stream: dictionary plus raw (still encoded) bytes. */
public final class PdfStreamValue extends PdfValue {
    private final PdfDictionary dictionary;
    private final byte[] raw;

    public PdfStreamValue(PdfDictionary dictionary, byte[] raw) {
        this.dictionary = dictionary;
        this.raw = raw;
    }

    public PdfDictionary dictionary() {
        return dictionary;
    }

    public byte[] raw() {
        return raw;
    }
}
