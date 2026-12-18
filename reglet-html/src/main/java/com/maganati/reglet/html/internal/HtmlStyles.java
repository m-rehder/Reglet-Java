package com.maganati.reglet.html.internal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import com.maganati.reglet.Color;
import com.maganati.reglet.Length;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextBaseline;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NetMath;

/** The few CSS properties and legacy attributes the HTML reader understands (ADR-0032). */
public final class HtmlStyles {
    private HtmlStyles() {}

    private static final Map<String, Color> NAMED = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    static {
        NAMED.put("black", new Color(0, 0, 0));
        NAMED.put("white", new Color(255, 255, 255));
        NAMED.put("red", new Color(255, 0, 0));
        NAMED.put("green", new Color(0, 128, 0));
        NAMED.put("blue", new Color(0, 0, 255));
        NAMED.put("yellow", new Color(255, 255, 0));
        NAMED.put("gray", new Color(128, 128, 128));
        NAMED.put("grey", new Color(128, 128, 128));
        NAMED.put("silver", new Color(192, 192, 192));
        NAMED.put("maroon", new Color(128, 0, 0));
        NAMED.put("purple", new Color(128, 0, 128));
        NAMED.put("fuchsia", new Color(255, 0, 255));
        NAMED.put("lime", new Color(0, 255, 0));
        NAMED.put("olive", new Color(128, 128, 0));
        NAMED.put("navy", new Color(0, 0, 128));
        NAMED.put("teal", new Color(0, 128, 128));
        NAMED.put("aqua", new Color(0, 255, 255));
        NAMED.put("orange", new Color(255, 165, 0));
    }

    private static final double[] FONT_SIZES = {8, 10, 12, 14, 18, 24, 36};

    /** .NET {@code string.Trim()}: removes white space as {@code char.IsWhiteSpace} has it. */
    public static String trim(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && NetChar.isWhiteSpace(text.charAt(start))) {
            start++;
        }
        while (end > start && NetChar.isWhiteSpace(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(start, end);
    }

    /** .NET {@code Trim('"', '\'')}. */
    private static String trimQuotes(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && (text.charAt(start) == '"' || text.charAt(start) == '\'')) {
            start++;
        }
        while (end > start && (text.charAt(end - 1) == '"' || text.charAt(end - 1) == '\'')) {
            end--;
        }
        return text.substring(start, end);
    }

    /** The first name of a font list such as {@code 'Arial', sans-serif}. */
    private static String firstFamily(String value) {
        return trimQuotes(trim(value.split(",", -1)[0]));
    }

    /** int.TryParse with NumberStyles.None: ASCII digits only, null on overflow. */
    public static Integer digits(String text) {
        if (text == null || text.isEmpty() || !text.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return null;
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException overflow) {
            return null;
        }
    }

    /** .NET {@code Split((char[])null, RemoveEmptyEntries)}: the words between white space. */
    public static List<String> words(String text) {
        List<String> words = new ArrayList<>();
        int start = -1;
        for (int i = 0; i <= text.length(); i++) {
            boolean white = i == text.length() || NetChar.isWhiteSpace(text.charAt(i));
            if (white && start >= 0) {
                words.add(text.substring(start, i));
                start = -1;
            } else if (!white && start < 0) {
                start = i;
            }
        }
        return words;
    }

    /** The declarations of a style in their order, also several of one property. */
    public static List<Map.Entry<String, String>> allDeclarations(String style) {
        List<Map.Entry<String, String>> result = new ArrayList<>();
        if (NetChar.isNullOrWhiteSpace(style)) {
            return result;
        }

        for (String part : style.split(";", -1)) {
            int colon = part.indexOf(':');
            String value = colon > 0 ? importantLess(part.substring(colon + 1)) : "";
            if (!value.isEmpty()) {
                result.add(Map.entry(trim(part.substring(0, colon)).toLowerCase(Locale.ROOT), value));
            }
        }

        return result;
    }

    /**
     * The last value of each property. A function the reader does not know ({@code calc()}, {@code rgba()}, a gradient) leaves the
     * value before it, which authors write for such readers.
     */
    public static Map<String, String> declarations(String style) {
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<String, String> pair : allDeclarations(style)) {
            if (pair.getValue().indexOf('(') < 0 || parseColor(pair.getValue()) != null || !result.containsKey(pair.getKey())) {
                result.put(pair.getKey(), pair.getValue());
            }
        }

        return result;
    }

    // shortcut: !important is read as a normal declaration, so an inline style still wins; real !important ordering when a
    // document relies on it.
    private static String importantLess(String value) {
        int bang = value.indexOf('!');
        return trim(bang >= 0 && trim(value.substring(bang + 1)).equalsIgnoreCase("important") ? value.substring(0, bang) : value);
    }

    public static Color parseColor(String value) {
        if (NetChar.isNullOrWhiteSpace(value)) {
            return null;
        }

        String text = trim(value);
        Color named = NAMED.get(text);
        if (named != null) {
            return named;
        }

        if (text.startsWith("#")) {
            String hex = text.substring(1);
            if (hex.length() == 3) {
                StringBuilder doubled = new StringBuilder();
                for (char c : hex.toCharArray()) {
                    doubled.append(c).append(c);
                }
                hex = doubled.toString();
            }

            // NumberStyles.HexNumber also allows white space around the digits; six characters leave no room for it.
            if (hex.length() == 6 && hex.chars().allMatch(c -> Character.digit(c, 16) >= 0 && c < 128)) {
                int rgb = Integer.parseInt(hex, 16);
                return new Color(rgb >> 16, (rgb >> 8) & 0xFF, rgb & 0xFF);
            }
            return null;
        }

        if (text.regionMatches(true, 0, "rgb(", 0, 4) && text.endsWith(")")) {
            String[] parts = text.substring(4, text.length() - 1).split(",", -1);
            if (parts.length == 3) {
                int[] values = new int[3];
                for (int index = 0; index < 3; index++) {
                    Integer part = digits(trim(parts[index]));
                    if (part == null) {
                        return null;
                    }
                    values[index] = Math.clamp(part, 0, 255);
                }
                return new Color(values[0], values[1], values[2]);
            }
        }

        return null;
    }

    /** A length in points; em and percent are measured against {@code reference}. */
    public static Double parseLength(String value, double reference) {
        if (NetChar.isNullOrWhiteSpace(value)) {
            return null;
        }

        String text = trim(value).toLowerCase(Locale.ROOT);
        double factor;
        String number;
        if (text.endsWith("pt")) {
            factor = 1;
            number = text.substring(0, text.length() - 2);
        } else if (text.endsWith("px")) {
            factor = 0.75;
            number = text.substring(0, text.length() - 2);
        } else if (text.endsWith("em")) {
            factor = reference;
            number = text.substring(0, text.length() - 2);
        } else if (text.endsWith("%")) {
            factor = reference / 100;
            number = text.substring(0, text.length() - 1);
        } else if (text.endsWith("mm")) {
            factor = 72 / 25.4;
            number = text.substring(0, text.length() - 2);
        } else if (text.endsWith("cm")) {
            factor = 72 / 2.54;
            number = text.substring(0, text.length() - 2);
        } else if (text.endsWith("in")) {
            factor = 72;
            number = text.substring(0, text.length() - 2);
        } else {
            factor = 0.75;
            number = text;
        }

        Double amount = NetFormat.tryParseDouble(number);
        return amount != null && Double.isFinite(amount * factor) ? amount * factor : null;
    }

    private static boolean containsIgnoreCase(String text, String part) {
        return text.toLowerCase(Locale.ROOT).contains(part);
    }

    public static HtmlFormat apply(HtmlFormat format, HtmlNode element, double baseSize) {
        HtmlFormat result = format;
        switch (element.name) {
            case "b", "strong" -> result = result.withBold(true);
            case "i", "em", "cite", "dfn", "var" -> result = result.withItalic(true);
            case "u", "ins" -> result = result.withUnderline(true);
            case "s", "strike", "del" -> result = result.withStrike(true);
            case "sup" -> result = result.withBaseline(TextBaseline.SUPERSCRIPT);
            case "sub" -> result = result.withBaseline(TextBaseline.SUBSCRIPT);
            case "code", "kbd", "samp", "tt" -> result = result.withFamily("Courier New");
            case "mark" -> result = result.withBackground(new Color(255, 255, 0));
            case "font" -> {
                Color fontColor = parseColor(element.attribute("color"));
                if (fontColor != null) {
                    result = result.withColor(fontColor);
                }

                String face = element.attribute("face");
                if (face != null && !firstFamily(face).isEmpty()) {
                    result = result.withFamily(firstFamily(face));
                }

                Integer size = digits(element.attribute("size"));
                if (size != null && size >= 1 && size <= 7) {
                    result = result.withSize(FONT_SIZES[size - 1]);
                }
            }
            default -> { }
        }

        Map<String, String> style = declarations(element.attribute("style"));
        if (style.isEmpty()) {
            return result;
        }

        Color parsed = style.containsKey("color") ? parseColor(style.get("color")) : null;
        if (parsed != null) {
            result = result.withColor(parsed);
        }

        String background = style.containsKey("background-color") ? style.get("background-color") : style.get("background");
        Color backgroundColor = background != null ? parseColor(background) : null;
        if (backgroundColor != null) {
            result = result.withBackground(backgroundColor);
        }

        String fontSize = style.get("font-size");
        Double points = fontSize != null ? parseLength(fontSize, result.size() != null ? result.size() : baseSize) : null;
        if (points != null && points > 1 && points < 1000) {
            result = result.withSize(NetMath.round(points, 2));
        }

        String family = style.get("font-family");
        if (family != null && !firstFamily(family).isEmpty()) {
            result = result.withFamily(firstFamily(family));
        }

        String weight = style.get("font-weight");
        if (weight != null) {
            Integer number = digits(weight);
            result = result.withBold(weight.equalsIgnoreCase("bold") || weight.equalsIgnoreCase("bolder") || (number != null && number >= 600));
        }

        String fontStyle = style.get("font-style");
        if (fontStyle != null) {
            result = result.withItalic(fontStyle.equalsIgnoreCase("italic") || fontStyle.equalsIgnoreCase("oblique"));
        }

        String decoration = style.containsKey("text-decoration") ? style.get("text-decoration") : style.get("text-decoration-line");
        if (decoration != null) {
            boolean none = containsIgnoreCase(decoration, "none");
            result = result
                    .withUnderline(containsIgnoreCase(decoration, "underline") || (result.underline() && !none))
                    .withStrike(containsIgnoreCase(decoration, "line-through") || (result.strike() && !none));
        }

        return result;
    }

    public static TextAlignment alignmentOf(HtmlNode element) {
        String value = declarations(element.attribute("style")).get("text-align");
        if (value == null) {
            value = element.attribute("align");
        }
        if (value == null) {
            return null;
        }
        return switch (trim(value).toLowerCase(Locale.ROOT)) {
            case "center" -> TextAlignment.CENTER;
            case "right" -> TextAlignment.RIGHT;
            case "justify" -> TextAlignment.JUSTIFY;
            case "left" -> TextAlignment.LEFT;
            default -> null;
        };
    }

    public static Color backgroundOf(HtmlNode element) {
        Map<String, String> style = declarations(element.attribute("style"));
        String value = style.get("background-color");
        if (value == null) {
            value = style.get("background");
        }
        if (value == null) {
            value = element.attribute("bgcolor");
        }
        return parseColor(value);
    }

    /**
     * The top, bottom and left margin of an element in points, from {@code margin} (one to four values, as in CSS) and
     * {@code margin-top}/{@code -bottom}/{@code -left}, which win; null where none is given or the value is not a length
     * ({@code auto}, percentages). Negative margins count as 0; em is measured against {@code fontSize}.
     *
     * @return {top, bottom, left}
     */
    public static Double[] margins(HtmlNode element, double fontSize) {
        Map<String, String> style = declarations(element.attribute("style"));
        List<String> parts = style.containsKey("margin") ? words(style.get("margin")) : List.of();
        String top = style.containsKey("margin-top") ? style.get("margin-top") : !parts.isEmpty() ? parts.get(0) : null;
        String bottom = style.containsKey("margin-bottom") ? style.get("margin-bottom") : parts.size() >= 3 ? parts.get(2) : !parts.isEmpty() ? parts.get(0) : null;
        String left = style.containsKey("margin-left") ? style.get("margin-left")
                : parts.size() == 4 ? parts.get(3) : parts.size() >= 2 ? parts.get(1) : !parts.isEmpty() ? parts.get(0) : null;
        return new Double[] {marginLength(top, fontSize), marginLength(bottom, fontSize), marginLength(left, fontSize)};
    }

    // A percent margin is of the containing block's width, which the reader does not know; it is left out.
    private static Double marginLength(String value, double fontSize) {
        if (value == null || value.stripTrailing().endsWith("%")) {
            return null;
        }
        Double points = parseLength(value, fontSize);
        return points != null && points < 5000 ? Math.max(0, points) : null;
    }

    /** The paragraph style a block element asks for (alignment, left margin); null when it asks for none. */
    public static ParagraphStyle paragraphOf(HtmlNode element, ParagraphStyle outer) {
        TextAlignment alignment = alignmentOf(element);
        Double margin = margins(element, 11)[2];
        if (alignment == null && (margin == null || margin <= 0)) {
            return outer;
        }

        ParagraphStyle style = outer != null ? outer : ParagraphStyle.DEFAULT;
        if (alignment != null) {
            style = style.withAlignment(alignment);
        }

        if (margin != null && margin > 0 && margin < 5000) {
            style = style.withLeftIndent(Length.fromPoints((style.leftIndent() != null ? style.leftIndent().points() : 0) + margin));
        }

        return style;
    }
}
