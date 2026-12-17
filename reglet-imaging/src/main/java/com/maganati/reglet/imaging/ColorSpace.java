package com.maganati.reglet.imaging;

import com.maganati.reglet.internal.NetMath;
import java.util.Arrays;
import java.util.function.Consumer;

/**
 * A colour space as far as the rasterizer maps it to RGB. {@code lookup} and {@code high} are an Indexed space's table,
 * {@code function} a spot colour's tint transform, {@code calibration} a CIE-based space's parameters.
 */
record ColorSpace(String kind, int components, ColorSpace base, int high, byte[] lookup, PdfFunction function, boolean nonMarking, double[] calibration) {
    static final ColorSpace GRAY = new ColorSpace("Gray", 1);
    static final ColorSpace RGB = new ColorSpace("RGB", 3);
    static final ColorSpace CMYK = new ColorSpace("CMYK", 4);
    static final ColorSpace PATTERN = new ColorSpace("Pattern", 0);

    ColorSpace(String kind, int components) {
        this(kind, components, null, 0, null, null, false, null);
    }

    static ColorSpace calibrated(String kind, int components, double... calibration) {
        return new ColorSpace(kind, components, null, 0, null, null, false, calibration);
    }

    static ColorSpace device(int components) {
        return switch (components) {
            case 1 -> GRAY;
            case 3 -> RGB;
            default -> CMYK;
        };
    }

    boolean is(String name) {
        return kind.equals(name);
    }

    /** The values an image or a mesh gives for each colour. */
    int inputs() {
        return is("Indexed") ? 1 : components;
    }

    double[] initial() {
        var values = new double[components];
        switch (kind) {
            case "CMYK" -> values[3] = 1;
            case "Spot" -> Arrays.fill(values, 1);
            case "Lab" -> {
                values[1] = labDefault(calibration[3], calibration[4]);
                values[2] = labDefault(calibration[5], calibration[6]);
            }
            default -> { }
        }

        return values;
    }

    private static double clamped(double[] values, int index) {
        return index < values.length ? Math.clamp(values[index], 0.0, 1.0) : 0;
    }

    private static double raw(double[] values, int index) {
        return index < values.length && Double.isFinite(values[index]) ? values[index] : 0;
    }

    /** The colour of values in this space; {@code warn} (or null) hears of spot colours that are drawn grey. */
    Rgb toRgb(double[] values, Consumer<String> warn) {
        switch (kind) {
            case "Gray":
                return Rgb.grey(clamped(values, 0));
            case "RGB":
                return new Rgb(clamped(values, 0), clamped(values, 1), clamped(values, 2));
            case "CMYK":
                return cmykToRgb(clamped(values, 0), clamped(values, 1), clamped(values, 2), clamped(values, 3));
            case "Indexed": {
                var entry = (int) Math.clamp(NetMath.round(raw(values, 0)), 0.0, high);
                // The table's bytes over the base's default ranges (Lab's L* 0 to 100, a* and b* their ranges), as poppler maps them.
                var inner = new double[base.components];
                for (var index = 0; index < inner.length; index++) {
                    var at = entry * base.components + index;
                    var low = base.defaultLow(index);
                    inner[index] = low + (at < lookup.length ? (lookup[at] & 0xFF) / 255.0 : 0) * base.defaultRange(index);
                }

                return base.toRgb(inner, warn);
            }
            case "Lab": {
                // L*a*b* to XYZ, by the white point, as poppler's GfxLabColorSpace (the values not clamped).
                var t1 = (fixed(raw(values, 0)) + 16) / 116;
                return cieToRgb(cie(t1 + fixed(raw(values, 1)) / 500) * calibration[0], cie(t1) * calibration[1], cie(t1 - fixed(raw(values, 2)) / 200) * calibration[2], calibration);
            }
            case "CalGray": {
                var level = Math.pow(fixed(clamped(values, 0)), calibration[3]);
                return cieToRgb(calibration[0] * level, calibration[1] * level, calibration[2] * level, calibration);
            }
            case "CalRGB": {
                var cal = calibration;
                var a = Math.pow(fixed(clamped(values, 0)), cal[3]);
                var b = Math.pow(fixed(clamped(values, 1)), cal[4]);
                var c = Math.pow(fixed(clamped(values, 2)), cal[5]);
                return cieToRgb(cal[6] * a + cal[9] * b + cal[12] * c, cal[7] * a + cal[10] * b + cal[13] * c, cal[8] * a + cal[11] * b + cal[14] * c, cal);
            }
            default:
                if (is("Spot") && function != null && base != null) {
                    // The tint transform gives the colour in the alternate space, as viewers show spot colours.
                    var output = new double[Math.max(function.outputs(), base.components)];
                    function.evaluate(values, output);
                    return base.toRgb(output, warn);
                }

                // Spot colours whose tint transform cannot be read: the more ink, the darker.
                if (warn != null) {
                    warn.accept("PDF raster: spot colours are drawn grey.");
                }

                var ink = Arrays.stream(values).filter(Double::isFinite).map(value -> Math.clamp(value, 0.0, 1.0)).max().orElse(0);
                return Rgb.grey(1 - ink);
        }
    }

    /** A colour's grey as poppler's colour spaces give it ({@code getGray}). */
    double grey(double[] values) {
        switch (kind) {
            case "Gray":
                return raw(values, 0);
            case "RGB":
                return 0.3 * raw(values, 0) + 0.59 * raw(values, 1) + 0.11 * raw(values, 2);
            case "CMYK":
                return 1 - raw(values, 3) - 0.3 * raw(values, 0) - 0.59 * raw(values, 1) - 0.11 * raw(values, 2);
            default:
                var rgb = toRgb(values, null);
                return 0.3 * rgb.r() + 0.59 * rgb.g() + 0.11 * rgb.b();
        }
    }

    /** Where a component's default range starts: 0, but for Lab's a* and b*. */
    double defaultLow(int component) {
        return is("Lab") && component > 0 ? calibration[component == 1 ? 3 : 5] : 0;
    }

    /** How wide a component's default range is: 1, for Lab L* from 0 to 100 and a* and b* over their ranges. */
    double defaultRange(int component) {
        return !is("Lab") ? 1 : component == 0 ? 100 : component == 1 ? calibration[4] - calibration[3] : calibration[6] - calibration[5];
    }

    /** Lab's default a* or b*: 0, or the end of the range nearest to it. */
    private static double labDefault(double min, double max) {
        return min > 0 ? fixed(min) : max < 0 ? fixed(max) : 0;
    }

    /** A colour value as poppler holds it: 16.16 fixed point, cut towards zero (and kept within its range). */
    private static double fixed(double value) {
        return (int) (Math.clamp(Double.isNaN(value) ? 0 : value, -32767.0, 32767.0) * 65536) / 65536.0;
    }

    private static double cie(double value) {
        return value >= 6.0 / 29.0 ? value * value * value : 108.0 / 841.0 * (value - 4.0 / 29.0);
    }

    private static double curve(double value) {
        value = Double.isNaN(value) ? 0 : Math.clamp(value, 0.0, 1.0);
        return value <= 0.03928 / 12.92321 ? value * 12.92321 : 1.055 * Math.pow(value, 1.0 / 2.4) - 0.055;
    }

    /**
     * XYZ relative to a white point to sRGB as poppler converts CIE-based colours without a colour management profile:
     * Bradford-adapted to D65 (unless the white point is D65), its XYZ-to-sRGB matrix, clipped, then the sRGB curve.
     */
    private static Rgb cieToRgb(double x, double y, double z, double[] white) {
        var wx = white[0];
        var wy = white[1];
        var wz = white[2];
        if (wx != 0.9505 || wy != 1.0 || wz != 1.0890) {
            var rho = (0.8951000 * x + 0.2664000 * y - 0.1614000 * z) / (0.8951000 * wx + 0.2664000 * wy - 0.1614000 * wz);
            var gamma = (-0.7502000 * x + 1.7135000 * y + 0.0367000 * z) / (-0.7502000 * wx + 1.7135000 * wy + 0.0367000 * wz);
            var beta = (0.0389000 * x - 0.0685000 * y + 1.0296000 * z) / (0.0389000 * wx - 0.0685000 * wy + 1.0296000 * wz);
            x = 0.92918329 * rho - 0.15299782 * gamma + 0.17428453 * beta;
            y = 0.40698452 * rho + 0.53931108 * gamma + 0.05370440 * beta;
            z = -0.00802913 * rho + 0.04166125 * gamma + 1.05519788 * beta;
        }

        return new Rgb(curve(3.240449 * x - 1.537136 * y - 0.498531 * z), curve(-0.969265 * x + 1.876011 * y + 0.041556 * z), curve(0.055643 * x - 0.204026 * y + 1.057229 * z));
    }

    /**
     * CMYK to RGB as xpdf and poppler convert device CMYK without a colour profile: the RGB of each of the sixteen ink
     * combinations (a press's cyan is 0/173/239, its black 35/31/32), weighted by how much of each the colour has.
     */
    static Rgb cmykToRgb(double c, double m, double y, double k) {
        var c1 = 1 - c;
        var m1 = 1 - m;
        var y1 = 1 - y;
        var k1 = 1 - k;
        var x = c1 * m1 * y1 * k1;
        double r = x, g = x, b = x;
        x = c1 * m1 * y1 * k;
        r += 0.1373 * x;
        g += 0.1216 * x;
        b += 0.1255 * x;
        x = c1 * m1 * y * k1;
        r += x;
        g += 0.9490 * x;
        x = c1 * m1 * y * k;
        r += 0.1098 * x;
        g += 0.1020 * x;
        x = c1 * m * y1 * k1;
        r += 0.9255 * x;
        b += 0.5490 * x;
        x = c1 * m * y1 * k;
        r += 0.1412 * x;
        x = c1 * m * y * k1;
        r += 0.9294 * x;
        g += 0.1098 * x;
        b += 0.1412 * x;
        x = c1 * m * y * k;
        r += 0.1333 * x;
        x = c * m1 * y1 * k1;
        g += 0.6784 * x;
        b += 0.9373 * x;
        x = c * m1 * y1 * k;
        g += 0.0588 * x;
        b += 0.1412 * x;
        x = c * m1 * y * k1;
        g += 0.6510 * x;
        b += 0.3137 * x;
        x = c * m1 * y * k;
        g += 0.0745 * x;
        x = c * m * y1 * k1;
        r += 0.1804 * x;
        g += 0.1922 * x;
        b += 0.5725 * x;
        x = c * m * y1 * k;
        b += 0.0078 * x;
        x = c * m * y * k1;
        r += 0.2118 * x;
        g += 0.2119 * x;
        b += 0.2235 * x;
        return new Rgb(r, g, b);
    }
}
