package com.maganati.reglet.pdf;

import java.util.List;

final class PdfArray extends PdfValue {
    private final List<PdfValue> items;

    PdfArray(List<PdfValue> items) {
        this.items = items;
    }

    List<PdfValue> items() {
        return items;
    }
}
