package com.maganati.reglet.pdf;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.pdf.internal.PdfDecryptor;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfInteger;
import com.maganati.reglet.pdf.internal.PdfReference;
import com.maganati.reglet.pdf.internal.PdfTokenWriter;
import com.maganati.reglet.pdf.internal.PdfValue;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Consumer;

/** Appends objects to an existing PDF as a new revision (incremental update): the bytes before it stay untouched. */
final class PdfIncrementalUpdate implements PdfObjectSink {
    private record Entry(int number, byte[] body) {}

    private final PdfDecryptor encryptor;
    private final PdfFile file;
    private final byte[] existing;
    private final List<Entry> objects = new ArrayList<>();
    private final Map<Integer, Long> offsets = new HashMap<>();
    private final long previousOffset;
    private int next;
    private long bytes;

    PdfIncrementalUpdate(PdfFile file, byte[] existing) {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(existing, "existing");
        if (!(file.trailer().get("Root") instanceof PdfReference)) {
            throw new DocumentValidationException("PDF catalog is missing.");
        }
        this.file = file;

        // An encrypted file: the appended strings and streams are encrypted with its key and method (ADR-0052).
        encryptor = file.isEncrypted() ? file.encryptor() : null;
        this.existing = existing;

        // Above every object the file has: /Size may be missing (a rebuilt trailer) or smaller than the cross-reference
        // table, and a new object with a number in use would replace that object.
        long first = Math.max(file.trailer().get("Size") instanceof PdfInteger size ? size.value() : 1, file.highestObjectNumber() + 1L);
        if (first > Integer.MAX_VALUE - 1_000_000) {
            throw new DocumentValidationException("The PDF leaves no free object numbers; an incremental update is not possible.");
        }
        next = (int) first;
        previousOffset = findStartXref(existing);
    }

    long previousOffset() {
        return previousOffset;
    }

    List<Integer> objects() {
        return objects.stream().map(Entry::number).toList();
    }

    int reserve() {
        if (next == Integer.MAX_VALUE) {
            throw new DocumentValidationException("The update needs more objects than a PDF can have.");
        }
        return next++;
    }

    @Override
    public void writeObject(int number, Consumer<PdfTokenWriter> body) {
        Objects.requireNonNull(body, "body");
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PdfTokenWriter tokens = new PdfTokenWriter(buffer);
        tokens.writeRaw(number + " 0 obj\n");
        tokens.security = encryptor;
        tokens.objectNumber = number;
        tokens.suppressEncryption = encryptor == null;
        body.accept(tokens);
        tokens.suppressEncryption = true;
        tokens.writeRaw("\nendobj\n");
        add(number, buffer.toByteArray());
    }

    void writeRawObject(int number, byte[] body) {
        if (encryptor != null) {
            throw new DocumentValidationException("A prepared object cannot be appended to an encrypted PDF; its strings would not be encrypted.");
        }
        Objects.requireNonNull(body, "body");
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(body.length + 32);
        PdfTokenWriter tokens = new PdfTokenWriter(buffer);
        tokens.writeRaw(number + " 0 obj\n");
        buffer.writeBytes(body);
        tokens.writeRaw("\nendobj\n");
        add(number, buffer.toByteArray());
    }

    /** Keeps an object; the update as a whole is bounded like a decoded stream, whatever the file asks for. */
    private void add(int number, byte[] body) {
        bytes += body.length;
        if (bytes > ReaderGuard.MAX_DECODED_BYTES) {
            throw new DocumentValidationException("The update of the PDF exceeds the size limit.");
        }
        objects.add(new Entry(number, body));
    }

    long offsetOf(int number) {
        Long offset = offsets.get(number);
        if (offset == null) {
            throw new DocumentValidationException("The update does not write object " + number + ".");
        }
        return offset;
    }

    @Override
    public void writeStreamObject(int number, byte[] data, String extraDictionary) {
        if (encryptor != null) {
            data = encryptor.encryptStream(data.clone(), number);
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PdfTokenWriter tokens = new PdfTokenWriter(buffer);
        tokens.writeRaw(number + " 0 obj\n");
        tokens.writeRaw("<< /Length " + data.length + (extraDictionary == null ? "" : " " + extraDictionary) + " >>\nstream\n");
        buffer.writeBytes(data);
        tokens.writeRaw("\nendstream\nendobj\n");
        add(number, buffer.toByteArray());
    }

    byte[] complete() {
        ByteArrayOutputStream output = new ByteArrayOutputStream(existing.length + 4096);
        output.writeBytes(existing);
        // A revision must start on a fresh line.
        if (existing.length > 0 && existing[existing.length - 1] != '\n') {
            output.write('\n');
        }
        TreeMap<Integer, Long> sorted = new TreeMap<>();
        for (Entry entry : objects) {
            sorted.put(entry.number(), (long) output.size());
            offsets.put(entry.number(), (long) output.size());
            output.writeBytes(entry.body());
        }
        long crossReference = output.size();
        PdfTokenWriter tokens = new PdfTokenWriter(output);
        tokens.writeRaw("xref\n");
        sorted.forEach((number, offset) -> {
            tokens.writeRaw(number + " 1\n");
            tokens.writeRaw(String.format("%010d", offset) + " 00000 n \n");
        });
        tokens.writeRaw("trailer\n");
        tokens.writeDictionary(writer -> {
            writer.writeName("Size");
            writer.writeInteger(Math.max(next, sorted.isEmpty() ? 1 : sorted.lastKey() + 1));
            writer.writeName("Root");
            PdfPageOperations.writeValue(writer, file.trailer().get("Root"));
            PdfValue info = file.trailer().get("Info");
            if (info != null) {
                writer.writeName("Info");
                PdfPageOperations.writeValue(writer, info);
            }
            PdfValue encrypt = file.trailer().get("Encrypt");
            if (encrypt != null) {
                writer.writeName("Encrypt");
                PdfPageOperations.writeValue(writer, encrypt);
            }
            PdfValue id = file.trailer().get("ID");
            if (id != null) {
                writer.writeName("ID");
                PdfPageOperations.writeValue(writer, id);
            }
            writer.writeName("Prev");
            writer.writeInteger(previousOffset);
        });
        tokens.writeRaw("\nstartxref\n");
        tokens.writeRaw(crossReference + "\n");
        tokens.writeRaw("%%EOF\n");
        return output.toByteArray();
    }

    private static long findStartXref(byte[] data) {
        byte[] marker = "startxref".getBytes(StandardCharsets.US_ASCII);
        for (int index = data.length - marker.length; index >= 0; index--) {
            if (!java.util.Arrays.equals(data, index, index + marker.length, marker, 0, marker.length)) {
                continue;
            }
            int position = index + marker.length;
            while (position < data.length && NetChar.isWhiteSpace((char) (data[position] & 0xFF))) {
                position++;
            }
            int start = position;
            while (position < data.length && data[position] >= '0' && data[position] <= '9') {
                position++;
            }
            if (position > start) {
                try {
                    return Long.parseLong(new String(data, start, position - start, StandardCharsets.US_ASCII));
                } catch (NumberFormatException overflow) {
                    // like long.TryParse: keep looking for an earlier startxref
                }
            }
        }
        throw new DocumentValidationException("The PDF has no startxref; an incremental update is not possible.");
    }
}
