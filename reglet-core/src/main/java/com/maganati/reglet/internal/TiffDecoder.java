package com.maganati.reglet.internal;

import com.maganati.reglet.ImageException;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.internal.ImageReading.Raster;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Baseline TIFF and the common extensions: the first image, strips or tiles, no/PackBits/LZW/Deflate compression with the
 * horizontal predictor, white- or black-is-zero grey, palette, RGB, CMYK, 1–16 bits, extra alpha samples.
 */
final class TiffDecoder {
    private static final Set<Integer> USED_TAGS = Set.of(256, 257, 258, 259, 262, 266, 273, 274, 277, 278, 279, 284, 317, 320, 322, 323, 324, 325, 338, 339);
    private static final long[] NONE = {};

    private final byte[] data;
    private final boolean little;
    private final Map<Integer, long[]> tags = new HashMap<>();

    private TiffDecoder(byte[] data) {
        this.data = data;
        this.little = data[0] == 'I';
    }

    static Raster decode(byte[] data, ReaderGuard.MediaBudget media) throws DataFormatException {
        return new TiffDecoder(data).decode(media);
    }

    private int u16(long offset) {
        int at = Math.toIntExact(offset);
        return little ? LittleEndian.u16(data, at) : (data[at] & 0xFF) << 8 | data[at + 1] & 0xFF;
    }

    private long u32(long offset) {
        return little ? LittleEndian.u32(data, Math.toIntExact(offset)) : (long) u16(offset) << 16 | u16(offset + 2);
    }

    private long one(int tag, long fallback) {
        long[] value = tags.get(tag);
        return value != null && value.length > 0 ? value[0] : fallback;
    }

    private void readTags(long ifd, int count) {
        // Only the tags the decoder uses, each once (the first, as libtiff): a directory of many large arrays must not
        // be read whole.
        for (int i = 0; i < count; i++) {
            long entry = ifd + 2 + i * 12L;
            int tag = u16(entry);
            if (!USED_TAGS.contains(tag) || tags.containsKey(tag)) {
                continue;
            }
            long values = u32(entry + 4);
            int size = switch (u16(entry + 2)) {
                case 1, 2, 6, 7 -> 1;
                case 3, 8 -> 2;
                case 4, 9 -> 4;
                default -> 0;
            };
            // Offsets and byte counts are 16 or 32 bits wide; of the other tags only as many values as they can mean are
            // kept (8 samples, a colour map of 3 × 65,536): twenty tags of bytes over the whole file took 80 times it.
            boolean blocks = tag == 273 || tag == 279 || tag == 324 || tag == 325;
            if (size == 0 || values > data.length / size || (blocks && size == 1)) {
                continue;
            }
            long at = size * values <= 4 ? entry + 8 : u32(entry + 8);
            long[] array = new long[(int) (blocks ? values : Math.min(values, tag == 320 ? 3 << 16 : 8))];
            for (int v = 0; v < array.length; v++) {
                array[v] = switch (size) {
                    case 1 -> data[Math.toIntExact(at + v)] & 0xFF;
                    case 2 -> u16(at + v * 2L);
                    default -> u32(at + v * 4L);
                };
            }
            tags.put(tag, array);
        }
    }

    private Raster decode(ReaderGuard.MediaBudget media) throws DataFormatException {
        long ifd = u32(4);
        int count = u16(ifd);
        if (count > 4096) {
            throw new ImageException("TIFF: the directory has too many entries.");
        }
        readTags(ifd, count);
        boolean more = u32(ifd + 2 + count * 12L) != 0;
        long width = one(256, 0);
        long height = one(257, 0);
        byte[] pixels = ImageReading.allocate(width, height, media);
        long compression = one(259, 1);
        int photometric = (int) Math.min(one(262, 1), Integer.MAX_VALUE);
        long samplesValue = one(277, 1);
        long bitsValue = one(258, 1);
        long predictor = one(317, 1);
        if (one(284, 1) != 1) {
            throw new ImageException("TIFF: separate planes are not decoded.");
        }
        long sampleFormat = one(339, 1);
        boolean knownBits = bitsValue == 1 || bitsValue == 2 || bitsValue == 4 || bitsValue == 8 || bitsValue == 16;
        if (sampleFormat != 1 && sampleFormat != 2 || !knownBits || samplesValue < 1 || samplesValue > 8) {
            throw new ImageException("TIFF: " + (int) bitsValue + "-bit samples of this format are not decoded.");
        }
        int samples = (int) samplesValue;
        int bits = (int) bitsValue;
        if (compression != 1 && compression != 5 && compression != 8 && compression != 32946 && compression != 32773) {
            throw new ImageException("TIFF: compression " + compression + " (such as JPEG or fax) is not decoded.");
        }
        if (photometric != 0 && photometric != 1 && photometric != 2 && photometric != 3 && photometric != 5) {
            throw new ImageException("TIFF: the colour model " + one(262, 1) + " is not decoded.");
        }
        int colorSamples = photometric == 2 ? 3 : photometric == 5 ? 4 : 1;
        if (samples < colorSamples) {
            throw new ImageException("TIFF: fewer samples than the colour model needs.");
        }
        long extra = one(338, samples > colorSamples ? 2 : 0);
        boolean hasAlpha = samples > colorSamples && (extra == 1 || extra == 2);
        long[] colorMap = tags.get(320);

        // Strips are tiles as wide as the image.
        long blockWidth = width;
        long blockHeight = Math.min(one(278, height), height);
        long[] offsets = tags.getOrDefault(273, NONE);
        long[] counts = tags.getOrDefault(279, NONE);
        if (tags.containsKey(324)) {
            blockWidth = one(322, 0);
            blockHeight = one(323, 0);
            offsets = tags.get(324);
            counts = tags.getOrDefault(325, NONE);
        }
        if (blockWidth == 0 || blockHeight == 0 || offsets.length == 0) {
            throw new ImageException("TIFF: the image data is not described.");
        }
        // Without byte counts (as libtiff allows) a strip may run to the end of the file; it is decoded only as far as needed.
        if (counts.length < offsets.length) {
            // A strip ends where the next one begins, the last at the end of the file.
            long[] sorted = Arrays.stream(offsets).distinct().sorted().toArray();
            counts = Arrays.stream(offsets).map(offset -> {
                int next = Arrays.binarySearch(sorted, offset) + 1;
                return next < sorted.length ? sorted[next] - offset : Math.max(0, data.length - offset);
            }).toArray();
        }
        // Tiles may reach past the image to a multiple of 16; far beyond is not an image.
        if (blockWidth > width + 4096 || blockHeight > height + 4096) {
            throw new ImageException("TIFF: the tiles are far larger than the image.");
        }
        // A tile is allocated whole: its size is bounded like the image's.
        if (blockWidth * blockHeight > ResourceLimits.DEFAULT.maxImagePixels()) {
            throw new ImageException("TIFF: a strip or tile exceeds the pixel limit.");
        }
        int[] values = new int[8];
        long across = (width + blockWidth - 1) / blockWidth;
        long rowBytes = (blockWidth * samples * bits + 7) / 8;
        long fillOrder = one(266, 1);
        long copied = 0;
        for (int block = 0; block < offsets.length; block++) {
            long x0 = block % across * blockWidth;
            long y0 = block / across * blockHeight;
            if (y0 >= height) {
                break;
            }
            long start = offsets[block];
            if (start >= data.length) {
                continue;
            }
            int length = (int) Math.min(counts[block], data.length - start);
            // Only the rows inside the image are decoded.
            long rows = Math.min(blockHeight, height - y0);
            byte[] source = data;
            int offset = (int) start;
            // Strips may share their bytes: what is copied or decompressed is bounded, or many strips over one long run
            // would be quadratic (packed and LZW data can be read to its end without giving a pixel).
            if (fillOrder == 2 || compression != 1) {
                copied += length;
                if (copied > 4L * data.length + 65536) {
                    throw new ImageException("TIFF: the strips overlap too much.");
                }
            }
            if (fillOrder == 2) {
                // Bits from least to most significant in each byte.
                source = Arrays.copyOfRange(data, offset, offset + length);
                for (int b = 0; b < source.length; b++) {
                    source[b] = (byte) (Integer.reverse(source[b]) >>> 24);
                }
                offset = 0;
            }
            byte[] raw = decompress(source, offset, length, compression, Math.toIntExact(rowBytes * rows));
            if (predictor == 2) {
                undoPredictor(raw, (int) rowBytes, (int) rows, samples, bits);
            }
            for (int y = 0; y < rows; y++) {
                int rowStart = (int) (y * rowBytes);
                for (int x = 0; x < blockWidth && x0 + x < width; x++) {
                    int p = (int) ((y0 + y) * width + x0 + x) * 4;
                    for (int s = 0; s < samples; s++) {
                        values[s] = sample(raw, rowStart, (long) x * samples + s, bits);
                    }
                    // A palette is indexed by the stored value, not by one scaled to 8 bits.
                    if (photometric == 3) {
                        values[0] = index(raw, rowStart, (long) x * samples, bits);
                    }
                    color(values, photometric, bits, colorMap, pixels, p);
                    if (hasAlpha) {
                        int a = values[colorSamples];
                        pixels[p + 3] = (byte) a;
                        // Associated alpha: the colour was multiplied by it.
                        if (extra == 1 && a > 0 && a < 255) {
                            for (int c = 0; c < 3; c++) {
                                pixels[p + c] = (byte) Math.min(255, (pixels[p + c] & 0xFF) * 255 / a);
                            }
                        }
                    }
                }
            }
        }
        return orient(pixels, (int) width, (int) height, one(274, 1), hasAlpha, more);
    }

    /**
     * The pixels turned upright as the Orientation tag says (1: rows from the top, columns from the left; 2–8 the mirrored
     * and rotated variants).
     */
    private static Raster orient(byte[] pixels, int width, int height, long orientation, boolean hasAlpha, boolean more) {
        if (orientation < 2 || orientation > 8) {
            return new Raster(width, height, pixels, hasAlpha, more);
        }
        int outWidth = orientation >= 5 ? height : width;
        int outHeight = orientation >= 5 ? width : height;
        byte[] result = new byte[pixels.length];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                // Stored row y, column x is shown at (tx, ty).
                int tx = switch ((int) orientation) {
                    case 2, 3 -> width - 1 - x;
                    case 4 -> x;
                    case 6, 7 -> height - 1 - y;
                    default -> y;
                };
                int ty = switch ((int) orientation) {
                    case 2 -> y;
                    case 3, 4 -> height - 1 - y;
                    case 5, 6 -> x;
                    default -> width - 1 - x;
                };
                System.arraycopy(pixels, (y * width + x) * 4, result, (ty * outWidth + tx) * 4, 4);
            }
        }
        return new Raster(outWidth, outHeight, result, hasAlpha, more);
    }

    /** The stored value of sample {@code index} of a row (a palette index). */
    private int index(byte[] raw, int rowStart, long index, int bits) {
        long bit = index * bits;
        int at = (int) (rowStart + bit / 8);
        if (at >= raw.length) {
            return 0;
        }
        return switch (bits) {
            case 8 -> raw[at] & 0xFF;
            case 16 -> at + 1 < raw.length ? stored16(raw, at) : 0;
            default -> (raw[at] & 0xFF) >> (int) (8 - bits - bit % 8) & ((1 << bits) - 1);
        };
    }

    private int stored16(byte[] raw, int at) {
        return little ? raw[at] & 0xFF | (raw[at + 1] & 0xFF) << 8 : (raw[at] & 0xFF) << 8 | raw[at + 1] & 0xFF;
    }

    /** Sample {@code index} of a row, scaled to 8 bits. */
    private int sample(byte[] raw, int rowStart, long index, int bits) {
        int value = index(raw, rowStart, index, bits);
        return switch (bits) {
            case 8 -> value;
            case 16 -> value >> 8;
            default -> value * 255 / ((1 << bits) - 1);
        };
    }

    /** A pixel from its samples (scaled to 8 bits; for a palette the stored index). */
    private static void color(int[] values, int photometric, int bits, long[] colorMap, byte[] pixels, int p) {
        switch (photometric) {
            case 0, 1 -> {
                byte grey = (byte) (photometric == 0 ? 255 - values[0] : values[0]);
                pixels[p] = grey;
                pixels[p + 1] = grey;
                pixels[p + 2] = grey;
            }
            case 3 -> {
                int entries = 1 << bits;
                if (colorMap != null && colorMap.length >= 3 * entries && values[0] < entries) {
                    for (int c = 0; c < 3; c++) {
                        pixels[p + c] = (byte) (colorMap[c * entries + values[0]] >> 8);
                    }
                }
            }
            case 5 -> {
                for (int c = 0; c < 3; c++) {
                    pixels[p + c] = (byte) ((255 - values[c]) * (255 - values[3]) / 255);
                }
            }
            default -> {
                for (int c = 0; c < 3; c++) {
                    pixels[p + c] = (byte) values[c];
                }
            }
        }
        pixels[p + 3] = (byte) 255;
    }

    private void undoPredictor(byte[] raw, int rowBytes, int rows, int samples, int bits) {
        if (bits != 8 && bits != 16) {
            return;
        }
        for (int row = 0; row < rows; row++) {
            int start = row * rowBytes;
            if (bits == 8) {
                for (int i = start + samples; i < start + rowBytes; i++) {
                    raw[i] += raw[i - samples];
                }
                continue;
            }
            for (int i = start + samples * 2; i + 1 < start + rowBytes; i += 2) {
                int sum = stored16(raw, i - samples * 2) + stored16(raw, i);
                raw[i] = (byte) (little ? sum : sum >> 8);
                raw[i + 1] = (byte) (little ? sum >> 8 : sum);
            }
        }
    }

    /** One strip or tile, decompressed to at most {@code expected} bytes. */
    private static byte[] decompress(byte[] source, int offset, int length, long compression, int expected) throws DataFormatException {
        byte[] output = new byte[expected];
        if (compression == 1) {
            System.arraycopy(source, offset, output, 0, Math.min(length, expected));
        } else if (compression == 32773) {
            packBits(source, offset, offset + length, output);
        } else if (compression == 5) {
            lzw(source, offset, length, output);
        } else {
            // Read in place: strips that share their bytes must not copy them each time.
            Inflater inflater = new Inflater();
            try {
                inflater.setInput(source, offset, length);
                int read = 0;
                int n;
                while (read < output.length && (n = inflater.inflate(output, read, output.length - read)) > 0) {
                    read += n;
                }
                if (inflater.needsDictionary()) {
                    throw new DataFormatException("a preset dictionary");
                }
            } finally {
                inflater.end();
            }
        }
        return output;
    }

    private static void packBits(byte[] data, int start, int end, byte[] output) {
        int i = start;
        int o = 0;
        while (i < end && o < output.length) {
            int n = data[i++];
            if (n >= 0) {
                for (int k = 0; k <= n && i < end && o < output.length; k++) {
                    output[o++] = data[i++];
                }
            } else if (n != -128 && i < end) {
                byte value = data[i++];
                for (int k = 0; k < 1 - n && o < output.length; k++) {
                    output[o++] = value;
                }
            }
        }
    }

    /** TIFF LZW: codes most significant bit first, 9 to 12 bits, one code early. */
    private static void lzw(byte[] data, int start, int length, byte[] output) {
        if (length >= 2 && data[start] == 0 && (data[start + 1] & 1) != 0) {
            throw new ImageException("TIFF: the old LZW variant is not decoded.");
        }
        short[] prefix = new short[4096];
        byte[] suffix = new byte[4096];
        byte[] stack = new byte[4097];
        for (int c = 0; c < 256; c++) {
            suffix[c] = (byte) c;
        }
        int size = 9;
        int next = 258;
        int old = -1;
        int first = 0;
        int o = 0;
        long bit = 0;
        long totalBits = length * 8L;
        while (o < output.length && bit + size <= totalBits) {
            int code = 0;
            for (int b = 0; b < size; b++, bit++) {
                code = code << 1 | data[start + (int) (bit >> 3)] >> (7 - (int) (bit & 7)) & 1;
            }
            if (code == 256) {
                size = 9;
                next = 258;
                old = -1;
                continue;
            }
            if (code == 257) {
                break;
            }
            if (old == -1) {
                if (code > 255) {
                    break;
                }
                output[o++] = (byte) code;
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
            while (code > 257) {
                stack[top++] = suffix[code];
                code = prefix[code];
            }
            first = suffix[code];
            stack[top++] = (byte) first;
            while (top > 0 && o < output.length) {
                output[o++] = stack[--top];
            }
            if (next < 4096) {
                prefix[next] = (short) old;
                suffix[next] = (byte) first;
                next++;
                if (next + 1 == 1 << size && size < 12) {
                    size++;
                }
            }
            old = incoming;
        }
    }
}
