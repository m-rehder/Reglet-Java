package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.ImageException;
import io.github.mrehder.reglet.ImageMediaType;

/**
 * Reads pixel dimensions and DPI from PNG (IHDR/pHYs) and JPEG headers (SOFn/APP0). Missing DPI values
 * are replaced by the caller with the default value. Internal API.
 */
public final class ImageMetadataReader {
    /** Documented default when the image specifies no resolution. */
    public static final double DEFAULT_DPI = 96.0;
    private static final double PIXELS_PER_METER_PER_DPI = 39.37007874015748;

    private ImageMetadataReader() {}

    public static ImageMetadata read(byte[] data, ImageMediaType mediaType) {
        return switch (mediaType) {
            case PNG -> readPng(data);
            case JPEG -> readJpeg(data);
            case SVG -> throw new IllegalArgumentException("Unknown image media type: " + mediaType);
        };
    }

    private static ImageMetadata readPng(byte[] data) {
        if (data.length < 24 || (data[0] & 0xFF) != 0x89 || data[1] != 0x50 || data[2] != 0x4E || data[3] != 0x47) {
            throw new ImageException("Not a valid PNG file.");
        }
        if (!is(data, 12, "IHDR")) {
            throw new ImageException("PNG does not start with an IHDR chunk.");
        }
        int width = int32(data, 16);
        int height = int32(data, 20);
        if (width <= 0 || height <= 0) {
            throw new ImageException("PNG has no valid dimensions.");
        }
        double dpiX = 0;
        double dpiY = 0;
        int offset = 8;
        while (offset + 8 <= data.length) {
            int length = int32(data, offset);
            if (length < 0 || offset + 12L + length > data.length) {
                break;
            }
            if (is(data, offset + 4, "pHYs") && length >= 9) {
                int pixelsPerMeterX = int32(data, offset + 8);
                int pixelsPerMeterY = int32(data, offset + 12);
                if (data[offset + 16] == 1) {
                    dpiX = pixelsPerMeterX / PIXELS_PER_METER_PER_DPI;
                    dpiY = pixelsPerMeterY / PIXELS_PER_METER_PER_DPI;
                }
                break;
            }
            if (is(data, offset + 4, "IDAT")) {
                break;
            }
            offset += 12 + length;
        }
        return new ImageMetadata(width, height, dpiX, dpiY);
    }

    private static ImageMetadata readJpeg(byte[] data) {
        if (data.length < 4 || (data[0] & 0xFF) != 0xFF || (data[1] & 0xFF) != 0xD8) {
            throw new ImageException("Not a valid JPEG file.");
        }
        int width = 0;
        int height = 0;
        int components = 0;
        double dpiX = 0;
        double dpiY = 0;
        int offset = 2;
        while (offset + 4 <= data.length) {
            if ((data[offset] & 0xFF) != 0xFF) {
                offset++;
                continue;
            }
            int marker = data[offset + 1] & 0xFF;
            offset += 2;
            if (marker == 0xD8 || marker == 0xD9 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                continue;
            }
            int length = uint16(data, offset);
            if (length < 2 || offset + length > data.length) {
                break;
            }
            int segment = offset + 2;
            int segmentLength = length - 2;
            if (marker == 0xE0 && segmentLength >= 12 && data[segment] == 'J' && data[segment + 1] == 'F'
                && data[segment + 2] == 'I' && data[segment + 3] == 'F' && data[segment + 4] == 0) {
                int units = data[segment + 7] & 0xFF;
                int xDensity = uint16(data, segment + 8);
                int yDensity = uint16(data, segment + 10);
                if (units == 1) {
                    dpiX = xDensity;
                    dpiY = yDensity;
                } else if (units == 2) {
                    dpiX = xDensity * 2.54;
                    dpiY = yDensity * 2.54;
                }
            } else if (marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                if (segmentLength >= 6) {
                    height = uint16(data, segment + 1);
                    width = uint16(data, segment + 3);
                    components = data[segment + 5] & 0xFF;
                }
                break;
            }
            offset += length;
        }
        if (width <= 0 || height <= 0) {
            throw new ImageException("JPEG dimensions could not be read.");
        }
        return new ImageMetadata(width, height, dpiX, dpiY, components);
    }

    private static boolean is(byte[] data, int offset, String type) {
        for (int i = 0; i < 4; i++) {
            if (data[offset + i] != type.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static int int32(byte[] data, int offset) {
        return (data[offset] & 0xFF) << 24 | (data[offset + 1] & 0xFF) << 16 | (data[offset + 2] & 0xFF) << 8 | (data[offset + 3] & 0xFF);
    }

    private static int uint16(byte[] data, int offset) {
        return (data[offset] & 0xFF) << 8 | (data[offset + 1] & 0xFF);
    }
}
