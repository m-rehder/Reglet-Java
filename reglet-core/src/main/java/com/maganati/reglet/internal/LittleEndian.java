package com.maganati.reglet.internal;

import java.util.Arrays;
import java.util.Objects;

/** Reads little-endian numbers; a place outside the array throws {@link IndexOutOfBoundsException}. Internal API. */
public final class LittleEndian {
    private LittleEndian() {}

    public static int u8(byte[] data, int offset) {
        return data[offset] & 0xFF;
    }

    public static int u16(byte[] data, int offset) {
        return data[offset] & 0xFF | (data[offset + 1] & 0xFF) << 8;
    }

    public static int i16(byte[] data, int offset) {
        return (short) u16(data, offset);
    }

    public static int i32(byte[] data, int offset) {
        return u16(data, offset) | u16(data, offset + 2) << 16;
    }

    public static long u32(byte[] data, int offset) {
        return i32(data, offset) & 0xFFFFFFFFL;
    }

    public static float f32(byte[] data, int offset) {
        return Float.intBitsToFloat(i32(data, offset));
    }

    /** A copy of {@code length} bytes; a part that reaches past the end throws. */
    public static byte[] slice(byte[] data, int offset, int length) {
        Objects.checkFromIndexSize(offset, length, data.length);
        return Arrays.copyOfRange(data, offset, offset + length);
    }

    /** A copy of the bytes from {@code offset} to the end. */
    public static byte[] tail(byte[] data, int offset) {
        return slice(data, offset, data.length - offset);
    }
}
