package io.github.mrehder.reglet.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.mrehder.reglet.DocumentValidationException;
import java.io.ByteArrayOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

class ZipReaderTest {
    private static byte[] zip(String name, byte[] content, int method) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            ZipEntry entry = new ZipEntry(name);
            entry.setMethod(method);
            if (method == ZipEntry.STORED) {
                java.util.zip.CRC32 crc = new java.util.zip.CRC32();
                crc.update(content);
                entry.setSize(content.length);
                entry.setCrc(crc.getValue());
            }
            zip.putNextEntry(entry);
            zip.write(content);
            zip.closeEntry();
        }
        return output.toByteArray();
    }

    @Test
    void readsStoredAndDeflatedEntries() throws Exception {
        byte[] content = "Grüße ".repeat(1000).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        for (int method : new int[] {ZipEntry.STORED, ZipEntry.DEFLATED}) {
            ZipReader reader = new ZipReader(zip("word/document.xml", content, method));
            ZipReader.Entry entry = reader.entry("word/document.xml");
            assertEquals(content.length, entry.length());
            assertArrayEquals(content, ReaderGuard.readBoundedBytes(entry, Long.MAX_VALUE));
        }
    }

    @Test
    void boundsDecompression() throws Exception {
        ZipReader reader = new ZipReader(zip("bomb.bin", new byte[100_000], ZipEntry.DEFLATED));
        assertThrows(DocumentValidationException.class, () -> ReaderGuard.readBoundedBytes(reader.entry("bomb.bin"), 1000));
        assertThrows(java.util.zip.ZipException.class, () -> new ZipReader(new byte[] {1, 2, 3}));
        assertThrows(DocumentValidationException.class, () -> ReaderGuard.run("DOCX", () -> new ZipReader(new byte[10])));
    }
}
