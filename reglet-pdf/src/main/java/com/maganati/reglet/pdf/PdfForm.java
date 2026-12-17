package com.maganati.reglet.pdf;

import com.maganati.reglet.ReadWarning;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.pdf.internal.PdfFile;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Reads, fills and flattens the AcroForm fields of an existing PDF (ADR-0052). Filling and flattening append an
 * incremental update, so the original bytes, and a signature over them, stay as they are.
 */
public final class PdfForm {
    private PdfForm() {}

    /** Lists the fields of the form; see {@link #read(InputStream, PdfReadOptions)}. */
    public static PdfFormReadResult read(InputStream source) throws IOException {
        return read(source, null);
    }

    /**
     * Lists the fields of the form.
     *
     * @param source the PDF
     * @param options the password of an encrypted file; null for none
     * @return the fields and warnings
     * @throws IOException reading the source failed
     * @throws com.maganati.reglet.DocumentValidationException the file is not a readable PDF
     */
    public static PdfFormReadResult read(InputStream source, PdfReadOptions options) throws IOException {
        Objects.requireNonNull(source, "source");
        byte[] bytes = ReaderGuard.readAllBounded(source, "PDF");

        // A malformed file is a DocumentValidationException, as with the other PDF readers.
        return ReaderGuard.run("PDF", () -> {
            PdfFile file = PdfFile.load(bytes, options != null ? options.password() : null);
            List<String> warnings = new ArrayList<>();
            PdfAcroFormTree tree = PdfAcroFormTree.load(file, warnings);
            List<PdfFormField> fields = tree.fields().stream().map(field -> field.describe(file, tree)).toList();
            return new PdfFormReadResult(fields, warnings.stream().map(ReadWarning::new).toList());
        });
    }

    /** Fills fields with Helvetica only; see {@link #fill(InputStream, OutputStream, Map, PdfFormFillOptions)}. */
    public static WriteResult fill(InputStream source, OutputStream destination, Map<String, String> values) throws IOException {
        return fill(source, destination, values, null);
    }

    /**
     * Fills fields by their fully qualified names and writes the form with the values and their appearances.
     *
     * @param source the PDF form
     * @param destination receives the filled PDF (the original followed by an update)
     * @param values the values by field name: the text of a text field, an option (text or export value) of a choice
     *     field, {@code true}/{@code false} (or an on state) of a check box, the export value of a radio button
     * @param options fonts to embed for values outside WinAnsi and the password; null for Helvetica only
     * @return what could not be filled, and whether the file is signed or certified (the values then are changes after the
     *     signature)
     * @throws IOException reading the source or writing the destination failed
     * @throws IllegalArgumentException a value is null
     * @throws com.maganati.reglet.DocumentValidationException the file is not a readable PDF, has no form, or is encrypted
     *     and the password is wrong
     */
    public static WriteResult fill(InputStream source, OutputStream destination, Map<String, String> values, PdfFormFillOptions options)
            throws IOException {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(values, "values");

        // Checked here: inside the guard a wrong argument would be reported as a damaged file.
        if (values.values().stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("A value is null; fill an empty string to clear a field.");
        }

        byte[] bytes = ReaderGuard.readAllBounded(source, "PDF");
        PdfFormEditor.Result result = ReaderGuard.run("PDF",
                () -> PdfFormEditor.fill(bytes, values, options != null ? options : PdfFormFillOptions.DEFAULT));
        destination.write(result.bytes());
        return new WriteResult(result.warnings().stream().map(WriteWarning::new).toList());
    }

    /** Flattens every field with Helvetica only; see {@link #flatten(InputStream, OutputStream, Collection, PdfFormFillOptions)}. */
    public static WriteResult flatten(InputStream source, OutputStream destination) throws IOException {
        return flatten(source, destination, null, null);
    }

    /**
     * Draws fields into the page content and removes them from the form, so the values cannot be changed any more.
     *
     * @param source the PDF form
     * @param destination receives the flattened PDF (the original followed by an update)
     * @param names the fully qualified names of the fields to flatten; null for every field
     * @param options fonts for the values of fields that have no appearance of their own (the form leaves them to the
     *     viewer) and are drawn here, and the password; null for Helvetica only
     * @return what could not be flattened, and whether the file is signed or certified (flattening then breaks the signature)
     * @throws IOException reading the source or writing the destination failed
     * @throws com.maganati.reglet.DocumentValidationException the file is not a readable PDF, has no form, or is encrypted
     *     and the password is wrong
     */
    public static WriteResult flatten(InputStream source, OutputStream destination, Collection<String> names, PdfFormFillOptions options)
            throws IOException {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(destination, "destination");
        byte[] bytes = ReaderGuard.readAllBounded(source, "PDF");
        PdfFormEditor.Result result = ReaderGuard.run("PDF",
                () -> PdfFormEditor.flatten(bytes, names == null ? null : new LinkedHashSet<>(names), options != null ? options : PdfFormFillOptions.DEFAULT));
        destination.write(result.bytes());
        return new WriteResult(result.warnings().stream().map(WriteWarning::new).toList());
    }
}
