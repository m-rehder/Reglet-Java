package com.maganati.reglet.pdf;

final class PdfReference extends PdfValue {
    private final int objectNumber;

    PdfReference(int objectNumber) {
        this.objectNumber = objectNumber;
    }

    int objectNumber() {
        return objectNumber;
    }
}
