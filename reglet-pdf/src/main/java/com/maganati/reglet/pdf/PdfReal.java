package com.maganati.reglet.pdf;

final class PdfReal extends PdfValue {
    private final double value;

    PdfReal(double value) {
        this.value = value;
    }

    double value() {
        return value;
    }
}
