package com.maganati.reglet.pdf.internal;

public final class PdfReference extends PdfValue {
    private final int objectNumber;

    public PdfReference(int objectNumber) {
        this.objectNumber = objectNumber;
    }

    public int objectNumber() {
        return objectNumber;
    }
}
