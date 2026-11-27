package io.github.mrehder.reglet.internal;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipException;

/**
 * Reads a ZIP archive held in memory through its central directory (the counterpart of a .NET
 * {@code ZipArchive} in read mode; {@code java.util.zip.ZipFile} needs a file). Stored and deflated
 * entries, ZIP64 sizes; encrypted entries fail. Entry names are UTF-8. Internal API.
 */
public final class ZipReader {
    /** An entry of the archive. */
    public static final class Entry {
        private final ZipReader archive;
        private final String fullName;
        private final int method;
        private final long compressedSize;
        private final long length;
        private final long localHeaderOffset;

        Entry(ZipReader archive, String fullName, int method, long compressedSize, long length, long localHeaderOffset) {
            this.archive = archive;
            this.fullName = fullName;
            this.method = method;
            this.compressedSize = compressedSize;
            this.length = length;
            this.localHeaderOffset = localHeaderOffset;
        }

        /** The full name ({@code word/document.xml}). */
        public String fullName() {
            return fullName;
        }

        /** The declared uncompressed size. */
        public long length() {
            return length;
        }

        /** The declared compressed size. */
        public long compressedLength() {
            return compressedSize;
        }

        /** Opens the decompressed content; the caller bounds how much it reads. */
        public InputStream open() throws IOException {
            return archive.open(this);
        }
    }

    private final byte[] data;
    private final List<Entry> entries = new ArrayList<>();
    private final Map<String, Entry> byName = new LinkedHashMap<>();

    /**
     * Reads the central directory.
     *
     * @throws ZipException the data is not a valid archive
     */
    public ZipReader(byte[] data) throws ZipException {
        this.data = data;
        int end = findEndOfCentralDirectory();
        long count = u16(end + 10);
        long size = u32(end + 12);
        long offset = u32(end + 16);
        if (count == 0xFFFF || offset == 0xFFFFFFFFL || size == 0xFFFFFFFFL) {
            int locator = end - 20;
            if (locator >= 0 && u32(locator) == 0x07064B50L) {
                long zip64End = u64(locator + 8);
                if (zip64End < 0 || zip64End + 56 > data.length || u32((int) zip64End) != 0x06064B50L) {
                    throw new ZipException("The ZIP64 end of central directory is invalid.");
                }
                count = u64((int) zip64End + 32);
                offset = u64((int) zip64End + 48);
            }
        }
        long position = offset;
        for (long i = 0; i < count; i++) {
            if (position < 0 || position + 46 > data.length || u32((int) position) != 0x02014B50L) {
                throw new ZipException("The central directory is invalid.");
            }
            int p = (int) position;
            int flags = u16(p + 8);
            int method = u16(p + 10);
            long compressed = u32(p + 20);
            long uncompressed = u32(p + 24);
            int nameLength = u16(p + 28);
            int extraLength = u16(p + 30);
            int commentLength = u16(p + 32);
            long local = u32(p + 42);
            if (p + 46L + nameLength + extraLength > data.length) {
                throw new ZipException("The central directory is invalid.");
            }
            String name = new String(data, p + 46, nameLength, StandardCharsets.UTF_8);
            // ZIP64 extra field: the 0xFFFFFFFF values follow in this order.
            int extra = p + 46 + nameLength;
            for (int e = extra; e + 4 <= extra + extraLength; ) {
                int id = u16(e);
                int length = u16(e + 2);
                if (id == 0x0001) {
                    int field = e + 4;
                    if (uncompressed == 0xFFFFFFFFL && field + 8 <= e + 4 + length) {
                        uncompressed = u64(field);
                        field += 8;
                    }
                    if (compressed == 0xFFFFFFFFL && field + 8 <= e + 4 + length) {
                        compressed = u64(field);
                        field += 8;
                    }
                    if (local == 0xFFFFFFFFL && field + 8 <= e + 4 + length) {
                        local = u64(field);
                    }
                }
                e += 4 + length;
            }
            if ((flags & 1) != 0) {
                throw new ZipException("The entry '" + name + "' is encrypted.");
            }
            Entry entry = new Entry(this, name, method, compressed, uncompressed, local);
            entries.add(entry);
            byName.putIfAbsent(name, entry);
            position = p + 46L + nameLength + extraLength + commentLength;
        }
    }

    /** The entries in central directory order. */
    public List<Entry> entries() {
        return entries;
    }

    /** The first entry with the name, or null ({@code GetEntry}). */
    public Entry entry(String name) {
        return byName.get(name);
    }

    private InputStream open(Entry entry) throws IOException {
        long local = entry.localHeaderOffset;
        if (local < 0 || local + 30 > data.length || u32((int) local) != 0x04034B50L) {
            throw new ZipException("The local header of '" + entry.fullName + "' is invalid.");
        }
        long start = local + 30 + u16((int) local + 26) + u16((int) local + 28);
        if (start + entry.compressedSize > data.length || entry.compressedSize < 0) {
            throw new ZipException("The entry '" + entry.fullName + "' lies outside the archive.");
        }
        InputStream raw = new ByteArrayInputStream(data, (int) start, (int) entry.compressedSize);
        return switch (entry.method) {
            case 0 -> raw;
            case 8 -> new InflaterInputStream(raw, new Inflater(true)) {
                @Override
                public void close() throws IOException {
                    super.close();
                    inf.end();
                }
            };
            default -> throw new ZipException("The entry '" + entry.fullName + "' uses the unsupported compression method " + entry.method + ".");
        };
    }

    private int findEndOfCentralDirectory() throws ZipException {
        for (int i = data.length - 22; i >= Math.max(0, data.length - 22 - 65535); i--) {
            if (u32(i) == 0x06054B50L) {
                return i;
            }
        }
        throw new ZipException("The end of the central directory was not found.");
    }

    private int u16(int offset) {
        return (data[offset] & 0xFF) | (data[offset + 1] & 0xFF) << 8;
    }

    private long u32(int offset) {
        return (u16(offset) | (long) u16(offset + 2) << 16) & 0xFFFFFFFFL;
    }

    private long u64(int offset) {
        return u32(offset) | u32(offset + 4) << 32;
    }
}
