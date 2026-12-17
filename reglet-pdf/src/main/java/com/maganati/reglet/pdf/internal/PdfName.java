package com.maganati.reglet.pdf.internal;

public final class PdfName extends PdfValue {
    private final String name;

    public PdfName(String name) {
        this.name = name;
    }

    public String name() {
        return name;
    }
}
