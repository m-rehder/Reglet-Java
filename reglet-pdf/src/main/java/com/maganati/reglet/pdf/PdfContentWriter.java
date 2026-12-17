package com.maganati.reglet.pdf;

import com.maganati.reglet.Color;
import com.maganati.reglet.TextUnderlineStyle;
import com.maganati.reglet.internal.NetFormat;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

/** Typed PDF content operators (text, lines, rectangles, colors, transformations), collected in a buffer. */
final class PdfContentWriter {
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();
    // Four Bézier quarters: the control points lie at the circle constant (kappa) of the radius.
    private static final double KAPPA = 0.5522847498307933;

    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

    long length() {
        return buffer.size();
    }

    PdfContentWriter beginText() {
        return append("BT\n");
    }

    PdfContentWriter endText() {
        return append("ET\n");
    }

    PdfContentWriter setFont(String resourceName, double size) {
        requireName(resourceName);
        return append("/" + resourceName + " " + number(size) + " Tf\n");
    }

    PdfContentWriter setTextLeading(double leading) {
        return append(number(leading) + " TL\n");
    }

    /** Sets the text render mode (e.g. 2 = fill + stroke for synthetic bold). */
    PdfContentWriter setTextRenderMode(int mode) {
        return append(mode + " Tr\n");
    }

    PdfContentWriter moveText(double x, double y) {
        return append(number(x) + " " + number(y) + " Td\n");
    }

    PdfContentWriter nextLine(double x, double y) {
        return append(number(x) + " " + number(y) + " TD\n");
    }

    PdfContentWriter setFillColor(Color color) {
        return append(rgb(color) + " rg\n");
    }

    PdfContentWriter setStrokeColor(Color color) {
        return append(rgb(color) + " RG\n");
    }

    private static String rgb(Color color) {
        return number(color.red() / 255.0) + " " + number(color.green() / 255.0) + " " + number(color.blue() / 255.0);
    }

    PdfContentWriter setLineWidth(double width) {
        return append(number(width) + " w\n");
    }

    /** Sets the graphics state (e.g. transparency of a watermark) via {@code gs}. */
    PdfContentWriter setExtGState(String resourceName) {
        requireName(resourceName);
        return append("/" + resourceName + " gs\n");
    }

    /** Sets the additional character spacing ({@code Tc}) in points. */
    PdfContentWriter setCharacterSpacing(double spacing) {
        return append(number(spacing) + " Tc\n");
    }

    /** Sets the horizontal scaling ({@code Tz}) in percent (100 = normal). */
    PdfContentWriter setHorizontalScaling(double percent) {
        return append(number(percent) + " Tz\n");
    }

    /** Sets a dash pattern ({@code d}) for dotted/dashed lines. */
    PdfContentWriter setDash(List<Double> pattern) {
        Objects.requireNonNull(pattern, "pattern");
        StringBuilder builder = new StringBuilder("[");
        for (double value : pattern) {
            builder.append(' ').append(number(value));
        }
        builder.append(" ] 0 d\n");
        return append(builder.toString());
    }

    /** Fills a rectangle (e.g. character background) in the specified color. */
    PdfContentWriter fillRectangle(double x, double y, double width, double height, Color color) {
        saveState();
        setFillColor(color);
        rectangle(x, y, width, height);
        fill();
        return restoreState();
    }

    PdfContentWriter moveTo(double x, double y) {
        return append(number(x) + " " + number(y) + " m\n");
    }

    PdfContentWriter lineTo(double x, double y) {
        return append(number(x) + " " + number(y) + " l\n");
    }

    PdfContentWriter rectangle(double x, double y, double width, double height) {
        return append(number(x) + " " + number(y) + " " + number(width) + " " + number(height) + " re\n");
    }

    /** Appends a cubic Bézier segment ({@code c}). */
    PdfContentWriter curveTo(double x1, double y1, double x2, double y2, double x, double y) {
        return append(number(x1) + " " + number(y1) + " " + number(x2) + " " + number(y2) + " " + number(x) + " " + number(y) + " c\n");
    }

    /** Appends the path of a rectangle with rounded corners (OF-B04); the radius is clamped to half the shorter side. */
    PdfContentWriter roundedRectangle(double x, double y, double width, double height, double radius) {
        return roundedRectangle(x, y, width, height, radius, radius, radius, radius);
    }

    /** Appends the path of a rectangle with a radius per corner (0 keeps that corner square). */
    PdfContentWriter roundedRectangle(double x, double y, double width, double height, double topLeft, double topRight, double bottomRight,
            double bottomLeft) {
        double max = Math.min(width, height) / 2;
        double tl = clamp(topLeft, max);
        double tr = clamp(topRight, max);
        double br = clamp(bottomRight, max);
        double bl = clamp(bottomLeft, max);
        double right = x + width;
        double top = y + height;
        moveTo(x + bl, y);
        lineTo(right - br, y);
        if (br > 0) {
            curveTo(right - br + br * KAPPA, y, right, y + br - br * KAPPA, right, y + br);
        }
        lineTo(right, top - tr);
        if (tr > 0) {
            curveTo(right, top - tr + tr * KAPPA, right - tr + tr * KAPPA, top, right - tr, top);
        }
        lineTo(x + tl, top);
        if (tl > 0) {
            curveTo(x + tl - tl * KAPPA, top, x, top - tl + tl * KAPPA, x, top - tl);
        }
        lineTo(x, y + bl);
        if (bl > 0) {
            curveTo(x, y + bl - bl * KAPPA, x + bl - bl * KAPPA, y, x + bl, y);
        }
        return closePath();
    }

    /** C# {@code Math.Clamp(value, 0, max)}; throws like .NET when max is negative. */
    private static double clamp(double value, double max) {
        if (max < 0) {
            throw new IllegalArgumentException("'0' cannot be greater than " + max + ".");
        }
        return Math.min(Math.max(value, 0), max);
    }

    /** Closes the current sub-path ({@code h}). */
    PdfContentWriter closePath() {
        return append("h\n");
    }

    /** Sets the clipping path to the most recently added path ({@code W n}). */
    PdfContentWriter clip() {
        return append("W n\n");
    }

    /** Draws an outlined rectangle (table border) in the stroke color and width, in its own state block. */
    PdfContentWriter strokeRectangle(double x, double y, double width, double height, Color color, double lineWidth) {
        saveState();
        setStrokeColor(color);
        setLineWidth(lineWidth);
        rectangle(x, y, width, height);
        stroke();
        return restoreState();
    }

    PdfContentWriter stroke() {
        return append("S\n");
    }

    /** Starts marked content with alternative text, e.g. {@code /Span << /Alt … >> BDC} (UTF-16BE hex string). */
    PdfContentWriter beginMarkedContentWithAlt(String tag, String alt) {
        requireName(tag);
        return append("/" + tag + " << /Alt " + altString(alt) + " >> BDC\n");
    }

    /** Starts marked content with an {@code /ActualText} replacement. */
    PdfContentWriter beginMarkedContentWithActualText(String actualText) {
        Objects.requireNonNull(actualText, "actualText");
        return append("/Span << /ActualText " + altString(actualText) + " >> BDC\n");
    }

    /** Starts marked content with an alternative description (an image inside a paragraph's text). */
    PdfContentWriter beginMarkedContentWithAlt(String alt) {
        Objects.requireNonNull(alt, "alt");
        return append("/Span << /Alt " + altString(alt) + " >> BDC\n");
    }

    /** Ends marked content (EMC). */
    PdfContentWriter endMarkedContent() {
        return append("EMC\n");
    }

    /** Starts a tagged marked-content section for a structure element: {@code /P <</MCID n>> BDC}. */
    PdfContentWriter beginStructure(String role, int mcid) {
        requireName(role);
        return append("/" + role + " <</MCID " + mcid + ">> BDC\n");
    }

    /** Starts an artifact section (e.g. header/footer): {@code /Artifact BMC}. */
    PdfContentWriter beginArtifact() {
        return append("/Artifact BMC\n");
    }

    /** Encodes text as a UTF-16BE hex string {@code <FEFF…>}. */
    private static String altString(String alt) {
        byte[] bytes = alt.getBytes(StandardCharsets.UTF_16BE);
        StringBuilder builder = new StringBuilder("<FEFF");
        for (byte value : bytes) {
            builder.append(HEX[(value >> 4) & 0xF]).append(HEX[value & 0xF]);
        }
        return builder.append('>').toString();
    }

    /** Draws an underline or strikethrough line between two x positions. */
    PdfContentWriter rule(Color color, double x1, double x2, double y, double thickness, TextUnderlineStyle style) {
        return strokeLine(x1, y, x2, y, color, thickness, style);
    }

    /** Draws an arbitrary line with an optional dash pattern, in its own state block. */
    PdfContentWriter strokeLine(double x1, double y1, double x2, double y2, Color color, double width, TextUnderlineStyle style) {
        saveState();
        setStrokeColor(color);
        setLineWidth(width);
        if (style == TextUnderlineStyle.DOTTED) {
            setDash(List.of(width, width * 1.5));
        } else if (style == TextUnderlineStyle.DASHED) {
            setDash(List.of(width * 3, width * 2));
        }
        moveTo(x1, y1);
        lineTo(x2, y2);
        stroke();
        if (style == TextUnderlineStyle.DOUBLE) {
            moveTo(x1, y1 + width * 2.5);
            lineTo(x2, y2 + width * 2.5);
            stroke();
        }
        return restoreState();
    }

    PdfContentWriter fill() {
        return append("f\n");
    }

    /** Fills and strokes the current path. */
    PdfContentWriter fillAndStroke() {
        return append("B\n");
    }

    /** Ends the path without painting it. */
    PdfContentWriter endPath() {
        return append("n\n");
    }

    PdfContentWriter saveState() {
        return append("q\n");
    }

    PdfContentWriter restoreState() {
        return append("Q\n");
    }

    /** Places an image XObject with the {@code Do} operator. */
    PdfContentWriter drawImage(String resourceName, double width, double height, double x, double y) {
        requireName(resourceName);
        saveState();
        concatMatrix(width, 0, 0, height, x, y);
        append("/" + resourceName + " Do\n");
        restoreState();
        return this;
    }

    PdfContentWriter concatMatrix(double a, double b, double c, double d, double e, double f) {
        return append(number(a) + " " + number(b) + " " + number(c) + " " + number(d) + " " + number(e) + " " + number(f) + " cm\n");
    }

    /** Appends the bytes another content writer produced (a cached header or footer). */
    PdfContentWriter appendBytes(byte[] content) {
        buffer.writeBytes(Objects.requireNonNull(content, "content"));
        return this;
    }

    /** Appends ready-made operators (for example a converted SVG). */
    PdfContentWriter appendOperators(String content) {
        return append(Objects.requireNonNull(content, "content"));
    }

    /** Writes a text string (WinAnsi bytes) and the {@code Tj} operator. */
    PdfContentWriter showText(byte[] bytes) {
        buffer.write('(');
        for (byte b : bytes) {
            int value = b & 0xFF;
            if (value == '(' || value == ')' || value == '\\') {
                buffer.write('\\');
                buffer.write(value);
            } else if (value < 32 || value > 126) {
                buffer.write('\\');
                String octal = Integer.toOctalString(value);
                append("000".substring(octal.length()) + octal);
            } else {
                buffer.write(value);
            }
        }
        buffer.write(')');
        return append(" Tj\n");
    }

    byte[] toArray() {
        return buffer.toByteArray();
    }

    /** Writes a hex string (e.g. Identity-H glyphs) and the {@code Tj} operator. */
    PdfContentWriter showHexText(byte[] bytes) {
        buffer.write('<');
        for (byte value : bytes) {
            writeHexByte(value & 0xFF);
        }
        buffer.write('>');
        return append(" Tj\n");
    }

    /** Writes a shaped glyph sequence as a {@code TJ} array; the kerning follows each glyph (positive = pen to the left). */
    PdfContentWriter showShapedGlyphs(List<ShapedGlyph> glyphs) {
        Objects.requireNonNull(glyphs, "glyphs");
        buffer.write('[');
        for (ShapedGlyph glyph : glyphs) {
            buffer.write(' ');
            buffer.write('<');
            writeHexByte((glyph.glyphId() >> 8) & 0xFF);
            writeHexByte(glyph.glyphId() & 0xFF);
            buffer.write('>');
            if (glyph.kern() != 0) {
                append(" " + number(-glyph.kern()));
            }
        }
        buffer.write(' ');
        buffer.write(']');
        return append(" TJ\n");
    }

    private void writeHexByte(int value) {
        buffer.write(HEX[value >> 4]);
        buffer.write(HEX[value & 0xF]);
    }

    private PdfContentWriter append(String ascii) {
        for (int i = 0; i < ascii.length(); i++) {
            buffer.write((byte) ascii.charAt(i));
        }
        return this;
    }

    private static void requireName(String value) {
        Objects.requireNonNull(value, "name");
        if (value.isEmpty()) {
            throw new IllegalArgumentException("The value cannot be an empty string.");
        }
    }

    /**
     * Thousandths written by hand: formatting was a large part of writing a page. Near a midpoint the format's 15-digit
     * rounding may decide differently, so there, and for huge values or NaN, it gives null.
     */
    static String fastNumber(double value) {
        double scaled = value * 1000;
        if (!(Math.abs(scaled) < 1e9 && Math.abs(scaled - Math.floor(scaled) - 0.5) > 1e-4)) {
            return null;
        }
        long units = Math.round(scaled);
        if (units == 0) {
            return "0";
        }
        long magnitude = Math.abs(units);
        StringBuilder text = new StringBuilder(12);
        if (units < 0) {
            text.append('-');
        }
        text.append(magnitude / 1000);
        int fraction = (int) (magnitude % 1000);
        if (fraction != 0) {
            text.append('.').append((char) ('0' + fraction / 100));
            if (fraction % 100 != 0) {
                text.append((char) ('0' + fraction / 10 % 10));
                if (fraction % 10 != 0) {
                    text.append((char) ('0' + fraction % 10));
                }
            }
        }
        return text.toString();
    }

    /** {@code value.ToString("0.###")}, with "-0" written as "0". */
    static String number(double value) {
        String fast = fastNumber(value);
        if (fast != null) {
            return fast;
        }
        String text = NetFormat.fixed(value, 3);
        return text.equals("-0") || text.isEmpty() ? "0" : text;
    }
}
