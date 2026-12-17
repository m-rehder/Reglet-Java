package com.maganati.reglet.pdf;

import com.maganati.reglet.pdf.internal.PageDrawing;
import com.maganati.reglet.Color;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.PageOrientation;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.TextUnderlineStyle;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** A page of a {@link PdfCanvas}: coordinates are points from the top left of the page, y down, shifted by {@link #translate}. */
public final class PdfCanvasPage {
    private record Bookmark(String name, double y) {}

    private final PdfCanvas canvas;
    private final List<BiConsumer<PdfPageRenderer, PdfImageManager>> operations = new ArrayList<>();
    private final List<Bookmark> bookmarks = new ArrayList<>();
    private final Deque<double[]> states = new ArrayDeque<>();
    private final PageSize size;
    private final PageOrientation orientation;
    private final double width;
    private final double height;
    private double offsetX;
    private double offsetY;

    PdfCanvasPage(PdfCanvas canvas, PageSize size, PageOrientation orientation, double width, double height) {
        this.canvas = canvas;
        this.size = size;
        this.orientation = orientation;
        this.width = width;
        this.height = height;
    }

    /** The paper size. */
    public PageSize size() {
        return size;
    }

    /** The orientation. */
    public PageOrientation orientation() {
        return orientation;
    }

    /** The width of the page in points (after the orientation). */
    public double width() {
        return width;
    }

    /** The height of the page in points (after the orientation). */
    public double height() {
        return height;
    }

    /** Moves the origin of the following drawing. */
    public void translate(double dx, double dy) {
        offsetX += dx;
        offsetY += dy;
    }

    /** Saves the current origin. */
    public void saveState() {
        states.push(new double[] {offsetX, offsetY});
    }

    /**
     * Restores the origin saved by the matching {@link #saveState}.
     *
     * @throws IllegalStateException there is no saved state
     */
    public void restoreState() {
        double[] state = states.poll();
        if (state == null) {
            throw new IllegalStateException("RestoreState without a matching SaveState.");
        }
        offsetX = state[0];
        offsetY = state[1];
    }

    /** The width of a text in points, exactly as {@link #drawText} draws it. */
    public double measureText(String text, PdfCanvasFont font, double size) {
        return canvas.measureText(text, font, size);
    }

    /** Draws a single line of text in black with its baseline's left end at (x, y). */
    public void drawText(String text, PdfCanvasFont font, double size, double x, double y) {
        drawText(text, font, size, x, y, TextAnchor.BASELINE_LEFT, null);
    }

    /**
     * Draws a single line of text; line breaks are not interpreted.
     *
     * @param anchor which point of the text lies at (x, y)
     * @param color text colour; black when null
     */
    public void drawText(String text, PdfCanvasFont font, double size, double x, double y, TextAnchor anchor, Color color) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(font, "font");
        if (size <= 0) {
            throw new IllegalArgumentException("size must be positive: " + size);
        }
        double left = x + offsetX;
        double top = y + offsetY;
        Color fill = color != null ? color : Color.BLACK;
        TextAnchor where = anchor != null ? anchor : TextAnchor.BASELINE_LEFT;
        operations.add((renderer, images) -> {
            PdfFontHandle handle = renderer.fonts().font(font.family(), font.bold(), font.italic());
            double textWidth = handle.measure(text, size);
            double startX = switch (where) {
                case BASELINE_CENTER, TOP_CENTER, CENTER -> left - textWidth / 2;
                case BASELINE_RIGHT, TOP_RIGHT, CENTER_RIGHT -> left - textWidth;
                default -> left;
            };
            double ascent = handle.metrics().ascentEm() * size;
            double descent = handle.metrics().descentEm() * size;
            double baseline = switch (where) {
                case TOP_LEFT, TOP_CENTER, TOP_RIGHT -> top + ascent;
                case CENTER_LEFT, CENTER, CENTER_RIGHT -> top + (ascent - descent) / 2;
                default -> top;
            };
            renderer.beginStructure("P");
            renderer.writeLine(handle, text, size, fill, startX, height - baseline);
            renderer.endStructure();
        });
    }

    /** Draws a black straight line of width 1. */
    public void drawLine(double x1, double y1, double x2, double y2) {
        drawLine(x1, y1, x2, y2, 1, null);
    }

    /** Draws a straight line. */
    public void drawLine(double x1, double y1, double x2, double y2, double lineWidth, Color color) {
        if (lineWidth < 0) {
            throw new IllegalArgumentException("width must not be negative: " + lineWidth);
        }
        double ax = x1 + offsetX;
        double ay = y1 + offsetY;
        double bx = x2 + offsetX;
        double by = y2 + offsetY;
        Color stroke = color != null ? color : Color.BLACK;
        artifact(renderer -> renderer.drawLine(ax, height - ay, bx, height - by, stroke, lineWidth, TextUnderlineStyle.SINGLE));
    }

    /** Draws a rectangle, filled and/or outlined; with neither colour nothing is drawn. */
    public void drawRectangle(double x, double y, double rectWidth, double rectHeight, Color fill, Color stroke, double strokeWidth) {
        if (strokeWidth < 0) {
            throw new IllegalArgumentException("strokeWidth must not be negative: " + strokeWidth);
        }
        double left = x + offsetX;
        double bottom = height - (y + offsetY) - rectHeight;
        artifact(renderer -> {
            if (fill != null) {
                renderer.fillRectangle(left, bottom, rectWidth, rectHeight, fill);
            }
            if (stroke != null) {
                renderer.strokeRectangle(left, bottom, rectWidth, rectHeight, strokeWidth, stroke);
            }
        });
    }

    /**
     * Draws a PNG or JPEG image stretched into a rectangle; the same bytes drawn several times are embedded once.
     *
     * @throws com.maganati.reglet.ImageException the bytes are neither PNG nor JPEG
     */
    public void drawImage(byte[] data, double x, double y, double imageWidth, double imageHeight) {
        ImageBlock image = canvas.image(data);
        double left = x + offsetX;
        double bottom = height - (y + offsetY) - imageHeight;
        operations.add((renderer, images) -> {
            PdfImageHandle handle = images.image(image);
            renderer.beginArtifact();
            renderer.drawImage(handle.resourceName(), imageWidth, imageHeight, left, bottom);
            renderer.endArtifact();
        });
    }

    /** Records a drawing of the CSS layout; coordinates are those of the PDF page. */
    void draw(Consumer<PageDrawing> operation) {
        operations.add((renderer, images) -> operation.accept(new PdfPageDrawing(renderer, images)));
    }

    /** A named destination at a height from the top of the page, for links to {@code #name}. */
    void addBookmark(String name, double y) {
        bookmarks.add(new Bookmark(name, y + offsetY));
    }

    /** Draws the recorded operations onto the current PDF page and registers its named destinations. */
    void render(PdfPageRenderer renderer, PdfImageManager images, BiConsumer<String, Double> bookmark) {
        for (BiConsumer<PdfPageRenderer, PdfImageManager> operation : operations) {
            operation.accept(renderer, images);
        }
        for (Bookmark mark : bookmarks) {
            bookmark.accept(mark.name, height - mark.y);
        }
    }

    /** Graphics carry no content, so a tagged reader skips them. */
    private void artifact(Consumer<PdfPageRenderer> draw) {
        operations.add((renderer, images) -> {
            renderer.beginArtifact();
            draw.accept(renderer);
            renderer.endArtifact();
        });
    }
}
