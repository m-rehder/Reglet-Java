package com.maganati.reglet.imaging;

import com.maganati.reglet.ImageException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The JBIG2Decode filter (ITU-T T.88, ADR-0053 phase 7d): generic regions (arithmetic with typical prediction and
 * adaptive template pixels, or MMR), refinement regions, symbol dictionaries and text regions (arithmetic or Huffman,
 * with refinement and aggregation, standard and custom tables), pattern dictionaries and halftone regions, striped
 * pages of unknown height and global segments ({@code /JBIG2Globals}). The output is one bit a pixel, rows of whole
 * bytes, 0 for black as PDF wants it. Damaged or unsupported data ends decoding there: the page as decoded so far is
 * kept.
 */
final class Jbig2Decoder {
    /** Decodes an embedded JBIG2 stream (and its global segments) into an image of the given size. */
    static byte[] decode(byte[] data, byte[] globals, int width, int height, long maxPixels, long maxWork, long[] work) {
        var decoder = new Decoding(maxPixels, maxWork);
        try {
            if (globals != null) {
                decoder.read(globals);
            }

            decoder.read(data);
        } catch (RuntimeException exception) {
            // Data cut short or damaged: what was decoded stays. A limit exceeded leaves the image out.
        }

        work[0] = decoder.work;
        return decoder.exceeded ? null : decoder.output(width, height);
    }

    /** A bilevel bitmap, a byte a pixel (1 for black); pixels outside read as 0. */
    private static final class Bitmap {
        final int width;
        int height;
        byte[] pixels;

        Bitmap(int width, int height, Decoding owner) {
            this(width, height, owner, 0);
        }

        Bitmap(int width, int height, Decoding owner, int fill) {
            // A bitmap of no width still costs its rows (they are walked).
            if (width < 0 || height < 0 || (long) Math.max(width, 1) * Math.max(height, 1) > owner.maxPixels) {
                throw owner.tooLarge();
            }

            // 256 for the bitmap itself: millions of bitmaps of one pixel take memory their pixels do not pay for.
            owner.spend(256 + (long) Math.max(width, 1) * Math.max(height, 1));
            this.width = width;
            this.height = height;
            this.pixels = new byte[Math.multiplyExact(width, height)];
            if (fill != 0) {
                Arrays.fill(this.pixels, (byte) fill);
            }
        }

        int get(int x, int y) {
            return x >= 0 && x < width && y >= 0 && y < height ? (this.pixels[y * this.width + x] & 0xFF) : 0;
        }

        /** Draws {@code source} with its top left at (x, y): 0 OR, 1 AND, 2 XOR, 3 XNOR, 4 REPLACE. */
        void combine(Bitmap source, int x, int y, int op) {
            var left = Math.max(0, -x);
            var right = Math.min(source.width, this.width - x);
            for (var row = Math.max(0, -y); row < source.height && row + y < this.height; row++) {
                var from = row * source.width;
                var to = (row + y) * this.width + x;
                for (var column = left; column < right; column++) {
                    int value = source.pixels[from + column];
                    int pixel = this.pixels[to + column];
                    this.pixels[to + column] = (byte) switch (op) {
                        case 0 -> pixel | value;
                        case 1 -> pixel & value;
                        case 2 -> pixel ^ value;
                        case 3 -> 1 - (pixel ^ value);
                        default -> value;
                    };
                }
            }
        }

        /** Grows the bitmap to {@code height} rows (a striped page of unknown height). */
        void grow(int height, int fill, Decoding owner) {
            if (height <= this.height) {
                return;
            }

            if ((long) width * height > owner.maxPixels) {
                throw owner.tooLarge();
            }

            owner.spend((long) width * (height - this.height));
            var pixels = new byte[Math.multiplyExact(width, height)];
            System.arraycopy(this.pixels, 0, pixels, 0, this.pixels.length);
            if (fill != 0) {
                Arrays.fill(pixels, this.pixels.length, pixels.length, (byte) fill);
            }

            this.pixels = pixels;
            this.height = height;
        }

        Bitmap part(int x, int y, int width, int height, Decoding owner) {
            var part = new Bitmap(width, height, owner);
            for (var row = 0; row < height; row++) {
                for (var column = 0; column < width; column++) {
                    part.pixels[row * width + column] = (byte) get(x + column, y + row);
                }
            }

            return part;
        }
    }

    /**
     * The MQ arithmetic decoder (T.88 annex E, also JPEG 2000's in T.800 annex C); a context is a byte: its state
     * index times 2 plus its MPS.
     */
    static final class Arithmetic {
        private static final int[] QE = {
            0x5601, 0x3401, 0x1801, 0x0AC1, 0x0521, 0x0221, 0x5601, 0x5401, 0x4801, 0x3801, 0x3001, 0x2401, 0x1C01, 0x1601,
            0x5601, 0x5401, 0x5101, 0x4801, 0x3801, 0x3401, 0x3001, 0x2801, 0x2401, 0x2201, 0x1C01, 0x1801, 0x1601, 0x1401,
            0x1201, 0x1101, 0x0AC1, 0x09C1, 0x08A1, 0x0521, 0x0441, 0x02A1, 0x0221, 0x0141, 0x0111, 0x0085, 0x0049, 0x0025,
            0x0015, 0x0009, 0x0005, 0x0001, 0x5601,
        };

        private static final byte[] NEXT_MPS = {
            1, 2, 3, 4, 5, 38, 7, 8, 9, 10, 11, 12, 13, 29, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31,
            32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 45, 46,
        };

        private static final byte[] NEXT_LPS = {
            1, 6, 9, 12, 29, 33, 6, 14, 14, 14, 17, 18, 20, 21, 14, 14, 15, 16, 17, 18, 19, 19, 20, 21, 22, 23, 24, 25, 26, 27,
            28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 46,
        };

        private final byte[] data;
        private final int end;
        private int position;
        private int c;
        private int a;
        private int ct;

        Arithmetic(byte[] data, int start, int end) {
            this.data = data;
            this.position = start;
            this.end = end;
            c = (byteAt(this.position) ^ 0xFF) << 16;
            byteIn();
            c <<= 7;
            ct -= 7;
            a = 0x8000;
        }

        // Past the end of the data the decoder reads 0xFF, as T.88 asks.
        private int byteAt(int position) {
            return position < this.end ? (this.data[position] & 0xFF) : 0xFF;
        }

        private void byteIn() {
            if (byteAt(this.position) == 0xFF) {
                if (byteAt(this.position + 1) > 0x8F) {
                    ct = 8;
                } else {
                    this.position++;
                    c += 0xFE00 - (byteAt(this.position) << 9);
                    ct = 7;
                }
            } else {
                this.position++;
                c += 0xFF00 - (byteAt(this.position) << 8);
                ct = 8;
            }
        }

        int decode(byte[] contexts, int cx) {
            var state = (contexts[cx] & 0xFF);
            var index = state >> 1;
            var mps = state & 1;
            var qe = QE[index];
            int bit;
            a -= qe;
            if (c >>> 16 < a) {
                if ((a & 0x8000) != 0) {
                    return mps;
                }

                // MPS exchange.
                if (a < qe) {
                    bit = 1 - mps;
                    contexts[cx] = (byte) ((NEXT_LPS[index] & 0xFF) << 1 | ((index == 0 || index == 6 || index == 14) ? 1 - mps : mps));
                } else {
                    bit = mps;
                    contexts[cx] = (byte) ((NEXT_MPS[index] & 0xFF) << 1 | mps);
                }
            } else {
                // LPS exchange.
                c -= a << 16;
                if (a < qe) {
                    bit = mps;
                    contexts[cx] = (byte) ((NEXT_MPS[index] & 0xFF) << 1 | mps);
                } else {
                    bit = 1 - mps;
                    contexts[cx] = (byte) ((NEXT_LPS[index] & 0xFF) << 1 | ((index == 0 || index == 6 || index == 14) ? 1 - mps : mps));
                }

                a = qe;
            }

            do {
                if (ct == 0) {
                    byteIn();
                }

                a <<= 1;
                c <<= 1;
                ct--;
            } while ((a & 0x8000) == 0);

            return bit;
        }

        /** The integer decoding procedure (annex A.2); {@code Long.MIN_VALUE} for OOB. */
        long integer(byte[] contexts) {
            var previous = new int[] {1};
            var sign = bit(contexts, previous);
            long value = bit(contexts, previous) == 0 ? bits(contexts, previous, 2)
                : bit(contexts, previous) == 0 ? bits(contexts, previous, 4) + 4
                : bit(contexts, previous) == 0 ? bits(contexts, previous, 6) + 20
                : bit(contexts, previous) == 0 ? bits(contexts, previous, 8) + 84
                : bit(contexts, previous) == 0 ? bits(contexts, previous, 12) + 340
                : bits(contexts, previous, 32) + 4436;
            return sign == 0 ? value : value == 0 ? Long.MIN_VALUE : -value;
        }

        private int bit(byte[] contexts, int[] previous) {
            var bit = decode(contexts, previous[0]);
            previous[0] = previous[0] < 256 ? previous[0] << 1 | bit : ((previous[0] << 1 | bit) & 511) | 256;
            return bit;
        }

        private long bits(byte[] contexts, int[] previous, int count) {
            long value = 0;
            for (var index = 0; index < count; index++) {
                value = value << 1 | bit(contexts, previous);
            }

            return value;
        }

        /** The symbol ID decoding procedure (annex A.3). */
        int id(byte[] contexts, int length) {
            var previous = 1;
            for (var index = 0; index < length; index++) {
                previous = previous << 1 | decode(contexts, previous);
            }

            return previous - (1 << length);
        }
    }

    /** A Huffman table (T.88 annex B): lines of prefix length, range length and range low. */
    private static final class Huffman {
        private static final int NORMAL = 0;
        private static final int LOWER = 1;
        private static final int OUT_OF_BAND = 2;

        /** A line: prefix length, range length, range low and kind. */
        private record Line(int prefixLength, int rangeLength, long low, int kind) {}

        // By prefix length (upper half) and code.
        private final Map<Long, Line> codes = new HashMap<>();
        private final int longest;

        /** A table from its lines in table order: prefix length, range length, low (or kind for OOB and lower). */
        Huffman(List<Line> lines) {
            // Codes by prefix length, in table order within a length (B.3).
            var longest = lines.stream().mapToInt(Line::prefixLength).max().orElseThrow();
            if (longest > 32) {
                throw new ImageException("JBIG2: a Huffman table has codes longer than 32 bits.");
            }

            int first = 0;
            var counts = new int[longest + 1];
            for (var line : lines) {
                counts[line.prefixLength]++;
            }

            for (var length = 1; length <= longest; length++) {
                first = (first + (length > 1 ? counts[length - 1] : 0)) << 1;
                var code = first;
                for (var line : lines) {
                    if (line.prefixLength == length) {
                        codes.put(key(length, code++), line);
                    }
                }
            }

            this.longest = longest;
        }

        private static long key(int length, int code) {
            return (long) length << 32 | code & 0xFFFFFFFFL;
        }

        /** A value; {@code Long.MIN_VALUE} for OOB. */
        long decode(BitReader reader) {
            int code = 0;
            for (var length = 1; length <= this.longest; length++) {
                code = code << 1 | reader.bit();
                var line = codes.get(key(length, code));
                if (line != null) {
                    return switch (line.kind) {
                        case OUT_OF_BAND -> Long.MIN_VALUE;
                        case LOWER -> line.low - reader.bits(32);
                        default -> line.low + reader.bits(line.rangeLength);
                    };
                }
            }

            throw new ImageException("JBIG2: a Huffman code is not in its table.");
        }

        // The standard tables B.1 to B.15 (T.88 annex B), in table order; the lower range lines are marked, the upper
        // range lines are ordinary lines with 32 range bits.
        private static Huffman standard(int[][] lines) {
            return standard(lines, 0, 0, 0);
        }

        private static Huffman standard(int[][] lines, int lowerPrefix, long lowerLow, int outOfBandPrefix) {
            // The lower range line comes before the upper one (the last line given): where their prefixes are as long, B.3
            // gives the lower the smaller code.
            var all = new ArrayList<Line>();
            for (var line : lines) {
                all.add(new Line(line[0], line[1], line[2], NORMAL));
            }

            if (lowerPrefix > 0) {
                all.add(all.size() - 1, new Line(lowerPrefix, 32, lowerLow, LOWER));
            }

            if (outOfBandPrefix > 0) {
                all.add(new Line(outOfBandPrefix, 0, 0, OUT_OF_BAND));
            }

            return new Huffman(all);
        }

        static final Huffman B1 = standard(new int[][] {{1, 4, 0}, {2, 8, 16}, {3, 16, 272}, {3, 32, 65808}});
        static final Huffman B2 = standard(new int[][] {{1, 0, 0}, {2, 0, 1}, {3, 0, 2}, {4, 3, 3}, {5, 6, 11}, {6, 32, 75}}, 0, 0, 6);
        static final Huffman B3 = standard(new int[][] {{8, 8, -256}, {1, 0, 0}, {2, 0, 1}, {3, 0, 2}, {4, 3, 3}, {5, 6, 11}, {7, 32, 75}}, 8, -257, 6);
        static final Huffman B4 = standard(new int[][] {{1, 0, 1}, {2, 0, 2}, {3, 0, 3}, {4, 3, 4}, {5, 6, 12}, {5, 32, 76}});
        static final Huffman B5 = standard(new int[][] {{7, 8, -255}, {1, 0, 1}, {2, 0, 2}, {3, 0, 3}, {4, 3, 4}, {5, 6, 12}, {6, 32, 76}}, 7, -256, 0);
        static final Huffman B6 = standard(new int[][] {{5, 10, -2048}, {4, 9, -1024}, {4, 8, -512}, {4, 7, -256}, {5, 6, -128}, {5, 5, -64}, {4, 5, -32}, {2, 7, 0}, {3, 7, 128}, {3, 8, 256}, {4, 9, 512}, {4, 10, 1024}, {6, 32, 2048}}, 6, -2049, 0);
        static final Huffman B7 = standard(new int[][] {{4, 9, -1024}, {3, 8, -512}, {4, 7, -256}, {5, 6, -128}, {5, 5, -64}, {4, 5, -32}, {4, 5, 0}, {5, 5, 32}, {5, 6, 64}, {4, 7, 128}, {3, 8, 256}, {3, 9, 512}, {3, 10, 1024}, {5, 32, 2048}}, 5, -1025, 0);
        static final Huffman B8 = standard(new int[][] {{8, 3, -15}, {9, 1, -7}, {8, 1, -5}, {9, 0, -3}, {7, 0, -2}, {4, 0, -1}, {2, 1, 0}, {5, 0, 2}, {6, 0, 3}, {3, 4, 4}, {6, 1, 20}, {4, 4, 22}, {4, 5, 38}, {5, 6, 70}, {5, 7, 134}, {6, 7, 262}, {7, 8, 390}, {6, 10, 646}, {9, 32, 1670}}, 9, -16, 2);
        static final Huffman B9 = standard(new int[][] {{8, 4, -31}, {9, 2, -15}, {8, 2, -11}, {9, 1, -7}, {7, 1, -5}, {4, 1, -3}, {3, 1, -1}, {3, 1, 1}, {5, 1, 3}, {6, 1, 5}, {3, 5, 7}, {6, 2, 39}, {4, 5, 43}, {4, 6, 75}, {5, 7, 139}, {5, 8, 267}, {6, 8, 523}, {7, 9, 779}, {6, 11, 1291}, {9, 32, 3339}}, 9, -32, 2);
        static final Huffman B10 = standard(new int[][] {{7, 4, -21}, {8, 0, -5}, {7, 0, -4}, {5, 0, -3}, {2, 2, -2}, {5, 0, 2}, {6, 0, 3}, {7, 0, 4}, {8, 0, 5}, {2, 6, 6}, {5, 5, 70}, {6, 5, 102}, {6, 6, 134}, {6, 7, 198}, {6, 8, 326}, {6, 9, 582}, {6, 10, 1094}, {7, 11, 2118}, {8, 32, 4166}}, 8, -22, 2);
        static final Huffman B11 = standard(new int[][] {{1, 0, 1}, {2, 1, 2}, {4, 0, 4}, {4, 1, 5}, {5, 1, 7}, {5, 2, 9}, {6, 2, 13}, {7, 2, 17}, {7, 3, 21}, {7, 4, 29}, {7, 5, 45}, {7, 6, 77}, {7, 32, 141}});
        static final Huffman B12 = standard(new int[][] {{1, 0, 1}, {2, 0, 2}, {3, 1, 3}, {5, 0, 5}, {5, 1, 6}, {6, 1, 8}, {7, 0, 10}, {7, 1, 11}, {7, 2, 13}, {7, 3, 17}, {7, 4, 25}, {8, 5, 41}, {8, 32, 73}});
        static final Huffman B13 = standard(new int[][] {{1, 0, 1}, {3, 0, 2}, {4, 0, 3}, {5, 0, 4}, {4, 1, 5}, {3, 3, 7}, {6, 1, 15}, {6, 2, 17}, {6, 3, 21}, {6, 4, 29}, {6, 5, 45}, {7, 6, 77}, {7, 32, 141}});
        static final Huffman B14 = standard(new int[][] {{3, 0, -2}, {3, 0, -1}, {1, 0, 0}, {3, 0, 1}, {3, 0, 2}});
        static final Huffman B15 = standard(new int[][] {{7, 4, -24}, {6, 2, -8}, {5, 1, -4}, {4, 0, -2}, {3, 0, -1}, {1, 0, 0}, {3, 0, 1}, {4, 0, 2}, {5, 1, 3}, {6, 2, 5}, {7, 4, 9}, {7, 32, 25}}, 7, -25, 0);

        /** A table from a code table segment (B.2). */
        static Huffman custom(byte[] data, int start, int end) {
            var reader = new BitReader(data, start, end);
            var flags = reader.bits(8);
            var outOfBand = (flags & 1) != 0;
            var prefixBits = (int) ((flags >> 1) & 7) + 1;
            var rangeBits = (int) ((flags >> 4) & 7) + 1;
            var low = (int) reader.bits(32);
            var high = (int) reader.bits(32);
            var lines = new ArrayList<Line>();
            long current = low;
            while (current < high) {
                var prefix = (int) reader.bits(prefixBits);
                var range = (int) reader.bits(rangeBits);
                if (range > 32 || lines.size() > 65536) {
                    throw new ImageException("JBIG2: a Huffman table is damaged.");
                }

                lines.add(new Line(prefix, range, current, NORMAL));
                current += 1L << range;
            }

            lines.add(new Line((int) reader.bits(prefixBits), 32, low - 1L, LOWER));
            lines.add(new Line((int) reader.bits(prefixBits), 32, high, NORMAL));
            if (outOfBand) {
                lines.add(new Line((int) reader.bits(prefixBits), 0, 0, OUT_OF_BAND));
            }

            lines.removeIf(line -> line.prefixLength <= 0);
            return new Huffman(lines);
        }

        /** A table of symbol ID codes from their lengths (7.4.3.1.7), each line one ID. */
        static Huffman ids(int[] lengths) {
            var lines = new ArrayList<Line>();
            for (var id = 0; id < lengths.length; id++) {
                if (lengths[id] > 0) {
                    lines.add(new Line(lengths[id], 0, id, NORMAL));
                }
            }

            return new Huffman(lines);
        }
    }

    /** Reads bits, most significant first; past the end it reads 0. */
    private static final class BitReader {
        private final byte[] data;
        private final int end;
        private long bit;

        BitReader(byte[] data, int start, int end) {
            this.data = data;
            this.bit = start * 8L;
            this.end = end;
        }

        int position() {
            return (int) ((this.bit + 7) / 8);
        }

        int bit() {
            var at = this.bit++;
            if (at / 8 >= end) {
                throw new ImageException("JBIG2: the data ends early.");
            }

            return ((data[(int) (at / 8)] & 0xFF) >> (7 - (int) (at % 8))) & 1;
        }

        long bits(int count) {
            long value = 0;
            for (var index = 0; index < count; index++) {
                value = value << 1 | (long) bit();
            }

            return value;
        }

        void align() {
            this.bit = (this.bit + 7) / 8 * 8;
        }

        void skip(int bytes) {
            this.bit = (position() + (long) bytes) * 8;
        }
    }

    /** The arithmetic integer contexts a text region uses (shared with a symbol dictionary's refinement). */
    private static final class IntegerContexts {
        final byte[] dh = new byte[512];
        final byte[] dw = new byte[512];
        final byte[] ex = new byte[512];
        final byte[] ai = new byte[512];
        final byte[] dt = new byte[512];
        final byte[] fs = new byte[512];
        final byte[] ds = new byte[512];
        final byte[] it = new byte[512];
        final byte[] ri = new byte[512];
        final byte[] rdw = new byte[512];
        final byte[] rdh = new byte[512];
        final byte[] rdx = new byte[512];
        final byte[] rdy = new byte[512];
        byte[] id = new byte[0];
    }

    private record SymbolDictionary(List<Bitmap> symbols, byte[] genericContexts, byte[] refinementContexts) {}

    /** The patterns of a pattern dictionary segment. */
    private record Patterns(List<Bitmap> bitmaps) {}

    private record Size(int width, int height) {}

    /** Reads the next integer, by a Huffman table or by arithmetic contexts. */
    private interface Integers {
        long decode(Huffman table, byte[] contexts);
    }

    /** The parameters of the text region decoding procedure (6.4). */
    private static final class TextRegion {
        boolean usesHuffman;
        boolean refine;
        int width;
        int height;
        long instances;
        int strips = 1;
        int logStrips;
        List<Bitmap> symbols = new ArrayList<>();
        int symbolCodeLength;
        Huffman symbolCodes;
        int defaultPixel;
        int combinationOperator;
        boolean transposed;
        int referenceCorner;
        int dsOffset;
        Huffman fs = Huffman.B6;
        Huffman ds = Huffman.B8;
        Huffman dt = Huffman.B11;
        Huffman rdw = Huffman.B15;
        Huffman rdh = Huffman.B15;
        Huffman rdx = Huffman.B15;
        Huffman rdy = Huffman.B15;
        Huffman rSize = Huffman.B1;
        int refinementTemplate;
        int[] refinementAt = {-1, -1, -1, -1};
    }

    private static final class Decoding {
        final long maxPixels;
        private final long maxWork;

        Decoding(long maxPixels, long maxWork) {
            this.maxPixels = maxPixels;
            this.maxWork = maxWork;
        }

        /** The most symbols one segment may refer to (a reference is eight bytes). */
        private static final int MAX_SYMBOLS = 4_000_000;

        long work;
        boolean exceeded;
        private final Map<Long, Object> segments = new HashMap<>();
        private Bitmap page;
        private int pageDefault;
        private boolean unknownHeight;
        private boolean ended;

        ImageException tooLarge() {
            exceeded = true;
            return new ImageException("JBIG2: a bitmap is larger than the limit allows.");
        }

        void spend(long units) {
            this.work += units;
            if (this.work > maxWork) {
                exceeded = true;
                throw new ImageException("JBIG2: the image takes more work than the limit allows.");
            }
        }

        /** The page cut or widened to the image's size: 1 bit a pixel, 0 for black. */
        byte[] output(int width, int height) {
            var rowBytes = (width + 7) / 8;
            var output = new byte[Math.multiplyExact(rowBytes, height)];
            Arrays.fill(output, (byte) 0xFF);
            if (page == null) {
                return output;
            }

            for (var y = 0; y < Math.min(height, page.height); y++) {
                for (var x = 0; x < Math.min(width, page.width); x++) {
                    if ((page.pixels[y * page.width + x] & 0xFF) != 0) {
                        output[y * rowBytes + x / 8] &= (byte) ~(0x80 >> (x % 8));
                    }
                }
            }

            return output;
        }

        /** Reads the segments of an embedded stream (7.2), headers and data in turn. */
        void read(byte[] data) {
            var position = 0;
            while (position + 11 <= data.length && !ended) {
                var number = u32(data, position);
                var flags = (data[position + 4] & 0xFF);
                var type = flags & 63;
                position += 5;
                var countByte = (data[position] & 0xFF);
                long count;
                if (countByte >> 5 == 7) {
                    count = u32(data, position) & 0x1FFFFFFF;
                    position += 4 + (int) ((count + 8) / 8);
                } else {
                    count = countByte >> 5;
                    position++;
                }

                var size = number <= 256 ? 1 : number <= 65536 ? 2 : 4;
                if (count > data.length) {
                    return;
                }

                var referred = new ArrayList<Long>((int) count);
                for (var index = 0; index < count; index++) {
                    referred.add(size == 1 ? (data[position] & 0xFF) : size == 2 ? (data[position] & 0xFF) << 8 | (data[position + 1] & 0xFF) : u32(data, position));
                    position += size;
                }

                position += (flags & 64) != 0 ? 4 : 1;
                var length = u32(data, position);
                position += 4;
                if (length == 0xFFFFFFFFL) {
                    // An immediate generic region of unknown length: up to its end marker and the row count (7.2.7).
                    if (type != 38 || position + 18 > data.length) {
                        return;
                    }

                    var mmr = ((data[position + 17] & 0xFF) & 1) != 0;
                    var end = position + 18;
                    while (end + 1 < data.length && !(mmr ? (data[end] & 0xFF) == 0 && (data[end + 1] & 0xFF) == 0 : (data[end] & 0xFF) == 0xFF && (data[end + 1] & 0xFF) == 0xAC)) {
                        end++;
                    }

                    length = end + 6 - position;
                }

                var stop = (int) Math.min(position + length, data.length);
                segment(number, type, referred, data, position, stop, u32(data, position - 4) == 0xFFFFFFFFL);
                position = stop;
            }
        }

        private static long u32(byte[] data, int at) {
            return (long) (data[at] & 0xFF) << 24 | (long) (data[at + 1] & 0xFF) << 16 | (long) (data[at + 2] & 0xFF) << 8 | (data[at + 3] & 0xFF);
        }

        private static int s32(byte[] data, int at) {
            return (int) u32(data, at);
        }

        private void segment(long number, int type, List<Long> referred, byte[] data, int start, int end, boolean unknownLength) {
            switch (type) {
                case 0:
                    segments.put(number, symbolDictionarySegment(referred, data, start, end));
                    break;
                case 4, 6, 7:
                    region(number, type == 4, textRegionSegment(referred, data, start, end), data, start);
                    break;
                case 16:
                    segments.put(number, patternDictionarySegment(data, start, end));
                    break;
                case 20, 22, 23:
                    region(number, type == 20, halftoneRegionSegment(referred, data, start, end), data, start);
                    break;
                case 36, 38, 39:
                    region(number, type == 36, genericRegionSegment(data, start, end, unknownLength), data, start);
                    break;
                case 40, 42, 43:
                    region(number, type == 40, refinementRegionSegment(referred, data, start, end), data, start);
                    break;
                case 48:
                    pageInformation(data, start);
                    break;
                case 49, 51:
                    ended = true;
                    break;
                case 50:
                    // The end of a stripe: a page of unknown height reaches at least that far.
                    if (unknownHeight && page != null) {
                        page.grow((int) Math.min(u32(data, start) + 1, Integer.MAX_VALUE), pageDefault, this);
                    }

                    break;
                case 53:
                    segments.put(number, Huffman.custom(data, start, end));
                    break;
                default:
                    break;
            }
        }

        private void pageInformation(byte[] data, int start) {
            var width = u32(data, start);
            var height = u32(data, start + 4);
            var flags = (data[start + 16] & 0xFF);
            pageDefault = (flags >> 2) & 1;
            unknownHeight = height == 0xFFFFFFFFL;
            if (unknownHeight) {
                height = 0;
            }

            if (width > Integer.MAX_VALUE || height > Integer.MAX_VALUE) {
                throw tooLarge();
            }

            page = new Bitmap((int) width, (int) height, this, pageDefault);
        }

        /** An intermediate region is kept for refinement; an immediate one is drawn on the page. */
        private void region(long number, boolean intermediate, Bitmap bitmap, byte[] data, int start) {
            if (intermediate) {
                segments.put(number, bitmap);
                return;
            }

            if (page == null) {
                return;
            }

            // Far outside the page is as good as outside (and keeps the arithmetic of combining in range).
            var x = Math.clamp(s32(data, start + 8), Integer.MIN_VALUE / 2, Integer.MAX_VALUE / 2);
            var y = Math.clamp(s32(data, start + 12), Integer.MIN_VALUE / 2, Integer.MAX_VALUE / 2);
            var op = (data[start + 16] & 0xFF) & 7;
            if (unknownHeight && (long) y + bitmap.height > page.height) {
                page.grow((int) Math.min((long) y + bitmap.height, Integer.MAX_VALUE), pageDefault, this);
            }

            spend((long) bitmap.width * bitmap.height);
            page.combine(bitmap, x, y, op);
        }

        private Size regionSize(byte[] data, int start) {
            var width = u32(data, start);
            var height = u32(data, start + 4);
            // Each side on its own first: the product of two 32-bit lengths can overflow.
            if (width > this.maxPixels || height > this.maxPixels || Math.max(width, 1) * Math.max(height, 1) > this.maxPixels) {
                throw tooLarge();
            }

            return new Size((int) width, (int) height);
        }

        private static int[] atPixels(byte[] data, int at, int count) {
            var pixels = new int[2 * count];
            for (var index = 0; index < 2 * count; index++) {
                pixels[index] = data[at + index];
            }

            return pixels;
        }

        private Bitmap genericRegionSegment(byte[] data, int start, int end, boolean unknownLength) {
            var size = regionSize(data, start);
            var width = size.width;
            var height = size.height;
            var flags = (data[start + 17] & 0xFF);
            var mmr = (flags & 1) != 0;
            var template = (flags >> 1) & 3;
            var typical = (flags & 8) != 0;
            var position = start + 18;
            var at = mmr ? new int[0] : atPixels(data, position, template == 0 ? 4 : 1);
            position += at.length;

            // A region of unknown length gives its rows at the end (7.4.6.4).
            var rows = unknownLength && end - position >= 4 ? u32(data, end - 4) : height;
            Bitmap bitmap;
            if (mmr) {
                var next = new int[] {position};
                bitmap = mmr(data, next, end, width, height);
            } else {
                bitmap = generic(new Arithmetic(data, position, end), new byte[65536], width, height, template, typical, at, null);
            }

            if (rows < height) {
                bitmap.height = (int) rows;
            }

            return bitmap;
        }

        private Bitmap refinementRegionSegment(List<Long> referred, byte[] data, int start, int end) {
            var size = regionSize(data, start);
            var width = size.width;
            var height = size.height;
            var x = s32(data, start + 8);
            var y = s32(data, start + 12);
            var flags = (data[start + 17] & 0xFF);
            var template = flags & 1;
            var typical = (flags & 2) != 0;
            var position = start + 18;
            var at = template == 0 ? atPixels(data, position, 2) : new int[0];
            position += at.length;

            // The reference: the region referred to, or else the page where this region lies.
            var regions = referredTo(referred, Bitmap.class);
            var reference = !regions.isEmpty() ? regions.get(0) : page != null ? page.part(x, y, width, height, this) : null;
            if (reference == null) {
                throw new ImageException("JBIG2: a refinement region has no reference.");
            }

            return refinement(new Arithmetic(data, position, end), new byte[8192], width, height, template, reference, 0, 0, typical, at);
        }

        /** The generic region decoding procedure (6.2), arithmetic: contexts numbered as in T.88 figures 3 to 6. */
        private Bitmap generic(Arithmetic decoder, byte[] contexts, int width, int height, int template, boolean typical, int[] at, Bitmap skip) {
            var bitmap = new Bitmap(width, height, this);
            spend((long) Math.max(width, 1) * height * 4);

            // The pixels of the context, most significant first; the adaptive ones at their fixed places.
            var pixels = switch (template) {
                case 0 -> new int[] { at[6], at[7], -1, -2, 0, -2, 1, -2, at[4], at[5], at[2], at[3], -2, -1, -1, -1, 0, -1, 1, -1, 2, -1, at[0], at[1], -4, 0, -3, 0, -2, 0, -1, 0 };
                case 1 -> new int[] { -1, -2, 0, -2, 1, -2, 2, -2, -2, -1, -1, -1, 0, -1, 1, -1, 2, -1, at[0], at[1], -3, 0, -2, 0, -1, 0 };
                case 2 -> new int[] { -1, -2, 0, -2, 1, -2, -2, -1, -1, -1, 0, -1, 1, -1, at[0], at[1], -2, 0, -1, 0 };
                default -> new int[] { -3, -1, -2, -1, -1, -1, 0, -1, 1, -1, at[0], at[1], -4, 0, -3, 0, -2, 0, -1, 0 };
            };
            var typicalContext = switch (template) { case 0 -> 0x9B25; case 1 -> 0x0795; case 2 -> 0x00E5; default -> 0x0195; };
            var typicalRow = false;
            for (var y = 0; y < height; y++) {
                if (typical) {
                    typicalRow ^= decoder.decode(contexts, typicalContext) != 0;
                    if (typicalRow) {
                        if (y > 0) {
                            System.arraycopy(bitmap.pixels, (y - 1) * width, bitmap.pixels, y * width, width);
                        }

                        continue;
                    }
                }

                for (var x = 0; x < width; x++) {
                    if (skip != null && skip.get(x, y) != 0) {
                        continue;
                    }

                    var context = 0;
                    for (var index = 0; index < pixels.length; index += 2) {
                        context = context << 1 | bitmap.get(x + pixels[index], y + pixels[index + 1]);
                    }

                    bitmap.pixels[y * width + x] = (byte) decoder.decode(contexts, context);
                }
            }

            return bitmap;
        }

        /** The generic refinement region decoding procedure (6.3), with the reference offset by (dx, dy). */
        private Bitmap refinement(Arithmetic decoder, byte[] contexts, int width, int height, int template, Bitmap reference, int dx, int dy, boolean typical, int[] at) {
            var bitmap = new Bitmap(width, height, this);
            spend((long) Math.max(width, 1) * height * 4);

            // Pixels of the region being decoded, then of the reference, most significant first.
            var coding = template == 0 ? new int[] { 0, -1, 1, -1, -1, 0, at[0], at[1] } : new int[] { -1, -1, 0, -1, 1, -1, -1, 0 };
            var referencing = template == 0
                ? new int[] { 0, -1, 1, -1, -1, 0, 0, 0, 1, 0, -1, 1, 0, 1, 1, 1, at[2], at[3] }
                : new int[] { 0, -1, -1, 0, 0, 0, 1, 0, 0, 1, 1, 1 };

            // The typical prediction context: only the reference pixel at the one being decoded is 1.
            var typicalContext = template == 0 ? 0x0020 : 0x0008;
            var typicalRow = false;
            for (var y = 0; y < height; y++) {
                if (typical) {
                    typicalRow ^= decoder.decode(contexts, typicalContext) != 0;
                }

                for (var x = 0; x < width; x++) {
                    var rx = x - dx;
                    var ry = y - dy;
                    if (typicalRow) {
                        // Where the reference's 3 × 3 neighbourhood is all one colour, the pixel is that colour.
                        var value = reference.get(rx, ry);
                        var same = true;
                        for (var j = -1; j <= 1 && same; j++) {
                            for (var i = -1; i <= 1 && same; i++) {
                                same = reference.get(rx + i, ry + j) == value;
                            }
                        }

                        if (same) {
                            bitmap.pixels[y * width + x] = (byte) value;
                            continue;
                        }
                    }

                    var context = 0;
                    for (var index = 0; index < coding.length; index += 2) {
                        context = context << 1 | bitmap.get(x + coding[index], y + coding[index + 1]);
                    }

                    for (var index = 0; index < referencing.length; index += 2) {
                        context = context << 1 | reference.get(rx + referencing[index], ry + referencing[index + 1]);
                    }

                    bitmap.pixels[y * width + x] = (byte) decoder.decode(contexts, context);
                }
            }

            return bitmap;
        }

        /** An MMR-coded bitmap (T.6 without EOLs); an EOFB after it is skipped, and the next data starts on a byte. */
        private Bitmap mmr(byte[] data, int[] position, int end, int width, int height) {
            var bitmap = new Bitmap(width, height, this);
            spend((long) Math.max(width, 1) * height * 4);
            var rows = CcittDecoder.decodeMmr(data, position, end, width, height);
            var rowBytes = (width + 7) / 8;
            for (var y = 0; y < height; y++) {
                for (var x = 0; x < width; x++) {
                    bitmap.pixels[y * width + x] = (byte) ((rows[y * rowBytes + x / 8] >> (7 - x % 8)) & 1);
                }
            }

            return bitmap;
        }

        private <T> List<T> referredTo(List<Long> referred, Class<T> type) {
            return referred.stream().map(segments::get).filter(type::isInstance).map(type::cast).toList();
        }

        private static Huffman custom(List<Huffman> tables, int[] next) {
            if (next[0] >= tables.size()) {
                throw new ImageException("JBIG2: a custom Huffman table is missing.");
            }

            return tables.get(next[0]++);
        }

        private static int codeLength(long symbols) {
            var length = 0;
            while (1L << length < symbols) {
                length++;
            }

            return length;
        }

        /** A symbol dictionary segment (7.4.2) and its decoding procedure (6.5). */
        private SymbolDictionary symbolDictionarySegment(List<Long> referred, byte[] data, int start, int end) {
            var flags = (data[start] & 0xFF) << 8 | (data[start + 1] & 0xFF);
            var huffman = (flags & 1) != 0;
            var refineAggregate = (flags & 2) != 0;
            var template = (flags >> 10) & 3;
            var refinementTemplate = (flags >> 12) & 1;
            var position = start + 2;
            var at = huffman ? new int[0] : atPixels(data, position, template == 0 ? 4 : 1);
            position += at.length;
            var refinementAt = refineAggregate && refinementTemplate == 0 ? atPixels(data, position, 2) : new int[0];
            position += refinementAt.length;
            var exported = u32(data, position);
            var newSymbols = u32(data, position + 4);
            position += 8;

            var dictionaries = referredTo(referred, SymbolDictionary.class);
            var input = symbols(dictionaries);
            var tables = referredTo(referred, Huffman.class);
            var nextTable = new int[1];
            var heights = switch ((flags >> 2) & 3) { case 0 -> Huffman.B4; case 1 -> Huffman.B5; default -> custom(tables, nextTable); };
            var widths = switch ((flags >> 4) & 3) { case 0 -> Huffman.B2; case 1 -> Huffman.B3; default -> custom(tables, nextTable); };
            var sizes = (flags & 64) == 0 ? Huffman.B1 : custom(tables, nextTable);
            var instances = (flags & 128) == 0 ? Huffman.B1 : custom(tables, nextTable);

            // Bitmap coding contexts carried over from the last dictionary referred to (7.4.2.2).
            var last = dictionaries.isEmpty() ? null : dictionaries.get(dictionaries.size() - 1);
            var reuse = (flags & 256) != 0 && last != null;
            var generic = reuse && last.genericContexts != null ? last.genericContexts.clone() : new byte[65536];
            var refinement = reuse && last.refinementContexts != null ? last.refinementContexts.clone() : new byte[8192];
            var integers = new IntegerContexts();
            var arithmetic = huffman ? null : new Arithmetic(data, position, end);
            var reader = new BitReader(data, position, end);
            if (input.size() + newSymbols > this.maxPixels) {
                throw new ImageException("JBIG2: a symbol dictionary has too many symbols.");
            }

            spend(input.size() + newSymbols);
            var symbolCodeLength = codeLength(input.size() + newSymbols);
            if (!huffman) {
                integers.id = new byte[1 << symbolCodeLength];
            }

            Integers integer = (table, contexts) -> huffman ? table.decode(reader) : arithmetic.integer(contexts);

            var symbols = new ArrayList<Bitmap>();
            var all = new ArrayList<Bitmap>(input);
            long height = 0;
            while (symbols.size() < newSymbols) {
                spend(1);
                var deltaHeight = integer.decode(heights, integers.dh);
                height += deltaHeight;
                if (deltaHeight == Long.MIN_VALUE || height < 0 || height > Integer.MAX_VALUE) {
                    throw new ImageException("JBIG2: a symbol height is out of range.");
                }

                long width = 0;
                long totalWidth = 0;
                var first = symbols.size();
                var classWidths = new ArrayList<Integer>();
                while (true) {
                    var deltaWidth = integer.decode(widths, integers.dw);
                    if (deltaWidth == Long.MIN_VALUE) {
                        break;
                    }

                    width += deltaWidth;
                    totalWidth += width;
                    if (symbols.size() >= newSymbols || width < 0 || width > Integer.MAX_VALUE || width * height > this.maxPixels) {
                        throw new ImageException("JBIG2: a symbol is out of range.");
                    }

                    spend(1);
                    if (!refineAggregate && huffman) {
                        // Its bitmap comes with the class's collective bitmap.
                        classWidths.add((int) width);
                        symbols.add(null);
                        continue;
                    }

                    Bitmap symbol;
                    if (!refineAggregate) {
                        symbol = generic(arithmetic, generic, (int) width, (int) height, template, false, at, null);
                    } else {
                        var count = integer.decode(instances, integers.ai);
                        if (count == Long.MIN_VALUE || count < 1) {
                            throw new ImageException("JBIG2: a symbol's aggregation is damaged.");
                        }

                        if (count > 1) {
                            var text = new TextRegion();
                            text.usesHuffman = huffman;
                            text.refine = true;
                            text.width = (int) width;
                            text.height = (int) height;
                            text.instances = count;
                            text.symbols = all;
                            text.symbolCodeLength = huffman ? Math.max(symbolCodeLength, 1) : symbolCodeLength;
                            text.referenceCorner = 1;
                            text.refinementTemplate = refinementTemplate;
                            text.refinementAt = refinementAt.length > 0 ? refinementAt : new int[] {-1, -1, -1, -1};
                            symbol = text(text, arithmetic, reader, integers, refinement, data, end);
                        } else {
                            // One refinement of a symbol (6.5.8.2.2).
                            int id;
                            long dx, dy;
                            if (huffman) {
                                id = (int) reader.bits(Math.max(symbolCodeLength, 1));
                                dx = Huffman.B15.decode(reader);
                                dy = Huffman.B15.decode(reader);
                                var size = Huffman.B1.decode(reader);
                                reader.align();
                                var from = reader.position();
                                if (id >= all.size() || size > end - from) {
                                    throw new ImageException("JBIG2: a symbol refers to one that does not exist.");
                                }

                                symbol = refinement(new Arithmetic(data, from, end), refinement, (int) width, (int) height, refinementTemplate, all.get(id), (int) dx, (int) dy, false, refinementAt);
                                reader.skip((int) size);
                            } else {
                                id = arithmetic.id(integers.id, symbolCodeLength);
                                dx = arithmetic.integer(integers.rdx);
                                dy = arithmetic.integer(integers.rdy);
                                if (id >= all.size() || dx == Long.MIN_VALUE || dy == Long.MIN_VALUE) {
                                    throw new ImageException("JBIG2: a symbol refers to one that does not exist.");
                                }

                                symbol = refinement(arithmetic, refinement, (int) width, (int) height, refinementTemplate, all.get(id), (int) dx, (int) dy, false, refinementAt);
                            }
                        }
                    }

                    symbols.add(symbol);
                    all.add(symbol);
                }

                if (!refineAggregate && huffman) {
                    // The class's collective bitmap: uncompressed or MMR, then cut into its symbols.
                    var size = sizes.decode(reader);
                    reader.align();
                    var from = reader.position();
                    if (size < 0 || size > end - from) {
                        throw new ImageException("JBIG2: a collective bitmap is damaged.");
                    }

                    if (totalWidth > Integer.MAX_VALUE || Math.max(totalWidth, 1) * Math.max(height, 1) > this.maxPixels) {
                        throw tooLarge();
                    }

                    Bitmap collective;
                    if (size == 0) {
                        collective = new Bitmap((int) totalWidth, (int) height, this);
                        var rowBytes = (int) ((totalWidth + 7) / 8);
                        for (var y = 0; y < height; y++) {
                            for (var x = 0; x < totalWidth; x++) {
                                var at2 = from + y * rowBytes + x / 8;
                                collective.pixels[(int) (y * totalWidth + x)] = (byte) (at2 < end ? ((data[at2] & 0xFF) >> (7 - x % 8)) & 1 : 0);
                            }
                        }

                        reader.skip(rowBytes * (int) height);
                    } else {
                        var next = new int[] {from};
                        collective = mmr(data, next, (int) Math.min(from + size, end), (int) totalWidth, (int) height);
                        reader.skip((int) size);
                    }

                    var x0 = 0;
                    for (var index = 0; index < classWidths.size(); index++) {
                        var symbol = collective.part(x0, 0, classWidths.get(index), (int) height, this);
                        symbols.set(first + index, symbol);
                        all.add(symbol);
                        x0 += classWidths.get(index);
                    }
                }
            }

            // Which of the input and new symbols are exported: runs alternately not exported and exported (6.5.10).
            var result = new ArrayList<Bitmap>();
            var exporting = false;
            var index2 = 0;
            for (var runs = 0; index2 < all.size(); runs++) {
                // Runs alternate, so more than two a symbol (and one to start) is damage.
                if (runs > 2 * all.size() + 2) {
                    throw new ImageException("JBIG2: a symbol dictionary's exports are damaged.");
                }

                spend(1);
                var run = huffman ? Huffman.B1.decode(reader) : arithmetic.integer(integers.ex);
                if (run < 0 || run > all.size() - index2) {
                    throw new ImageException("JBIG2: a symbol dictionary's exports are damaged.");
                }

                if (exporting) {
                    result.addAll(all.subList(index2, index2 + (int) run));
                }

                index2 += (int) run;
                exporting = !exporting;
            }

            var retain = (flags & 512) != 0;
            return new SymbolDictionary(result, retain ? generic : null, retain ? refinement : null);
        }

        /**
         * The symbols of the dictionaries a segment refers to, counted and paid for before the list is built: a
         * segment may name one dictionary a million times.
         */
        private List<Bitmap> symbols(List<SymbolDictionary> dictionaries) {
            long total = 0;
            for (var dictionary : dictionaries) {
                total += dictionary.symbols.size();
                if (total > MAX_SYMBOLS) {
                    throw new ImageException("JBIG2: a segment refers to too many symbols.");
                }
            }

            spend(1 + 8 * total);
            var symbols = new ArrayList<Bitmap>((int) total);
            for (var dictionary : dictionaries) {
                symbols.addAll(dictionary.symbols);
            }

            return symbols;
        }

        /** A text region segment (7.4.3). */
        private Bitmap textRegionSegment(List<Long> referred, byte[] data, int start, int end) {
            var size = regionSize(data, start);
            var width = size.width;
            var height = size.height;
            var flags = (data[start + 17] & 0xFF) << 8 | (data[start + 18] & 0xFF);
            var position = start + 19;
            var text = new TextRegion();
            text.usesHuffman = (flags & 1) != 0;
            text.refine = (flags & 2) != 0;
            text.width = width;
            text.height = height;
            text.logStrips = (flags >> 2) & 3;
            text.referenceCorner = (flags >> 4) & 3;
            text.transposed = (flags & 64) != 0;
            text.combinationOperator = (flags >> 7) & 3;
            text.defaultPixel = (flags >> 9) & 1;
            text.dsOffset = ((flags >> 10) & 31) > 15 ? ((flags >> 10) & 31) - 32 : (flags >> 10) & 31;
            text.refinementTemplate = (flags >> 15) & 1;
            text.strips = 1 << text.logStrips;
            var huffmanFlags = 0;
            if (text.usesHuffman) {
                huffmanFlags = (data[position] & 0xFF) << 8 | (data[position + 1] & 0xFF);
                position += 2;
            }

            if (text.refine && text.refinementTemplate == 0) {
                text.refinementAt = atPixels(data, position, 2);
                position += 4;
            }

            text.instances = u32(data, position);
            position += 4;
            text.symbols = symbols(referredTo(referred, SymbolDictionary.class));
            var tables = referredTo(referred, Huffman.class);
            var nextTable = new int[1];
            var reader = new BitReader(data, position, end);
            Arithmetic arithmetic = null;
            var integers = new IntegerContexts();
            if (text.usesHuffman) {
                text.fs = switch (huffmanFlags & 3) { case 0 -> Huffman.B6; case 1 -> Huffman.B7; default -> custom(tables, nextTable); };
                text.ds = switch ((huffmanFlags >> 2) & 3) { case 0 -> Huffman.B8; case 1 -> Huffman.B9; case 2 -> Huffman.B10; default -> custom(tables, nextTable); };
                text.dt = switch ((huffmanFlags >> 4) & 3) { case 0 -> Huffman.B11; case 1 -> Huffman.B12; case 2 -> Huffman.B13; default -> custom(tables, nextTable); };
                text.rdw = switch ((huffmanFlags >> 6) & 3) { case 0 -> Huffman.B14; case 1 -> Huffman.B15; default -> custom(tables, nextTable); };
                text.rdh = switch ((huffmanFlags >> 8) & 3) { case 0 -> Huffman.B14; case 1 -> Huffman.B15; default -> custom(tables, nextTable); };
                text.rdx = switch ((huffmanFlags >> 10) & 3) { case 0 -> Huffman.B14; case 1 -> Huffman.B15; default -> custom(tables, nextTable); };
                text.rdy = switch ((huffmanFlags >> 12) & 3) { case 0 -> Huffman.B14; case 1 -> Huffman.B15; default -> custom(tables, nextTable); };
                text.rSize = (huffmanFlags & 0x4000) == 0 ? Huffman.B1 : custom(tables, nextTable);
                text.symbolCodes = symbolCodeTable(reader, text.symbols.size());
            } else {
                text.symbolCodeLength = codeLength(text.symbols.size());
                integers.id = new byte[1 << text.symbolCodeLength];
                arithmetic = new Arithmetic(data, position, end);
            }

            return text(text, arithmetic, reader, integers, new byte[8192], data, end);
        }

        /** The symbol ID Huffman table of a text region (7.4.3.1.7), then aligned to a byte. */
        private Huffman symbolCodeTable(BitReader reader, int symbols) {
            var runLengths = new int[35];
            for (var index = 0; index < 35; index++) {
                runLengths[index] = (int) reader.bits(4);
            }

            var runCodes = Huffman.ids(runLengths);
            var lengths = new int[symbols];
            var filled = 0;
            while (filled < symbols) {
                var code = runCodes.decode(reader);
                int repeat;
                var value = 0;
                if (code < 32) {
                    repeat = 1;
                    value = (int) code;
                } else if (code == 32 && filled > 0) {
                    repeat = (int) reader.bits(2) + 3;
                    value = lengths[filled - 1];
                } else if (code == 33) {
                    repeat = (int) reader.bits(3) + 3;
                } else if (code == 34) {
                    repeat = (int) reader.bits(7) + 11;
                } else {
                    throw new ImageException("JBIG2: a symbol code table is damaged.");
                }

                if (repeat > symbols - filled) {
                    throw new ImageException("JBIG2: a symbol code table is damaged.");
                }

                for (var index = 0; index < repeat; index++) {
                    lengths[filled++] = value;
                }
            }

            reader.align();
            spend(symbols);
            return Huffman.ids(lengths);
        }

        private static long checked(long value) {
            if (value == Long.MIN_VALUE || Math.abs(value) > Integer.MAX_VALUE / 4) {
                throw new ImageException("JBIG2: a text region is damaged.");
            }

            return value;
        }

        /** The text region decoding procedure (6.4). */
        private Bitmap text(TextRegion text, Arithmetic arithmetic, BitReader reader, IntegerContexts integers, byte[] refinementContexts, byte[] data, int end) {
            var region = new Bitmap(text.width, text.height, this, text.defaultPixel);
            var huffman = text.usesHuffman;
            Integers integer = (table, contexts) -> huffman ? table.decode(reader) : arithmetic.integer(contexts);

            var stripT = -checked(integer.decode(text.dt, integers.dt)) * text.strips;
            long firstS = 0;
            long instances = 0;
            while (instances < text.instances) {
                stripT += checked(integer.decode(text.dt, integers.dt)) * text.strips;
                var firstInStrip = true;
                long s = 0;
                while (true) {
                    if (firstInStrip) {
                        firstS += checked(integer.decode(text.fs, integers.fs));
                        s = firstS;
                        firstInStrip = false;
                    } else {
                        // A strip ends with OOB, after its last instance too (in a symbol dictionary more data follows).
                        var ds = integer.decode(text.ds, integers.ds);
                        if (ds == Long.MIN_VALUE || instances >= text.instances) {
                            break;
                        }

                        s += checked(ds) + text.dsOffset;
                    }

                    var t = text.strips == 1 ? 0 : huffman ? reader.bits(text.logStrips) : checked(arithmetic.integer(integers.it));
                    var tt = stripT + t;
                    // With Huffman a dictionary's aggregation reads IDs of a fixed length, a text region by its table.
                    var id = !huffman ? arithmetic.id(integers.id, text.symbolCodeLength)
                        : text.symbolCodes != null ? (int) text.symbolCodes.decode(reader) : (int) reader.bits(text.symbolCodeLength);
                    if (id < 0 || id >= text.symbols.size()) {
                        throw new ImageException("JBIG2: a text region refers to a symbol that does not exist.");
                    }

                    var symbol = text.symbols.get(id);
                    var refine = text.refine && (huffman ? reader.bit() : checked(arithmetic.integer(integers.ri))) != 0;
                    if (refine) {
                        var dw = checked(integer.decode(text.rdw, integers.rdw));
                        var dh = checked(integer.decode(text.rdh, integers.rdh));
                        var dx = checked(integer.decode(text.rdx, integers.rdx));
                        var dy = checked(integer.decode(text.rdy, integers.rdy));
                        var width = symbol.width + dw;
                        var height = symbol.height + dh;
                        if (width < 0 || height < 0 || width * height > this.maxPixels) {
                            throw new ImageException("JBIG2: a refined symbol is out of range.");
                        }

                        var referenceX = (int) (Math.floor(dw / 2.0) + dx);
                        var referenceY = (int) (Math.floor(dh / 2.0) + dy);
                        if (huffman) {
                            var size = text.rSize.decode(reader);
                            reader.align();
                            var from = reader.position();
                            if (size < 0 || size > end - from) {
                                throw new ImageException("JBIG2: a refinement's size is damaged.");
                            }

                            symbol = refinement(new Arithmetic(data, from, end), refinementContexts, (int) width, (int) height, text.refinementTemplate, symbol, referenceX, referenceY, false, text.refinementAt);
                            reader.skip((int) size);
                        } else {
                            symbol = refinement(arithmetic, refinementContexts, (int) width, (int) height, text.refinementTemplate, symbol, referenceX, referenceY, false, text.refinementAt);
                        }
                    }

                    // Placing the symbol by its reference corner (0 bottom left, 1 top left, 2 bottom right, 3 top right).
                    var corner = text.referenceCorner;
                    var wi = symbol.width;
                    var hi = symbol.height;
                    if (!text.transposed && (corner == 2 || corner == 3)) {
                        s += wi - 1;
                    } else if (text.transposed && (corner == 0 || corner == 2)) {
                        s += hi - 1;
                    }

                    long x, y;
                    if (!text.transposed) {
                        x = (corner == 2 || corner == 3) ? s - wi + 1 : s;
                        y = (corner == 0 || corner == 2) ? tt - hi + 1 : tt;
                    } else {
                        x = (corner == 2 || corner == 3) ? tt - wi + 1 : tt;
                        y = (corner == 0 || corner == 2) ? s - hi + 1 : s;
                    }

                    spend(1 + (long) wi * hi);
                    region.combine(symbol, Math.clamp(x, Integer.MIN_VALUE / 2, Integer.MAX_VALUE / 2), Math.clamp(y, Integer.MIN_VALUE / 2, Integer.MAX_VALUE / 2), text.combinationOperator);
                    if (!text.transposed && (corner == 0 || corner == 1)) {
                        s += wi - 1;
                    } else if (text.transposed && (corner == 1 || corner == 3)) {
                        s += hi - 1;
                    }

                    instances++;
                }
            }

            return region;
        }

        /** A pattern dictionary segment (7.4.4, 6.7): the patterns cut from one collective bitmap. */
        private Patterns patternDictionarySegment(byte[] data, int start, int end) {
            var flags = (data[start] & 0xFF);
            var mmr = (flags & 1) != 0;
            var template = (flags >> 1) & 3;
            int width = (data[start + 1] & 0xFF);
            int height = (data[start + 2] & 0xFF);
            var grayMax = u32(data, start + 3);
            if (width == 0 || height == 0 || (grayMax + 1) * width > Integer.MAX_VALUE || (grayMax + 1) * width * height > this.maxPixels) {
                throw new ImageException("JBIG2: a pattern dictionary is out of range.");
            }

            var totalWidth = (int) ((grayMax + 1) * width);
            var position = start + 7;
            Bitmap collective;
            if (mmr) {
                collective = mmr(data, new int[] {position}, end, totalWidth, height);
            } else {
                var at = template == 0 ? new int[] {-width, 0, -3, -1, 2, -2, -2, -2} : new int[] {-width, 0};
                collective = generic(new Arithmetic(data, position, end), new byte[65536], totalWidth, height, template, false, at, null);
            }

            var patterns = new ArrayList<Bitmap>();
            for (var index = 0; index <= grayMax; index++) {
                patterns.add(collective.part(index * width, 0, width, height, this));
            }

            return new Patterns(patterns);
        }

        /** A halftone region segment (7.4.5, 6.6). */
        private Bitmap halftoneRegionSegment(List<Long> referred, byte[] data, int start, int end) {
            var size = regionSize(data, start);
            var width = size.width;
            var height = size.height;
            var flags = (data[start + 17] & 0xFF);
            var mmr = (flags & 1) != 0;
            var template = (flags >> 1) & 3;
            var enableSkip = (flags & 8) != 0;
            var op = (flags >> 4) & 7;
            var defaultPixel = flags >> 7;
            var gridWidth = u32(data, start + 18);
            var gridHeight = u32(data, start + 22);
            var gridX = s32(data, start + 26);
            var gridY = s32(data, start + 30);
            int vectorX = (data[start + 34] & 0xFF) << 8 | (data[start + 35] & 0xFF);
            int vectorY = (data[start + 36] & 0xFF) << 8 | (data[start + 37] & 0xFF);
            var position = start + 38;
            var dictionaries = referredTo(referred, Patterns.class);
            List<Bitmap> patterns = dictionaries.isEmpty() ? List.of() : dictionaries.get(0).bitmaps;
            if (patterns.size() == 0) {
                throw new ImageException("JBIG2: a halftone region has no patterns.");
            }

            if (gridWidth > this.maxPixels || gridHeight > this.maxPixels || Math.max(gridWidth, 1) * Math.max(gridHeight, 1) > this.maxPixels) {
                throw tooLarge();
            }

            // Each cell is visited, whether it is drawn or not.
            spend(gridWidth * gridHeight);

            var region = new Bitmap(width, height, this, defaultPixel);
            var gw = (int) gridWidth;
            var gh = (int) gridHeight;
            var patternWidth = patterns.get(0).width;
            var patternHeight = patterns.get(0).height;
            var bits = codeLength(patterns.size());

            // Grid cells whose pattern would lie wholly outside the region are skipped (6.6.5.1).
            Bitmap skip = null;
            if (enableSkip) {
                skip = new Bitmap(gw, gh, this);
                for (var m = 0; m < gh; m++) {
                    for (var n = 0; n < gw; n++) {
                        var x = (gridX + (long) m * vectorY + (long) n * vectorX) >> 8;
                        var y = (gridY + (long) m * vectorX - (long) n * vectorY) >> 8;
                        if (x + patternWidth <= 0 || x >= width || y + patternHeight <= 0 || y >= height) {
                            skip.pixels[m * gw + n] = 1;
                        }
                    }
                }
            }

            // The grey-scale image (annex C.5): its bit planes from the most significant, each Gray-coded on the one above.
            var values = new int[Math.multiplyExact(gw, gh)];
            Bitmap above = null;
            var arithmetic = mmr ? null : new Arithmetic(data, position, end);
            var contexts = new byte[65536];
            var at = switch (template) {
                case 0 -> new int[] {3, -1, -3, -1, 2, -2, -2, -2};
                case 1 -> new int[] {3, -1};
                default -> new int[] {2, -1};
            };
            var next = new int[] {position};
            for (var plane = bits - 1; plane >= 0; plane--) {
                var bitmap = mmr ? mmr(data, next, end, gw, gh) : generic(arithmetic, contexts, gw, gh, template, false, at, skip);
                if (above != null) {
                    for (var index = 0; index < bitmap.pixels.length; index++) {
                        bitmap.pixels[index] ^= above.pixels[index];
                    }
                }

                for (var index = 0; index < values.length; index++) {
                    values[index] |= (bitmap.pixels[index] & 0xFF) << plane;
                }

                above = bitmap;
            }

            for (var m = 0; m < gh; m++) {
                for (var n = 0; n < gw; n++) {
                    var x = (gridX + (long) m * vectorY + (long) n * vectorX) >> 8;
                        var y = (gridY + (long) m * vectorX - (long) n * vectorY) >> 8;
                    if (x + patternWidth <= 0 || x >= width || y + patternHeight <= 0 || y >= height) {
                        continue;
                    }

                    spend(1 + (long) patternWidth * patternHeight);
                    region.combine(patterns.get(Math.min(values[m * gw + n], patterns.size() - 1)), (int) x, (int) y, op);
                }
            }

            return region;
        }
    }
}
