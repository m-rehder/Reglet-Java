package io.github.mrehder.reglet;

import java.util.Objects;

/** An embedded image. */
public final class ImageBlock extends Block implements Cloneable {
    private ImageBlock rasterFallback;
    private String altText;
    private Length width;
    private Length height;
    private ImageScaleMode scaleMode = ImageScaleMode.ORIGINAL;
    private ImageCrop crop;
    private ImageWrap wrap = ImageWrap.NONE;
    private boolean takesAnchorLine = true;
    private HorizontalAnchor horizontalRelativeTo = HorizontalAnchor.COLUMN;
    private VerticalAnchor verticalRelativeTo = VerticalAnchor.PARAGRAPH;
    private HorizontalFloatAlignment horizontalAlignment;
    private VerticalFloatAlignment verticalAlignment;
    private Length offsetX;
    private Length offsetY;

    private final byte[] data;
    private final ImageMediaType mediaType;

    /**
     * Creates an image from bytes and media type; the bytes are copied.
     *
     * @throws IllegalArgumentException the data is empty
     */
    public ImageBlock(byte[] data, ImageMediaType mediaType) {
        this.mediaType = Objects.requireNonNull(mediaType, "mediaType");
        if (data.length == 0) {
            throw new IllegalArgumentException("Image data must not be empty.");
        }
        this.data = data.clone();
    }

    /** The image bytes as a defensive copy. */
    public byte[] data() {
        return data.clone();
    }

    /** Internal API: the image bytes without a copy for the writers; do not modify. */
    public byte[] rawData() {
        return data;
    }

    /** The media type of the image bytes. */
    public ImageMediaType mediaType() {
        return mediaType;
    }

    /** Optional PNG or JPEG used by DOCX readers that do not support SVG. */
    public ImageBlock rasterFallback() {
        return rasterFallback;
    }

    /** Returns a copy with {@link #rasterFallback()} set. */
    public ImageBlock withRasterFallback(ImageBlock value) {
        if (value != null && (mediaType != ImageMediaType.SVG || value.mediaType() == ImageMediaType.SVG)) {
            throw new IllegalArgumentException("A raster fallback is only supported for SVG images and must be PNG or JPEG.");
        }
        ImageBlock copy = copy();
        copy.rasterFallback = value;
        return copy;
    }

    /** Alternative text for accessibility. */
    public String altText() {
        return altText;
    }

    /** Returns a copy with {@link #altText()} set. */
    public ImageBlock withAltText(String value) {
        ImageBlock copy = copy();
        copy.altText = value;
        return copy;
    }

    /** Display width; null means automatic. */
    public Length width() {
        return width;
    }

    /** Returns a copy with {@link #width()} set. */
    public ImageBlock withWidth(Length value) {
        if (value != null && value.points() <= 0) {
            throw new IllegalArgumentException("Image width must be positive.");
        }
        ImageBlock copy = copy();
        copy.width = value;
        return copy;
    }

    /** Display height; null means automatic. */
    public Length height() {
        return height;
    }

    /** Returns a copy with {@link #height()} set. */
    public ImageBlock withHeight(Length value) {
        if (value != null && value.points() <= 0) {
            throw new IllegalArgumentException("Image height must be positive.");
        }
        ImageBlock copy = copy();
        copy.height = value;
        return copy;
    }

    /** Scaling mode. */
    public ImageScaleMode scaleMode() {
        return scaleMode;
    }

    /** Returns a copy with {@link #scaleMode()} set. */
    public ImageBlock withScaleMode(ImageScaleMode value) {
        Objects.requireNonNull(value, "scaleMode");
        ImageBlock copy = copy();
        copy.scaleMode = value;
        return copy;
    }

    /** Cropping cut off on each side (phase AA, AA02); null means no cropping. */
    public ImageCrop crop() {
        return crop;
    }

    /** Returns a copy with {@link #crop()} set. */
    public ImageBlock withCrop(ImageCrop value) {
        if (value != null) {
            if (value.left() < 0 || value.left() > 0.5 || value.top() < 0 || value.top() > 0.5
                || value.right() < 0 || value.right() > 0.5 || value.bottom() < 0 || value.bottom() > 0.5) {
                throw new IllegalArgumentException("A crop fraction must be between 0 and 0.5.");
            }
            if (value.left() + value.right() >= 1 || value.top() + value.bottom() >= 1) {
                throw new IllegalArgumentException("The crop fractions must leave part of the image.");
            }
        }
        ImageBlock copy = copy();
        copy.crop = value;
        return copy;
    }

    /** Wrapping of the text around a floating image (phase AA, AA01); {@link ImageWrap#NONE} is inline. */
    public ImageWrap wrap() {
        return wrap;
    }

    /** Returns a copy with {@link #wrap()} set. */
    public ImageBlock withWrap(ImageWrap value) {
        Objects.requireNonNull(value, "wrap");
        ImageBlock copy = copy();
        copy.wrap = value;
        return copy;
    }

    /** Whether a floating image takes an empty line of its own (its anchor paragraph), as Word and LibreOffice lay it out; false places it without one, as MigraDoc does. The PDF writer honours it; DOCX and ODT need the anchor paragraph and report that they keep it. */
    public boolean takesAnchorLine() {
        return takesAnchorLine;
    }

    /** Returns a copy with {@link #takesAnchorLine()} set. */
    public ImageBlock withTakesAnchorLine(boolean value) {
        ImageBlock copy = copy();
        copy.takesAnchorLine = value;
        return copy;
    }

    /** What {@link #offsetX()} or {@link #horizontalAlignment()} of a floating object counts from; the column by default. */
    public HorizontalAnchor horizontalRelativeTo() {
        return horizontalRelativeTo;
    }

    /** Returns a copy with {@link #horizontalRelativeTo()} set. */
    public ImageBlock withHorizontalRelativeTo(HorizontalAnchor value) {
        Objects.requireNonNull(value, "horizontalRelativeTo");
        ImageBlock copy = copy();
        copy.horizontalRelativeTo = value;
        return copy;
    }

    /** What {@link #offsetY()} or {@link #verticalAlignment()} of a floating object counts from; the paragraph by default. */
    public VerticalAnchor verticalRelativeTo() {
        return verticalRelativeTo;
    }

    /** Returns a copy with {@link #verticalRelativeTo()} set. */
    public ImageBlock withVerticalRelativeTo(VerticalAnchor value) {
        Objects.requireNonNull(value, "verticalRelativeTo");
        ImageBlock copy = copy();
        copy.verticalRelativeTo = value;
        return copy;
    }

    /** Aligns a floating object within {@link #horizontalRelativeTo()}; when set, {@link #offsetX()} is ignored. */
    public HorizontalFloatAlignment horizontalAlignment() {
        return horizontalAlignment;
    }

    /** Returns a copy with {@link #horizontalAlignment()} set. */
    public ImageBlock withHorizontalAlignment(HorizontalFloatAlignment value) {
        ImageBlock copy = copy();
        copy.horizontalAlignment = value;
        return copy;
    }

    /** Aligns a floating object within {@link #verticalRelativeTo()}; when set, {@link #offsetY()} is ignored. */
    public VerticalFloatAlignment verticalAlignment() {
        return verticalAlignment;
    }

    /** Returns a copy with {@link #verticalAlignment()} set. */
    public ImageBlock withVerticalAlignment(VerticalFloatAlignment value) {
        ImageBlock copy = copy();
        copy.verticalAlignment = value;
        return copy;
    }

    /** Horizontal offset of a floating image; null means 0. */
    public Length offsetX() {
        return offsetX;
    }

    /** Returns a copy with {@link #offsetX()} set. */
    public ImageBlock withOffsetX(Length value) {
        if (value != null && !Double.isFinite(value.points())) {
            throw new IllegalArgumentException("The offset must be finite.");
        }
        ImageBlock copy = copy();
        copy.offsetX = value;
        return copy;
    }

    /** Vertical offset of a floating image; null means 0. */
    public Length offsetY() {
        return offsetY;
    }

    /** Returns a copy with {@link #offsetY()} set. */
    public ImageBlock withOffsetY(Length value) {
        if (value != null && !Double.isFinite(value.points())) {
            throw new IllegalArgumentException("The offset must be finite.");
        }
        ImageBlock copy = copy();
        copy.offsetY = value;
        return copy;
    }

    private ImageBlock copy() {
        try {
            return (ImageBlock) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
