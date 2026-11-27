package io.github.mrehder.reglet;

/** How a section starts (the break before the section). */
public enum SectionStartType {
    /** The section starts on the next page (the default). */
    NEXT_PAGE,
    /** The section continues on the same page (no page break). */
    CONTINUOUS,
    /** The section starts on the next odd page (a blank page is inserted if needed). */
    ODD_PAGE,
    /** The section starts on the next even page (a blank page is inserted if needed). */
    EVEN_PAGE,
}
