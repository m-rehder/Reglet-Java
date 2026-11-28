package com.maganati.reglet.pdf;

import java.io.ByteArrayOutputStream;
import java.util.Objects;
import java.util.zip.Deflater;

/** Compresses streams into the zlib frame (RFC 1950) FlateDecode requires. */
final class PdfStreamCompressor {
    private PdfStreamCompressor() {}

    // shortcut: .NET ZLibStream (Optimal) and java.util.zip produce different bytes for the same data; the parity
    // tests compare decompressed streams. Upgrade only if byte-identical PDFs become a requirement.
    static byte[] compress(byte[] data) {
        Objects.requireNonNull(data, "data");
        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION);
        try {
            deflater.setInput(data);
            deflater.finish();
            ByteArrayOutputStream output = new ByteArrayOutputStream(Math.max(64, data.length / 2));
            byte[] buffer = new byte[8192];
            while (!deflater.finished()) {
                output.write(buffer, 0, deflater.deflate(buffer));
            }
            return output.toByteArray();
        } finally {
            deflater.end();
        }
    }
}
