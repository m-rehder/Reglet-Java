package com.maganati.reglet.pdf.internal;

import com.maganati.reglet.Typography;
import java.util.Arrays;
import java.util.Objects;

/**
 * Metrics of the PDF default fonts: AFM widths for the ASCII range, the family default outside it. The ascender is the
 * {@code hhea} value of the font Word and LibreOffice draw instead (Arial, Times New Roman, Courier New); the line height
 * stays the usual factor 1.2.
 */
public final class PdfStandardFontMetrics implements PdfFontMetrics {
    private final int[] widths;
    private final double fallback;
    private final double ascent;
    private final double descent;

    public PdfStandardFontMetrics(String baseFont) {
        Objects.requireNonNull(baseFont, "baseFont");
        if (baseFont.isEmpty()) {
            throw new IllegalArgumentException("The value cannot be an empty string. (Parameter 'baseFont')");
        }
        if (baseFont.startsWith("Courier")) {
            widths = COURIER_WIDTHS;
            fallback = 600;
            ascent = 0.833;
            descent = 0.300;
        } else if (baseFont.startsWith("Times")) {
            widths = baseFont.contains("Bold") ? TIMES_BOLD_WIDTHS : TIMES_WIDTHS;
            fallback = 500;
            ascent = 0.891;
            descent = 0.216;
        } else {
            widths = baseFont.contains("Bold") ? HELVETICA_BOLD_WIDTHS : HELVETICA_WIDTHS;
            fallback = 556;
            ascent = 0.905;
            descent = 0.212;
        }
    }

    @Override
    public double width(int codePoint) {
        return codePoint >= 32 && codePoint <= 126 ? widths[codePoint - 32] : fallback;
    }

    /** Ascender in em (Helvetica 0.905, Times 0.891, Courier 0.833). */
    @Override
    public double ascentEm() {
        return ascent;
    }

    /** Descender in em (Arial 0.212, Times New Roman 0.216, Courier New 0.300). */
    @Override
    public double descentEm() {
        return descent;
    }

    /** Default fonts have no font file and thus no layout metrics; the line height keeps the factor 1.2. */
    @Override
    public double lineHeightEm() {
        return Typography.LINE_HEIGHT_FACTOR;
    }

    private static final int[] COURIER_WIDTHS = uniform(600);

    private static final int[] HELVETICA_WIDTHS = {
        278, 278, 355, 556, 556, 889, 667, 191, 333, 333, 389, 584, 278, 333, 278, 278,
        556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 278, 278, 584, 584, 584, 556, 1015,
        667, 667, 722, 722, 667, 611, 778, 722, 278, 500, 667, 556, 833, 722, 778, 667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611,
        278, 278, 278, 469, 556, 333,
        556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222, 833, 556, 556, 556, 556, 333, 500, 278, 556, 500, 722, 500, 500, 500,
        334, 260, 334, 584,
    };

    private static final int[] HELVETICA_BOLD_WIDTHS = {
        278, 333, 474, 556, 556, 889, 722, 238, 333, 333, 389, 584, 278, 333, 278, 278,
        556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 333, 333, 584, 584, 584, 611, 975,
        722, 722, 722, 722, 667, 611, 778, 722, 278, 556, 722, 611, 833, 722, 778, 667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611,
        333, 278, 333, 584, 556, 333,
        556, 611, 556, 611, 556, 333, 611, 611, 278, 278, 556, 278, 889, 611, 611, 611, 611, 389, 556, 333, 611, 556, 778, 556, 556, 500,
        389, 280, 389, 584,
    };

    private static final int[] TIMES_WIDTHS = {
        250, 333, 408, 500, 500, 833, 778, 180, 333, 333, 500, 564, 250, 333, 250, 278,
        500, 500, 500, 500, 500, 500, 500, 500, 500, 500, 278, 278, 564, 564, 564, 444, 921,
        722, 667, 667, 722, 611, 556, 722, 722, 333, 389, 722, 611, 889, 722, 722, 556, 722, 667, 556, 611, 722, 722, 944, 722, 722, 611,
        333, 278, 333, 469, 500, 333,
        444, 500, 444, 500, 444, 333, 500, 500, 278, 278, 500, 278, 778, 500, 500, 500, 500, 333, 389, 278, 500, 500, 722, 500, 500, 444,
        480, 200, 480, 541,
    };

    private static final int[] TIMES_BOLD_WIDTHS = {
        250, 333, 555, 500, 500, 1000, 833, 278, 333, 333, 500, 570, 250, 333, 250, 278,
        500, 500, 500, 500, 500, 500, 500, 500, 500, 500, 333, 333, 570, 570, 570, 500, 930,
        722, 667, 722, 722, 667, 611, 778, 778, 389, 500, 778, 667, 944, 722, 778, 611, 778, 722, 556, 667, 722, 722, 1000, 722, 722, 667,
        333, 278, 333, 581, 500, 333,
        500, 556, 444, 556, 444, 333, 500, 556, 278, 333, 556, 278, 833, 556, 500, 556, 556, 444, 389, 333, 556, 500, 722, 500, 500, 444,
        394, 220, 394, 520,
    };

    private static int[] uniform(int width) {
        int[] values = new int[95];
        Arrays.fill(values, width);
        return values;
    }
}
