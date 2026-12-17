package com.maganati.reglet.pdf.internal;

public final class PdfReal extends PdfValue {
    private final double value;

    public PdfReal(double value) {
        this.value = value;
    }

    public double value() {
        return value;
    }
}
