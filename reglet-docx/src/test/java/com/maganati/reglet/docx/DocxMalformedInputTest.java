package com.maganati.reglet.docx;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.internal.CompoundFile;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** The checks of MalformedInputChecks on package-private DOCX types (the rest is in reglet-compat MalformedInputTest). */
class DocxMalformedInputTest {
    private static byte[] encrypted() throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new DocxDocumentWriter().write(new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("x")))), buffer,
                DocxWriteOptions.DEFAULT.withEncryption(new DocxEncryptionOptions("pw").withSpinCount(1000)));
        return buffer.toByteArray();
    }

    private static DocumentValidationException rejects(byte[] file, String messagePart) {
        DocumentValidationException exception = assertThrows(DocumentValidationException.class, () -> CompoundFile.read(file, "EncryptedPackage"));
        assertTrue(messagePart == null || exception.getMessage().contains(messagePart), exception.getMessage());
        return exception;
    }

    @Test
    void keyDerivationCostIsBounded() throws IOException {
        // The file sets how many hash rounds derive the key: 2^31 rounds kept a core busy for many minutes per read.
        byte[] info = CompoundFile.read(encrypted(), "EncryptionInfo");
        String xml = new String(info, 8, info.length - 8, StandardCharsets.UTF_8);
        assertTrue(xml.contains("spinCount=\"1000\""), "Test setup: the spin count is in the encryption information.");
        assertThrows(DocumentValidationException.class, () -> DocxAgileEncryption.parseDescriptor(xml.replace("spinCount=\"1000\"", "spinCount=\"2000000000\"")));
        assertThrows(IllegalArgumentException.class, () -> new DocxEncryptionOptions("pw").withSpinCount(DocxAgileEncryption.MAX_SPIN_COUNT + 1));
    }

    @Test
    void compoundFileSizesAreBoundedByTheFile() throws IOException {
        // Header counts, sector chains and stream sizes come from the file: a forged count asked for 8 GiB, a looping
        // chain collected up to 5 GB before its guard stopped it.
        byte[] original = encrypted();
        assertTrue(CompoundFile.read(original, "EncryptedPackage").length > 0, "Test setup: the container is readable.");

        byte[] header = original.clone();
        little(header).putInt(44, Integer.MAX_VALUE);
        rejects(header, null);

        // The directory's own FAT entry points back to the directory sector.
        byte[] loop = original.clone();
        int directory = little(loop).getInt(48);
        int firstFat = little(loop).getInt(76);
        little(loop).putInt(512 + firstFat * 512 + directory * 4, directory);
        rejects(loop, "loops");

        byte[] size = original.clone();
        byte[] name = "EncryptedPackage".getBytes(StandardCharsets.UTF_16LE);
        int entry = indexOf(size, name, 512 + directory * 512);
        little(size).putInt(entry + 120, 0xFFFFFFF0);
        rejects(size, "larger than the file");
    }

    private static ByteBuffer little(byte[] data) {
        return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static int indexOf(byte[] data, byte[] part, int from) {
        outer:
        for (int index = from; index <= data.length - part.length; index++) {
            for (int offset = 0; offset < part.length; offset++) {
                if (data[index + offset] != part[offset]) {
                    continue outer;
                }
            }
            return index;
        }
        throw new IllegalStateException("not found");
    }
}
