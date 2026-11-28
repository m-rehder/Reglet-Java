package com.maganati.reglet.pdf;

final class PdfBoolean extends PdfValue {
    private final boolean value;

    PdfBoolean(boolean value) {
        this.value = value;
    }

    boolean value() {
        return value;
    }
}
