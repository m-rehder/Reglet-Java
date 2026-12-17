package com.maganati.reglet.pdf;

import com.maganati.reglet.pdf.internal.PdfStandardSecurity;
import com.maganati.reglet.pdf.internal.PdfTokenWriter;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/** Writes a PDF 1.7: header, indirect objects, streams and the classic cross-reference table; records all byte offsets of the objects. */
final class PdfFileWriter implements PdfObjectSink {
    private static final byte[] BINARY_COMMENT = {0x25, (byte) 0xE2, (byte) 0xE3, (byte) 0xCF, (byte) 0xD3, 0x0A};

    private final PdfTokenWriter tokens;
    private final PdfObjectRegistry registry = new PdfObjectRegistry();
    private final List<Long> offsets = new ArrayList<>(List.of(0L));
    private PdfStandardSecurity security;
    private int encryptObject = -1;

    /**
     * Starts the file. Offsets count from the start of this writer (C#: from the stream position at creation; the Java
     * writers always start the PDF at the beginning of their target).
     */
    PdfFileWriter(OutputStream output) {
        Objects.requireNonNull(output, "output");
        tokens = new PdfTokenWriter(output);
        tokens.writeRaw("%PDF-1.7\n");
        tokens.writeBytes(BINARY_COMMENT);
    }

    PdfTokenWriter tokens() {
        return tokens;
    }

    PdfObjectRegistry registry() {
        return registry;
    }

    long position() {
        return tokens.position();
    }

    /** Enables encryption of strings and streams (phase AD). The {@code /Encrypt} dictionary itself is exempt. */
    void enableEncryption(PdfStandardSecurity value, int encryptObjectNumber) {
        security = Objects.requireNonNull(value, "security");
        encryptObject = encryptObjectNumber;
        tokens.security = value;
    }

    /** Reserves an object number. */
    int reserveObject() {
        return registry.reserve();
    }

    /** Writes an indirect object and remembers its offset. */
    @Override
    public void writeObject(int objectNumber, Consumer<PdfTokenWriter> body) {
        Objects.requireNonNull(body, "body");
        ensureSlot(objectNumber);
        offsets.set(objectNumber, position());

        int previousObject = tokens.objectNumber;
        boolean previousSuppression = tokens.suppressEncryption;
        tokens.objectNumber = objectNumber;
        tokens.suppressEncryption = security == null || objectNumber == encryptObject;
        try {
            tokens.writeRaw(objectNumber + " 0 obj\n");
            body.accept(tokens);
            tokens.writeRaw("\nendobj\n");
        } finally {
            tokens.objectNumber = previousObject;
            tokens.suppressEncryption = previousSuppression;
        }
    }

    /** Writes a stream object (e.g. content or image data). */
    @Override
    public void writeStreamObject(int objectNumber, byte[] data, String extraDictionary) {
        ensureSlot(objectNumber);
        offsets.set(objectNumber, position());
        byte[] bytes = security != null && objectNumber != encryptObject ? security.encrypt(data.clone(), objectNumber) : data;
        tokens.writeRaw(objectNumber + " 0 obj\n");
        tokens.writeRaw("<< /Length " + bytes.length + (extraDictionary == null ? "" : " " + extraDictionary) + " >>\nstream\n");
        tokens.writeBytes(bytes);
        tokens.writeRaw("\nendstream\nendobj\n");
    }

    /** Writes the xref table and returns its byte offset (for {@code startxref}). */
    long writeCrossReferenceTable() {
        long offset = position();
        tokens.writeRaw("xref\n");
        tokens.writeRaw("0 " + offsets.size() + "\n");
        // A reserved but never written object is free, not "in use at offset 0": readers such as Acrobat otherwise
        // rebuild the xref and then call a signature broken. Free entries form a linked list starting at entry 0.
        List<Integer> free = new ArrayList<>();
        for (int i = 1; i < offsets.size(); i++) {
            if (offsets.get(i) == 0) {
                free.add(i);
            }
        }
        tokens.writeRaw(String.format("%010d 65535 f \n", free.isEmpty() ? 0 : free.get(0)));
        for (int i = 1; i < offsets.size(); i++) {
            if (offsets.get(i) == 0) {
                int next = free.indexOf(i) + 1;
                tokens.writeRaw(String.format("%010d 00001 f \n", next < free.size() ? free.get(next) : 0));
            } else {
                tokens.writeRaw(String.format("%010d 00000 n \n", offsets.get(i)));
            }
        }
        return offset;
    }

    /** Writes trailer, startxref and the EOF marker. */
    void writeTrailer(int rootObjectNumber, Integer infoObjectNumber, long crossReferenceOffset, byte[] idOriginal, byte[] idChanging,
            Integer encryptObjectNumber) {
        tokens.writeRaw("trailer\n");
        tokens.writeDictionary(writer -> {
            writer.writeName("Size");
            writer.writeInteger(offsets.size());
            writer.writeName("Root");
            writer.writeReference(rootObjectNumber);
            if (infoObjectNumber != null) {
                writer.writeName("Info");
                writer.writeReference(infoObjectNumber);
            }
            if (encryptObjectNumber != null) {
                writer.writeName("Encrypt");
                writer.writeReference(encryptObjectNumber);
            }
            if (idOriginal != null && idChanging != null) {
                writer.writeName("ID");
                writer.writeArray(array -> {
                    array.writeHexString(idOriginal);
                    array.writeHexString(idChanging);
                });
            }
        });
        tokens.writeRaw("\nstartxref\n");
        tokens.writeRaw(crossReferenceOffset + "\n");
        tokens.writeRaw("%%EOF\n");
    }

    /** Writes the xref table and trailer and closes the file. */
    void complete(int rootObjectNumber, Integer infoObjectNumber, byte[] idOriginal, byte[] idChanging, Integer encryptObjectNumber) {
        long offset = writeCrossReferenceTable();
        writeTrailer(rootObjectNumber, infoObjectNumber, offset, idOriginal, idChanging, encryptObjectNumber);
    }

    private void ensureSlot(int objectNumber) {
        while (offsets.size() <= objectNumber) {
            offsets.add(0L);
        }
    }
}
