package com.maganati.reglet.pdf;

final class PdfName extends PdfValue {
    private final String name;

    PdfName(String name) {
        this.name = name;
    }

    String name() {
        return name;
    }
}
