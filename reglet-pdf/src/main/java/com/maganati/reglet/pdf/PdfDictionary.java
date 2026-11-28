package com.maganati.reglet.pdf;

import java.util.Map;

final class PdfDictionary extends PdfValue {
    private final Map<String, PdfValue> entries;

    PdfDictionary(Map<String, PdfValue> entries) {
        this.entries = entries;
    }

    Map<String, PdfValue> entries() {
        return entries;
    }

    PdfValue get(String key) {
        return entries.get(key);
    }
}
