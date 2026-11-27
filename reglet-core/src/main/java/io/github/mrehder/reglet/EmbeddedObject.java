package io.github.mrehder.reglet;

import java.util.Base64;
import java.util.Locale;
import java.util.Objects;

/** An object another program owns, embedded in the document (ADR-0029): kept as opaque bytes with a preview picture. The library never opens, runs or updates it. DOCX and ODT store it; PDF draws the preview. */
public final class EmbeddedObject extends Block implements Cloneable {
    private String progId = "";
    private String fileExtension = "bin";
    private ImageBlock preview;

    /** Internal API: a transparent 1x1 PNG, drawn by the writers when an object has no preview (so the file stays valid). */
    public static final byte[] PLACEHOLDER_PREVIEW_PNG = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAAC0lEQVR42mNgAAIAAAUAAen63NgAAAAASUVORK5CYII=");

    private final byte[] data;
    private final EmbeddedObjectKind kind;
    private final Length width;
    private final Length height;

    /**
     * Creates an embedded object; the bytes are copied.
     *
     * @throws IllegalArgumentException the data is empty or the size is not positive
     */
    public EmbeddedObject(byte[] data, EmbeddedObjectKind kind, Length width, Length height) {
        if (data.length == 0) {
            throw new IllegalArgumentException("The data of an embedded object must not be empty.");
        }
        this.kind = Objects.requireNonNull(kind, "kind");
        if (width.points() <= 0 || height.points() <= 0) {
            throw new IllegalArgumentException("The size of an embedded object must be positive.");
        }
        this.data = data.clone();
        this.width = width;
        this.height = height;
    }

    /** What the bytes are. */
    public EmbeddedObjectKind kind() {
        return kind;
    }

    /** The bytes of the object as a defensive copy. */
    public byte[] data() {
        return data.clone();
    }

    /** Internal API: the bytes without a copy; do not modify. */
    public byte[] rawData() {
        return data;
    }

    /** The size on the page. */
    public Length width() {
        return width;
    }

    /** The size on the page. */
    public Length height() {
        return height;
    }

    /** The OLE program id ({@code Excel.Sheet.12}); may be empty. */
    public String progId() {
        return progId;
    }

    /** Returns a copy with {@link #progId()} set. */
    public EmbeddedObject withProgId(String value) {
        Objects.requireNonNull(value, "progId");
        EmbeddedObject copy = copy();
        copy.progId = value;
        return copy;
    }

    /** The file extension of a {@link EmbeddedObjectKind#PACKAGE} part without the dot ({@code xlsx}); letters and digits, at most 8. {@code bin} by default. */
    public String fileExtension() {
        return fileExtension;
    }

    /** Returns a copy with {@link #fileExtension()} set. */
    public EmbeddedObject withFileExtension(String value) {
        if (value == null || value.isEmpty() || value.length() > 8 || !value.chars().allMatch(c -> (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z'))) {
            throw new IllegalArgumentException("The file extension must be 1 to 8 letters or digits.");
        }
        EmbeddedObject copy = copy();
        copy.fileExtension = value.toLowerCase(Locale.ROOT);
        return copy;
    }

    /** The preview picture (PNG or JPEG), or null. */
    public ImageBlock preview() {
        return preview;
    }

    /** Returns a copy with {@link #preview()} set. */
    public EmbeddedObject withPreview(ImageBlock value) {
        if (value != null && value.mediaType() == ImageMediaType.SVG) {
            throw new IllegalArgumentException("The preview of an embedded object must be a PNG or JPEG.");
        }
        EmbeddedObject copy = copy();
        copy.preview = value;
        return copy;
    }

    private EmbeddedObject copy() {
        try {
            return (EmbeddedObject) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
