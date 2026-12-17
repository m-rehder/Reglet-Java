package com.maganati.reglet.css;

import com.maganati.reglet.pdf.internal.PageDrawing;
import java.util.function.Consumer;

/**
 * A drawing on one page, in PDF coordinates of that page; {@code stack} and {@code clip} are the stacking context and clip it
 * belongs to (0: the root, none).
 */
record CssOperation(int page, Consumer<PageDrawing> draw, int stack, int clip) {
    CssOperation(int page, Consumer<PageDrawing> draw) {
        this(page, draw, 0, 0);
    }

    CssOperation withPage(int value) {
        return new CssOperation(value, draw, stack, clip);
    }

    CssOperation withDraw(Consumer<PageDrawing> value) {
        return new CssOperation(page, value, stack, clip);
    }

    /** A drawing that is no content (a decoration, a pagination). */
    static Consumer<PageDrawing> artifact(Consumer<PageDrawing> draw) {
        return page -> {
            page.beginArtifact();
            draw.accept(page);
            page.endArtifact();
        };
    }
}
