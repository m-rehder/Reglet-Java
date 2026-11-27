package io.github.mrehder.reglet.xlsx.internal;

import io.github.mrehder.reglet.Color;
import io.github.mrehder.reglet.internal.NetFormat;
import io.github.mrehder.reglet.internal.NetMath;
import io.github.mrehder.reglet.internal.xml.XElement;
import io.github.mrehder.reglet.internal.xml.XName;
import io.github.mrehder.reglet.internal.xml.XNamespace;
import java.util.List;

/**
 * Resolves SpreadsheetML colours to RGB: {@code rgb}, {@code theme} (the workbook theme's colour scheme),
 * {@code indexed} (the legacy palette, or the workbook's own) and a {@code tint} on any of them. {@code auto} and the
 * system colours 64/65 stay null (automatic).
 */
public final class Palette {
    private static final String[] DEFAULT_INDEXED = {
        "000000", "FFFFFF", "FF0000", "00FF00", "0000FF", "FFFF00", "FF00FF", "00FFFF",
        "000000", "FFFFFF", "FF0000", "00FF00", "0000FF", "FFFF00", "FF00FF", "00FFFF",
        "800000", "008000", "000080", "808000", "800080", "008080", "C0C0C0", "808080",
        "9999FF", "993366", "FFFFCC", "CCFFFF", "660066", "FF8080", "0066CC", "CCCCFF",
        "000080", "FF00FF", "FFFF00", "00FFFF", "800080", "800000", "008080", "0000FF",
        "00CCFF", "CCFFFF", "CCFFCC", "FFFF99", "99CCFF", "FF99CC", "CC99FF", "FFCC99",
        "3366FF", "33CCCC", "99CC00", "FFCC00", "FF9900", "FF6600", "666699", "969696",
        "003366", "339966", "003300", "333300", "993300", "993366", "333399", "333333",
    };

    // SpreadsheetML theme indices swap the first two pairs of the scheme: 0 = lt1 (Background 1), 1 = dk1 (Text 1).
    private static final String[] THEME_ORDER = {"lt1", "dk1", "lt2", "dk2", "accent1", "accent2", "accent3", "accent4", "accent5", "accent6", "hlink", "folHlink"};

    private static final XName VAL = XName.of("val");

    private final Color[] theme;
    private final Color[] indexed;

    public Palette(XElement themeXml, XElement styles) {
        XNamespace a = XNamespace.get(XlsxConstants.DRAWING_MAIN);
        XElement scheme = themeXml == null ? null : child(child(themeXml, a.name("themeElements")), a.name("clrScheme"));
        theme = new Color[THEME_ORDER.length];
        for (int index = 0; index < THEME_ORDER.length; index++) {
            XElement entry = child(scheme, a.name(THEME_ORDER[index]));
            String hex = attribute(child(entry, a.name("srgbClr")), VAL);
            if (hex == null) {
                hex = attribute(child(entry, a.name("sysClr")), XName.of("lastClr"));
            }
            theme[index] = Color.tryParseHex(hex).orElse(null);
        }

        XNamespace s = XNamespace.get(XlsxConstants.MAIN);
        XElement colors = child(child(styles, s.name("colors")), s.name("indexedColors"));
        List<XElement> custom = colors == null ? List.of() : colors.elements(s.name("rgbColor"));
        if (!custom.isEmpty()) {
            indexed = custom.stream().map(color -> argb(color.attributeValue(XName.of("rgb")))).toArray(Color[]::new);
        } else {
            indexed = new Color[DEFAULT_INDEXED.length];
            for (int index = 0; index < DEFAULT_INDEXED.length; index++) {
                indexed[index] = Color.fromHex(DEFAULT_INDEXED[index]);
            }
        }
    }

    public Color resolve(XElement color) {
        if (color == null) {
            return null;
        }
        String auto = color.attributeValue(XName.of("auto"));
        if ("1".equals(auto) || "true".equals(auto)) {
            return null;
        }

        Color resolved = null;
        String rgb = color.attributeValue(XName.of("rgb"));
        Integer themeIndex = index(color, "theme");
        Integer indexedIndex = index(color, "indexed");
        if (rgb != null) {
            resolved = argb(rgb);
        } else if (themeIndex != null) {
            resolved = themeIndex < theme.length ? theme[themeIndex] : null;
        } else if (indexedIndex != null) {
            resolved = indexedIndex < indexed.length ? indexed[indexedIndex] : null;
        }

        Double tint = NetFormat.tryParseDouble(color.attributeValue(XName.of("tint")));
        return resolved != null && tint != null && Double.isFinite(tint) && tint != 0
                ? tint(resolved, Math.clamp(tint, -1, 1))
                : resolved;
    }

    /** Excel's tint: the lightness moves toward black (negative) or white (positive) in HSL. */
    public static Color tint(Color color, double tint) {
        double[] hsl = toHsl(color);
        double lightness = tint < 0 ? hsl[2] * (1 + tint) : (hsl[2] * (1 - tint)) + tint;
        return fromHsl(hsl[0], hsl[1], lightness);
    }

    private static XElement child(XElement parent, XName name) {
        return parent == null ? null : parent.element(name);
    }

    private static String attribute(XElement element, XName name) {
        return element == null ? null : element.attributeValue(name);
    }

    private static Color argb(String value) {
        if (value != null && value.length() == 8) {
            Color color = Color.tryParseHex(value.substring(2)).orElse(null);
            if (color != null) {
                return color;
            }
        }
        return Color.tryParseHex(value).orElse(null);
    }

    /** int.TryParse with NumberStyles.None: digits only. */
    private static Integer index(XElement color, String name) {
        String text = color.attributeValue(XName.of(name));
        if (text == null || text.isEmpty() || !text.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return null;
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException overflow) {
            return null;
        }
    }

    private static double[] toHsl(Color color) {
        double r = color.red() / 255.0;
        double g = color.green() / 255.0;
        double b = color.blue() / 255.0;
        double max = Math.max(r, Math.max(g, b));
        double min = Math.min(r, Math.min(g, b));
        double lightness = (max + min) / 2;
        if (max == min) {
            return new double[] {0, 0, lightness};
        }

        double delta = max - min;
        double saturation = lightness > 0.5 ? delta / (2 - max - min) : delta / (max + min);
        double hue = max == r ? ((g - b) / delta) + (g < b ? 6 : 0) : max == g ? ((b - r) / delta) + 2 : ((r - g) / delta) + 4;
        return new double[] {hue / 6, saturation, lightness};
    }

    private static Color fromHsl(double hue, double saturation, double lightness) {
        if (saturation == 0) {
            int gray = channel(lightness);
            return new Color(gray, gray, gray);
        }

        double q = lightness < 0.5 ? lightness * (1 + saturation) : lightness + saturation - (lightness * saturation);
        double p = (2 * lightness) - q;
        return new Color(channel(hue(p, q, hue + (1 / 3.0))), channel(hue(p, q, hue)), channel(hue(p, q, hue - (1 / 3.0))));
    }

    private static double hue(double p, double q, double t) {
        t = t < 0 ? t + 1 : t > 1 ? t - 1 : t;
        return t < 1 / 6.0 ? p + ((q - p) * 6 * t) : t < 0.5 ? q : t < 2 / 3.0 ? p + ((q - p) * ((2 / 3.0) - t) * 6) : p;
    }

    private static int channel(double value) {
        return (int) Math.clamp(NetMath.round(value * 255), 0, 255);
    }
}
