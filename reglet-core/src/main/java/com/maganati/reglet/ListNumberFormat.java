package com.maganati.reglet;

/** Number format of a numbered list. */
public enum ListNumberFormat {
    /** Arabic numerals: 1, 2, 3. */
    DECIMAL,
    /** Lowercase Roman numerals: i, ii, iii. */
    LOWER_ROMAN,
    /** Uppercase Roman numerals: I, II, III. */
    UPPER_ROMAN,
    /** Lowercase letters: a, b, c. */
    LOWER_LETTER,
    /** Uppercase letters: A, B, C. */
    UPPER_LETTER,
    /** Arabic numerals, below 10 with a leading zero: 01, 02, 10 (Word's decimalZero, ODT's "01, 02, 03, ..."). */
    DECIMAL_ZERO,
}
