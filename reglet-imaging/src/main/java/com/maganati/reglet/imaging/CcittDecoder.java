package com.maganati.reglet.imaging;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The CCITTFaxDecode filter (ADR-0053 phase 7c): Group 3 one-dimensional (with or without EOLs, byte-aligned or not),
 * Group 3 two-dimensional and Group 4 (ITU-T T.4 and T.6), as fax machines and scanners write black-and-white pages.
 * The output is one bit a pixel, rows of whole bytes, 0 for black unless {@code /BlackIs1}. Damaged data ends the
 * image there; the rows not decoded stay white.
 */
final class CcittDecoder {
    // The 2D modes other than vertical (whose values are their offsets, −3 to 3).
    private static final int PASS = 100;
    private static final int HORIZONTAL = 101;
    private static final int EXTENSION = 102;

    // ITU-T T.4, tables 1 to 3 and T.6, table 1: run lengths by colour (terminating and make-up codes) and the 2D modes.
    private static final String[] WHITE_TERMINATING = {
        "00110101", "000111", "0111", "1000", "1011", "1100", "1110", "1111", "10011", "10100", "00111", "01000", "001000",
        "000011", "110100", "110101", "101010", "101011", "0100111", "0001100", "0001000", "0010111", "0000011", "0000100",
        "0101000", "0101011", "0010011", "0100100", "0011000", "00000010", "00000011", "00011010", "00011011", "00010010",
        "00010011", "00010100", "00010101", "00010110", "00010111", "00101000", "00101001", "00101010", "00101011",
        "00101100", "00101101", "00000100", "00000101", "00001010", "00001011", "01010010", "01010011", "01010100",
        "01010101", "00100100", "00100101", "01011000", "01011001", "01011010", "01011011", "01001010", "01001011",
        "00110010", "00110011", "00110100",
    };

    private static final String[] WHITE_MAKE_UP = {
        "11011", "10010", "010111", "0110111", "00110110", "00110111", "01100100", "01100101", "01101000", "01100111",
        "011001100", "011001101", "011010010", "011010011", "011010100", "011010101", "011010110", "011010111",
        "011011000", "011011001", "011011010", "011011011", "010011000", "010011001", "010011010", "011000", "010011011",
    };

    private static final String[] BLACK_TERMINATING = {
        "0000110111", "010", "11", "10", "011", "0011", "0010", "00011", "000101", "000100", "0000100", "0000101",
        "0000111", "00000100", "00000111", "000011000", "0000010111", "0000011000", "0000001000", "00001100111",
        "00001101000", "00001101100", "00000110111", "00000101000", "00000010111", "00000011000", "000011001010",
        "000011001011", "000011001100", "000011001101", "000001101000", "000001101001", "000001101010", "000001101011",
        "000011010010", "000011010011", "000011010100", "000011010101", "000011010110", "000011010111", "000001101100",
        "000001101101", "000011011010", "000011011011", "000001010100", "000001010101", "000001010110", "000001010111",
        "000001100100", "000001100101", "000001010010", "000001010011", "000000100100", "000000110111", "000000111000",
        "000000100111", "000000101000", "000001011000", "000001011001", "000000101011", "000000101100", "000001011010",
        "000001100110", "000001100111",
    };

    private static final String[] BLACK_MAKE_UP = {
        "0000001111", "000011001000", "000011001001", "000001011011", "000000110011", "000000110100", "000000110101",
        "0000001101100", "0000001101101", "0000001001010", "0000001001011", "0000001001100", "0000001001101",
        "0000001110010", "0000001110011", "0000001110100", "0000001110101", "0000001110110", "0000001110111",
        "0000001010010", "0000001010011", "0000001010100", "0000001010101", "0000001011010", "0000001011011",
        "0000001100100", "0000001100101",
    };

    /** Make-up codes for runs from 1792 to 2560, the same for both colours. */
    private static final String[] EXTENDED_MAKE_UP = {
        "00000001000", "00000001100", "00000001101", "000000010010", "000000010011", "000000010100", "000000010101",
        "000000010110", "000000010111", "000000011100", "000000011101", "000000011110", "000000011111",
    };

    private static final CodeTable WHITE = runTable(WHITE_TERMINATING, WHITE_MAKE_UP);
    private static final CodeTable BLACK = runTable(BLACK_TERMINATING, BLACK_MAKE_UP);

    /** The 2D modes: the vertical ones by their offset (−3 to 3), pass, horizontal and extension. */
    private static final CodeTable MODES = new CodeTable()
        .put("1", 0).put("011", 1).put("000011", 2).put("0000011", 3).put("010", -1).put("000010", -2).put("0000010", -3)
        .put("0001", PASS).put("001", HORIZONTAL).put("0000001", EXTENSION);

    /** Codes by length: for each length up to 13 bits, the value of each code or {@code int.MinValue}. */
    private static final class CodeTable {
        final int[][] byLength = new int[14][];

        CodeTable() {
            for (var length = 1; length <= 13; length++) {
                byLength[length] = new int[1 << length];
                Arrays.fill(byLength[length], Integer.MIN_VALUE);
            }
        }

        CodeTable put(String code, int value) {
            byLength[code.length()][Integer.parseInt(code, 2)] = value;
            return this;
        }
    }

    private static CodeTable runTable(String[] terminating, String[] makeUp) {
        var table = new CodeTable();
        for (var run = 0; run < terminating.length; run++) {
            table.put(terminating[run], run);
        }

        for (var index = 0; index < makeUp.length; index++) {
            table.put(makeUp[index], (index + 1) * 64);
        }

        for (var index = 0; index < EXTENDED_MAKE_UP.length; index++) {
            table.put(EXTENDED_MAKE_UP[index], 1792 + index * 64);
        }

        return table;
    }

    static byte[] decode(byte[] data, int k, int columns, int rows, boolean endOfLine, boolean byteAlign, boolean blackIs1) {
        return decode(new BitReader(data, 0, data.length), k, columns, rows, endOfLine, byteAlign, blackIs1);
    }

    /**
     * A JBIG2 MMR bitmap (Group 4 without EOLs, 1 for black) from byte {@code position[0]}; an EOFB after it is skipped,
     * and {@code position[0]} moves to the byte after it.
     */
    static byte[] decodeMmr(byte[] data, int[] position, int end, int columns, int rows) {
        var reader = new BitReader(data, position[0], Math.min(end, data.length));
        var output = decode(reader, -1, columns, rows, false, false, true);
        reader.skipEndOfBlock();
        reader.align();
        position[0] = reader.position();
        return output;
    }

    private static byte[] decode(BitReader reader, int k, int columns, int rows, boolean endOfLine, boolean byteAlign, boolean blackIs1) {
        var rowBytes = (columns + 7) / 8;
        var output = new byte[Math.multiplyExact(rowBytes, rows)];
        var reference = new ArrayList<>(List.of(columns, columns));
        var coding = new ArrayList<Integer>();
        for (var row = 0; row < rows; row++) {
            var twoDimensional = k < 0;
            if (k >= 0) {
                // Rows may begin with an EOL (zeros before it are fill, which byte-aligned data puts there so that the
                // EOL ends on a byte boundary); without one, aligned rows begin on the next byte. K > 0 then tags the row.
                if (!reader.skipEndOfLine(endOfLine) && byteAlign) {
                    reader.align();
                }

                if (k > 0) {
                    twoDimensional = reader.read(1) == 0;
                }
            } else if (byteAlign) {
                reader.align();
            }

            coding.clear();
            var complete = twoDimensional ? decodeTwoDimensional(reader, reference, coding, columns) : decodeOneDimensional(reader, coding, columns);
            if (!complete) {
                // Damaged data or the end of block: the rest of the image stays white.
                for (var rest = row; rest < rows; rest++) {
                    fill(output, rest * rowBytes, List.of(), columns, blackIs1);
                }

                break;
            }

            fill(output, row * rowBytes, coding, columns, blackIs1);
            reference.clear();
            reference.addAll(coding);
            reference.add(columns);
            reference.add(columns);
        }

        return output;
    }

    /** A row from its changing elements (white first): white bits 1 and black 0, or the other way with BlackIs1. */
    private static void fill(byte[] output, int at, List<Integer> changes, int columns, boolean blackIs1) {
        var white = blackIs1 ? 0 : 1;
        var position = 0;
        var black = false;
        for (var index = 0; index <= changes.size(); index++) {
            var end = index < changes.size() ? Math.min(changes.get(index), columns) : columns;
            if ((black ? 1 - white : white) == 1) {
                for (var x = position; x < end; x++) {
                    output[at + x / 8] |= (byte) (0x80 >> (x % 8));
                }
            }

            position = Math.max(position, end);
            black = !black;
        }
    }

    private static boolean decodeOneDimensional(BitReader reader, List<Integer> coding, int columns) {
        var position = 0;
        var black = false;
        while (position < columns) {
            var run = readRun(reader, black ? BLACK : WHITE);
            if (run < 0) {
                return false;
            }

            position = Math.min(position + run, columns);
            coding.add(position);
            black = !black;
        }

        return true;
    }

    private static boolean decodeTwoDimensional(BitReader reader, List<Integer> reference, List<Integer> coding, int columns) {
        // a0 starts before the row; the reference line's changes alternate black, white, … from its first.
        var a0 = -1;
        var black = false;
        var steps = 0;
        var index = 0;
        while (a0 < columns) {
            // A row has at most a change a pixel; more is damage (and would make the next row slow).
            if (++steps > 4 * columns + 16 || coding.size() > columns + 2) {
                return false;
            }

            var mode = reader.decode(MODES);
            if (mode == Integer.MIN_VALUE || mode == EXTENSION) {
                return false;
            }

            // b1: the first change on the reference line right of a0 to the colour opposite a0's; b2 the next one.
            // a0 only moves right, and the changes alternate in colour, so the search goes on from one before the last
            // b1 (the change before it may now have the colour sought): linear in the row, not quadratic.
            index = Math.max(index - 1, 0);
            while (index < reference.size() && (reference.get(index) <= a0 || (index % 2 == 0) == black)) {
                index++;
            }

            var b1 = index < reference.size() ? reference.get(index) : columns;
            var b2 = index + 1 < reference.size() ? reference.get(index + 1) : columns;
            switch (mode) {
                case PASS:
                    a0 = b2;
                    break;
                case HORIZONTAL:
                    var first = readRun(reader, black ? BLACK : WHITE);
                    var second = readRun(reader, black ? WHITE : BLACK);
                    if (first < 0 || second < 0) {
                        return false;
                    }

                    var a1 = Math.min(Math.max(a0, 0) + first, columns);
                    var a2 = Math.min(a1 + second, columns);
                    coding.add(a1);
                    coding.add(a2);
                    a0 = a2;
                    break;
                default:
                    // Vertical: a1 lies the mode's offset from b1 (never left of a0).
                    var vertical = Math.clamp(b1 + mode, Math.max(a0, 0), columns);
                    coding.add(vertical);
                    a0 = vertical;
                    black = !black;
                    break;
            }
        }

        return true;
    }

    /** A run: make-up codes and a terminating code; -1 when no code matches. */
    private static int readRun(BitReader reader, CodeTable table) {
        var total = 0;
        while (true) {
            var run = reader.decode(table);
            if (run == Integer.MIN_VALUE) {
                return -1;
            }

            total += run;
            if (run < 64) {
                return total;
            }
        }
    }

    private static final class BitReader {
        private final byte[] data;
        private final int end;
        private long position;

        BitReader(byte[] data, int start, int end) {
            this.data = data;
            this.position = start * 8L;
            this.end = end;
        }

        int position() {
            return (int) (this.position / 8);
        }

        /** Skips an EOFB (two EOLs) if one is next. */
        void skipEndOfBlock() {
            if (peek(24) == 0x001001) {
                this.position += 24;
            }
        }

        private int peek(int count) {
            var value = 0;
            for (var bit = 0; bit < count; bit++) {
                var at = this.position + bit;
                var set = at / 8 < end && ((data[(int) (at / 8)] & 0xFF) & (0x80 >> (int) (at % 8))) != 0;
                value = value << 1 | (set ? 1 : 0);
            }

            return value;
        }

        int read(int count) {
            var value = peek(count);
            this.position += count;
            return value;
        }

        void align() {
            this.position = (this.position + 7) / 8 * 8;
        }

        /** Skips fill bits and an EOL (000000000001) if there is one; whether there was. */
        boolean skipEndOfLine(boolean required) {
            var start = this.position;
            while (this.position < end * 8L && peek(12) == 0) {
                this.position++;
            }

            if (peek(12) == 1) {
                this.position += 12;
                return true;
            }

            if (!required || this.position >= end * 8L) {
                this.position = start;
            }

            return false;
        }

        int decode(CodeTable table) {
            if (this.position >= end * 8L) {
                return Integer.MIN_VALUE;
            }

            for (var length = 1; length <= 13; length++) {
                var value = table.byLength[length][peek(length)];
                if (value != Integer.MIN_VALUE) {
                    this.position += length;
                    return value;
                }
            }

            return Integer.MIN_VALUE;
        }
    }
}
