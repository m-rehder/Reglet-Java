package com.maganati.reglet.imaging;

/** The samples of an image's data: rows of whole bytes, components interleaved, 1 to 16 bits each. */
final class ImageSamples {
    final int width;
    final int bits;
    /** The greatest sample; 16-bit samples count by their high byte, as poppler reads them. */
    final int max;
    private final byte[] data;
    private final int components;
    private final long rowBytes;

    ImageSamples(byte[] data, int width, int components, int bits) {
        this.data = data;
        this.width = width;
        this.components = components;
        this.bits = bits;
        max = bits == 16 ? 255 : (1 << bits) - 1;
        rowBytes = ((long) width * components * bits + 7) / 8;
    }

    /** A sample; data cut short reads as 0. */
    int get(int x, int y, int component) {
        var index = (long) x * components + component;
        var row = y * rowBytes;
        switch (bits) {
            case 8:
                return at(row + index);
            case 16:
                return at(row + 2 * index);
            default:
                var bit = index * bits;
                return at(row + bit / 8) >> (int) (8 - bits - bit % 8) & max;
        }
    }

    private int at(long at) {
        return at < data.length ? data[(int) at] & 0xFF : 0;
    }
}
