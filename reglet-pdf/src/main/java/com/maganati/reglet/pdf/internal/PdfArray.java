package com.maganati.reglet.pdf.internal;

import java.util.List;

public final class PdfArray extends PdfValue {
    private final List<PdfValue> items;

    public PdfArray(List<PdfValue> items) {
        this.items = items;
    }

    public List<PdfValue> items() {
        return items;
    }
}
