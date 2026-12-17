package com.maganati.reglet.internal;

import com.maganati.reglet.ImageException;
import com.maganati.reglet.internal.ImageReading.Raster;
import java.util.Arrays;

/** Windows bitmaps: core and info headers up to V5, 1/4/8-bit palettes, 16/24/32 bits, bit fields, RLE4/RLE8. */
final class BmpDecoder {
    private final byte[] data;
    private final int width;
    private final int height;
    private final boolean topDown;
    private final byte[] pixels;
    private final byte[] palette;
    private final int paletteEntry;

    private BmpDecoder(byte[] data, int width, int height, boolean topDown, byte[] pixels, byte[] palette, int paletteEntry) {
        this.data = data;
        this.width = width;
        this.height = height;
        this.topDown = topDown;
        this.pixels = pixels;
        this.palette = palette;
        this.paletteEntry = paletteEntry;
    }

    static Raster decode(byte[] data, ReaderGuard.MediaBudget media) {
        long pixelOffset = LittleEndian.u32(data, 10);
        int headerSize = LittleEndian.i32(data, 14);
        int width;
        int height;
        int bitCount;
        long compression = 0;
        long colorsUsed = 0;
        int paletteEntry = 4;
        long red = 0;
        long green = 0;
        long blue = 0;
        long alpha = 0;
        if (headerSize == 12) {
            width = LittleEndian.u16(data, 18);
            height = LittleEndian.i16(data, 20);
            bitCount = LittleEndian.u16(data, 24);
            paletteEntry = 3;
        } else if (headerSize >= 40) {
            width = LittleEndian.i32(data, 18);
            height = LittleEndian.i32(data, 22);
            bitCount = LittleEndian.u16(data, 28);
            compression = LittleEndian.u32(data, 30);
            colorsUsed = LittleEndian.u32(data, 46);
            // Bit fields follow a 40-byte header (3 or, with BI_ALPHABITFIELDS, 4 masks) or are part of a V2+ header.
            if (compression == 3 || compression == 6) {
                red = LittleEndian.u32(data, 54);
                green = LittleEndian.u32(data, 58);
                blue = LittleEndian.u32(data, 62);
                alpha = compression == 6 || headerSize >= 56 ? LittleEndian.u32(data, 66) : 0;
            }
        } else {
            throw new ImageException("BMP: a header of " + headerSize + " bytes is not known.");
        }
        if (width <= 0 || height == 0 || height == Integer.MIN_VALUE) {
            throw new ImageException("BMP: the image has no size.");
        }
        boolean topDown = height < 0;
        height = Math.abs(height);
        int image = (int) Math.min(pixelOffset, data.length);
        long stride = ((long) width * bitCount + 31) / 32 * 4;

        // Before the buffer is made: a header alone must not cost a large image (run-length data may be short).
        if (compression != 0 && compression != 1 && compression != 2 && compression != 3 && compression != 6) {
            throw new ImageException("BMP: compression " + compression + " (embedded JPEG or PNG) is not decoded.");
        }
        boolean runs = compression == 1 || compression == 2;
        if (!runs && stride > 0 && height > (data.length - image) / stride) {
            throw new ImageException("BMP: the pixel data is shorter than the image.");
        }
        byte[] pixels = ImageReading.allocate(width, height, media);
        int paletteStart = 14 + headerSize + (headerSize == 40 && compression == 3 ? 12 : headerSize == 40 && compression == 6 ? 16 : 0);
        byte[] palette = {};
        if (bitCount <= 8) {
            int count = colorsUsed > 0 && colorsUsed <= 256 ? (int) colorsUsed : 1 << bitCount;
            palette = Arrays.copyOfRange(data, paletteStart, paletteStart + Math.min(count * paletteEntry, data.length - paletteStart));
        }
        BmpDecoder decoder = new BmpDecoder(data, width, height, topDown, pixels, palette, paletteEntry);
        if (runs) {
            if (bitCount != (compression == 1 ? 8 : 4) || topDown) {
                throw new ImageException("BMP: run-length compression does not match the bit depth.");
            }
            // Pixels the runs skip stay index 0, as Windows shows them.
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    decoder.setIndex(x, y, 0);
                }
            }
            decoder.decodeRuns(image, compression == 1);
            return new Raster(width, height, pixels, false, false);
        }
        if (compression == 0 && bitCount == 16) {
            red = 0x7C00;
            green = 0x03E0;
            blue = 0x001F;
        } else if (compression == 0 && bitCount == 32) {
            red = 0x00FF0000;
            green = 0x0000FF00;
            blue = 0x000000FF;
        }
        for (int y = 0; y < height; y++) {
            int line = image + (int) (y * stride);
            int p = (topDown ? y : height - 1 - y) * width * 4;
            for (int x = 0; x < width; x++, p += 4) {
                switch (bitCount) {
                    case 1, 2, 4, 8 -> {
                        int bit = x * bitCount;
                        decoder.setIndex(x, y, (data[line + bit / 8] & 0xFF) >> (8 - bitCount - bit % 8) & ((1 << bitCount) - 1));
                    }
                    case 24 -> {
                        pixels[p] = data[line + x * 3 + 2];
                        pixels[p + 1] = data[line + x * 3 + 1];
                        pixels[p + 2] = data[line + x * 3];
                        pixels[p + 3] = (byte) 255;
                    }
                    case 16, 32 -> {
                        long value = bitCount == 16 ? LittleEndian.u16(data, line + x * 2) : LittleEndian.u32(data, line + x * 4);
                        pixels[p] = channel(value, red);
                        pixels[p + 1] = channel(value, green);
                        pixels[p + 2] = channel(value, blue);
                        pixels[p + 3] = alpha == 0 ? (byte) 255 : channel(value, alpha);
                    }
                    default -> throw new ImageException("BMP: " + bitCount + " bits a pixel are not known.");
                }
            }
        }
        return new Raster(width, height, pixels, alpha != 0, false);
    }

    private void setIndex(int x, int y, int index) {
        int p = ((topDown ? y : height - 1 - y) * width + x) * 4;
        int entry = index * paletteEntry;
        if (entry + 2 < palette.length) {
            pixels[p] = palette[entry + 2];
            pixels[p + 1] = palette[entry + 1];
            pixels[p + 2] = palette[entry];
        }
        pixels[p + 3] = (byte) 255;
    }

    /** The value under a bit mask, scaled to 8 bits. */
    private static byte channel(long value, long mask) {
        if (mask == 0) {
            return 0;
        }
        int bits = Long.bitCount(mask);
        long v = (value & mask) >> Long.numberOfTrailingZeros(mask);
        return (byte) (bits >= 8 ? v >> (bits - 8) : v * 255 / ((1L << bits) - 1));
    }

    private void decodeRuns(int start, boolean rle8) {
        int x = 0;
        int y = 0;
        int i = start;
        while (i + 1 < data.length && y < height) {
            int count = data[i] & 0xFF;
            int value = data[i + 1] & 0xFF;
            i += 2;
            if (count > 0) {
                for (int n = 0; n < count && x < width; n++) {
                    put(x++, y, rle8 ? value : n % 2 == 0 ? value >> 4 : value & 0x0F);
                }
                continue;
            }
            switch (value) {
                case 0 -> {
                    x = 0;
                    y++;
                }
                case 1 -> {
                    return;
                }
                case 2 -> {
                    if (i + 1 >= data.length) {
                        return;
                    }
                    x += data[i] & 0xFF;
                    y += data[i + 1] & 0xFF;
                    i += 2;
                }
                default -> {
                    int bytes = rle8 ? value : (value + 1) / 2;
                    for (int n = 0; n < value && i + (rle8 ? n : n / 2) < data.length; n++) {
                        int b = data[i + (rle8 ? n : n / 2)] & 0xFF;
                        put(x++, y, rle8 ? b : n % 2 == 0 ? b >> 4 : b & 0x0F);
                    }
                    i += (bytes + 1) & ~1;
                }
            }
        }
    }

    private void put(int x, int y, int index) {
        if (x < width && y < height) {
            setIndex(x, y, index);
        }
    }
}
