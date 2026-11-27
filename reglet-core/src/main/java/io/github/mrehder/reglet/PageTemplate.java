package io.github.mrehder.reglet;

import java.util.Objects;

/** A page template: design elements applied to every page. Unlike {@link DocumentTemplate} it is not file-based, but is built from the model (phase S). It extends the PDF writer's options with headers/footers, a watermark and a page frame; missing elements are not drawn. */
public final class PageTemplate implements Cloneable {
    private HeaderFooter header;
    private HeaderFooter footer;
    private Watermark watermark;
    private PictureWatermark pictureWatermark;
    private PageFrame pageFrame;

    /** Creates an instance with default values. */
    public PageTemplate() {}

    /** Optional header for all pages. */
    public HeaderFooter header() {
        return header;
    }

    /** Returns a copy with {@link #header()} set. */
    public PageTemplate withHeader(HeaderFooter value) {
        PageTemplate copy = copy();
        copy.header = value;
        return copy;
    }

    /** Optional footer for all pages. */
    public HeaderFooter footer() {
        return footer;
    }

    /** Returns a copy with {@link #footer()} set. */
    public PageTemplate withFooter(HeaderFooter value) {
        PageTemplate copy = copy();
        copy.footer = value;
        return copy;
    }

    /** Optional watermark behind the content. */
    public Watermark watermark() {
        return watermark;
    }

    /** Returns a copy with {@link #watermark()} set. */
    public PageTemplate withWatermark(Watermark value) {
        PageTemplate copy = copy();
        copy.watermark = value;
        return copy;
    }

    /** Optional picture watermark behind the content (OF-B09). */
    public PictureWatermark pictureWatermark() {
        return pictureWatermark;
    }

    /** Returns a copy with {@link #pictureWatermark()} set. */
    public PageTemplate withPictureWatermark(PictureWatermark value) {
        PageTemplate copy = copy();
        copy.pictureWatermark = value;
        return copy;
    }

    /** Optional page frame around the type area. */
    public PageFrame pageFrame() {
        return pageFrame;
    }

    /** Returns a copy with {@link #pageFrame()} set. */
    public PageTemplate withPageFrame(PageFrame value) {
        PageTemplate copy = copy();
        copy.pageFrame = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof PageTemplate other && Objects.equals(header, other.header) && Objects.equals(footer, other.footer) && Objects.equals(watermark, other.watermark) && Objects.equals(pictureWatermark, other.pictureWatermark) && Objects.equals(pageFrame, other.pageFrame);
    }

    @Override
    public int hashCode() {
        return Objects.hash(header, footer, watermark, pictureWatermark, pageFrame);
    }

    private PageTemplate copy() {
        try {
            return (PageTemplate) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
