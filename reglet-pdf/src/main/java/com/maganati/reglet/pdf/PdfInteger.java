package com.maganati.reglet.pdf;

final class PdfInteger extends PdfValue {
    private final long value;

    PdfInteger(long value) {
        this.value = value;
    }

    long value() {
        return value;
    }
}
