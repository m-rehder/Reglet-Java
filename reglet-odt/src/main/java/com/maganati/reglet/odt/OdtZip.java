package com.maganati.reglet.odt;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Writes ZIP entries with the fixed timestamp the ODT writers use; stored entries carry their size and CRC up front. */
final class OdtZip {
    static final LocalDateTime FIXED_TIMESTAMP = LocalDateTime.of(1980, 1, 1, 0, 0);

    private OdtZip() {}

    /** Starts an entry; the caller writes the content and closes it. A stored entry needs its data for the CRC. */
    static void putEntry(ZipOutputStream archive, String name, byte[] storedData) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTimeLocal(FIXED_TIMESTAMP);
        if (storedData != null) {
            CRC32 crc = new CRC32();
            crc.update(storedData);
            entry.setMethod(ZipEntry.STORED);
            entry.setSize(storedData.length);
            entry.setCompressedSize(storedData.length);
            entry.setCrc(crc.getValue());
        }
        archive.putNextEntry(entry);
    }

    /** Writes a whole entry, compressed or stored. */
    static void write(ZipOutputStream archive, String name, byte[] data, boolean compress) throws IOException {
        putEntry(archive, name, compress ? null : data);
        archive.write(data);
        archive.closeEntry();
    }
}
