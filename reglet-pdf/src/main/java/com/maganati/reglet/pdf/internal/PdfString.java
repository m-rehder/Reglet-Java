package com.maganati.reglet.pdf.internal;

public final class PdfString extends PdfValue {
    private final byte[] bytes;

    public PdfString(byte[] bytes) {
        this.bytes = bytes;
    }

    public byte[] bytes() {
        return bytes;
    }
}
