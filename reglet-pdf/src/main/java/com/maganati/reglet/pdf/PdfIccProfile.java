package com.maganati.reglet.pdf;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Creates a minimal sRGB ICC profile (ICC v2, RGB display) for the PDF/A OutputIntent, generated at runtime. */
final class PdfIccProfile {
    private record Tag(long signature, byte[] data) {}

    private PdfIccProfile() {}

    /** Minimal sRGB profile with the required tags (desc, wtpt, rXYZ/gXYZ/bXYZ, rTRC/gTRC/bTRC, cprt). */
    static byte[] srgb() {
        List<Tag> tags = new ArrayList<>(List.of(new Tag(signature("bTRC"), curve(2.2)), new Tag(signature("bXYZ"), xyz(0.1430612, 0.0606190, 0.7139280)),
                new Tag(signature("cprt"), text("Public Domain")), new Tag(signature("desc"), description("sRGB IEC61966-2.1")),
                new Tag(signature("gTRC"), curve(2.2)), new Tag(signature("gXYZ"), xyz(0.3851515, 0.7168870, 0.0970813)),
                new Tag(signature("rTRC"), curve(2.2)), new Tag(signature("rXYZ"), xyz(0.4360657, 0.2224932, 0.0139239)),
                new Tag(signature("wtpt"), xyz(0.9642, 1.0000, 0.8249))));
        tags.sort((left, right) -> Long.compare(left.signature(), right.signature()));

        int headerSize = 128;
        int offset = headerSize + 4 + tags.size() * 12;
        int[] offsets = new int[tags.size()];
        for (int i = 0; i < tags.size(); i++) {
            offsets[i] = offset;
            offset += (tags.get(i).data().length + 3) & ~3;
        }
        byte[] profile = new byte[offset];
        writeHeader(profile);
        put32(profile, headerSize, tags.size());
        for (int i = 0; i < tags.size(); i++) {
            int entry = headerSize + 4 + i * 12;
            put32(profile, entry, tags.get(i).signature());
            put32(profile, entry + 4, offsets[i]);
            put32(profile, entry + 8, tags.get(i).data().length);
            System.arraycopy(tags.get(i).data(), 0, profile, offsets[i], tags.get(i).data().length);
        }
        put32(profile, 0, profile.length);
        return profile;
    }

    private static void writeHeader(byte[] profile) {
        put32(profile, 8, 0x02100000); // Version 2.1
        ascii("mntr", profile, 12);
        ascii("RGB ", profile, 16);
        ascii("XYZ ", profile, 20);
        put16(profile, 24, 2026);
        put16(profile, 26, 10);
        put16(profile, 28, 1);
        ascii("acsp", profile, 36);
        // PCS illuminant D50 (s15Fixed16).
        fixed16(profile, 68, 0.9642);
        fixed16(profile, 72, 1.0000);
        fixed16(profile, 76, 0.8249);
    }

    private static byte[] xyz(double x, double y, double z) {
        byte[] data = new byte[20];
        ascii("XYZ ", data, 0);
        fixed16(data, 8, x);
        fixed16(data, 12, y);
        fixed16(data, 16, z);
        return data;
    }

    private static byte[] curve(double gamma) {
        byte[] data = new byte[14];
        ascii("curv", data, 0);
        put32(data, 8, 1);
        put16(data, 12, (int) Math.rint(gamma * 256));
        return data;
    }

    private static byte[] text(String value) {
        byte[] data = new byte[8 + value.length() + 1];
        ascii("text", data, 0);
        ascii(value, data, 8);
        return data;
    }

    private static byte[] description(String value) {
        byte[] data = new byte[12 + value.length() + 1 + 4 + 4 + 2 + 1];
        ascii("desc", data, 0);
        put32(data, 8, value.length() + 1);
        ascii(value, data, 12);
        return data;
    }

    private static void ascii(String value, byte[] target, int offset) {
        byte[] bytes = value.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(bytes, 0, target, offset, bytes.length);
    }

    private static void fixed16(byte[] target, int offset, double value) {
        put32(target, offset, (int) Math.rint(value * 65536));
    }

    private static void put16(byte[] target, int offset, int value) {
        target[offset] = (byte) (value >> 8);
        target[offset + 1] = (byte) value;
    }

    private static void put32(byte[] target, int offset, long value) {
        put16(target, offset, (int) (value >> 16));
        put16(target, offset + 2, (int) value);
    }

    private static long signature(String value) {
        return ((long) value.charAt(0) << 24) | (value.charAt(1) << 16) | (value.charAt(2) << 8) | value.charAt(3);
    }
}
