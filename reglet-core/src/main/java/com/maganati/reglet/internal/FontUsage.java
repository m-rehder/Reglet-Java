package com.maganati.reglet.internal;

import com.maganati.reglet.Block;
import com.maganati.reglet.CharacterStyle;
import com.maganati.reglet.DocumentSearch;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** The font families a document names (for embedding fonts in DOCX and ODT). Internal API. */
public final class FontUsage {
    private FontUsage() {}

    /**
     * The families of the defaults, the styles and the text runs of the body, headers and footers, case
     * insensitive, in first-seen order. shortcut: runs inside notes and text boxes are not scanned; their
     * font is not embedded.
     */
    public static Collection<String> families(PortableDocument document) {
        Map<String, String> families = new LinkedHashMap<>();
        add(families, document.defaults().fontFamily());
        for (ParagraphStyle style : document.styles()) {
            add(families, style.fontFamily());
        }
        for (CharacterStyle style : document.characterStyles()) {
            add(families, style.fontFamily());
        }
        for (Section section : document.sections()) {
            for (Block block : DocumentSearch.blocksOf(section)) {
                for (TextRun run : DocumentSearch.runsOf(block)) {
                    add(families, run.fontFamily());
                }
            }
        }
        return families.values();
    }

    private static void add(Map<String, String> families, String family) {
        if (!NetChar.isNullOrWhiteSpace(family)) {
            families.putIfAbsent(family.toUpperCase(Locale.ROOT), family);
        }
    }
}
