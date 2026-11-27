package io.github.mrehder.reglet;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * An image in the line of a paragraph (Word's {@code wp:inline}): it stands on the baseline like a large
 * character and follows the paragraph's alignment. The image's size, crop and alternative text come from
 * {@link #image()}; its wrap and float settings do not apply.
 */
public final class InlineImage extends Inline {
    private final ImageBlock image;

    /** Creates an inline image from an image. */
    public InlineImage(ImageBlock image) {
        this.image = Objects.requireNonNull(image, "image");
    }

    /** Creates an inline image from bytes and media type with the image's own size. */
    public InlineImage(byte[] data, ImageMediaType mediaType) {
        this(new ImageBlock(data, mediaType));
    }

    /** Creates an inline image from bytes and media type with a size (null keeps the image's own). */
    public InlineImage(byte[] data, ImageMediaType mediaType, Length width, Length height) {
        this(new ImageBlock(data, mediaType).withWidth(width).withHeight(height));
    }

    /** The image: bytes, size, crop and alternative text. */
    public ImageBlock image() {
        return image;
    }

    /** Internal API: the images in a run of inlines, also inside hyperlinks. */
    public static List<ImageBlock> in(List<Inline> inlines) {
        List<ImageBlock> result = new ArrayList<>();
        for (Inline inline : inlines) {
            if (inline instanceof InlineImage inlineImage) {
                result.add(inlineImage.image);
            } else if (inline instanceof Hyperlink link) {
                result.addAll(in(link.inlines()));
            }
        }
        return result;
    }
}
