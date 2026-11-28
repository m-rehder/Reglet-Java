package com.maganati.reglet.pdf;

final class PdfString extends PdfValue {
    private final byte[] bytes;

    PdfString(byte[] bytes) {
        this.bytes = bytes;
    }

    byte[] bytes() {
        return bytes;
    }
}
