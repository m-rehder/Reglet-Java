package com.maganati.reglet.pdf;

import java.util.List;
import java.util.Objects;

/**
 * A field of an existing PDF form (ADR-0052).
 *
 * @param name the fully qualified name: the partial names from the top joined by periods
 * @param kind the kind
 * @param value the value: the text of a text or choice field, the name of the state of a check box ({@code Off} when
 *     off) or of the chosen radio button; null when the field has none. Several selections of a list box are joined by
 *     commas.
 * @param options the entries of a choice field, the on states of a check box or the buttons of a radio group
 * @param readOnly whether the user may not change the field
 * @param required whether the form requires a value
 * @param multiline whether a text field takes several lines
 * @param maxLength the most characters of a text field; null for no limit
 * @param page the 1-based page of the field's first widget; null when it has none on a page
 */
public record PdfFormField(String name, PdfFormFieldKind kind, String value, List<PdfFormOption> options, boolean readOnly, boolean required,
        boolean multiline, Integer maxLength, Integer page) {
    /** Checks and copies the components. */
    public PdfFormField {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(kind, "kind");
        options = List.copyOf(options);
    }
}
