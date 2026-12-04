package com.maganati.reglet.pdf;

import com.maganati.reglet.ReadWarning;
import java.util.List;

/**
 * The fields of an existing PDF form and what the reader noticed (an XFA form, scripts).
 *
 * @param fields the terminal fields in the order of the field tree
 * @param warnings what a program filling the form should know
 */
public record PdfFormReadResult(List<PdfFormField> fields, List<ReadWarning> warnings) {
    /** Copies the lists. */
    public PdfFormReadResult {
        fields = List.copyOf(fields);
        warnings = List.copyOf(warnings);
    }
}
