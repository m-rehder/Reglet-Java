package com.maganati.reglet.internal;

import com.maganati.reglet.ImageException;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ResourceLimits;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import java.util.zip.DataFormatException;

/** The image conversion of {@link com.maganati.reglet.ImageConversion} as the readers use it. Internal API. */
public final class ImageReading {
    private ImageReading() {}

    /**
     * An image as RGBA, 4 bytes a pixel, rows from the top.
     *
     * @param moreFrames whether frames or pages after the first were left out
     */
    public record Raster(int width, int height, byte[] pixels, boolean hasAlpha, boolean moreFrames) {}

    /** A picture as PNG; {@code moreFrames} tells that frames or pages after the first were left out. */
    public record Png(byte[] data, boolean moreFrames) {}

    /** A picture and its type. */
    public record Picture(byte[] data, ImageMediaType type) {}

    public static boolean canConvert(byte[] data) {
        return isBmp(data) || isGif(data) || isTiff(data);
    }

    private static boolean isBmp(byte[] data) {
        return data.length >= 14 && data[0] == 'B' && data[1] == 'M';
    }

    private static boolean isGif(byte[] data) {
        return startsWith(data, "GIF87a") || startsWith(data, "GIF89a");
    }

    private static boolean isTiff(byte[] data) {
        return data.length >= 8 && (startsWith(data, "II*\0") || startsWith(data, "MM\0*"));
    }

    private static boolean startsWith(byte[] data, String signature) {
        byte[] bytes = signature.getBytes(StandardCharsets.ISO_8859_1);
        if (data.length < bytes.length) {
            return false;
        }
        for (int i = 0; i < bytes.length; i++) {
            if (data[i] != bytes[i]) {
                return false;
            }
        }
        return true;
    }

    /** Decodes a BMP, GIF or TIFF picture and encodes it as PNG; the pixels count against {@code media} when given. */
    public static Png toPng(byte[] data, ReaderGuard.MediaBudget media) {
        Raster raster = decode(data, media);
        return new Png(PngEncoder.encode(raster.width(), raster.height(), raster.pixels(), raster.hasAlpha()), raster.moreFrames());
    }

    /**
     * The picture and its type as the bytes show it, whatever the part name or MIME type said. BMP, GIF and TIFF become
     * PNG (frames or pages after the first reported), EMF and WMF SVG; PNG and JPEG keep their bytes; an SVG declared as
     * such stays SVG. Null, with a warning, for a picture that cannot be read: a writer would fail on it. The pixels
     * decoded count against {@code media}, the budget of the document being read.
     */
    public static Picture forReading(byte[] data, ImageMediaType declared, String format, String name, Consumer<String> warn, ReaderGuard.MediaBudget media) {
        try {
            if (Metafile.isMetafile(data)) {
                return new Picture(Metafile.toSvg(data, message -> warn.accept(format + ": in the picture '" + name + "', " + message + "."), media), ImageMediaType.SVG);
            }
            if (canConvert(data)) {
                Png png = toPng(data, media);
                if (png.moreFrames()) {
                    warn.accept(format + ": only the first frame or page of the image '" + name + "' is read.");
                }
                return new Picture(png.data(), ImageMediaType.PNG);
            }
        } catch (ImageException exception) {
            warn.accept(format + ": the image '" + name + "' cannot be read (" + exception.getMessage() + ").");
            return null;
        }
        if (startsWith(data, "\u0089PNG\r\n\u001A\n")) {
            return new Picture(data, ImageMediaType.PNG);
        }
        if (startsWith(data, "\u00FF\u00D8\u00FF")) {
            return new Picture(data, ImageMediaType.JPEG);
        }
        if (declared == ImageMediaType.SVG) {
            return new Picture(data, declared);
        }
        warn.accept(format + ": the image '" + name + "' is not in a format that can be read.");
        return null;
    }

    public static Raster decode(byte[] data, ReaderGuard.MediaBudget media) {
        try {
            if (isBmp(data)) {
                return BmpDecoder.decode(data, media);
            }
            if (isGif(data)) {
                return GifDecoder.decode(data, media);
            }
            if (isTiff(data)) {
                return TiffDecoder.decode(data, media);
            }
        } catch (ImageException exception) {
            throw exception;
        } catch (IndexOutOfBoundsException | IllegalArgumentException | ArithmeticException | NegativeArraySizeException | DataFormatException exception) {
            throw new ImageException("The image is damaged: " + exception.getMessage(), exception);
        }
        throw new ImageException("The image is not a BMP, GIF or TIFF file.");
    }

    /** Allocates the RGBA buffer after checking the size against the pixel limit and the document's budget. */
    static byte[] allocate(long width, long height, ReaderGuard.MediaBudget media) {
        if (width <= 0 || height <= 0) {
            throw new ImageException("The image has no size.");
        }
        long limit = ResourceLimits.DEFAULT.maxImagePixels();
        if (height > limit / width) {
            throw new ImageException("The image has " + width + " × " + height + " pixels, more than the limit of " + limit + ".");
        }
        if (media != null) {
            media.chargePixels(width * height);
        }
        return new byte[Math.toIntExact(width * height * 4)];
    }
}
