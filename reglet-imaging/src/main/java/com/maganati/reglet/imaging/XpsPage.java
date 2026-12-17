package com.maganati.reglet.imaging;

import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.internal.Affine;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NetMath;
import com.maganati.reglet.internal.XmlText;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Collects the markup of one XPS fixed page while {@code PdfPagePainter} runs a PDF page in vector mode (ADR-0053
 * phase 8): paths, strokes, images and text as XPS elements, and what the painter could only draw as pixels as
 * images. Coordinates are the painter's device units, {@code deviceScale} of them a point; the page's root canvas
 * scales them to XPS's 1/96 inch.
 */
final class XpsPage {
    private final XpsResources resources;
    private final double deviceScale;

    XpsPage(XpsResources resources, double deviceScale) {
        this.resources = resources;
        this.deviceScale = deviceScale;
    }

    private final StringBuilder body = new StringBuilder();
    private final List<XpsClip> open = new ArrayList<>();

    /** The parts (images, fonts) the page draws, for its required-resource relationships. */
    final Set<String> parts = new HashSet<>();

    long length() {
        return body.length();
    }

    void fill(RasterPath path, Affine ctm, boolean evenOdd, Rgb color, double alpha, XpsClip clip) {
        enter(clip);
        body.append("<Path Data=\"").append(geometry(path, ctm, evenOdd)).append("\" Fill=\"").append(color(color, alpha)).append("\"/>");
    }

    void stroke(RasterPath path, Affine ctm, double width, int cap, int join, double miterLimit, double[] dashes, double phase,
        Rgb color, double alpha, XpsClip clip) {
        enter(clip);

        // Drawn in user space through the CTM, so that a stretched mapping widens the line as in the PDF. A width of 0 is the
        // thinnest line the device shows: a quarter of a point here.
        var minScale = minScale(ctm);
        if (minScale <= 0) {
            return;
        }

        var thickness = width <= 0 ? 0.25 * deviceScale / minScale : width;
        var joinName = switch (join) {
            case 1 -> "Round";
            case 2 -> "Bevel";
            default -> "Miter";
        };
        var capName = switch (cap) {
            case 1 -> "Round";
            case 2 -> "Square";
            default -> "Flat";
        };
        body.append("<Path Data=\"").append(geometry(path, Affine.IDENTITY, false))
            .append("\" RenderTransform=\"").append(matrix(ctm))
            .append("\" Stroke=\"").append(color(color, alpha))
            .append("\" StrokeThickness=\"").append(number(thickness))
            .append("\" StrokeStartLineCap=\"").append(capName).append("\" StrokeEndLineCap=\"").append(capName)
            .append("\" StrokeLineJoin=\"").append(joinName).append('"');
        if (join == 0) {
            // XPS measures the miter against half the line's width, PDF against all of it.
            body.append(" StrokeMiterLimit=\"").append(number(Math.max(miterLimit, 1) * 2)).append('"');
        }

        if (dashes.length > 0) {
            // XPS counts dashes in line widths.
            body.append(" StrokeDashArray=\"").append(Arrays.stream(dashes).mapToObj(dash -> number(dash / thickness)).collect(Collectors.joining(" ")))
                .append("\" StrokeDashOffset=\"").append(number(phase / thickness))
                .append("\" StrokeDashCap=\"").append(capName).append('"');
        }

        body.append("/>");
    }

    /** An image on the unit square of {@code ctm}, its first row at the top (PDF's image space). */
    void image(int width, int height, byte[] rgb, byte[] alpha, Rgb color, Affine ctm, double opacity, XpsClip clip) {
        var part = resources.image(width, height, rgb, alpha, color);
        enter(clip);
        parts.add(part);
        var placement = ctm.after(new Affine(1, 0, 0, -1, 0, 1));
        body.append("<Path Data=\"M 0,0 L 1,0 1,1 0,1 Z\" RenderTransform=\"").append(matrix(placement)).append('"');
        if (opacity < 1) {
            body.append(" Opacity=\"").append(number(opacity)).append('"');
        }

        body.append("><Path.Fill><ImageBrush ImageSource=\"").append(part)
            .append("\" Viewbox=\"0,0,").append(width).append(',').append(height)
            .append("\" ViewboxUnits=\"Absolute\" Viewport=\"0,0,1,1\" ViewportUnits=\"Absolute\" TileMode=\"None\"/></Path.Fill></Path>");
    }

    /** What the painter drew as pixels, at its device position (already clipped). */
    void pixels(int left, int top, int width, int height, byte[] rgba) {
        var part = resources.image(width, height, rgba);
        enter(null);
        parts.add(part);
        body.append("<Path Data=\"M ").append(left).append(',').append(top).append(" L ").append(left + width).append(',').append(top)
            .append(' ').append(left + width).append(',').append(top + height).append(' ').append(left).append(',').append(top + height)
            .append(" Z\"><Path.Fill><ImageBrush ImageSource=\"").append(part)
            .append("\" Viewbox=\"0,0,").append(width).append(',').append(height)
            .append("\" ViewboxUnits=\"Absolute\" Viewport=\"").append(left).append(',').append(top).append(',').append(width).append(',').append(height)
            .append("\" ViewportUnits=\"Absolute\" TileMode=\"None\"/></Path.Fill></Path>");
    }

    /**
     * A run of glyphs of an embedded or stand-in TrueType font ({@code xpsFont}), placed one by one: {@code glyphs}
     * holds each glyph's index, its origin along the baseline in text space, how much it is stretched across (a
     * stand-in to the PDF's widths, as the rasterizer draws it) and the text it shows; {@code ctm} maps text space
     * (the font size included, y up) to device units. Glyphs stretched alike share one element.
     */
    void glyphs(XpsFont xpsFont, Affine ctm, List<XpsGlyph> glyphs, Rgb color, double alpha, XpsClip clip) {
        if (glyphs.size() == 0) {
            return;
        }

        var font = resources.font(xpsFont, glyphs.stream().map(XpsGlyph::glyph).toList());
        enter(clip);
        parts.add(font);
        for (var first = 0; first < glyphs.size();) {
            var stretch = glyphs.get(first).stretch();
            var last = first;
            while (last + 1 < glyphs.size() && Math.abs(glyphs.get(last + 1).stretch() - stretch) < 0.005) {
                last++;
            }

            element(xpsFont, font, ctm, glyphs, first, last, color, alpha);
            first = last + 1;
        }
    }

    private void element(XpsFont xpsFont, String font, Affine ctm, List<XpsGlyph> glyphs, int first, int last,
        Rgb color, double alpha) {
        // XPS's glyph space runs down; an em of 100 keeps the advances (in hundredths of an em) whole enough.
        var start = glyphs.get(first).x();
        var stretch = glyphs.get(first).stretch();
        var placement = ctm.after(new Affine(0.01 * stretch, 0, 0, -0.01, start, 0));
        body.append("<Glyphs RenderTransform=\"").append(matrix(placement))
            .append("\" OriginX=\"0\" OriginY=\"0\" FontRenderingEmSize=\"100\" FontUri=\"").append(font)
            .append("\" Fill=\"").append(color(color, alpha))
            .append(xpsFont.italic() ? "\" StyleSimulations=\"ItalicSimulation" : "").append("\" Indices=\"");

        // One cluster per glyph: "(characters:1)index,advance".
        var text = new StringBuilder();
        for (var index = first; index <= last; index++) {
            var glyph = glyphs.get(index);
            var shown = glyph.text();
            if (index > first) {
                body.append(';');
            }

            var characters = shown.length() == 0 ? 1 : shown.length();
            if (characters != 1) {
                body.append('(').append(characters).append(":1)");
            }

            // The last glyph moves nothing after it: it keeps the font's own advance (MuPDF reports an advance there as an error).
            body.append(glyph.glyph());
            if (index < last) {
                body.append(',').append(number((glyphs.get(index + 1).x() - glyph.x()) / stretch * 100));
            }

            text.append(shown.length() == 0 ? "\uFFFD" : shown);
        }

        // A string starting with "{" would be read as an escape.
        body.append("\" UnicodeString=\"").append(text.length() > 0 && text.charAt(0) == '{' ? "{}" : "").append(escape(text.toString())).append("\"/>");
    }

    /** A transparent area that leads to {@code address} when clicked. */
    void link(double left, double top, double width, double height, String address) {
        enter(null);
        body.append("<Path Data=\"").append(rectangle(left, top, width, height)).append("\" Fill=\"#00FFFFFF\" FixedPage.NavigateUri=\"")
            .append(escape(address)).append("\"/>");
    }

    /** A named element at the page's left edge at height {@code y}, which links lead to. */
    void target(String name, double y) {
        enter(null);
        body.append("<Path Name=\"").append(name).append("\" Data=\"").append(rectangle(0, y, 1, 1)).append("\" Fill=\"#00FFFFFF\"/>");
    }

    private static String rectangle(double left, double top, double width, double height) {
        return "M " + number(left) + "," + number(top) + " L " + number(left + width) + "," + number(top) + " " + number(left + width) + "," + number(top + height) + " " + number(left) + "," + number(top + height) + " Z";
    }

    /** The page's markup: its size in XPS units, its content in device units scaled down. */
    String markup(double width, double height, String language) {
        enter(null);
        var scale = 96 / 72.0 / deviceScale;
        return new StringBuilder()
            .append("<FixedPage xmlns=\"http://schemas.microsoft.com/xps/2005/06\" xml:lang=\"").append(language).append("\" Width=\"").append(number(width))
            .append("\" Height=\"").append(number(height)).append("\"><Canvas RenderTransform=\"").append(number(scale)).append(",0,0,")
            .append(number(scale)).append(",0,0\">").append(body).append("</Canvas></FixedPage>").toString();
    }

    /** Closes the clip canvases {@code clip} does not share and opens its own. */
    private void enter(XpsClip clip) {
        var chain = new ArrayList<XpsClip>();
        for (var node = clip; node != null; node = node.parent()) {
            chain.add(node);
        }

        Collections.reverse(chain);
        var shared = 0;
        while (shared < open.size() && shared < chain.size() && open.get(shared) == chain.get(shared)) {
            shared++;
        }

        for (var index = open.size() - 1; index >= shared; index--) {
            body.append("</Canvas>");
            open.remove(index);
        }

        for (var index = shared; index < chain.size(); index++) {
            body.append("<Canvas Clip=\"").append(chain.get(index).data()).append("\">");
            open.add(chain.get(index));
        }
    }

    /** A path in XPS's abbreviated geometry, through {@code map}; F 0 is even-odd, F 1 non-zero. */
    static String geometry(RasterPath path, Affine map, boolean evenOdd) {
        var data = new StringBuilder(evenOdd ? "F 0" : "F 1");
        for (var figure : path.figures()) {
            data.append(" M ");
            point(data, map, figure.start);
            for (var segment : figure.segments) {
                data.append(segment.curve() ? " C " : " L ");
                if (segment.curve()) {
                    point(data, map, segment.c1());
                    data.append(' ');
                    point(data, map, segment.c2());
                    data.append(' ');
                }

                point(data, map, segment.to());
            }

            if (figure.closed) {
                data.append(" Z");
            }
        }

        // A path of no figures still needs one, to clip everything away or draw nothing.
        return path.isEmpty() ? data.append(" M 0,0 Z").toString() : data.toString();
    }

    private static void point(StringBuilder data, Affine map, Point point) {
        data.append(number(map.x(point.x(), point.y()))).append(',').append(number(map.y(point.x(), point.y())));
    }

    /** How much the mapping shrinks along the axis it shrinks most. */
    private static double minScale(Affine m) {
        var sum = (m.a() * m.a() + m.b() * m.b() + m.c() * m.c() + m.d() * m.d()) / 2;
        var max = Math.sqrt(sum + Math.sqrt(Math.pow((m.a() * m.a() + m.b() * m.b() - m.c() * m.c() - m.d() * m.d()) / 2, 2) + Math.pow(m.a() * m.c() + m.b() * m.d(), 2)));
        return max > 0 ? Math.abs(m.determinant()) / max : 0;
    }

    private static String matrix(Affine m) {
        return number(m.a()) + "," + number(m.b()) + "," + number(m.c()) + "," + number(m.d()) + "," + number(m.e()) + "," + number(m.f());
    }

    private static String color(Rgb color, double alpha) {
        return String.format("#%02X%02X%02X%02X", channel(alpha), channel(color.r()), channel(color.g()), channel(color.b()));
    }

    private static int channel(double value) {
        return (int) NetMath.round(Math.clamp(Double.isFinite(value) ? value : 0, 0.0, 1.0) * 255);
    }

    static String number(double value) {
        var rounded = NetMath.round(Double.isFinite(value) ? value : 0, 4);
        return NetFormat.fixed(rounded == 0 ? 0 : rounded, 4);
    }

    static String escape(String text) {
        return XmlText.clean(text, InvalidXmlCharacterBehavior.REPLACE).replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
            .replace("\t", "&#9;").replace("\n", "&#10;").replace("\r", "&#13;");
    }
}
