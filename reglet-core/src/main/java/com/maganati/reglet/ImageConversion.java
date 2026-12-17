package com.maganati.reglet;

import com.maganati.reglet.internal.ImageReading;
import com.maganati.reglet.internal.Metafile;
import java.util.Collection;

/**
 * Converts the raster formats Reglet does not embed as they are (BMP, GIF, TIFF) into PNG, which every writer takes
 * (ADR-0053 phase 3), and the metafiles EMF and WMF into SVG (phase 6). The readers of DOCX, ODT and HTML use it for such
 * pictures.
 */
public final class ImageConversion {
    private ImageConversion() {}

    /** Whether the bytes start like an EMF or WMF picture (placeable or not). */
    public static boolean isMetafile(byte[] data) {
        return Metafile.isMetafile(data);
    }

    /**
     * Translates an EMF or WMF picture into SVG: lines, curves, shapes, text and bitmaps of its GDI records, with pens,
     * brushes (solid and hatched), fonts, clipping and mappings. EMF+ records, gradient fills, pattern brushes, raster
     * operations other than copy and region outlines are not translated.
     *
     * @param data the metafile
     * @return the SVG, sized in points as the picture
     * @throws ImageException the bytes are not a metafile, it has no size, holds EMF+ records only or its translation
     *     exceeds {@link ResourceLimits#maxImageBytes()}
     */
    public static byte[] toSvg(byte[] data) {
        return toSvg(data, null);
    }

    /**
     * Translates an EMF or WMF picture into SVG like {@link #toSvg(byte[])}.
     *
     * @param warnings receives what is not translated; null to ignore it
     */
    public static byte[] toSvg(byte[] data, Collection<String> warnings) {
        return Metafile.toSvg(data, warnings == null ? message -> { } : warnings::add, null);
    }

    /** Whether the bytes start like a BMP, GIF or TIFF file (by their signature, not their extension). */
    public static boolean canConvert(byte[] data) {
        return ImageReading.canConvert(data);
    }

    /**
     * Decodes a BMP (1–32 bits, RLE, bit fields), GIF (the first frame, with transparency) or baseline TIFF (the first
     * page; uncompressed, PackBits, LZW or Deflate, strips or tiles; grey, palette, RGB, CMYK, with alpha) and encodes it
     * as PNG.
     *
     * @param data the image file
     * @return the PNG
     * @throws ImageException the format is not one of these, is damaged, uses a variant that is not decoded (such as TIFF
     *     with JPEG compression) or exceeds {@link ResourceLimits#maxImagePixels()}
     */
    public static byte[] toPng(byte[] data) {
        return ImageReading.toPng(data, null).data();
    }
}
