package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.ImageBlock;
import io.github.mrehder.reglet.ImageException;
import io.github.mrehder.reglet.ImageMediaType;
import io.github.mrehder.reglet.Length;

/** Computes the display size of an image from pixels, DPI and scaling mode. Internal API. */
public final class ImageLayout {
    /** A display size. */
    public record Size(Length width, Length height) {}

    private ImageLayout() {}

    public static Size resolve(ImageBlock image) {
        if (image.mediaType() == ImageMediaType.SVG) {
            // An SVG carries its own size; an explicit size in the model wins.
            if (image.width() != null && image.height() != null) {
                return new Size(image.width(), image.height());
            }
            SvgMetadata.Size intrinsic = SvgMetadata.read(image.rawData());
            if (intrinsic != null) {
                double svgAspect = intrinsic.height() / intrinsic.width();
                if (image.width() != null) {
                    return new Size(image.width(), Length.fromPoints(image.width().points() * svgAspect));
                }
                if (image.height() != null) {
                    return new Size(Length.fromPoints(image.height().points() / svgAspect), image.height());
                }
                return new Size(Length.fromPoints(intrinsic.width()), Length.fromPoints(intrinsic.height()));
            }
            throw new ImageException("SVG images need an explicit width and height.");
        }
        ImageMetadata metadata = ImageMetadataReader.read(image.rawData(), image.mediaType());
        double dpiX = metadata.dpiX() > 0 ? metadata.dpiX() : ImageMetadataReader.DEFAULT_DPI;
        double dpiY = metadata.dpiY() > 0 ? metadata.dpiY() : ImageMetadataReader.DEFAULT_DPI;
        Length pixelWidth = Length.fromInches(metadata.pixelWidth() / dpiX);
        Length pixelHeight = Length.fromInches(metadata.pixelHeight() / dpiY);
        if (pixelWidth.points() <= 0 || pixelHeight.points() <= 0) {
            throw new ImageException("Image has no valid pixel dimensions.");
        }
        double aspect = pixelHeight.points() / pixelWidth.points();
        switch (image.scaleMode()) {
            case FIT_WIDTH -> {
                Length width = image.width() != null ? image.width() : pixelWidth;
                return new Size(width, Length.fromPoints(width.points() * aspect));
            }
            case CONTAIN -> {
                Length boxWidth = image.width() != null ? image.width() : pixelWidth;
                Length boxHeight = image.height() != null ? image.height() : pixelHeight;
                double scale = Math.min(boxWidth.points() / pixelWidth.points(), boxHeight.points() / pixelHeight.points());
                return new Size(Length.fromPoints(pixelWidth.points() * scale), Length.fromPoints(pixelHeight.points() * scale));
            }
            default -> {
                if (image.width() != null && image.height() != null) {
                    return new Size(image.width(), image.height());
                }
                if (image.width() != null) {
                    return new Size(image.width(), Length.fromPoints(image.width().points() * aspect));
                }
                if (image.height() != null) {
                    return new Size(Length.fromPoints(image.height().points() / aspect), image.height());
                }
                return new Size(pixelWidth, pixelHeight);
            }
        }
    }
}
