package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.ImageBlock;
import io.github.mrehder.reglet.ImageException;
import io.github.mrehder.reglet.ImageMediaType;
import io.github.mrehder.reglet.ResourceLimits;

/** Checks image data against the configured {@link ResourceLimits}. Internal API. */
public final class ImageGuard {
    private ImageGuard() {}

    public static void check(ImageBlock image, ResourceLimits limits) {
        byte[] data = image.rawData();
        int byteCount = data.length;
        if (byteCount > limits.maxImageBytes()) {
            throw new ImageException("The image is " + byteCount + " bytes and exceeds the limit of " + limits.maxImageBytes() + " bytes.");
        }
        if (image.mediaType() == ImageMediaType.SVG) {
            // SVG has no pixel metadata; the size limits are checked on the bytes only.
            return;
        }
        ImageMetadata metadata = ImageMetadataReader.read(data, image.mediaType());
        long pixels = (long) metadata.pixelWidth() * metadata.pixelHeight();
        if (pixels > limits.maxImagePixels()) {
            throw new ImageException("The image has " + pixels + " pixels and exceeds the limit of " + limits.maxImagePixels() + " pixels.");
        }
    }
}
