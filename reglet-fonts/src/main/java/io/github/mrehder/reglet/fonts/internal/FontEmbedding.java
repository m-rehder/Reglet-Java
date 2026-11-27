package io.github.mrehder.reglet.fonts.internal;

import io.github.mrehder.reglet.fonts.FontCollection;
import io.github.mrehder.reglet.fonts.FontFace;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Chooses the font files that DOCX and ODT embed. */
public final class FontEmbedding {
    private FontEmbedding() {
    }

    /** A family and one of its faces. */
    public record Selected(String family, FontFace face) {
    }

    /**
     * Every style of the used families that the collection holds and that may be embedded. The messages name the
     * families that are skipped (no font, or the licence forbids embedding).
     */
    public static List<Selected> select(FontCollection fonts, Iterable<String> families, Consumer<String> report) {
        List<String> sorted = new ArrayList<>();
        families.forEach(sorted::add);
        sorted.sort(String.CASE_INSENSITIVE_ORDER);

        List<Selected> result = new ArrayList<>();
        for (String family : sorted) {
            for (FontFace face : fonts.faces(family)) {
                if (face.canEmbed()) {
                    result.add(new Selected(family, face));
                } else {
                    report.accept("Font '" + family + "' (" + face.styleName() + ") is not embedded: its licence does not allow it.");
                }
            }
        }

        return result;
    }
}
