package com.maganati.reglet.pdf;

import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.internal.ImageGuard;
import com.maganati.reglet.internal.ImageLayout;
import com.maganati.reglet.internal.ImageMetadata;
import com.maganati.reglet.internal.ImageMetadataReader;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;

/** Embeds images as XObjects: JPEG directly via DCTDecode, PNG decoded (with a soft mask for transparency). */
final class PdfImageManager {
    private final PdfFileWriter file;
    private final PdfResourceManager resources;
    private final ResourceLimits limits;
    // shortcut: C# keys by record value equality, here by instance; equal but distinct ImageBlocks are embedded twice.
    private final Map<ImageBlock, PdfImageHandle> images = new IdentityHashMap<>();

    PdfImageManager(PdfFileWriter file, PdfResourceManager resources, ResourceLimits limits) {
        this.file = Objects.requireNonNull(file, "file");
        this.resources = Objects.requireNonNull(resources, "resources");
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    PdfImageHandle image(ImageBlock image) {
        Objects.requireNonNull(image, "image");
        PdfImageHandle existing = images.get(image);
        if (existing != null) {
            return existing;
        }
        ImageLayout.Size size = ImageLayout.resolve(image);
        check(image);
        int objectNumber = file.reserveObject();
        byte[] data = image.rawData();
        if (image.mediaType() == ImageMediaType.JPEG) {
            writeJpeg(objectNumber, data);
        } else {
            writePng(objectNumber, data);
        }
        String resourceName = resources.addImage("image:" + (images.size() + 1), objectNumber);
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
            default -> throw new UnsupportedFeatureException("Only grayscale and RGB JPEG are supported (found: " + metadata.components() + " components).");
        };
        file.writeStreamObject(objectNumber, data, "/Type /XObject /Subtype /Image /Width " + metadata.pixelWidth() + " /Height " + metadata.pixelHeight()
                + " /ColorSpace " + colorSpace + " /BitsPerComponent 8 /Filter /DCTDecode");
    }

    private void writePng(int objectNumber, byte[] data) {
        PdfImageData decoded = PdfPngDecoder.decode(data);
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
