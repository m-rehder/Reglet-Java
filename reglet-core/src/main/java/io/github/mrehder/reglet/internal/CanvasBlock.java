package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.Block;

/**
 * A page drawn at fixed coordinates (PdfCanvas). Internal: only the PDF writer knows the drawing; the
 * flow layout carries it as the single block of a margin-less section.
 */
public final class CanvasBlock extends Block {
    private final Object drawing;

    public CanvasBlock(Object drawing) {
        this.drawing = drawing;
    }

    public Object drawing() {
        return drawing;
    }
}
