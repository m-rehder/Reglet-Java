package com.maganati.reglet.imaging;

/** Big-endian reads that fail as {@code FontDamageException}. */
final class Bytes {
    static int u8(byte[] data, int at) {
        if (at < 0 || at >= data.length) {
            throw new FontDamageException();
        }

        return data[at] & 0xFF;
    }

    static int u16(byte[] data, int at) {
        return (u8(data, at) << 8) | u8(data, at + 1);
    }

    static int s16(byte[] data, int at) {
        return (short) u16(data, at);
    }

    static long u32(byte[] data, int at) {
        return (long) u16(data, at) << 16 | u16(data, at + 2);
    }

    static int offset(byte[] data, int at, int size) {
        var value = 0L;
        for (var index = 0; index < size; index++) {
            value = (value << 8) | u8(data, at + index);
        }

        if (value > Integer.MAX_VALUE) {
            throw new FontDamageException();
        }

        return (int) value;
    }
}
