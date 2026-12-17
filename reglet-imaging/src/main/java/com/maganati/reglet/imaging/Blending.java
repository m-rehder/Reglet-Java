package com.maganati.reglet.imaging;

import java.util.Arrays;

/** The blend modes (ISO 32000-1, 11.3.5) as poppler's {@code splashOutBlend} functions compute them, colours as 0xRRGGBB. */
final class Blending {
    /** The blend modes by number; 0 is Normal. */
    private static final String[] MODES = {
        "Normal", "Multiply", "Screen", "Overlay", "Darken", "Lighten", "ColorDodge", "ColorBurn", "HardLight", "SoftLight",
        "Difference", "Exclusion", "Hue", "Saturation", "Color", "Luminosity",
    };

    private Blending() {}

    /** The number of a blend mode, -1 for an unknown name. */
    static int mode(String name) {
        return "Compatible".equals(name) ? 0 : Arrays.asList(MODES).indexOf(name);
    }

    /** A blend mode's colour of a source over a destination. */
    static int blend(int mode, int sr, int sg, int sb, int dr, int dg, int db) {
        return switch (mode) {
            case 12 -> {
                var c = setSaturation(sr, sg, sb, saturation(dr, dg, db));
                yield setLuminosity(c >> 16, c >> 8 & 0xFF, c & 0xFF, luminosity(dr, dg, db));
            }
            case 13 -> {
                var c = setSaturation(dr, dg, db, saturation(sr, sg, sb));
                yield setLuminosity(c >> 16, c >> 8 & 0xFF, c & 0xFF, luminosity(dr, dg, db));
            }
            case 14 -> setLuminosity(sr, sg, sb, luminosity(dr, dg, db));
            case 15 -> setLuminosity(dr, dg, db, luminosity(sr, sg, sb));
            default -> separable(mode, sr, dr) << 16 | separable(mode, sg, dg) << 8 | separable(mode, sb, db);
        };
    }

    private static int separable(int mode, int src, int dest) {
        switch (mode) {
            case 1: return dest * src / 255;
            case 2: return dest + src - dest * src / 255;
            case 3: return dest < 0x80 ? src * 2 * dest / 255 : 255 - 2 * ((255 - src) * (255 - dest)) / 255;
            case 4: return Math.min(dest, src);
            case 5: return Math.max(dest, src);
            case 6: return src == 255 ? 255 : Math.min(dest * 255 / (255 - src), 255);
            case 7:
                if (src == 0) {
                    return 0;
                }

                var burn = (255 - dest) * 255 / src;
                return burn <= 255 ? 255 - burn : 0;
            case 8: return src < 0x80 ? dest * 2 * src / 255 : 255 - 2 * ((255 - dest) * (255 - src)) / 255;
            case 9:
                if (src < 0x80) {
                    return dest - (255 - 2 * src) * dest * (255 - dest) / (255 * 255);
                }

                var x = dest < 0x40 ? ((16 * dest - 12 * 255) * dest / 255 + 4 * 255) * dest / 255 : (int) Math.sqrt(255.0 * dest);
                return dest + (2 * src - 255) * (x - dest) / 255;
            case 10: return Math.abs(dest - src);
            case 11: return dest + src - 2 * dest * src / 255;
            default: return src;
        }
    }

    private static int luminosity(int r, int g, int b) {
        return (r * 77 + g * 151 + b * 28 + 0x80) >> 8;
    }

    private static int saturation(int r, int g, int b) {
        return Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
    }

    private static int setLuminosity(int r, int g, int b, int luminosity) {
        var d = luminosity - luminosity(r, g, b);
        r += d;
        g += d;
        b += d;
        var lum = luminosity(r, g, b);
        var min = Math.min(r, Math.min(g, b));
        var max = Math.max(r, Math.max(g, b));
        if (min < 0) {
            r = Math.clamp(lum + (r - lum) * lum / (lum - min), 0, 255);
            g = Math.clamp(lum + (g - lum) * lum / (lum - min), 0, 255);
            b = Math.clamp(lum + (b - lum) * lum / (lum - min), 0, 255);
        } else if (max > 255) {
            r = Math.clamp(lum + (r - lum) * (255 - lum) / (max - lum), 0, 255);
            g = Math.clamp(lum + (g - lum) * (255 - lum) / (max - lum), 0, 255);
            b = Math.clamp(lum + (b - lum) * (255 - lum) / (max - lum), 0, 255);
        }

        return r << 16 | g << 8 | b;
    }

    /**
     * poppler's {@code setSat}: the smallest component 0, the largest the saturation, the middle scaled (ties as it
     * sorts them).
     */
    private static int setSaturation(int r, int g, int b, int saturation) {
        var result = new int[3];
        var min = Math.min(r, g);
        var minAt = r < g ? 0 : 1;
        var mid = Math.max(r, g);
        var midAt = r < g ? 1 : 0;
        int max;
        int maxAt;
        if (b > mid) {
            max = b;
            maxAt = 2;
        } else {
            max = mid;
            maxAt = midAt;
            if (b > min) {
                mid = b;
                midAt = 2;
            } else {
                mid = min;
                midAt = minAt;
                min = b;
            }
        }

        if (max > min) {
            result[midAt] = Math.clamp((mid - min) * saturation / (max - min), 0, 255);
            result[maxAt] = Math.clamp(saturation, 0, 255);
        }

        return result[0] << 16 | result[1] << 8 | result[2];
    }
}
