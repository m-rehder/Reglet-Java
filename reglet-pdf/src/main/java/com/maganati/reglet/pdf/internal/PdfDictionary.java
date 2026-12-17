package com.maganati.reglet.pdf.internal;

import java.util.Map;

public final class PdfDictionary extends PdfValue {
    private final Map<String, PdfValue> entries;

    public PdfDictionary(Map<String, PdfValue> entries) {
        this.entries = entries;
    }

    public Map<String, PdfValue> entries() {
        return entries;
    }

    public PdfValue get(String key) {
        return entries.get(key);
    }
}
