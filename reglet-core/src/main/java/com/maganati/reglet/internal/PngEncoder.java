package com.maganati.reglet.internal;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/** Writes 8-bit PNG (greyscale, RGB, with or without alpha); shared by the image conversion and the PDF reader. Internal API. */
public final class PngEncoder {
    private PngEncoder() {}

    /** RGBA pixels (4 bytes each) as PNG; without alpha the alpha bytes are dropped. */
    public static byte[] encode(int width, int height, byte[] rgba, boolean alpha) {
        // The rows are filtered straight from the RGBA buffer: no further copy of the pixels.
        int channels = alpha ? 4 : 3;
        byte[] raw = new byte[Math.toIntExact(height * (1 + (long) width * channels))];
        int o = 0;
        int i = 0;
        for (int y = 0; y < height; y++) {
            o++;
            for (int x = 0; x < width; x++, i += 4) {
                System.arraycopy(rgba, i, raw, o, channels);
                o += channels;
            }
        }
        return png(width, height, alpha ? 6 : 2, raw);
    }

    /** Samples of 1 (grey) or 3 (RGB) components a pixel and an optional alpha plane as PNG. */
    public static byte[] encode(int width, int height, int components, byte[] samples, byte[] alpha) {
        int channels = components + (alpha == null ? 0 : 1);
        byte[] raw = new byte[Math.toIntExact(height * (1 + (long) width * channels))];
        int o = 0;
        for (int y = 0; y < height; y++) {
            o++;
            for (int x = 0; x < width; x++) {
                int pixel = y * width + x;
                for (int c = 0; c < components; c++) {
                    raw[o++] = samples[pixel * components + c];
                }
                if (alpha != null) {
                    raw[o++] = alpha[pixel];
                }
            }
        }
        return png(width, height, components == 1 ? alpha == null ? 0 : 4 : alpha == null ? 2 : 6, raw);
    }

    /** The PNG of filtered rows (filter byte and samples) of 8 bits a sample in the given colour type. */
    private static byte[] png(int width, int height, int colorType, byte[] raw) {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        png.writeBytes(new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        writeInt(header, width);
        writeInt(header, height);
        header.writeBytes(new byte[] {8, (byte) colorType, 0, 0, 0});
        chunk(png, "IHDR", header.toByteArray());
        chunk(png, "IDAT", deflate(raw));
        chunk(png, "IEND", new byte[0]);
        return png.toByteArray();
    }

    private static byte[] deflate(byte[] raw) {
        Deflater deflater = new Deflater();
        try {
            deflater.setInput(raw);
            deflater.finish();
            ByteArrayOutputStream compressed = new ByteArrayOutputStream();
            byte[] buffer = new byte[65536];
            while (!deflater.finished()) {
                compressed.write(buffer, 0, deflater.deflate(buffer));
            }
            return compressed.toByteArray();
        } finally {
            deflater.end();
        }
    }

    private static void chunk(ByteArrayOutputStream output, String type, byte[] data) {
        byte[] typeBytes = type.getBytes(StandardCharsets.US_ASCII);
        CRC32 crc = new CRC32();
        crc.update(typeBytes);
        crc.update(data);
        writeInt(output, data.length);
        output.writeBytes(typeBytes);
        output.writeBytes(data);
        writeInt(output, (int) crc.getValue());
    }

    private static void writeInt(ByteArrayOutputStream output, int value) {
        output.write(value >>> 24);
        output.write(value >>> 16);
        output.write(value >>> 8);
        output.write(value);
    }
}
