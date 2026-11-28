package com.maganati.reglet.examples;

import com.maganati.reglet.Color;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/** Shared assets of the examples. The pictures are generated, so the gallery needs no binary files. */
public final class Assets {
    /** The password of the protected examples. */
    public static final String PASSWORD = "reglet";

    /** Petrol, the colour of the Reglet logo. */
    public static final Color PETROL = Color.fromHex("2BA39A");

    /** The orange accent of the logo. */
    public static final Color ACCENT = Color.fromHex("F28C38");

    /** A light tint for table headers and boxes. */
    public static final Color TINT = Color.fromHex("E3F4F2");

    private Assets() {}

    /** The first of the named font files found in the usual font folders of Windows, macOS and Linux; null if none. */
    public static Path findFont(String... names) {
        List<String> folders = new ArrayList<>();
        String windows = System.getenv("WINDIR");
        if (windows != null) {
            folders.add(windows + "\\Fonts");
        }
        folders.addAll(List.of("/System/Library/Fonts/Supplemental", "/Library/Fonts", "/usr/share/fonts/truetype/dejavu",
            "/usr/share/fonts/TTF", "/usr/share/fonts/dejavu"));
        for (String name : names) {
            for (String folder : folders) {
                Path path = Path.of(folder, name);
                if (Files.isRegularFile(path)) {
                    return path;
                }
            }
        }
        return null;
    }

    /** A picture that runs from petrol at the top to the light tint at the bottom, with an orange stripe. */
    public static byte[] gradientPng(int width, int height) {
        return png(width, height, (x, y) -> {
            double t = (double) y / Math.max(1, height - 1);
            if (y > height * 0.62 && y < height * 0.70 && x > width * 0.12 && x < width * 0.88) {
                return new int[] {0xF2, 0x8C, 0x38};
            }
            return new int[] {(int) (0x2B + (0xE3 - 0x2B) * t), (int) (0xA3 + (0xF4 - 0xA3) * t), (int) (0x9A + (0xF2 - 0x9A) * t)};
        });
    }

    /** Creates a valid, single-colour RGB PNG. */
    public static byte[] solidPng(int width, int height, int red, int green, int blue) {
        return png(width, height, (x, y) -> new int[] {red, green, blue});
    }

    private interface Pixel {
        int[] at(int x, int y);
    }

    private static byte[] png(int width, int height, Pixel pixel) {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        try (DeflaterOutputStream zlib = new DeflaterOutputStream(raw, new Deflater(Deflater.BEST_COMPRESSION))) {
            for (int y = 0; y < height; y++) {
                zlib.write(0); // filter type "none"
                for (int x = 0; x < width; x++) {
                    for (int channel : pixel.at(x, y)) {
                        zlib.write(channel);
                    }
                }
            }
        } catch (java.io.IOException exception) {
            throw new IllegalStateException(exception); // a ByteArrayOutputStream does not fail
        }
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        png.writeBytes(new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
        chunk(png, "IHDR", ByteBuffer.allocate(13).putInt(width).putInt(height).put((byte) 8).put((byte) 2).array());
        chunk(png, "IDAT", raw.toByteArray());
        chunk(png, "IEND", new byte[0]);
        return png.toByteArray();
    }

    private static void chunk(ByteArrayOutputStream target, String type, byte[] data) {
        byte[] typed = new byte[4 + data.length];
        System.arraycopy(type.getBytes(StandardCharsets.US_ASCII), 0, typed, 0, 4);
        System.arraycopy(data, 0, typed, 4, data.length);
        // Word refuses a PNG with a wrong CRC ("The picture cannot be displayed").
        CRC32 crc = new CRC32();
        crc.update(typed);
        target.writeBytes(ByteBuffer.allocate(4).putInt(data.length).array());
        target.writeBytes(typed);
        target.writeBytes(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }
}
