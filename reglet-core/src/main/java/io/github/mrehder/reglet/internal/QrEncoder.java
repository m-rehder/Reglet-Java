package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.QrErrorCorrection;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * A QR code encoder (ISO/IEC 18004): numeric, alphanumeric or byte mode (UTF-8), versions 1–40, the
 * best of the eight masks. The grid is indexed {@code [y][x]}, {@code true} = dark. Internal API.
 */
public final class QrEncoder {
    private static final String ALPHANUMERIC_SET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:";

    // Index: level (Low, Medium, Quartile, High), then version 1..40 (index 0 unused).
    private static final int[][] ECC_PER_BLOCK = {
        {-1, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18, 20, 24, 26, 30, 22, 24, 28, 30, 28, 28, 28, 28, 30, 30, 26, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30},
        {-1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26, 26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28},
        {-1, 13, 22, 18, 26, 18, 24, 18, 22, 20, 24, 28, 26, 24, 20, 30, 24, 28, 28, 26, 30, 28, 30, 30, 30, 30, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30},
        {-1, 17, 28, 22, 16, 22, 28, 26, 26, 24, 28, 24, 28, 22, 24, 24, 30, 28, 28, 26, 28, 30, 24, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30},
    };

    private static final int[][] BLOCK_COUNT = {
        {-1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6, 6, 6, 6, 7, 8, 8, 9, 9, 10, 12, 12, 12, 13, 14, 15, 16, 17, 18, 19, 19, 20, 21, 22, 24, 25},
        {-1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16, 17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49},
        {-1, 1, 1, 2, 2, 4, 4, 6, 6, 8, 8, 8, 10, 12, 16, 12, 17, 16, 18, 21, 20, 23, 23, 25, 27, 29, 34, 34, 35, 38, 40, 43, 45, 48, 51, 53, 56, 59, 62, 65, 68},
        {-1, 1, 1, 2, 4, 4, 4, 5, 6, 8, 8, 11, 11, 16, 16, 18, 16, 19, 21, 25, 25, 25, 34, 30, 32, 35, 37, 40, 42, 45, 48, 51, 54, 57, 60, 63, 66, 70, 74, 77, 81},
    };

    private QrEncoder() {}

    public static int dataCodewords(int version, QrErrorCorrection level) {
        return rawModules(version) / 8 - ECC_PER_BLOCK[level.ordinal()][version] * BLOCK_COUNT[level.ordinal()][version];
    }

    public static boolean[][] encode(String text, QrErrorCorrection level) {
        int mode = mode(text);
        byte[] data = mode == 4 ? utf8(text) : new byte[0];
        int level0 = level.ordinal();
        int version = 1;
        while (true) {
            int countBits = countBits(mode, version);
            int count = mode == 4 ? data.length : text.length();
            int bits = 4 + countBits + dataBits(mode, text.length(), data.length);
            if (count < 1 << countBits && bits <= dataCodewords(version, level) * 8) {
                break;
            }
            if (++version > 40) {
                throw new IllegalArgumentException("The content does not fit into a QR code at this error correction level.");
            }
        }
        List<Boolean> buffer = new ArrayList<>();
        append(buffer, mode, 4);
        append(buffer, mode == 4 ? data.length : text.length(), countBits(mode, version));
        appendData(buffer, mode, text, data);
        int capacity = dataCodewords(version, level) * 8;
        append(buffer, 0, Math.min(4, capacity - buffer.size()));
        append(buffer, 0, (8 - buffer.size() % 8) % 8);
        for (int pad = 0xEC; buffer.size() < capacity; pad ^= 0xEC ^ 0x11) {
            append(buffer, pad, 8);
        }
        int[] dataBytes = new int[capacity / 8];
        for (int i = 0; i < buffer.size(); i++) {
            dataBytes[i >> 3] |= (buffer.get(i) ? 1 : 0) << (7 - (i & 7));
        }
        int[] codewords = addEccAndInterleave(dataBytes, version, level0);
        int size = version * 4 + 17;
        boolean[][] function = new boolean[size][size];
        boolean[][] grid = new boolean[size][size];
        drawFunctionPatterns(grid, function, version);
        drawCodewords(grid, function, codewords);
        int best = -1;
        int bestPenalty = Integer.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            applyMask(grid, function, mask);
            drawFormat(grid, function, level0, mask);
            int penalty = penalty(grid);
            if (penalty < bestPenalty) {
                best = mask;
                bestPenalty = penalty;
            }
            applyMask(grid, function, mask); // XOR again: undo
        }
        applyMask(grid, function, best);
        drawFormat(grid, function, level0, best);
        return grid;
    }

    private static int mode(String text) {
        if (!text.isEmpty() && text.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return 1;
        }
        if (!text.isEmpty() && text.chars().allMatch(c -> ALPHANUMERIC_SET.indexOf(c) >= 0)) {
            return 2;
        }
        return 4;
    }

    private static byte[] utf8(String text) {
        try {
            ByteBuffer encoded = StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(text));
            byte[] bytes = new byte[encoded.remaining()];
            encoded.get(bytes);
            return bytes;
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException("The text contains an unpaired surrogate.", e);
        }
    }

    private static int countBits(int mode, int version) {
        int band = version <= 9 ? 0 : version <= 26 ? 1 : 2;
        return switch (mode) {
            case 1 -> new int[] {10, 12, 14}[band];
            case 2 -> new int[] {9, 11, 13}[band];
            default -> new int[] {8, 16, 16}[band];
        };
    }

    private static int dataBits(int mode, int chars, int bytes) {
        return switch (mode) {
            case 1 -> chars / 3 * 10 + (chars % 3 == 0 ? 0 : chars % 3 == 1 ? 4 : 7);
            case 2 -> chars / 2 * 11 + chars % 2 * 6;
            default -> bytes * 8;
        };
    }

    private static void append(List<Boolean> bits, int value, int count) {
        for (int i = count - 1; i >= 0; i--) {
            bits.add(((value >> i) & 1) != 0);
        }
    }

    private static void appendData(List<Boolean> bits, int mode, String text, byte[] bytes) {
        switch (mode) {
            case 1 -> {
                for (int i = 0; i < text.length(); i += 3) {
                    int n = Math.min(3, text.length() - i);
                    append(bits, Integer.parseInt(text.substring(i, i + n)), n * 3 + 1);
                }
            }
            case 2 -> {
                for (int i = 0; i < text.length(); i += 2) {
                    if (i + 1 < text.length()) {
                        append(bits, ALPHANUMERIC_SET.indexOf(text.charAt(i)) * 45 + ALPHANUMERIC_SET.indexOf(text.charAt(i + 1)), 11);
                    } else {
                        append(bits, ALPHANUMERIC_SET.indexOf(text.charAt(i)), 6);
                    }
                }
            }
            default -> {
                for (byte b : bytes) {
                    append(bits, b & 0xFF, 8);
                }
            }
        }
    }

    private static int rawModules(int version) {
        int result = (16 * version + 128) * version + 64;
        if (version >= 2) {
            int align = version / 7 + 2;
            result -= (25 * align - 10) * align - 55;
            if (version >= 7) {
                result -= 36;
            }
        }
        return result;
    }

    private static int[] addEccAndInterleave(int[] data, int version, int level) {
        int blocks = BLOCK_COUNT[level][version];
        int eccLength = ECC_PER_BLOCK[level][version];
        int raw = rawModules(version) / 8;
        int shortBlocks = blocks - raw % blocks;
        int shortLength = raw / blocks;
        int[] divisor = reedSolomonDivisor(eccLength);
        List<int[]> dataBlocks = new ArrayList<>();
        List<int[]> eccBlocks = new ArrayList<>();
        for (int i = 0, k = 0; i < blocks; i++) {
            int length = shortLength - eccLength + (i < shortBlocks ? 0 : 1);
            int[] block = java.util.Arrays.copyOfRange(data, k, k + length);
            k += length;
            dataBlocks.add(block);
            eccBlocks.add(reedSolomonRemainder(block, divisor));
        }
        List<Integer> result = new ArrayList<>();
        for (int i = 0; i < shortLength - eccLength + 1; i++) {
            for (int j = 0; j < blocks; j++) {
                // Short blocks lack the last data byte.
                if (i != shortLength - eccLength || j >= shortBlocks) {
                    result.add(dataBlocks.get(j)[i]);
                }
            }
        }
        for (int i = 0; i < eccLength; i++) {
            for (int j = 0; j < blocks; j++) {
                result.add(eccBlocks.get(j)[i]);
            }
        }
        return result.stream().mapToInt(Integer::intValue).toArray();
    }

    private static int multiply(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >> 7) * 0x11D);
            z ^= ((y >> i) & 1) * x;
        }
        return z & 0xFF;
    }

    private static int[] reedSolomonDivisor(int degree) {
        int[] result = new int[degree];
        result[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < degree; j++) {
                result[j] = multiply(result[j], root);
                if (j + 1 < degree) {
                    result[j] ^= result[j + 1];
                }
            }
            root = multiply(root, 0x02);
        }
        return result;
    }

    private static int[] reedSolomonRemainder(int[] data, int[] divisor) {
        int[] result = new int[divisor.length];
        for (int b : data) {
            int factor = b ^ result[0];
            System.arraycopy(result, 1, result, 0, result.length - 1);
            result[result.length - 1] = 0;
            for (int i = 0; i < result.length; i++) {
                result[i] ^= multiply(divisor[i], factor);
            }
        }
        return result;
    }

    private static void setFunction(boolean[][] grid, boolean[][] function, int x, int y, boolean dark) {
        grid[y][x] = dark;
        function[y][x] = true;
    }

    private static void drawFunctionPatterns(boolean[][] grid, boolean[][] function, int version) {
        int size = grid.length;
        for (int i = 0; i < size; i++) {
            setFunction(grid, function, 6, i, i % 2 == 0);
            setFunction(grid, function, i, 6, i % 2 == 0);
        }
        drawFinder(grid, function, 3, 3);
        drawFinder(grid, function, size - 4, 3);
        drawFinder(grid, function, 3, size - 4);
        List<Integer> positions = alignmentPositions(version);
        int n = positions.size();
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                if (!(i == 0 && j == 0 || i == 0 && j == n - 1 || i == n - 1 && j == 0)) {
                    for (int dy = -2; dy <= 2; dy++) {
                        for (int dx = -2; dx <= 2; dx++) {
                            setFunction(grid, function, positions.get(i) + dx, positions.get(j) + dy, Math.max(Math.abs(dx), Math.abs(dy)) != 1);
                        }
                    }
                }
            }
        }
        drawFormat(grid, function, 0, 0); // reserves the areas; drawn again after the mask
        if (version >= 7) {
            int rem = version;
            for (int i = 0; i < 12; i++) {
                rem = (rem << 1) ^ ((rem >> 11) * 0x1F25);
            }
            int bits = version << 12 | rem;
            for (int i = 0; i < 18; i++) {
                boolean dark = ((bits >> i) & 1) != 0;
                int a = size - 11 + i % 3;
                int b = i / 3;
                setFunction(grid, function, a, b, dark);
                setFunction(grid, function, b, a, dark);
            }
        }
    }

    private static void drawFinder(boolean[][] grid, boolean[][] function, int cx, int cy) {
        int size = grid.length;
        for (int dy = -4; dy <= 4; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                int x = cx + dx;
                int y = cy + dy;
                if (x >= 0 && x < size && y >= 0 && y < size) {
                    int distance = Math.max(Math.abs(dx), Math.abs(dy));
                    setFunction(grid, function, x, y, distance != 2 && distance != 4);
                }
            }
        }
    }

    public static List<Integer> alignmentPositions(int version) {
        List<Integer> result = new ArrayList<>(List.of(6));
        if (version == 1) {
            return new ArrayList<>();
        }
        int count = version / 7 + 2;
        int size = version * 4 + 17;
        int step = version == 32 ? 26 : (version * 8 + count * 3 + 5) / (count * 4 - 4) * 2;
        for (int i = 0, pos = size - 7; i < count - 1; i++, pos -= step) {
            result.add(1, pos);
        }
        return result;
    }

    private static void drawFormat(boolean[][] grid, boolean[][] function, int level, int mask) {
        int size = grid.length;
        int data = new int[] {1, 0, 3, 2}[level] << 3 | mask;
        int rem = data;
        for (int i = 0; i < 10; i++) {
            rem = (rem << 1) ^ ((rem >> 9) * 0x537);
        }
        int bits = (data << 10 | rem) ^ 0x5412;
        for (int i = 0; i <= 5; i++) {
            setFunction(grid, function, 8, i, bit(bits, i));
        }
        setFunction(grid, function, 8, 7, bit(bits, 6));
        setFunction(grid, function, 8, 8, bit(bits, 7));
        setFunction(grid, function, 7, 8, bit(bits, 8));
        for (int i = 9; i < 15; i++) {
            setFunction(grid, function, 14 - i, 8, bit(bits, i));
        }
        for (int i = 0; i < 8; i++) {
            setFunction(grid, function, size - 1 - i, 8, bit(bits, i));
        }
        for (int i = 8; i < 15; i++) {
            setFunction(grid, function, 8, size - 15 + i, bit(bits, i));
        }
        setFunction(grid, function, 8, size - 8, true);
    }

    private static boolean bit(int bits, int i) {
        return ((bits >> i) & 1) != 0;
    }

    private static void drawCodewords(boolean[][] grid, boolean[][] function, int[] codewords) {
        int size = grid.length;
        int i = 0;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) {
                right = 5;
            }
            for (int vertical = 0; vertical < size; vertical++) {
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    boolean upward = ((right + 1) & 2) == 0;
                    int y = upward ? size - 1 - vertical : vertical;
                    if (!function[y][x] && i < codewords.length * 8) {
                        grid[y][x] = ((codewords[i >> 3] >> (7 - (i & 7))) & 1) != 0;
                        i++;
                    }
                }
            }
        }
    }

    private static void applyMask(boolean[][] grid, boolean[][] function, int mask) {
        int size = grid.length;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                boolean invert = switch (mask) {
                    case 0 -> (x + y) % 2 == 0;
                    case 1 -> y % 2 == 0;
                    case 2 -> x % 3 == 0;
                    case 3 -> (x + y) % 3 == 0;
                    case 4 -> (x / 3 + y / 2) % 2 == 0;
                    case 5 -> x * y % 2 + x * y % 3 == 0;
                    case 6 -> (x * y % 2 + x * y % 3) % 2 == 0;
                    default -> ((x + y) % 2 + x * y % 3) % 2 == 0;
                };
                if (invert && !function[y][x]) {
                    grid[y][x] = !grid[y][x];
                }
            }
        }
    }

    // The four penalty rules of the standard (3, 3, 40, 10).
    private static int penalty(boolean[][] grid) {
        int size = grid.length;
        int penalty = 0;
        int dark = 0;
        for (int a = 0; a < size; a++) {
            for (boolean rows : new boolean[] {true, false}) {
                boolean[] line = new boolean[size];
                for (int b = 0; b < size; b++) {
                    line[b] = rows ? grid[a][b] : grid[b][a];
                }
                for (int b = 0; b < size; ) {
                    int end = b;
                    while (end < size && line[end] == line[b]) {
                        end++;
                    }
                    if (end - b >= 5) {
                        penalty += 3 + end - b - 5;
                    }
                    b = end;
                }
                penalty += 40 * countFinderLike(line);
            }
        }
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                dark += grid[y][x] ? 1 : 0;
                if (x + 1 < size && y + 1 < size && grid[y][x] == grid[y][x + 1] && grid[y][x] == grid[y + 1][x] && grid[y][x] == grid[y + 1][x + 1]) {
                    penalty += 3;
                }
            }
        }
        int total = size * size;
        int k = (Math.abs(dark * 20 - total * 10) + total - 1) / total - 1;
        return penalty + k * 10;
    }

    // 1:1:3:1:1 dark-light-dark-light-dark with four light modules on one side (the finder look-alike).
    private static int countFinderLike(boolean[] line) {
        int count = 0;
        for (int i = 0; i + 7 <= line.length; i++) {
            if (line[i] && !line[i + 1] && line[i + 2] && line[i + 3] && line[i + 4] && !line[i + 5] && line[i + 6]) {
                boolean before = i >= 4 && !line[i - 4] && !line[i - 3] && !line[i - 2] && !line[i - 1];
                boolean after = i + 11 <= line.length && !line[i + 7] && !line[i + 8] && !line[i + 9] && !line[i + 10];
                count += (before ? 1 : 0) + (after ? 1 : 0);
            }
        }
        return count;
    }
}
