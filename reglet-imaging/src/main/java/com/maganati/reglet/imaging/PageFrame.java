package com.maganati.reglet.imaging;

import com.maganati.reglet.ImageException;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.internal.Affine;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfValue;
import java.util.function.Consumer;

/** A page's size in device pixels and in points, and the mapping from PDF space (y up) to the pixels (y down). */
record PageFrame(int width, int height, Affine device, double points, double pointsHigh) {
    /** The frame of a page turned as /Rotate says; {@code scale} is the device pixels a point. */
    static PageFrame of(PdfFile file, PdfDictionary page, PdfDictionary inherited, double scale, Consumer<String> warn) {
        // The crop box is what a viewer shows; the media box stands in, A4 when neither is usable.
        // ISO 32000-1, 7.7.3.3: the crop box is cut to the media box.
        var media = box(file, entry(page, inherited, "MediaBox"));
        var crop = box(file, entry(page, inherited, "CropBox"));
        var box = crop == null ? media
            : media == null ? crop
            : new Box(Math.max(crop.x0(), media.x0()), Math.max(crop.y0(), media.y0()), Math.min(crop.x1(), media.x1()), Math.min(crop.y1(), media.y1()));
        if (box != null && (box.x1() <= box.x0() || box.y1() <= box.y0())) {
            box = media;
        }

        if (box == null) {
            warn.accept("PDF raster: a page without a usable /MediaBox is drawn as A4.");
            box = new Box(0, 0, 595.276, 841.89);
        }

        var turn = file.integer(entry(page, inherited, "Rotate"));
        var rotate = turn == null ? 0 : (int) (turn % 360 + 360) % 360 / 90 * 90;
        var sideways = rotate == 90 || rotate == 270;
        var boxWidth = sideways ? box.y1() - box.y0() : box.x1() - box.x0();
        var boxHeight = sideways ? box.x1() - box.x0() : box.y1() - box.y0();

        // A part of a pixel counts as a whole one (as poppler does), past rounding noise.
        var width = Math.max(1, (int) Math.ceil(boxWidth * scale - 1e-6));
        var height = Math.max(1, (int) Math.ceil(boxHeight * scale - 1e-6));
        if ((long) width * height > ResourceLimits.DEFAULT.maxImagePixels()) {
            throw new ImageException("The page image of " + width + " × " + height + " pixels exceeds the pixel limit.");
        }

        // PDF space (y up) to pixels (y down), turned as /Rotate says (clockwise).
        var device = switch (rotate) {
            case 90 -> new Affine(0, scale, scale, 0, -box.y0() * scale, -box.x0() * scale);
            case 180 -> new Affine(-scale, 0, 0, scale, box.x1() * scale, -box.y0() * scale);
            case 270 -> new Affine(0, -scale, -scale, 0, box.y1() * scale, box.x1() * scale);
            default -> new Affine(scale, 0, 0, -scale, -box.x0() * scale, box.y1() * scale);
        };
        return new PageFrame(width, height, device, boxWidth, boxHeight);
    }

    /** A page's entry, or the one its parents hand down. */
    static PdfValue entry(PdfDictionary page, PdfDictionary inherited, String key) {
        var own = page.get(key);
        return own != null ? own : inherited.get(key);
    }

    private static Box box(PdfFile file, PdfValue value) {
        var array = file.array(value);
        if (array == null || array.items().size() != 4) {
            return null;
        }

        var n = new double[4];
        for (var index = 0; index < 4; index++) {
            var number = file.number(array.items().get(index));
            if (number == null || !Double.isFinite(number)) {
                return null;
            }

            n[index] = number;
        }

        // ISO 32000-1, annex C: a side of at most 14,400 units.
        var box = new Box(Math.min(n[0], n[2]), Math.min(n[1], n[3]), Math.max(n[0], n[2]), Math.max(n[1], n[3]));
        var wide = box.x1() - box.x0();
        var high = box.y1() - box.y0();
        return wide > 0 && wide <= 14_400 && high > 0 && high <= 14_400 ? box : null;
    }
}
