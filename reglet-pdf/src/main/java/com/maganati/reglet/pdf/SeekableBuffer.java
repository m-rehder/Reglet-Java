package com.maganati.reglet.pdf;

import java.io.ByteArrayOutputStream;

/** An in-memory output the signature writer can patch and read back (the role of a seekable .NET MemoryStream). */
final class SeekableBuffer extends ByteArrayOutputStream {
    /** Overwrites bytes at a position inside the written data. */
    void patch(long position, byte[] data) {
        System.arraycopy(data, 0, buf, (int) position, data.length);
    }

    /** Replaces the whole content (an incremental update appended to the signed file). */
    void replace(byte[] data) {
        reset();
        writeBytes(data);
    }
}
