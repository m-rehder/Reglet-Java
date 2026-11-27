package io.github.mrehder.reglet;

import java.util.Arrays;
import java.util.Objects;

/** A picture watermark that is placed behind the page content (OF-B09). It is the picture counterpart of the text {@link Watermark}. */
public final class PictureWatermark implements Cloneable {
    private Length width;
    private Length height;
    private double opacity = 0.1;
    private Length offsetX;
    private Length offsetY;

    private final byte[] data;
    private final ImageMediaType mediaType;

    /**
     * Creates a picture watermark from image bytes and a media type; the bytes are copied.
     *
     * @throws IllegalArgumentException the data is empty
     */
    public PictureWatermark(byte[] data, ImageMediaType mediaType) {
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

    /** Display width. Null means: half the page width. The aspect ratio of the image is kept if only one of the two sizes is given. */
    public Length width() {
        return width;
    }

    /** Returns a copy with {@link #width()} set. */
    public PictureWatermark withWidth(Length value) {
        if (value != null && value.points() <= 0) {
            throw new IllegalArgumentException("The width of the watermark must be positive.");
        }
        PictureWatermark copy = copy();
        copy.width = value;
        return copy;
    }

    /** Display height. Null means: the height that follows from the width and the aspect ratio of the image. */
    public Length height() {
        return height;
    }

    /** Returns a copy with {@link #height()} set. */
    public PictureWatermark withHeight(Length value) {
        if (value != null && value.points() <= 0) {
            throw new IllegalArgumentException("The height of the watermark must be positive.");
        }
        PictureWatermark copy = copy();
        copy.height = value;
        return copy;
    }

    /** Opacity between 0 (invisible) and 1 (opaque). Default is 0.1. */
    public double opacity() {
        return opacity;
    }

    /** Returns a copy with {@link #opacity()} set. */
    public PictureWatermark withOpacity(double value) {
        if (!Double.isFinite(value) || value < 0 || value > 1) {
            throw new IllegalArgumentException("Opacity must be between 0 and 1.");
        }
        PictureWatermark copy = copy();
        copy.opacity = value;
        return copy;
    }

    /** Horizontal offset from the center of the page. Default is 0. */
    public Length offsetX() {
        return offsetX;
    }

    /** Returns a copy with {@link #offsetX()} set. */
    public PictureWatermark withOffsetX(Length value) {
        PictureWatermark copy = copy();
        copy.offsetX = value;
        return copy;
    }

    /** Vertical offset from the center of the page. Default is 0. */
    public Length offsetY() {
        return offsetY;
    }

    /** Returns a copy with {@link #offsetY()} set. */
    public PictureWatermark withOffsetY(Length value) {
        PictureWatermark copy = copy();
        copy.offsetY = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof PictureWatermark other && Arrays.equals(data, other.data) && mediaType == other.mediaType
            && Objects.equals(width, other.width) && Objects.equals(height, other.height) && opacity == other.opacity
            && Objects.equals(offsetX, other.offsetX) && Objects.equals(offsetY, other.offsetY);
    }

    @Override
    public int hashCode() {
        return Objects.hash(Arrays.hashCode(data), mediaType, width, height, opacity, offsetX, offsetY);
    }

    private PictureWatermark copy() {
        try {
            return (PictureWatermark) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
