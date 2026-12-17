package com.maganati.reglet.internal;

import com.maganati.reglet.ImageException;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.internal.ImageReading.Raster;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/** GIF87a/89a: the first frame on the logical screen, with its transparent color; LZW, interlacing. */
final class GifDecoder {
    private static final int[][] INTERLACED_PASSES = {{0, 8}, {4, 8}, {2, 4}, {1, 2}};
    private static final int[][] ONE_PASS = {{0, 1}};

    private GifDecoder() {}

    static Raster decode(byte[] data, ReaderGuard.MediaBudget media) {
        int width = LittleEndian.u16(data, 6);
        int height = LittleEndian.u16(data, 8);
        int flags = data[10];
        int position = 13;
        byte[] global = {};
        if ((flags & 0x80) != 0) {
            global = table(data, position, flags);
            position += global.length;
        }
        int transparent = -1;
        while (position < data.length) {
            int block = data[position++] & 0xFF;
            if (block == 0x3B) {
                break;
            }
            if (block == 0x21) {
                int label = data[position++] & 0xFF;
                if (label == 0xF9 && (data[position] & 0xFF) >= 4) {
                    transparent = (data[position + 1] & 1) != 0 ? data[position + 4] & 0xFF : -1;
                }
                position = skipSubBlocks(data, position);
                continue;
            }
            if (block != 0x2C) {
                throw new ImageException("GIF: unknown block 0x" + String.format("%02X", block) + ".");
            }
            int left = LittleEndian.u16(data, position);
            int top = LittleEndian.u16(data, position + 2);
            int frameWidth = LittleEndian.u16(data, position + 4);
            int frameHeight = LittleEndian.u16(data, position + 6);
            int frameFlags = data[position + 8];
            position += 9;
            // Without a colour table the indices are grey levels (as Pillow shows them).
            byte[] palette = global.length > 0 ? global : greys();
            if ((frameFlags & 0x80) != 0) {
                palette = table(data, position, frameFlags);
                position += palette.length;
            }
            // A screen of 0 × 0 (some encoders) takes the frame's size.
            if (width == 0 || height == 0) {
                width = left + frameWidth;
                height = top + frameHeight;
            }
            byte[] pixels = ImageReading.allocate(width, height, media);
            if ((long) frameWidth * frameHeight > ResourceLimits.DEFAULT.maxImagePixels()) {
                throw new ImageException("GIF: the frame exceeds the pixel limit.");
            }
            int minimum = data[position++] & 0xFF;
            int end = skipSubBlocks(data, position);
            // Rows below the screen are not needed (unless interlaced, where they come between visible ones).
            boolean interlaced = (frameFlags & 0x40) != 0;
            int neededRows = interlaced ? frameHeight : Math.max(0, Math.min(frameHeight, height - top));
            byte[] indices = lzw(data, position, end, minimum, frameWidth * neededRows);
            int source = 0;
            for (int[] pass : interlaced ? INTERLACED_PASSES : ONE_PASS) {
                for (int row = pass[0]; row < frameHeight; row += pass[1]) {
                    for (int x = 0; x < frameWidth && source < indices.length; x++, source++) {
                        int index = indices[source] & 0xFF;
                        int px = left + x;
                        int py = top + row;
                        if (index == transparent || px >= width || py >= height || index * 3 + 2 >= palette.length) {
                            continue;
                        }
                        int p = (py * width + px) * 4;
                        System.arraycopy(palette, index * 3, pixels, p, 3);
                        pixels[p + 3] = (byte) 255;
                    }
                }
            }
            // The screen outside the frame and the transparent color are see-through.
            boolean hasAlpha = transparent >= 0 || left > 0 || top > 0 || frameWidth < width || frameHeight < height;
            return new Raster(width, height, pixels, hasAlpha, hasAnotherFrame(data, end));
        }
        throw new ImageException("GIF: the file has no image.");
    }

    private static byte[] table(byte[] data, int position, int flags) {
        int end = position + 3 * (1 << ((flags & 7) + 1));
        if (end > data.length) {
            throw new IndexOutOfBoundsException("the colour table is cut off");
        }
        return Arrays.copyOfRange(data, position, end);
    }

    private static byte[] greys() {
        byte[] greys = new byte[768];
        for (int i = 0; i < greys.length; i++) {
            greys[i] = (byte) (i / 3);
        }
        return greys;
    }

    private static boolean hasAnotherFrame(byte[] data, int start) {
        int position = start;
        while (position < data.length) {
            int block = data[position++];
            if (block == 0x2C) {
                return true;
            }
            if (block != 0x21 || position >= data.length) {
                return false;
            }
            position = skipSubBlocks(data, position + 1);
        }
        return false;
    }

    private static int skipSubBlocks(byte[] data, int start) {
        int position = start;
        while (position < data.length && data[position] != 0) {
            position += (data[position] & 0xFF) + 1;
        }
        return Math.min(position + 1, data.length);
    }

    /** GIF LZW (codes least significant bit first, in sub-blocks) up to {@code count} indices. */
    private static byte[] lzw(byte[] data, int start, int stop, int minimum, int count) {
        if (minimum < 1 || minimum > 11) {
            throw new ImageException("GIF: the LZW code size is not valid.");
        }
        // The sub-blocks joined: a length byte before each.
        ByteArrayOutputStream joined = new ByteArrayOutputStream(Math.max(0, stop - start));
        for (int i = start; i < stop && data[i] != 0; i += (data[i] & 0xFF) + 1) {
            joined.write(data, i + 1, Math.min(data[i] & 0xFF, stop - i - 1));
        }
        byte[] bytes = joined.toByteArray();
        byte[] output = new byte[count];
        int written = 0;
        int clear = 1 << minimum;
        int end = clear + 1;
        int size = minimum + 1;
        int next = clear + 2;
        int old = -1;
        int first = 0;
        short[] prefix = new short[4096];
        byte[] suffix = new byte[4096];
        byte[] stack = new byte[4097];
        for (int c = 0; c < clear; c++) {
            suffix[c] = (byte) c;
        }
        long bitPosition = 0;
        long totalBits = bytes.length * 8L;
        while (written < count && bitPosition + size <= totalBits) {
            int code = 0;
            for (int b = 0; b < size; b++, bitPosition++) {
                code |= (bytes[(int) (bitPosition >> 3)] >> (int) (bitPosition & 7) & 1) << b;
            }
            if (code == clear) {
                size = minimum + 1;
                next = clear + 2;
                old = -1;
                continue;
            }
            if (code == end) {
                break;
            }
            if (old == -1) {
                if (code >= clear) {
                    break;
                }
                output[written++] = (byte) code;
                old = code;
                first = code;
                continue;
            }
            int incoming = code;
            int top = 0;
            if (code >= next) {
                if (code > next) {
                    break;
                }
                stack[top++] = (byte) first;
                code = old;
            }
            while (code >= clear) {
                stack[top++] = suffix[code];
                code = prefix[code];
            }
            first = suffix[code];
            stack[top++] = (byte) first;
            while (top > 0 && written < count) {
                output[written++] = stack[--top];
            }
            if (next < 4096) {
                prefix[next] = (short) old;
                suffix[next] = (byte) first;
                next++;
                if (next == 1 << size && size < 12) {
                    size++;
                }
            }
            old = incoming;
        }
        return output;
    }
}
