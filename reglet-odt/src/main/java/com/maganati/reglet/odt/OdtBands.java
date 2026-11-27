package com.maganati.reglet.odt;

import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Section;
import java.util.ArrayList;
import java.util.List;

/** The headers and footers of a section in the order the writers visit them. */
final class OdtBands {
    private OdtBands() {}

    /** Header, footer, first header, first footer, even header, even footer; the ones the section has. */
    static List<HeaderFooter> of(Section section) {
        List<HeaderFooter> bands = new ArrayList<>(6);
        for (HeaderFooter band : new HeaderFooter[] {section.header(), section.footer(), section.firstHeader(),
                section.firstFooter(), section.evenHeader(), section.evenFooter()}) {
            if (band != null) {
                bands.add(band);
            }
        }
        return bands;
    }
}
