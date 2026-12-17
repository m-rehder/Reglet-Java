package com.maganati.reglet.css;

import com.maganati.reglet.Color;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NetMath;
import com.maganati.reglet.internal.NetText;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Parsing of CSS values: lengths, colours and the words of a value. */
final class CssValues {
    /** CSS pixels per point: 96 pixels per inch. */
    static final double PIXEL = 0.75;

    /** The largest length in points (about a kilometre). */
    static final double MAX_LENGTH = 2_800_000;

    // The named colours of CSS Color 4, as name and hex value.
    private static final String NAMED_COLORS =
        "aliceblue f0f8ff antiquewhite faebd7 aqua 00ffff aquamarine 7fffd4 azure f0ffff beige f5f5dc bisque ffe4c4 black 000000 " +
        "blanchedalmond ffebcd blue 0000ff blueviolet 8a2be2 brown a52a2a burlywood deb887 cadetblue 5f9ea0 chartreuse 7fff00 " +
        "chocolate d2691e coral ff7f50 cornflowerblue 6495ed cornsilk fff8dc crimson dc143c cyan 00ffff darkblue 00008b " +
        "darkcyan 008b8b darkgoldenrod b8860b darkgray a9a9a9 darkgreen 006400 darkgrey a9a9a9 darkkhaki bdb76b darkmagenta 8b008b " +
        "darkolivegreen 556b2f darkorange ff8c00 darkorchid 9932cc darkred 8b0000 darksalmon e9967a darkseagreen 8fbc8f " +
        "darkslateblue 483d8b darkslategray 2f4f4f darkslategrey 2f4f4f darkturquoise 00ced1 darkviolet 9400d3 deeppink ff1493 " +
        "deepskyblue 00bfff dimgray 696969 dimgrey 696969 dodgerblue 1e90ff firebrick b22222 floralwhite fffaf0 forestgreen 228b22 " +
        "fuchsia ff00ff gainsboro dcdcdc ghostwhite f8f8ff gold ffd700 goldenrod daa520 gray 808080 green 008000 greenyellow adff2f " +
        "grey 808080 honeydew f0fff0 hotpink ff69b4 indianred cd5c5c indigo 4b0082 ivory fffff0 khaki f0e68c lavender e6e6fa " +
        "lavenderblush fff0f5 lawngreen 7cfc00 lemonchiffon fffacd lightblue add8e6 lightcoral f08080 lightcyan e0ffff " +
        "lightgoldenrodyellow fafad2 lightgray d3d3d3 lightgreen 90ee90 lightgrey d3d3d3 lightpink ffb6c1 lightsalmon ffa07a " +
        "lightseagreen 20b2aa lightskyblue 87cefa lightslategray 778899 lightslategrey 778899 lightsteelblue b0c4de " +
        "lightyellow ffffe0 lime 00ff00 limegreen 32cd32 linen faf0e6 magenta ff00ff maroon 800000 mediumaquamarine 66cdaa " +
        "mediumblue 0000cd mediumorchid ba55d3 mediumpurple 9370db mediumseagreen 3cb371 mediumslateblue 7b68ee " +
        "mediumspringgreen 00fa9a mediumturquoise 48d1cc mediumvioletred c71585 midnightblue 191970 mintcream f5fffa " +
        "mistyrose ffe4e1 moccasin ffe4b5 navajowhite ffdead navy 000080 oldlace fdf5e6 olive 808000 olivedrab 6b8e23 " +
        "orange ffa500 orangered ff4500 orchid da70d6 palegoldenrod eee8aa palegreen 98fb98 paleturquoise afeeee " +
        "palevioletred db7093 papayawhip ffefd5 peachpuff ffdab9 peru cd853f pink ffc0cb plum dda0dd powderblue b0e0e6 " +
        "purple 800080 rebeccapurple 663399 red ff0000 rosybrown bc8f8f royalblue 4169e1 saddlebrown 8b4513 salmon fa8072 " +
        "sandybrown f4a460 seagreen 2e8b57 seashell fff5ee sienna a0522d silver c0c0c0 skyblue 87ceeb slateblue 6a5acd " +
        "slategray 708090 slategrey 708090 snow fffafa springgreen 00ff7f steelblue 4682b4 tan d2b48c teal 008080 thistle d8bfd8 " +
        "tomato ff6347 turquoise 40e0d0 violet ee82ee wheat f5deb3 white ffffff whitesmoke f5f5f5 yellow ffff00 yellowgreen 9acd32";

    private static final Map<String, Color> NAMED = readNamed();

    private CssValues() {}

    private static Map<String, Color> readNamed() {
        var words = NAMED_COLORS.split(" ");
        var result = new HashMap<String, Color>();
        for (var i = 0; i + 1 < words.length; i += 2) {
            result.put(words[i], rgb(Integer.parseInt(words[i + 1], 16)));
        }

        return result;
    }

    private static Color rgb(int value) {
        return new Color(value >> 16 & 0xFF, value >> 8 & 0xFF, value & 0xFF);
    }

    static String lower(String text) {
        return text.toLowerCase(Locale.ROOT);
    }

    /** A whole number with an optional sign, as HTML attributes and CSS give it; null for anything else. */
    static Integer integer(String text) {
        return text == null || text.isEmpty() || NetChar.isWhiteSpace(text.charAt(0)) || NetChar.isWhiteSpace(text.charAt(text.length() - 1))
            ? null : NetFormat.tryParseInt(text);
    }

    private static boolean digit(String text, int at) {
        return at < text.length() && text.charAt(at) >= '0' && text.charAt(at) <= '9';
    }

    /**
     * A length: px, pt, pc, in, cm, mm, q, em, rem, ex and ch (half an em), a percentage, or 0 without a unit. Null when the
     * value is no length.
     */
    static CssLength length(String value, double fontSize, double rootFontSize) {
        var text = lower(NetText.trim(value));
        if (text.equals("auto")) {
            return CssLength.AUTO;
        }

        if (text.equals("none")) {
            return CssLength.NONE;
        }

        var end = 0;
        while (end < text.length() && (digit(text, end) || ".-+".indexOf(text.charAt(end)) >= 0
            || (text.charAt(end) == 'e' && end > 0 && (digit(text, end + 1) || (end + 1 < text.length() && "-+".indexOf(text.charAt(end + 1)) >= 0))))) {
            end++;
        }

        var number = end == 0 ? null : number(text.substring(0, end));
        if (number == null) {
            return null;
        }

        var unit = text.substring(end);
        if (unit.equals("%")) {
            return new CssLength(Math.clamp(number, -100_000.0, 100_000), CssLength.Kind.PERCENT);
        }

        // Lengths beyond a kilometre in either direction are cut there, so arithmetic with them stays finite.
        var points = number * switch (unit) {
            case "px" -> PIXEL;
            case "pt" -> 1;
            case "pc" -> 12;
            case "in" -> 72;
            case "cm" -> 72 / 2.54;
            case "mm" -> 72 / 25.4;
            case "q" -> 72 / 101.6;
            case "em" -> fontSize;
            case "rem" -> rootFontSize;
            case "ex", "ch" -> fontSize / 2;
            case "" -> number == 0 ? 1 : Double.NaN;
            default -> Double.NaN;
        };
        return Double.isFinite(points) ? CssLength.points(Math.clamp(points, -MAX_LENGTH, MAX_LENGTH)) : null;
    }

    /** A plain number (a line-height factor, a font weight). */
    static Double number(String value) {
        var number = NetFormat.tryParseDouble(NetText.trim(value));
        return number != null && Double.isFinite(number) ? number : null;
    }

    /**
     * A colour: a name, {@code #rgb}, {@code #rgba}, {@code #rrggbb}, {@code #rrggbbaa}, {@code rgb()}, {@code rgba()},
     * {@code hsl()} or {@code hsla()}; null when the value is none. {@code transparent} and a colour of alpha 0 are a paint
     * without a colour; the alpha of other colours is left out.
     */
    static CssPaint color(String value) {
        var text = lower(NetText.trim(value));
        if (text.equals("transparent")) {
            return new CssPaint(null);
        }

        var named = NAMED.get(text);
        if (named != null) {
            return new CssPaint(named);
        }

        if (text.startsWith("#")) {
            var hex = text.substring(1);
            if (hex.length() == 3 || hex.length() == 4) {
                hex = hex.replaceAll("(.)", "$1$1");
            }

            if (!hex.matches("[0-9a-f]{6}([0-9a-f]{2})?")) {
                return null;
            }

            return new CssPaint(hex.length() == 8 && hex.endsWith("00") ? null : rgb(Integer.parseInt(hex.substring(0, 6), 16)));
        }

        var open = text.indexOf('(');
        if (open < 0 || !text.endsWith(")")) {
            return null;
        }

        var function = NetText.trim(text.substring(0, open));
        var parts = Arrays.stream(text.substring(open + 1, text.length() - 1).split("[, /]")).map(NetText::trim).filter(part -> !part.isEmpty()).toList();
        if (parts.size() != 3 && parts.size() != 4) {
            return null;
        }

        var alpha = parts.size() == 4 ? component(parts.get(3), 1) : null;
        if (alpha != null && alpha <= 0) {
            return new CssPaint(null);
        }

        if (function.equals("rgb") || function.equals("rgba")) {
            var red = component(parts.get(0), 255);
            var green = component(parts.get(1), 255);
            var blue = component(parts.get(2), 255);
            return red == null || green == null || blue == null ? null : new CssPaint(new Color(toByte(red), toByte(green), toByte(blue)));
        }

        if (function.equals("hsl") || function.equals("hsla")) {
            var angle = parts.get(0);
            var hue = number(angle.endsWith("deg") ? angle.substring(0, angle.length() - 3) : angle);
            var saturation = component(parts.get(1), 1);
            var lightness = component(parts.get(2), 1);
            return hue == null || saturation == null || lightness == null ? null : new CssPaint(hsl(hue, Math.clamp(saturation, 0.0, 1), Math.clamp(lightness, 0.0, 1)));
        }

        return null;
    }

    /** A colour channel: a number of {@code scale}, or a percentage of it. */
    private static Double component(String text, double scale) {
        if (!text.endsWith("%")) {
            return number(text);
        }

        var percent = number(text.substring(0, text.length() - 1));
        return percent == null ? null : Double.valueOf(percent * scale / 100);
    }

    private static int toByte(double value) {
        return (int) Math.clamp(NetMath.roundAwayFromZero(value), 0.0, 255);
    }

    private static Color hsl(double hue, double saturation, double lightness) {
        var h = ((hue % 360) + 360) % 360 / 360;
        var q = lightness < 0.5 ? lightness * (1 + saturation) : lightness + saturation - lightness * saturation;
        var p = 2 * lightness - q;
        return new Color(toByte(channel(p, q, h + 1.0 / 3) * 255), toByte(channel(p, q, h) * 255), toByte(channel(p, q, h - 1.0 / 3) * 255));
    }

    private static double channel(double p, double q, double t) {
        t = t < 0 ? t + 1 : t > 1 ? t - 1 : t;
        return t < 1.0 / 6 ? p + (q - p) * 6 * t
            : t < 0.5 ? q
            : t < 2.0 / 3 ? p + (q - p) * (2.0 / 3 - t) * 6
            : p;
    }

    /** The words of a value, a parenthesised function kept as one word ({@code 1px solid rgb(0, 0, 0)}). */
    static List<String> words(String value) {
        var words = new ArrayList<String>();
        var depth = 0;
        var start = -1;
        for (var i = 0; i < value.length(); i++) {
            var c = value.charAt(i);
            if (NetChar.isWhiteSpace(c) && depth == 0) {
                if (start >= 0) {
                    words.add(value.substring(start, i));
                    start = -1;
                }

                continue;
            }

            if (start < 0) {
                start = i;
            }

            depth += c == '(' ? 1 : c == ')' && depth > 0 ? -1 : 0;
        }

        if (start >= 0) {
            words.add(value.substring(start));
        }

        return words;
    }
}
