package com.maganati.reglet.internal;

import com.maganati.reglet.ImageException;
import java.util.function.Consumer;

/**
 * Translates EMF and WMF pictures into SVG (ADR-0053 phase 6): every writer takes the SVG, and the PDF draws it as vectors
 * through the SVG converter. GDI records become paths, text and embedded images in the coordinates of the picture; what
 * cannot be translated is reported. Internal API.
 */
public final class Metafile {
    private Metafile() {}

    /** A pen. */
    record Pen(int style, double width, int color, boolean cosmetic, double[] dashes) {
        static final Pen BLACK = new Pen(0, 0, 0, true, null);

        boolean isNull() {
            return (style & 0xF) == 5;
        }
    }

    /** A brush. */
    record Brush(int style, int color, int hatch) {
        static final Brush WHITE = new Brush(0, 0xFFFFFF, 0);
    }

    /** A font. */
    record Font(double height, int escapement, int weight, boolean italic, boolean underline, boolean strikeOut, int charset, String face) {
        static final Font DEFAULT = new Font(0, 0, 400, false, false, false, 0, "Arial");
    }

    /** A logical palette: the colours that PALETTEINDEX values name. */
    record Palette(int[] colors) {}

    /** A GDI object the translation keeps only so that its slot is taken (regions). */
    record Other(String what) {}

    /** A point. */
    record Point(double x, double y) {}

    /** A box of two corners. */
    record Box(double left, double top, double right, double bottom) {}

    public static boolean isMetafile(byte[] data) {
        return isEmf(data) || isWmf(data);
    }

    private static boolean isEmf(byte[] data) {
        return data.length >= 88 && LittleEndian.i32(data, 0) == 1 && LittleEndian.i32(data, 40) == 0x464D4520;
    }

    private static boolean isWmf(byte[] data) {
        if (data.length >= 40 && LittleEndian.i32(data, 0) == WmfPlayer.PLACEABLE) {
            return true;
        }
        if (data.length < 18) {
            return false;
        }
        int type = LittleEndian.u16(data, 0);
        int version = LittleEndian.u16(data, 4);
        return (type == 1 || type == 2) && LittleEndian.u16(data, 2) == 9 && (version == 0x100 || version == 0x300);
    }

    /**
     * The picture as SVG; {@code warn} gets what is not translated.
     *
     * @param media the budget of the document the picture is read for, or null
     * @throws ImageException nothing can be drawn
     */
    public static byte[] toSvg(byte[] data, Consumer<String> warn, ReaderGuard.MediaBudget media) {
        try {
            if (isEmf(data)) {
                return EmfPlayer.play(data, warn, media);
            }
            if (isWmf(data)) {
                return WmfPlayer.play(data, warn, media);
            }
        } catch (RuntimeException exception) {
            if (isDamage(exception)) {
                throw new ImageException("The picture is damaged.", exception);
            }
            throw exception;
        }
        throw new ImageException("The picture is not an EMF or WMF file.");
    }

    /** Whether damaged values cause this exception while records are read and drawn. */
    static boolean isDamage(RuntimeException exception) {
        return exception instanceof IllegalArgumentException || exception instanceof ArithmeticException
            || exception instanceof IndexOutOfBoundsException || exception instanceof NegativeArraySizeException;
    }
}
