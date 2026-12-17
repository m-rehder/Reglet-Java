package com.maganati.reglet.pdf.internal;

import com.maganati.reglet.pdf.PdfCanvas;
import com.maganati.reglet.pdf.PdfCanvasFont;
import com.maganati.reglet.pdf.PdfCanvasPage;
import java.util.function.Consumer;

/** What the CSS layout does with a canvas beyond its public methods; {@link PdfCanvas} sets it when it is loaded. */
public abstract class PdfCanvasAccess {
    private static PdfCanvasAccess instance;

    public static void set(PdfCanvasAccess access) {
        instance = access;
    }

    /** Only after a canvas was made. */
    public static PdfCanvasAccess get() {
        return instance;
    }

    public abstract FontMeasure font(PdfCanvas canvas, PdfCanvasFont font);

    /** Records a drawing with the page itself; coordinates are those of the PDF page. */
    public abstract void draw(PdfCanvasPage page, Consumer<PageDrawing> operation);

    /** A named destination at a height from the top of the page, for links to {@code #name}. */
    public abstract void addBookmark(PdfCanvasPage page, String name, double y);
}
