package com.maganati.reglet.pdf;

import java.util.Objects;

/**
 * An entry of a choice field or a state of a check box or radio group: what it shows and what it stores.
 *
 * @param text the text the field shows
 * @param exportValue the value the field stores (the same as the text when the form gives no other)
 */
public record PdfFormOption(String text, String exportValue) {
    /** Checks the components. */
    public PdfFormOption {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(exportValue, "exportValue");
    }
}
