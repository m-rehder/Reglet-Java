package io.github.mrehder.reglet;

/** Describes when the line numbering restarts. */
public enum LineNumberRestart {
    /** The numbering continues across pages and sections. */
    CONTINUOUS,
    /** The numbering restarts on every page (the default, as in Word). */
    NEW_PAGE,
    /** The numbering restarts with every section. */
    NEW_SECTION,
}
