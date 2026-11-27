package com.maganati.reglet.odt;

/** Stable names for the styles per document section (1-based). */
final class OdtSectionNames {
    private OdtSectionNames() {}

    static String pageLayout(int index) {
        return "pm" + index;
    }

    /** The first master page is named like the ODF standard page {@code Standard}. */
    static String masterPage(int index) {
        return index == 1 ? "Standard" : "Standard" + index;
    }

    static String sectionStyle(int index) {
        return "Sect" + index;
    }

    /** Paragraph style that switches the master with a page break. */
    static String breakStyle(int index) {
        return "SectBreak" + index;
    }
}
