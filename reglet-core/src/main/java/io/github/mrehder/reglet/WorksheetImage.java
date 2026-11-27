package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.CellReference;
import java.util.Arrays;

/** A PNG or JPEG image whose top-left corner sits in a cell (Excel's one-cell anchor). */
public final class WorksheetImage implements Cloneable {
    private Integer widthPixels;
    private Integer heightPixels;
    private String alternativeText;

    private final byte[] data;
    private final ImageInfo info;
    private final int row;
    private final int column;

    /**
     * Creates an image anchored at a 1-based row and column; the bytes are copied.
     *
     * @throws ImageException the bytes are neither PNG nor JPEG
     */
    public WorksheetImage(byte[] data, int row, int column) {
        CellReference.check(row, column);
        this.info = ImageInfo.read(data);
        this.data = data.clone();
        this.row = row;
        this.column = column;
    }

    /** A copy of the image bytes. */
    public byte[] data() {
        return data.clone();
    }

    /** Internal API: the image bytes without a copy; do not modify. */
    public byte[] rawData() {
        return data;
    }

    /** The format and pixel size read from the bytes. */
    public ImageInfo info() {
        return info;
    }

    /** The 1-based row of the anchor cell. */
    public int row() {
        return row;
    }

    /** The 1-based column of the anchor cell. */
    public int column() {
        return column;
    }

    /** The shown width in pixels; null keeps the image's own width. */
    public Integer widthPixels() {
        return widthPixels;
    }

    /** Returns a copy with {@link #widthPixels()} set. */
    public WorksheetImage withWidthPixels(Integer value) {
        if (value != null && value <= 0) {
            throw new IllegalArgumentException("The width must be positive.");
        }
        WorksheetImage copy = copy();
        copy.widthPixels = value;
        return copy;
    }

    /** The shown height in pixels; null keeps the image's own height. */
    public Integer heightPixels() {
        return heightPixels;
    }

    /** Returns a copy with {@link #heightPixels()} set. */
    public WorksheetImage withHeightPixels(Integer value) {
        if (value != null && value <= 0) {
            throw new IllegalArgumentException("The height must be positive.");
        }
        WorksheetImage copy = copy();
        copy.heightPixels = value;
        return copy;
    }

    /** Alternative text; null means none. */
    public String alternativeText() {
        return alternativeText;
    }

    /** Returns a copy with {@link #alternativeText()} set. */
    public WorksheetImage withAlternativeText(String value) {
        WorksheetImage copy = copy();
        copy.alternativeText = value;
        return copy;
    }

    private WorksheetImage copy() {
        try {
            return (WorksheetImage) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
