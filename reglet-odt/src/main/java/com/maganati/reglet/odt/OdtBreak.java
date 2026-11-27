package com.maganati.reglet.odt;

/**
 * A break before a block; with {@link #masterPage()} also a section break.
 *
 * @param masterPage the master page the break switches to, or null for a plain page break
 * @param pageNumberStart the start page number, or null
 * @param pageNumberOnly whether the style only carries the start number and no page break
 */
record OdtBreak(String masterPage, Integer pageNumberStart, boolean pageNumberOnly) {
    OdtBreak(String masterPage) {
        this(masterPage, null, false);
    }

    OdtBreak(String masterPage, Integer pageNumberStart) {
        this(masterPage, pageNumberStart, false);
    }
}
