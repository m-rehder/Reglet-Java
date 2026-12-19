package com.maganati.reglet.pdf;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.pdf.internal.PdfArray;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfReference;
import com.maganati.reglet.pdf.internal.PdfStreamValue;
import com.maganati.reglet.pdf.internal.PdfValue;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Writes a PDF anew from its reachable objects: unencrypted, without old revisions, optionally with new metadata. Signatures
 * do not survive the rewrite: their values are left out and the signature fields stay empty.
 */
public final class PdfRewriter {
    private static final int NEW_OBJECT = Integer.MIN_VALUE;

    private PdfRewriter() {}

    public static void rewrite(InputStream source, OutputStream destination) throws IOException {
        rewriteCore(source, destination, null, null);
    }

    public static void rewrite(InputStream source, OutputStream destination, PdfReadOptions options) throws IOException {
        rewriteCore(source, destination, null, options);
    }

    public static void rewrite(InputStream source, OutputStream destination, DocumentMetadata metadata, PdfReadOptions options) throws IOException {
        Objects.requireNonNull(metadata, "metadata");
        rewriteCore(source, destination, metadata, options);
    }

    private static void rewriteCore(InputStream source, OutputStream destination, DocumentMetadata metadata, PdfReadOptions options) throws IOException {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(destination, "destination");
        byte[] result = ReaderGuard.run("PDF", () -> rewriteFile(source, metadata, options));
        destination.write(result);
    }

    private static final class Copier {
        final PdfFile file;
        final PdfFileWriter writer;
        final Map<Integer, Integer> map = new HashMap<>();
        final List<int[]> queue = new ArrayList<>();

        Copier(PdfFile file, PdfFileWriter writer) {
            this.file = file;
            this.writer = writer;
        }

        int copyReference(int oldNumber) {
            Integer existing = map.get(oldNumber);
            if (existing != null) {
                return existing;
            }
            int newNumber = writer.reserveObject();
            map.put(oldNumber, newNumber);
            queue.add(new int[] {newNumber, oldNumber});
            return newNumber;
        }

        PdfValue remap(PdfValue value) {
            ReaderGuard.ensureStack();
            if (value instanceof PdfReference reference) {
                return new PdfReference(copyReference(reference.objectNumber()));
            }
            if (value instanceof PdfArray array) {
                return new PdfArray(array.items().stream().map(this::remap).toList());
            }
            if (value instanceof PdfDictionary dictionary) {
                Map<String, PdfValue> entries = new LinkedHashMap<>();
                dictionary.entries().forEach((key, item) -> {
                    if (!PdfPageOperations.isBrokenSignature(file, dictionary, key, item)) {
                        entries.put(key, remap(item));
                    }
                });
                return new PdfDictionary(entries);
            }
            if (value instanceof PdfStreamValue stream) {
                return new PdfStreamValue((PdfDictionary) remap(stream.dictionary()), stream.raw());
            }
            return value;
        }
    }

    private static byte[] rewriteFile(InputStream source, DocumentMetadata metadata, PdfReadOptions options) throws IOException {
        PdfReadOptions effective = options != null ? options : PdfReadOptions.DEFAULT;
        byte[] data = ReaderGuard.readAllBounded(source, "PDF");
        PdfFile file = PdfFile.load(data, effective.password());
        if (!(file.trailer().get("Root") instanceof PdfReference root)) {
            throw new DocumentValidationException("PDF catalog is missing.");
        }
        PdfDictionary catalog = file.dictionary(root);
        if (catalog == null || catalog.get("Pages") == null) {
            throw new DocumentValidationException("PDF catalog or page tree is missing.");
        }
        Integer xmpOldNumber = catalog.get("Metadata") instanceof PdfReference xmp ? xmp.objectNumber() : null;
        Integer infoOldNumber = file.trailer().get("Info") instanceof PdfReference info ? info.objectNumber() : null;
        // Buffered so that a failure leaves nothing in the caller's stream.
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PdfFileWriter writer = new PdfFileWriter(buffer);
        Copier copier = new Copier(file, writer);
        int newRoot = copier.copyReference(root.objectNumber());
        Integer newInfo;
        if (metadata != null) {
            if (infoOldNumber != null) {
                newInfo = copier.copyReference(infoOldNumber);
            } else {
                newInfo = writer.reserveObject();
                copier.queue.add(new int[] {newInfo, NEW_OBJECT});
            }
        } else {
            newInfo = infoOldNumber != null ? copier.copyReference(infoOldNumber) : null;
        }
        for (int index = 0; index < copier.queue.size(); index++) {
            int newNumber = copier.queue.get(index)[0];
            int oldNumber = copier.queue.get(index)[1];
            if (metadata != null && (oldNumber == NEW_OBJECT || Integer.valueOf(oldNumber).equals(infoOldNumber))) {
                writer.writeObject(newNumber, tokens -> PdfDocumentBuilder.writeInfo(tokens, metadata));
                continue;
            }
            if (metadata != null && Integer.valueOf(oldNumber).equals(xmpOldNumber)) {
                writer.writeStreamObject(newNumber, PdfDocumentBuilder.buildXmp(metadata, PdfAIdentity.conformance(file), PdfAIdentity.claimsPdfUA(file)), "/Type /Metadata /Subtype /XML");
                continue;
            }
            PdfValue remapped = copier.remap(file.object(oldNumber));
            if (remapped instanceof PdfStreamValue stream) {
                writer.writeStreamObject(newNumber, stream.raw(), PdfPageOperations.serializeDictionary(stream.dictionary()));
            } else {
                writer.writeObject(newNumber, tokens -> PdfPageOperations.writeValue(tokens, remapped));
            }
        }
        PdfAIdentity.FileId id = PdfAIdentity.fileId(file);
        writer.complete(newRoot, newInfo, id.original(), id.changing(), null);
        return buffer.toByteArray();
    }
}
