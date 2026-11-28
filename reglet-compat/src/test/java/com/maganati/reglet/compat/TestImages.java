package com.maganati.reglet.compat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.function.BiFunction;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;

/** TestImages: valid PNG files for the writer tests. */
final class TestImages {
    private TestImages() {}

    /** An RGB PNG with single-colour pixels. */
    static byte[] rgbPng(int width, int height, int red, int green, int blue) {
        return png(width, height, 2, 8, (x, y) -> new int[] {red, green, blue}, false, null, null, false);
    }

    static byte[] png(int width, int height, int colorType, int bitDepth, BiFunction<Integer, Integer, int[]> pixel) {
        return png(width, height, colorType, bitDepth, pixel, false, null, null);
    }

    /** A PNG of any colour type and bit depth, optionally Adam7-interlaced; every row uses the Sub filter. */
    static byte[] png(int width, int height, int colorType, int bitDepth, BiFunction<Integer, Integer, int[]> pixel, boolean interlaced, byte[] palette, byte[] transparency) {
        return png(width, height, colorType, bitDepth, pixel, interlaced, palette, transparency, true);
    }

    private static byte[] png(int width, int height, int colorType, int bitDepth, BiFunction<Integer, Integer, int[]> pixel, boolean interlaced, byte[] palette,
            byte[] transparency, boolean subFilter) {
        int channels = switch (colorType) {
            case 0, 3 -> 1;
            case 2 -> 3;
            case 4 -> 2;
            default -> 4;
        };
        int bitsPerPixel = channels * bitDepth;
        int bytesPerPixel = Math.max(1, bitsPerPixel / 8);
        int[][] passes = interlaced ? new int[][] {{0, 0, 8, 8}, {4, 0, 8, 8}, {0, 4, 4, 8}, {2, 0, 4, 4}, {0, 2, 2, 4}, {1, 0, 2, 2}, {0, 1, 1, 2}} : new int[][] {{0, 0, 1, 1}};
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        for (int[] pass : passes) {
            int passWidth = width <= pass[0] ? 0 : (width - pass[0] + pass[2] - 1) / pass[2];
            int passHeight = height <= pass[1] ? 0 : (height - pass[1] + pass[3] - 1) / pass[3];
            if (passWidth == 0 || passHeight == 0) {
                continue;
            }
            int rowBytes = (passWidth * bitsPerPixel + 7) / 8;
            for (int row = 0; row < passHeight; row++) {
                byte[] line = new byte[rowBytes];
                int bit = 0;
                for (int column = 0; column < passWidth; column++) {
                    for (int value : pixel.apply(pass[0] + column * pass[2], pass[1] + row * pass[3])) {
                        if (bitDepth == 16) {
                            line[bit / 8] = (byte) (value >> 8);
                            line[bit / 8 + 1] = (byte) value;
                        } else if (bitDepth == 8) {
                            line[bit / 8] = (byte) value;
                        } else {
                            line[bit / 8] |= (byte) (value << (8 - bitDepth - bit % 8));
                        }
                        bit += bitDepth;
                    }
                }
                raw.write(subFilter ? 1 : 0);
                for (int index = 0; index < rowBytes; index++) {
                    int left = subFilter && index >= bytesPerPixel ? line[index - bytesPerPixel] : 0;
                    raw.write((byte) (line[index] - left));
                }
            }
        }
        try {
            ByteArrayOutputStream compressed = new ByteArrayOutputStream();
            try (DeflaterOutputStream zlib = new DeflaterOutputStream(compressed)) {
                zlib.write(raw.toByteArray());
            }
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            png.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
            chunk(png, "IHDR", ByteBuffer.allocate(13).putInt(width).putInt(height).put((byte) bitDepth).put((byte) colorType).put((byte) 0).put((byte) 0)
                    .put((byte) (interlaced ? 1 : 0)).array());
            if (palette != null) {
                chunk(png, "PLTE", palette);
            }
            if (transparency != null) {
                chunk(png, "tRNS", transparency);
            }
            chunk(png, "IDAT", compressed.toByteArray());
            chunk(png, "IEND", new byte[0]);
            return png.toByteArray();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static void chunk(ByteArrayOutputStream png, String type, byte[] data) throws IOException {
        byte[] name = type.getBytes(StandardCharsets.US_ASCII);
        png.write(ByteBuffer.allocate(4).putInt(data.length).array());
        png.write(name);
        png.write(data);
        CRC32 crc = new CRC32();
        crc.update(name);
        crc.update(data);
        png.write(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }

    /** A PNG with only IHDR and IEND (zero CRCs), enough for the image header reader (CreatePng of the writer checks). */
    static byte[] headerOnlyPng(int width, int height) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.writeBytes(new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
        for (Object[] chunk : new Object[][] {{"IHDR", ByteBuffer.allocate(13).putInt(width).putInt(height).put((byte) 8).put((byte) 2).array()}, {"IEND", new byte[0]}}) {
            byte[] data = (byte[]) chunk[1];
            bytes.writeBytes(ByteBuffer.allocate(4).putInt(data.length).array());
            bytes.writeBytes(((String) chunk[0]).getBytes(StandardCharsets.US_ASCII));
            bytes.writeBytes(data);
            bytes.writeBytes(new byte[4]);
        }
        return bytes.toByteArray();
    }
}
