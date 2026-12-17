package com.maganati.reglet.pdf.internal;

public final class PdfInteger extends PdfValue {
    private final long value;

    public PdfInteger(long value) {
        this.value = value;
    }

    public long value() {
        return value;
    }
}
