package com.maganati.reglet.pdf;

import com.maganati.reglet.ImageException;
import com.maganati.reglet.ImageMediaType;
import java.util.Objects;

/**
 * The visible outline of an image as horizontal extents per scan line, normalized to the image box. A tight text wrap
 * uses it to reserve only the space the visible image needs (OF-B06).
 */
final class ImageContour {
    private final double[] left;
    private final double[] right;

    private ImageContour(double[] left, double[] right) {
        this.left = left;
        this.right = right;
    }

    /** The number of sampled bands (vertical resolution of the contour). */
    int bands() {
        return left.length;
    }

    /** The contour of a PNG image, or null when the image is fully opaque (or not a PNG). */
    static ImageContour from(byte[] data, ImageMediaType mediaType) {
        Objects.requireNonNull(data, "data");
        if (mediaType != ImageMediaType.PNG) {
            return null;
        }
        PdfImageData decoded;
        try {
            decoded = PdfPngDecoder.decode(data);
        } catch (ImageException exception) {
            return null;
        }
        byte[] alpha = decoded.alpha();
        if (alpha == null || decoded.width() <= 0 || decoded.height() <= 0 || alpha.length < decoded.width() * decoded.height()) {
            return null;
        }
        // At most 64 bands keep the scan cheap and the outline smooth enough for a wrap.
        int bands = Math.min(64, decoded.height());
        double[] left = new double[bands];
        double[] right = new double[bands];
        boolean visible = false;
        for (int band = 0; band < bands; band++) {
            int from = (int) ((long) band * decoded.height() / bands);
            int to = Math.max(from + 1, (int) ((long) (band + 1) * decoded.height() / bands));
            int min = Integer.MAX_VALUE;
            int max = -1;
            for (int row = from; row < to && row < decoded.height(); row++) {
                int offset = row * decoded.width();
                for (int column = 0; column < decoded.width(); column++) {
                    if ((alpha[offset + column] & 0xFF) < 32) {
                        continue;
                    }
                    min = Math.min(min, column);
                    max = Math.max(max, column);
                }
            }
            // An empty band is no obstacle: its extent is inverted and ignored by extents.
            left[band] = max < 0 ? 1 : (double) min / decoded.width();
            right[band] = max < 0 ? 0 : (double) (max + 1) / decoded.width();
            visible |= max >= 0;
        }
        return visible ? new ImageContour(left, right) : null;
    }

    /** The extents {left, right} of the visible image in the vertical band [top, bottom] (0 top edge, 1 bottom). */
    double[] extents(double top, double bottom) {
        if (left.length == 0) {
            return new double[] {0, 1};
        }
        int first = Math.clamp((int) Math.floor(top * left.length), 0, left.length - 1);
        int last = Math.clamp((int) Math.ceil(bottom * left.length) - 1, first, left.length - 1);
        double min = 1.0;
        double max = 0.0;
        for (int band = first; band <= last; band++) {
            if (right[band] <= left[band]) {
                continue; // empty band
            }
            min = Math.min(min, left[band]);
            max = Math.max(max, right[band]);
        }
        return new double[] {min, max};
    }
}
