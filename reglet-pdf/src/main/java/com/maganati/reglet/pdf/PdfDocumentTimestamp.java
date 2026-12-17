package com.maganati.reglet.pdf;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.pdf.internal.PdfArray;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfPages;
import com.maganati.reglet.pdf.internal.PdfReference;
import com.maganati.reglet.pdf.internal.PdfString;
import com.maganati.reglet.pdf.internal.PdfTextString;
import com.maganati.reglet.pdf.internal.PdfTokenWriter;
import com.maganati.reglet.pdf.internal.PdfValue;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Adds a document timestamp (PAdES, ETSI.RFC3161) to an existing PDF as an incremental update. */
public final class PdfDocumentTimestamp {
    private static final int BYTE_RANGE_DIGITS = 12;
    private static final int RESERVED = 16384;

    private PdfDocumentTimestamp() {}

    public static void add(InputStream source, OutputStream destination, PdfTimestampOptions timestamp) throws IOException {
        add(source, destination, timestamp, null);
    }

    public static void add(InputStream source, OutputStream destination, PdfTimestampOptions timestamp, PdfReadOptions options) throws IOException {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(timestamp, "timestamp");
        if (!timestamp.isConfigured()) {
            throw new IllegalArgumentException("The timestamp has neither a responder nor a URL.");
        }
        byte[] result = ReaderGuard.run("PDF", () -> build(ReaderGuard.readAllBounded(source, "PDF"), timestamp, options != null ? options : PdfReadOptions.DEFAULT));
        destination.write(result);
        destination.flush();
    }

    static byte[] build(byte[] data, PdfTimestampOptions timestamp, PdfReadOptions options) {
        PdfFile file = PdfFile.load(data, options.password());
        PdfIncrementalUpdate update = new PdfIncrementalUpdate(file, data);
        int fieldObject = update.reserve();
        int timestampObject = update.reserve();
        // The timestamp dictionary: the placeholders of the byte range and of the token are patched after the file is
        // complete (the range covers the cross-reference section too).
        long[] positions = new long[3];
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        PdfTokenWriter tokens = new PdfTokenWriter(body);
        tokens.writeDictionary(dictionary -> {
            dictionary.writeName("Type");
            dictionary.writeName("DocTimeStamp");
            dictionary.writeName("Filter");
            dictionary.writeName("Adobe.PPKLite");
            dictionary.writeName("SubFilter");
            dictionary.writeName("ETSI.RFC3161");
            dictionary.writeName("ByteRange");
            positions[0] = body.size();
            String zeros = "0".repeat(BYTE_RANGE_DIGITS);
            tokens.writeRaw("[0 " + zeros + " " + zeros + " " + zeros + "]");
            dictionary.writeName("Contents");
            positions[1] = body.size() + 1; // after "<"
            tokens.writeRaw("<");
            tokens.writeRaw("0".repeat(RESERVED * 2));
            tokens.writeRaw(">");
            positions[2] = body.size() + 1; // after ">"
        });
        update.writeRawObject(timestampObject, body.toByteArray());
        // The field that carries the timestamp and the revisions of the page and the catalog.
        writeField(update, fieldObject, timestampObject, file);
        writePageAnnotation(update, fieldObject, file);
        writeAcroFormField(update, fieldObject, file);
        byte[] result = update.complete();
        long objectStart = update.offsetOf(timestampObject) + String.valueOf(timestampObject).length() + " 0 obj\n".length();
        // The gap is the whole contents string including "<" and ">", as in a signature.
        int start = (int) (objectStart + positions[1] - 1);
        int end = (int) (objectStart + positions[2] - 1);
        // The ranges that the authority hashes: the file without the token.
        String format = "%0" + BYTE_RANGE_DIGITS + "d";
        byte[] rangeBytes = ("[0 " + String.format(format, start) + " " + String.format(format, end) + " " + String.format(format, result.length - end) + "]")
                .getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(rangeBytes, 0, result, (int) (objectStart + positions[0]), rangeBytes.length);
        byte[] signed = new byte[start + (result.length - end)];
        System.arraycopy(result, 0, signed, 0, start);
        System.arraycopy(result, end, signed, start, result.length - end);
        byte[] token = PdfTimestamp.readToken(timestamp.request(PdfTimestamp.buildRequest(signed, timestamp.policy())));
        String hex = HexFormat.of().withUpperCase().formatHex(token);
        if (hex.length() > RESERVED * 2) {
            throw new IllegalStateException("The time-stamp token needs " + token.length + " bytes, but only " + RESERVED + " are reserved.");
        }
        byte[] hexBytes = (hex + "0".repeat(RESERVED * 2 - hex.length())).getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(hexBytes, 0, result, start + 1, hexBytes.length);
        return result;
    }

    private static void writeField(PdfIncrementalUpdate update, int fieldObject, int timestampObject, PdfFile file) {
        String name = nextFieldName(file);
        update.writeObject(fieldObject, tokens -> tokens.writeDictionary(field -> {
            field.writeName("Type");
            field.writeName("Annot");
            field.writeName("Subtype");
            field.writeName("Widget");
            field.writeName("FT");
            field.writeName("Sig");
            field.writeName("T");
            tokens.writeLiteralString(name);
            field.writeName("V");
            field.writeReference(timestampObject);
            field.writeName("Rect");
            field.writeArray(rect -> {
                for (int i = 0; i < 4; i++) {
                    rect.writeInteger(0);
                }
            });
            // Hidden and locked: the timestamp has no visible appearance.
            field.writeName("F");
            field.writeInteger(2);
        }));
    }

    private static void writeEntriesExcept(PdfTokenWriter writer, PdfDictionary dictionary, String skipped) {
        for (Map.Entry<String, PdfValue> entry : dictionary.entries().entrySet()) {
            if (!entry.getKey().equals(skipped)) {
                writer.writeName(entry.getKey());
                PdfPageOperations.writeValue(writer, entry.getValue());
            }
        }
    }

    private static void writePageAnnotation(PdfIncrementalUpdate update, int fieldObject, PdfFile file) {
        List<PdfPages.PageRef> pages = PdfPages.collectPages(file);
        if (pages.isEmpty()) {
            throw new DocumentValidationException("The PDF has no page to carry the timestamp field.");
        }
        int pageNumber = pages.get(0).page();
        PdfDictionary page = file.dictionary(new PdfReference(pageNumber));
        if (page == null) {
            throw new DocumentValidationException("The first page of the PDF is not readable.");
        }
        update.writeObject(pageNumber, tokens -> tokens.writeDictionary(rewritten -> {
            writeEntriesExcept(rewritten, page, "Annots");
            rewritten.writeName("Annots");
            rewritten.writeArray(annots -> {
                PdfArray existing = file.array(page.get("Annots"));
                if (existing != null) {
                    existing.items().forEach(item -> PdfPageOperations.writeValue(annots, item));
                }
                annots.writeReference(fieldObject);
            });
        }));
    }

    private static void writeAcroFormField(PdfIncrementalUpdate update, int fieldObject, PdfFile file) {
        PdfReference root = (PdfReference) file.trailer().get("Root");
        PdfDictionary catalog = file.dictionary(root);
        if (catalog == null) {
            throw new DocumentValidationException("PDF catalog is missing.");
        }
        PdfDictionary acroForm = file.dictionary(catalog.get("AcroForm"));
        update.writeObject(root.objectNumber(), tokens -> tokens.writeDictionary(rewritten -> {
            writeEntriesExcept(rewritten, catalog, "AcroForm");
            rewritten.writeName("AcroForm");
            rewritten.writeDictionary(form -> {
                if (acroForm != null) {
                    writeEntriesExcept(form, acroForm, "Fields");
                }
                form.writeName("Fields");
                form.writeArray(fields -> {
                    PdfArray existing = acroForm != null ? file.array(acroForm.get("Fields")) : null;
                    if (existing != null) {
                        existing.items().forEach(item -> PdfPageOperations.writeValue(fields, item));
                    }
                    fields.writeReference(fieldObject);
                });
            });
        }));
    }

    private static String nextFieldName(PdfFile file) {
        PdfDictionary catalog = file.dictionary(file.trailer().get("Root"));
        PdfDictionary acroForm = catalog != null ? file.dictionary(catalog.get("AcroForm")) : null;
        Set<String> names = new HashSet<>();
        PdfArray fields = acroForm != null ? file.array(acroForm.get("Fields")) : null;
        if (fields != null) {
            for (PdfValue item : fields.items()) {
                PdfDictionary field = file.dictionary(item);
                if (field != null && file.resolve(field.get("T")) instanceof PdfString text) {
                    names.add(PdfTextString.decode(text.bytes()));
                }
            }
        }
        for (int index = 1;; index++) {
            String name = "Timestamp" + index;
            if (!names.contains(name)) {
                return name;
            }
        }
    }
}
