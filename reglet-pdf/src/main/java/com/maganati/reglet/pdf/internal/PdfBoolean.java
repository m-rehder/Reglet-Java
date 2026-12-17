package com.maganati.reglet.pdf.internal;

public final class PdfBoolean extends PdfValue {
    private final boolean value;

    public PdfBoolean(boolean value) {
        this.value = value;
    }

    public boolean value() {
        return value;
    }
}
