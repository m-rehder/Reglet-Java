package com.maganati.reglet.pdf;

import java.nio.charset.StandardCharsets;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.internal.ImageGuard;
import com.maganati.reglet.internal.ImageLayout;
import com.maganati.reglet.internal.ImageMetadata;
import com.maganati.reglet.internal.ImageMetadataReader;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.pdf.internal.JpegDecoder;
import com.maganati.reglet.pdf.internal.JpegImage;
import com.maganati.reglet.pdf.internal.PdfDeviceColors;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Embeds images as XObjects: JPEG directly via DCTDecode, PNG decoded (with a soft mask for transparency); the place of a PNG
 * with damaged data stays empty (reported).
 */
final class PdfImageManager {
    private final PdfFileWriter file;
    private final PdfResourceManager resources;
    private final ResourceLimits limits;
    private final UnsupportedFeatureHandler handler;
    private final boolean pdfA;
    private final Map<ImageBlock, PdfImageHandle> images = new IdentityHashMap<>();

    // The resource of each picture written, by its type and bytes: two blocks of one picture (an image that stands twice in an
    // HTML document) share it.
    private record Picture(ImageMediaType type, ByteBuffer data) {}
    private final Map<Picture, String> written = new HashMap<>();

    PdfImageManager(PdfFileWriter file, PdfResourceManager resources, ResourceLimits limits, UnsupportedFeatureHandler handler, boolean pdfA) {
        this.pdfA = pdfA;
        this.file = Objects.requireNonNull(file, "file");
        this.resources = Objects.requireNonNull(resources, "resources");
        this.limits = Objects.requireNonNull(limits, "limits");
        this.handler = Objects.requireNonNull(handler, "handler");
    }

    PdfImageHandle image(ImageBlock image) {
        Objects.requireNonNull(image, "image");
        PdfImageHandle existing = images.get(image);
        if (existing != null) {
            return existing;
        }
        ImageLayout.Size size = ImageLayout.resolve(image);
        check(image);
        byte[] data = image.rawData();
        var picture = new Picture(image.mediaType(), ByteBuffer.wrap(data));
        String resourceName = written.get(picture);
        if (resourceName == null) {
            int objectNumber = file.reserveObject();
            if (image.mediaType() == ImageMediaType.JPEG) {
                writeJpeg(objectNumber, data);
            } else {
                writePng(objectNumber, data);
            }
            resourceName = resources.addImage("image:" + (written.size() + 1), objectNumber);
            written.put(picture, resourceName);
        }
        PdfImageHandle handle = new PdfImageHandle(resourceName, size.width().points(), size.height().points());
        images.put(image, handle);
        return handle;
    }

    void check(ImageBlock image) {
        ImageGuard.check(image, limits);
    }

    private void writeJpeg(int objectNumber, byte[] data) {
        ImageMetadata metadata = ImageMetadataReader.read(data, ImageMediaType.JPEG);
        String colorSpace = switch (metadata.components()) {
            case 1 -> "/DeviceGray";
            case 3 -> "/DeviceRGB";
            // Adobe's programs store CMYK inverted and mark it (APP14).
            case 4 -> pdfA ? null : "/DeviceCMYK" + (hasAdobeMarker(data) ? " /Decode [1 0 1 0 1 0 1 0]" : "");
            default -> null;
        };
        if (colorSpace == null) {
            writeDecodedJpeg(objectNumber, data, metadata);
            return;
        }
        file.writeStreamObject(objectNumber, data, "/Type /XObject /Subtype /Image /Width " + metadata.pixelWidth() + " /Height " + metadata.pixelHeight()
                + " /ColorSpace " + colorSpace + " /BitsPerComponent 8 /Filter /DCTDecode");
    }

    /**
     * A JPEG the PDF cannot take as it is: CMYK in PDF/A (its output intent is sRGB, which allows no DeviceCMYK) becomes RGB as
     * the pages are drawn; one that cannot be decoded, or with another number of components, leaves its place empty.
     */
    private void writeDecodedJpeg(int objectNumber, byte[] data, ImageMetadata metadata) {
        try {
            if (metadata.components() != 4) {
                throw new ImageException("only grayscale, RGB and CMYK JPEG are supported, found " + metadata.components() + " components");
            }
            JpegImage jpeg = JpegDecoder.decode(data, null, 4L * metadata.pixelWidth() * metadata.pixelHeight(), limits.maxImagePixels());
            boolean inverted = hasAdobeMarker(data);
            byte[] samples = jpeg.samples();
            int pixels = jpeg.width() * jpeg.height();
            byte[] rgb = new byte[pixels * 3];
            for (int pixel = 0; pixel < pixels; pixel++) {
                double[] ink = new double[4];
                for (int component = 0; component < 4; component++) {
                    int sample = samples[pixel * 4 + component] & 0xFF;
                    ink[component] = (inverted ? 255 - sample : sample) / 255.0;
                }
                double[] color = PdfDeviceColors.cmykToRgb(ink[0], ink[1], ink[2], ink[3]);
                for (int channel = 0; channel < 3; channel++) {
                    rgb[pixel * 3 + channel] = (byte) (int) Math.clamp(color[channel] * 255, 0, 255);
                }
            }
            file.writeStreamObject(objectNumber, PdfStreamCompressor.compress(rgb), "/Type /XObject /Subtype /Image /Width " + jpeg.width() + " /Height " + jpeg.height()
                    + " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /FlateDecode");
        } catch (ImageException | UnsupportedFeatureException exception) {
            // As a damaged PNG: an empty form XObject keeps its place and alternative text.
            handler.reportOnce("PDF: a JPEG image is left out (" + exception.getMessage() + ")");
            file.writeStreamObject(objectNumber, new byte[0], "/Type /XObject /Subtype /Form /BBox [0 0 1 1]");
        }
    }

    private static boolean hasAdobeMarker(byte[] data) {
        for (int offset = 2; offset + 9 <= data.length && (data[offset] & 0xFF) == 0xFF && (data[offset + 1] & 0xFF) != 0xDA;) {
            int marker = data[offset + 1] & 0xFF;
            if (marker == 0xFF) {
                offset++; // a fill byte
                continue;
            }
            if (marker == 0xEE && new String(data, offset + 4, 5, StandardCharsets.ISO_8859_1).equals("Adobe")) {
                return true;
            }
            offset += 2 + ((data[offset + 2] & 0xFF) << 8 | (data[offset + 3] & 0xFF));
        }
        return false;
    }

    private void writePng(int objectNumber, byte[] data) {
        PdfImageData decoded;
        try {
            decoded = PdfPngDecoder.decode(data);
        } catch (ImageException exception) {
            // One damaged picture does not cost the document: an empty form XObject keeps its place and alternative text.
            handler.reportOnce("PDF: a damaged PNG image is left out (" + exception.getMessage() + ")");
            file.writeStreamObject(objectNumber, new byte[0], "/Type /XObject /Subtype /Form /BBox [0 0 1 1]");
            return;
        }
        byte[] compressed = PdfStreamCompressor.compress(decoded.samples());
        // Transparency becomes a soft mask (ISO 32000-1, 11.6.5.3), so a logo keeps the background it is placed on.
        String softMask = "";
        if (decoded.alpha() != null) {
            int maskObject = file.reserveObject();
            file.writeStreamObject(maskObject, PdfStreamCompressor.compress(decoded.alpha()), "/Type /XObject /Subtype /Image /Width " + decoded.width()
                    + " /Height " + decoded.height() + " /ColorSpace /DeviceGray /BitsPerComponent 8 /Filter /FlateDecode");
            softMask = " /SMask " + maskObject + " 0 R";
        }
        file.writeStreamObject(objectNumber, compressed, "/Type /XObject /Subtype /Image /Width " + decoded.width() + " /Height " + decoded.height()
                + " /ColorSpace " + decoded.colorSpace() + " /BitsPerComponent 8 /Filter /FlateDecode" + softMask);
    }
}
