package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.HeaderFooter;
import io.github.mrehder.reglet.Section;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The headers and footers of a section in the order the scans visit them. Internal API. */
public final class Bands {
    private Bands() {}

    /** Header, footer, first header, first footer, even header, even footer; the missing ones left out. */
    public static List<HeaderFooter> of(Section section) {
        List<HeaderFooter> bands = new ArrayList<>(6);
        for (HeaderFooter band : Arrays.asList(section.header(), section.footer(), section.firstHeader(), section.firstFooter(),
            section.evenHeader(), section.evenFooter())) {
            if (band != null) {
                bands.add(band);
            }
        }
        return bands;
    }
}
