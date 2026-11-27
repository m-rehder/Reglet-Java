package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.ImageMetadata;
import io.github.mrehder.reglet.internal.ImageMetadataReader;

/**
 * The intrinsic size of a PNG or JPEG image, read from its header without decoding the pixels.
 *
 * @param mediaType PNG or JPEG, recognised from the file signature
 * @param pixelWidth width in pixels
 * @param pixelHeight height in pixels
 * @param dpiX horizontal resolution (PNG {@code pHYs}, JPEG JFIF density); null when the file carries none
 * @param dpiY vertical resolution; null when the file carries none
 */
public record ImageInfo(ImageMediaType mediaType, int pixelWidth, int pixelHeight, Double dpiX, Double dpiY) {
    /**
     * Reads the header of a PNG or JPEG image.
     *
     * @throws ImageException the bytes are neither a valid PNG nor a valid JPEG
     */
    public static ImageInfo read(byte[] data) {
        ImageMediaType mediaType;
        if (data.length >= 4 && (data[0] & 0xFF) == 0x89 && data[1] == 0x50 && data[2] == 0x4E && data[3] == 0x47) {
            mediaType = ImageMediaType.PNG;
        } else if (data.length >= 2 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8) {
            mediaType = ImageMediaType.JPEG;
        } else {
            throw new ImageException("The image is neither PNG nor JPEG.");
        }
        ImageMetadata metadata = ImageMetadataReader.read(data, mediaType);
        return new ImageInfo(mediaType, metadata.pixelWidth(), metadata.pixelHeight(),
            metadata.dpiX() > 0 ? metadata.dpiX() : null, metadata.dpiY() > 0 ? metadata.dpiY() : null);
    }
}
