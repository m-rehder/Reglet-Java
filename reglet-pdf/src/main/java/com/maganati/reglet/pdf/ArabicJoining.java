package com.maganati.reglet.pdf;

/**
 * Unicode joining types and Arabic script for the contextual forms (phase P, P03): the Arabic block (U+0600–U+06FF) and
 * Arabic Supplement (U+0750–U+077F) as well as ZWJ/ZWNJ and the combining marks, as in ArabicShaping.txt (Unicode 16).
 */
final class ArabicJoining {
    /** Joining type of a character (U non-joining, R right, L left, D dual, C causing, T transparent). */
    enum JoiningType { U, R, L, D, C, T }

    /** Contextual form of an Arabic letter; NONE is no Arabic letter (no substitution). */
    enum ContextForm { NONE, ISOLATED, INITIAL, MEDIAL, FINAL }

    static final int ZERO_WIDTH_JOINER = 0x200D;
    static final int ZERO_WIDTH_NON_JOINER = 0x200C;

    private ArabicJoining() {}

    /** True if the code point belongs to the Arabic script (basic block). */
    static boolean isArabicScript(int codePoint) {
        return (codePoint >= 0x0600 && codePoint <= 0x06FF) || (codePoint >= 0x0750 && codePoint <= 0x077F);
    }

    private static boolean in(int value, int low, int high) {
        return value >= low && value <= high;
    }

    /** Joining type of a code point. */
    static JoiningType joiningType(int c) {
        if (c == ZERO_WIDTH_JOINER || c == 0x0640) {
            return JoiningType.C;
        }
        // ZWNJ and the prepended number signs (U+0600–0605, U+06DD) are format characters, but ArabicShaping.txt lists
        // them as non-joining instead of transparent.
        if (c == ZERO_WIDTH_NON_JOINER || in(c, 0x0600, 0x0605) || c == 0x06DD) {
            return JoiningType.U;
        }
        // combining marks are transparent (skipped during joining).
        int category = Character.getType(c);
        if (category == Character.NON_SPACING_MARK || category == Character.ENCLOSING_MARK || category == Character.FORMAT) {
            return JoiningType.T;
        }
        if (in(c, 0x0750, 0x077F)) {
            return in(c, 0x0759, 0x075B) || c == 0x076B || c == 0x076C || c == 0x0771 || c == 0x0773 || c == 0x0774 || c == 0x0778 || c == 0x0779
                    ? JoiningType.R : JoiningType.D; // Arabic Supplement
        }
        if (c < 0x0600 || c > 0x06FF) {
            return JoiningType.U;
        }
        if (c == 0x0620) {
            return JoiningType.D;
        }
        if (c == 0x0621) {
            return JoiningType.U; // HAMZA does not connect
        }
        if (in(c, 0x0622, 0x0625) || c == 0x0627 || c == 0x0629 || in(c, 0x062F, 0x0632) || c == 0x0648 || in(c, 0x0671, 0x0673)
                || in(c, 0x0675, 0x0677) || in(c, 0x0688, 0x0699) || c == 0x06C0 || in(c, 0x06C3, 0x06CB) || c == 0x06CD || c == 0x06CF
                || c == 0x06D2 || c == 0x06D3 || c == 0x06D5 || c == 0x06EE || c == 0x06EF) {
            return JoiningType.R;
        }
        if (c == 0x0626 || c == 0x0628 || in(c, 0x062A, 0x062E) || in(c, 0x0633, 0x063F) || in(c, 0x0641, 0x0647) || c == 0x0649 || c == 0x064A
                || in(c, 0x066E, 0x066F) || in(c, 0x0678, 0x0687) || in(c, 0x069A, 0x06BF) || c == 0x06C1 || c == 0x06C2 || c == 0x06CC
                || c == 0x06CE || c == 0x06D0 || c == 0x06D1 || in(c, 0x06FA, 0x06FC) || c == 0x06FF) {
            return JoiningType.D;
        }
        if (in(c, 0x06D6, 0x06DC) || in(c, 0x06DF, 0x06E4) || in(c, 0x06E7, 0x06E8) || in(c, 0x06EA, 0x06ED)) {
            return JoiningType.T;
        }
        return JoiningType.U;
    }

    /** The contextual form per character according to the joining algorithm; letters without a joining neighbour are isolated. */
    static ContextForm[] resolveForms(int[] codePoints) {
        ContextForm[] forms = new ContextForm[codePoints.length];
        for (int i = 0; i < codePoints.length; i++) {
            JoiningType type = joiningType(codePoints[i]);
            if (type != JoiningType.D && type != JoiningType.R) {
                forms[i] = ContextForm.NONE;
                continue;
            }
            JoiningType previous = previousJoining(codePoints, i);
            JoiningType next = nextJoining(codePoints, i);
            boolean joinsPrevious = previous == JoiningType.D || previous == JoiningType.L || previous == JoiningType.C;
            boolean joinsNext = type == JoiningType.D && (next == JoiningType.D || next == JoiningType.R || next == JoiningType.C);
            forms[i] = joinsPrevious ? joinsNext ? ContextForm.MEDIAL : ContextForm.FINAL : joinsNext ? ContextForm.INITIAL : ContextForm.ISOLATED;
        }
        return forms;
    }

    private static JoiningType previousJoining(int[] codePoints, int index) {
        for (int i = index - 1; i >= 0; i--) {
            JoiningType type = joiningType(codePoints[i]);
            if (type != JoiningType.T) {
                return type;
            }
        }
        return JoiningType.U;
    }

    private static JoiningType nextJoining(int[] codePoints, int index) {
        for (int i = index + 1; i < codePoints.length; i++) {
            JoiningType type = joiningType(codePoints[i]);
            if (type != JoiningType.T) {
                return type;
            }
        }
        return JoiningType.U;
    }
}
