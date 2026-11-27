package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.internal.xml.XDocument;
import io.github.mrehder.reglet.internal.xml.XElement;
import io.github.mrehder.reglet.internal.xml.XName;
import io.github.mrehder.reglet.internal.xml.XmlException;
import io.github.mrehder.reglet.internal.xml.XmlParser;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Reads the intrinsic size of an SVG image (phase AA, AA03). Only the root element is evaluated: the
 * {@code width} and {@code height} attributes or, if they are missing, the {@code viewBox}. Internal API.
 */
public final class SvgMetadata {
    /** SVG pixels per inch (the CSS default of 96 dpi). */
    private static final double PIXELS_PER_INCH = 96.0;

    /** A size in points. */
    public record Size(double width, double height) {}

    private SvgMetadata() {}

    /** The intrinsic size of the image in points, or null when the file does not contain a usable size. */
    public static Size read(byte[] data) {
        XDocument document;
        try {
            document = XmlParser.parse(data, true, true);
        } catch (XmlException exception) {
            return null;
        }
        XElement root = document.root();
        if (root == null || !root.name().localName().equals("svg")) {
            return null;
        }
        Double width = readLength(root.attributeValue(XName.of("width")));
        Double height = readLength(root.attributeValue(XName.of("height")));
        double boxWidth;
        double boxHeight;
        if (width != null && height != null) {
            boxWidth = width;
            boxHeight = height;
        } else {
            List<Double> viewBox = readNumbers(root.attributeValue(XName.of("viewBox")));
            if (viewBox == null || viewBox.size() < 4 || viewBox.get(2) <= 0 || viewBox.get(3) <= 0) {
                return null;
            }
            boxWidth = width != null ? width : height != null ? height * viewBox.get(2) / viewBox.get(3) : viewBox.get(2) * 72.0 / PIXELS_PER_INCH;
            boxHeight = height != null ? height : boxWidth * viewBox.get(3) / viewBox.get(2);
        }
        if (!Double.isFinite(boxWidth) || !Double.isFinite(boxHeight) || boxWidth <= 0 || boxHeight <= 0) {
            return null;
        }
        return new Size(boxWidth, boxHeight);
    }

    /** Reads a length with an optional unit and converts it into points. */
    private static Double readLength(String value) {
        if (NetChar.isNullOrWhiteSpace(value)) {
            return null;
        }
        String text = value.strip();
        int position = 0;
        if (position < text.length() && (text.charAt(position) == '-' || text.charAt(position) == '+')) {
            position++;
        }
        int start = position;
        while (position < text.length() && (Character.isDigit(text.charAt(position)) || text.charAt(position) == '.')) {
            position++;
        }
        // An exponent belongs to the number (SVG numbers allow it).
        if (position < text.length() && (text.charAt(position) == 'e' || text.charAt(position) == 'E')) {
            int exponent = position;
            position++;
            if (position < text.length() && (text.charAt(position) == '+' || text.charAt(position) == '-')) {
                position++;
            }
            int digits = position;
            while (position < text.length() && Character.isDigit(text.charAt(position))) {
                position++;
            }
            if (position == digits) {
                position = exponent;
            }
        }
        Double number = position == start ? null : NetFormat.tryParseDouble(text.substring(0, position));
        if (number == null) {
            return null;
        }
        double factor = switch (text.substring(position).strip().toLowerCase(Locale.ROOT)) {
            case "pt" -> 1.0;
            case "mm" -> 72.0 / 25.4;
            case "cm" -> 72.0 / 2.54;
            case "in" -> 72.0;
            case "pc" -> 12.0;
            default -> 72.0 / PIXELS_PER_INCH;
        };
        return number * factor;
    }

    /** Reads a list of numbers separated by whitespace or commas. */
    private static List<Double> readNumbers(String value) {
        if (NetChar.isNullOrWhiteSpace(value)) {
            return null;
        }
        List<Double> numbers = new ArrayList<>();
        for (String part : value.split("[ \t\r\n,]+")) {
            if (part.isEmpty()) {
                continue;
            }
            Double number = NetFormat.tryParseDouble(part);
            if (number == null) {
                return null;
            }
            numbers.add(number);
        }
        return numbers;
    }
}
