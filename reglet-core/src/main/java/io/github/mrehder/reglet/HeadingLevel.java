package io.github.mrehder.reglet;

/** Level of a heading (1 to 6). */
public enum HeadingLevel {
    /** Heading 1. */
    LEVEL1,
    /** Heading 2. */
    LEVEL2,
    /** Heading 3. */
    LEVEL3,
    /** Heading 4. */
    LEVEL4,
    /** Heading 5. */
    LEVEL5,
    /** Heading 6. */
    LEVEL6;

    /** The numeric level (1 to 6), the C# enum value. */
    public int value() {
        return ordinal() + 1;
    }

    /**
     * The level with the given number.
     *
     * @throws IllegalArgumentException the number is outside 1 to 6
     */
    public static HeadingLevel of(int level) {
        if (level < 1 || level > 6) {
            throw new IllegalArgumentException("Heading level must be between 1 and 6: " + level);
        }
        return values()[level - 1];
    }
}
