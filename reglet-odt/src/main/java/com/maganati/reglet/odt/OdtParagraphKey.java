package com.maganati.reglet.odt;

import com.maganati.reglet.ParagraphStyle;

/** Key of an automatic paragraph style: style, compact spacing and break before. */
record OdtParagraphKey(ParagraphStyle style, boolean compact, OdtBreak pageBreak, boolean referenceOnly, boolean forceStyle) {
    OdtParagraphKey(ParagraphStyle style, boolean compact, OdtBreak pageBreak) {
        this(style, compact, pageBreak, false, false);
    }
}
