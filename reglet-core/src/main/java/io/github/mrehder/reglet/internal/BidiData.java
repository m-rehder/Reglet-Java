package io.github.mrehder.reglet.internal;

import java.util.Arrays;

/** Access to the generated Unicode bidi data (classes, bracket pairs, mirrors). Internal API. */
public final class BidiData {
    /** A bracket pair (UAX #9 N0). */
    public record Bracket(int paired, boolean isOpen) {}

    private BidiData() {}

    /** Bidi class of a code point (default L). */
    public static BidiClass bidiClass(int codePoint) {
        int low = 0;
        int high = BidiTables.RANGE_START.length - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            if (codePoint < BidiTables.RANGE_START[mid]) {
                high = mid - 1;
            } else if (codePoint > BidiTables.RANGE_END[mid]) {
                low = mid + 1;
            } else {
                return BidiClass.of(BidiTables.RANGE_CLASS[mid]);
            }
        }
        return BidiClass.L;
    }

    /** The bracket pair of a code point, or null. */
    public static Bracket bracket(int codePoint) {
        int index = Arrays.binarySearch(BidiTables.BRACKET_CODE, codePoint);
        return index >= 0 ? new Bracket(BidiTables.BRACKET_PAIR[index], BidiTables.BRACKET_OPEN[index]) : null;
    }

    /** The mirrored glyph of a character at a right-to-left level (UAX #9 L4), or the code point itself. */
    public static int mirror(int codePoint) {
        int index = Arrays.binarySearch(BidiTables.MIRROR_CODE, codePoint);
        return index >= 0 ? BidiTables.MIRROR_GLYPH[index] : codePoint;
    }

    /** Whether the code point has a mirrored glyph. */
    public static boolean hasMirror(int codePoint) {
        return Arrays.binarySearch(BidiTables.MIRROR_CODE, codePoint) >= 0;
    }
}
