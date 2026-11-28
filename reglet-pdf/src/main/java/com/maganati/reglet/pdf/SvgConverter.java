package com.maganati.reglet.pdf;

import com.maganati.reglet.Color;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NetText;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XNode;
import com.maganati.reglet.internal.xml.XText;
import com.maganati.reglet.internal.xml.XmlException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Converts SVG into PDF content operators (OF-B07): shapes, paths, transforms, styles and style sheets, gradients,
 * patterns, clipping, masks, markers, nested viewports, symbols, embedded raster images and simple texts. What it cannot
 * draw is reported. The content space is the SVG user space (y down); the caller maps it onto the page.
 */
final class SvgConverter {
    private static final double PIXELS_PER_INCH = 96.0;
    private static final String XLINK = "http://www.w3.org/1999/xlink";
    private static final double ELLIPSE_KAPPA = 0.5522847498307936;
    private static final XName XML_SPACE = XNamespace.XML.name("space");

    /** Draws a text at the origin: (text, family, bold, italic, size, color) → content and width, or null. */
    @FunctionalInterface
    interface TextRenderer {
        PdfPageRenderer.SvgText render(String text, String family, boolean bold, boolean italic, double size, Color color);
    }

    private SvgConverter() {}

    private static XName name(String localName) {
        return XName.of(localName);
    }

    private static String attr(XElement element, String localName) {
        XAttribute attribute = element.attribute(name(localName));
        return attribute != null ? attribute.value() : null;
    }

    private static String href(XElement element) {
        String value = attr(element, "href");
        if (value == null) {
            XAttribute xlink = element.attribute(XName.of(XLINK, "href"));
            value = xlink != null ? xlink.value() : null;
        }
        return value;
    }

    private static String orDefault(String value, String fallback) {
        return value != null ? value : fallback;
    }

    static SvgDrawing tryConvert(byte[] data, Function<String, String> alphaState, List<String> warnings, TextRenderer renderText,
            Function<SvgGradient, String> registerGradient, Function<SvgPattern, String> registerPattern,
            BiFunction<byte[], ImageMediaType, PdfImageHandle> registerImage, PdfPageRenderer.ContentRegistrar registerForm,
            PdfPageRenderer.ContentRegistrar registerMask, PdfPageRenderer.ContentRegistrar registerAlphaMask) {
        Objects.requireNonNull(alphaState, "alphaState");
        List<String> reports = warnings;
        XDocument document;
        try {
            document = ReaderGuard.loadXml(data);
        } catch (XmlException exception) {
            reports.add("SVG: the file is not valid XML (" + exception.getMessage() + ").");
            return null;
        }
        XElement root = document.root();
        if (root == null || !isElement(root, "svg")) {
            reports.add("SVG: the root element is not <svg>.");
            return null;
        }
        Viewport viewport = readViewport(root, reports);
        if (viewport == null) {
            return null;
        }
        StringBuilder content = new StringBuilder();
        boolean[] usesPatterns = {false};
        Function<SvgPattern, String> trackedPattern = registerPattern == null ? null : pattern -> {
            usesPatterns[0] = true;
            return registerPattern.apply(pattern);
        };
        SvgCallbacks callbacks = new SvgCallbacks(renderText, registerGradient, trackedPattern, registerImage, registerForm, registerMask, registerAlphaMask,
                viewport.minX(), viewport.minY(), viewport.minX() + viewport.userWidth(), viewport.minY() + viewport.userHeight());
        ViewBoxTransform view = viewBoxTransform(root, viewport, reports);
        boolean transformed = view.scaleX() != 1 || view.scaleY() != 1 || view.x() != 0 || view.y() != 0 || view.clip();
        if (transformed) {
            content.append("q\n");
            if (view.clip()) {
                content.append("0 0 ").append(number(viewport.userWidth())).append(' ').append(number(viewport.userHeight())).append(" re W n\n");
            }
            content.append(number(view.scaleX())).append(" 0 0 ").append(number(view.scaleY())).append(' ').append(number(view.x())).append(' ').append(number(view.y()))
                    .append(" cm\n");
        }
        Map<String, XElement> clips = byId(root, element -> isElement(element, "clipPath"));
        Map<String, XElement> gradients = byId(root, element -> isElement(element, "linearGradient") || isElement(element, "radialGradient"));
        Map<String, XElement> patterns = byId(root, element -> isElement(element, "pattern"));
        // Every referenced element counts, not only the paint servers: <use> points at any id.
        Map<String, XElement> ids = byId(root, element -> true);
        List<StyleRule> rules = readStyleSheets(root, reports);
        SvgStyle rootStyle = SvgStyle.DEFAULT.copy();
        rootStyle.ctm = new Matrix(view.scaleX(), 0, 0, view.scaleY(), view.x(), view.y());
        renderElement(root, rootStyle, content, reports, alphaState, clips, gradients, patterns, ids, rules, callbacks, 0, null);
        if (transformed) {
            content.append("Q\n");
        }
        return new SvgDrawing(viewport.displayWidth(), viewport.displayHeight(), viewport.userWidth(), viewport.userHeight(), content.toString(), usesPatterns[0]);
    }

    /** The first element per id among the descendants that pass the filter. */
    private static Map<String, XElement> byId(XElement root, java.util.function.Predicate<XElement> filter) {
        Map<String, XElement> result = new HashMap<>();
        for (XElement element : root.descendants()) {
            String id = attr(element, "id");
            if (id != null && filter.test(element)) {
                result.putIfAbsent(id, element);
            }
        }
        return result;
    }

    // MARK: - Viewport

    private record Viewport(double minX, double minY, double userWidth, double userHeight, double displayWidth, double displayHeight, boolean hasViewBox) {}

    private static Viewport readViewport(XElement root, List<String> reports) {
        List<Double> viewBox = parseNumbers(attr(root, "viewBox"));
        String widthAttribute = attr(root, "width");
        String heightAttribute = attr(root, "height");
        double userWidth = 0;
        double userHeight = 0;
        boolean hasViewBox = viewBox != null && viewBox.size() >= 4 && viewBox.get(2) > 0 && viewBox.get(3) > 0;
        if (hasViewBox) {
            userWidth = viewBox.get(2);
            userHeight = viewBox.get(3);
        }
        double displayWidth = widthAttribute == null ? 0 : parseLength(widthAttribute, reports, "width", null);
        double displayHeight = heightAttribute == null ? 0 : parseLength(heightAttribute, reports, "height", null);
        if (userWidth <= 0 || userHeight <= 0) {
            // Without a view box the user units are the CSS pixels of the size attributes.
            userWidth = widthAttribute == null ? 0 : parseLength(widthAttribute, reports, "width", LengthUnit.PIXEL);
            userHeight = heightAttribute == null ? 0 : parseLength(heightAttribute, reports, "height", LengthUnit.PIXEL);
            if (userWidth <= 0 || userHeight <= 0) {
                reports.add("SVG: the image has neither a view box nor a size.");
                return null;
            }
        }
        if (displayWidth <= 0 && displayHeight <= 0) {
            displayWidth = userWidth * 72.0 / PIXELS_PER_INCH;
            displayHeight = userHeight * 72.0 / PIXELS_PER_INCH;
        } else if (displayWidth <= 0) {
            displayWidth = displayHeight * userWidth / userHeight;
        } else if (displayHeight <= 0) {
            displayHeight = displayWidth * userHeight / userWidth;
        }
        return new Viewport(hasViewBox ? viewBox.get(0) : 0, hasViewBox ? viewBox.get(1) : 0, userWidth, userHeight, displayWidth, displayHeight, hasViewBox);
    }

    private record AspectRatio(String align, String mode) {}

    private static boolean isMinMidMax(String part) {
        return part.equals("Min") || part.equals("Mid") || part.equals("Max");
    }

    private static AspectRatio parsePreserveAspectRatio(XElement element, List<String> reports) {
        List<String> parts = NetText.splitWhitespace(orDefault(attr(element, "preserveAspectRatio"), "xMidYMid meet"));
        String align = !parts.isEmpty() ? parts.get(0) : "xMidYMid";
        String mode = parts.size() > 1 ? parts.get(1) : "meet";
        if (parts.size() > 2 || (!mode.equals("meet") && !mode.equals("slice")) || (!align.equals("none") && (align.length() != 8 || !align.startsWith("x")
                || align.charAt(4) != 'Y' || !isMinMidMax(align.substring(1, 4)) || !isMinMidMax(align.substring(5, 8))))) {
            reports.add("SVG: the preserveAspectRatio value is invalid; xMidYMid meet is used.");
            align = "xMidYMid";
            mode = "meet";
        }
        return new AspectRatio(align, mode);
    }

    private record ViewBoxTransform(double scaleX, double scaleY, double x, double y, boolean clip) {}

    private static double alignment(String value) {
        return switch (value) {
            case "Min" -> 0;
            case "Mid" -> 0.5;
            default -> 1;
        };
    }

    private static ViewBoxTransform viewBoxTransform(XElement root, Viewport viewport, List<String> reports) {
        if (!viewport.hasViewBox()) {
            return new ViewBoxTransform(1, 1, 0, 0, false);
        }
        AspectRatio ratio = parsePreserveAspectRatio(root, reports);
        if (ratio.align().equals("none")) {
            return new ViewBoxTransform(1, 1, -viewport.minX(), -viewport.minY(), false);
        }
        double xScale = viewport.displayWidth() / viewport.userWidth();
        double yScale = viewport.displayHeight() / viewport.userHeight();
        double uniform = ratio.mode().equals("slice") ? Math.max(xScale, yScale) : Math.min(xScale, yScale);
        double scaleX = uniform / xScale;
        double scaleY = uniform / yScale;
        double x = ((1 - scaleX) * viewport.userWidth() * alignment(ratio.align().substring(1, 4))) - (viewport.minX() * scaleX);
        double y = ((1 - scaleY) * viewport.userHeight() * alignment(ratio.align().substring(5, 8))) - (viewport.minY() * scaleY);
        return new ViewBoxTransform(scaleX, scaleY, x, y, ratio.mode().equals("slice"));
    }

    // MARK: - Stroke paint, markers

    private static void renderStrokePaint(XElement element, SvgStyle style, Matrix transform, StringBuilder content, List<String> reports,
            Function<String, String> alphaState, Map<String, XElement> clips, Map<String, XElement> gradients, Map<String, XElement> patterns,
            Map<String, XElement> ids, List<StyleRule> rules, SvgCallbacks callbacks, int depth, String paint, PdfPageRenderer.ContentRegistrar registerMask) {
        // The shape as a silhouette: solid stroke, no fill and no paint server, so it does not recurse.
        SvgStyle silhouette = style.copy();
        silhouette.strokePaint = null;
        silhouette.fill = null;
        silhouette.fillGradient = null;
        silhouette.groupOpacity = 1;
        silhouette.ownOpacity = null;
        silhouette.mask = null;
        silhouette.stroke = Color.BLACK;
        silhouette.strokeAlpha = 1;
        // The element's own transform is applied by renderElement; adding it here would apply it twice.
        StringBuilder mask = new StringBuilder();
        renderElement(element, silhouette, mask, new ArrayList<>(), ignored -> "UNSUPPORTED-SILHOUETTE", ids, gradients, patterns, ids, rules,
                new SvgCallbacks(null, null, null, null, null, null, null).withBudget(callbacks.budget), depth + 1, silhouette);
        String state = registerMask.register(mask.toString(), callbacks.boxMinX, callbacks.boxMinY, callbacks.boxMaxX, callbacks.boxMaxY);
        // The paint server as a fill over the same shape, limited to the stroke by the mask.
        SvgStyle paintStyle = style.copy();
        paintStyle.stroke = null;
        paintStyle.strokePaint = null;
        paintStyle.mask = null;
        paintStyle.ownOpacity = null;
        paintStyle.groupOpacity = 1;
        paintStyle.fill = null;
        paintStyle.fillGradient = paint;
        content.append("q\n/").append(state).append(" gs\n");
        renderElement(element, paintStyle, content, reports, alphaState, clips, gradients, patterns, ids, rules,
                new SvgCallbacks(null, callbacks.registerGradient, callbacks.registerPattern, null, null, null, null).withBudget(callbacks.budget), depth + 1, paintStyle);
        content.append("Q\n");
    }

    private record SvgVertex(double x, double y, double inX, double inY, double outX, double outY, boolean subpathStart, boolean subpathEnd) {
        SvgVertex(double x, double y, double inX, double inY, double outX, double outY) {
            this(x, y, inX, inY, outX, outY, false, false);
        }
    }

    private static String markerReference(XElement element, String attributeName) {
        String value = attr(element, attributeName);
        if (value == null) {
            value = attr(element, "marker");
        }
        return value == null || value.isEmpty() || value.equals("none") ? null : value;
    }

    private static void renderMarkers(XElement element, SvgStyle style, Matrix transform, StringBuilder content, List<String> reports, Map<String, XElement> ids,
            List<StyleRule> rules, List<SvgVertex> vertices, SvgCallbacks callbacks, int depth) {
        String start = markerReference(element, "marker-start");
        String mid = markerReference(element, "marker-mid");
        String end = markerReference(element, "marker-end");
        if (vertices.isEmpty() || (start == null && mid == null && end == null)) {
            return;
        }
        for (SvgVertex vertex : vertices) {
            if (start != null && vertex.subpathStart()) {
                // auto-start-reverse turns the start marker against the path direction.
                drawMarker(start, vertex, vertex.outX(), vertex.outY(), true, style, transform, content, reports, ids, rules, callbacks, depth);
            }
            if (end != null && vertex.subpathEnd()) {
                drawMarker(end, vertex, vertex.inX(), vertex.inY(), true, style, transform, content, reports, ids, rules, callbacks, depth);
            }
            if (mid != null && !vertex.subpathStart() && !vertex.subpathEnd()) {
                double lengthIn = Math.sqrt((vertex.inX() * vertex.inX()) + (vertex.inY() * vertex.inY()));
                double lengthOut = Math.sqrt((vertex.outX() * vertex.outX()) + (vertex.outY() * vertex.outY()));
                double directionX = (lengthIn > 0 ? vertex.inX() / lengthIn : 0) + (lengthOut > 0 ? vertex.outX() / lengthOut : 0);
                double directionY = (lengthIn > 0 ? vertex.inY() / lengthIn : 0) + (lengthOut > 0 ? vertex.outY() / lengthOut : 0);
                if (Math.abs(directionX) + Math.abs(directionY) < 1e-9) {
                    directionX = vertex.outX();
                    directionY = vertex.outY();
                }
                drawMarker(mid, vertex, directionX, directionY, false, style, transform, content, reports, ids, rules, callbacks, depth);
            }
        }
    }

    private static void drawMarker(String reference, SvgVertex vertex, double directionX, double directionY, boolean reverse, SvgStyle style, Matrix transform,
            StringBuilder content, List<String> reports, Map<String, XElement> ids, List<StyleRule> rules, SvgCallbacks callbacks, int depth) {
        String id = reference(reference);
        XElement marker = id != null ? ids.get(id) : null;
        if (marker == null || !marker.name().localName().equals("marker")) {
            reports.add("SVG: the marker '" + reference + "' is not found.");
            return;
        }
        if (attr(marker, "viewBox") != null) {
            reports.add("SVG: a marker with a view box is not drawn.");
            return;
        }
        double width = orDefault(parseNumber(attr(marker, "markerWidth")), 3.0);
        double height = orDefault(parseNumber(attr(marker, "markerHeight")), 3.0);
        double refX = orDefault(parseNumber(attr(marker, "refX")), 0.0);
        double refY = orDefault(parseNumber(attr(marker, "refY")), 0.0);
        String units = orDefault(attr(marker, "markerUnits"), "strokeWidth");
        double scale = units.equals("userSpaceOnUse") ? 1 : Math.max(0.1, style.strokeWidth);
        String orient = orDefault(attr(marker, "orient"), "0");
        double angle = orient.equals("auto") ? Math.atan2(directionY, directionX) * 180.0 / Math.PI
                : orient.equals("auto-start-reverse") && reverse ? (Math.atan2(directionY, directionX) * 180.0 / Math.PI) + 180 : orDefault(parseNumber(orient), 0.0);
        if (Math.sqrt((directionX * directionX) + (directionY * directionY)) < 1e-9 && orient.startsWith("auto")) {
            angle = 0;
        }
        double radians = -angle * Math.PI / 180.0;
        content.append("q\n");
        appendMatrix(content, transform);
        content.append(number(Math.cos(radians) * scale)).append(' ').append(number(Math.sin(radians) * scale)).append(' ').append(number(-Math.sin(radians) * scale))
                .append(' ').append(number(Math.cos(radians) * scale)).append(' ').append(number(vertex.x())).append(' ').append(number(vertex.y())).append(" cm\n");
        content.append("1 0 0 1 ").append(number(-refX)).append(' ').append(number(-refY)).append(" cm\n");
        content.append("0 0 ").append(number(width)).append(' ').append(number(height)).append(" re W n\n");
        SvgStyle markerStyle = readStyle(marker, SvgStyle.DEFAULT, reports, rules);
        for (XElement child : marker.elements()) {
            renderElement(child, markerStyle, content, reports, ignored -> "UNSUPPORTED-MARKER", new HashMap<>(), new HashMap<>(), new HashMap<>(), ids, rules, callbacks,
                    depth + 1, null);
        }
        content.append("Q\n");
    }

    private static double orDefault(Double value, double fallback) {
        return value != null ? value : fallback;
    }

    /** A piece of text with its own style and position (C# record {@code SvgTextSegment}). */
    private static final class TextSegment implements Cloneable {
        String text;
        SvgStyle style;
        Double x;
        Double y;
        double dx;
        double dy;
        double rotate;
        Double textLength;

        TextSegment(String text, SvgStyle style, Double x, Double y, double dx, double dy, double rotate, Double textLength) {
            this.text = text;
            this.style = style;
            this.x = x;
            this.y = y;
            this.dx = dx;
            this.dy = dy;
            this.rotate = rotate;
            this.textLength = textLength;
        }

        TextSegment copy() {
            try {
                return (TextSegment) clone();
            } catch (CloneNotSupportedException exception) {
                throw new AssertionError(exception);
            }
        }
    }

    private static XElement resolvePaintServer(XElement source, Map<String, XElement> pool, String kind, List<String> reports) {
        List<XElement> chain = new ArrayList<>();
        Set<XElement> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        XElement current = source;
        while (true) {
            if (!visited.add(current)) {
                reports.add("SVG: the " + kind + " reference chain is cyclic and is not supported.");
                return null;
            }
            chain.add(current);
            String reference = href(current);
            if (reference == null) {
                break;
            }
            String id = !reference.isEmpty() && reference.charAt(0) == '#' ? reference.substring(1) : reference;
            XElement next = pool.get(id);
            if (next == null) {
                reports.add("SVG: the referenced " + kind + " '" + reference + "' is not found.");
                return null;
            }
            current = next;
        }
        if (chain.size() == 1) {
            return source;
        }
        XElement merged = new XElement(chain.get(chain.size() - 1));
        for (XElement element : chain) {
            for (XAttribute attribute : element.attributes()) {
                merged.setAttributeValue(attribute.name(), attribute.value());
            }
        }
        // The stops or children of the first definition in the chain win.
        for (XElement element : chain) {
            if (element.elements().isEmpty()) {
                continue;
            }
            for (XElement child : merged.elements()) {
                child.remove();
            }
            merged.add(element.elements().toArray());
            break;
        }
        return merged;
    }

    private static String reference(String value) {
        int start = value.indexOf('#');
        int end = value.indexOf(')', start < 0 ? 0 : start);
        return start < 0 || end < start ? null : value.substring(start + 1, end);
    }

    private static List<Double> rotations(XElement element, List<String> reports) {
        String value = attr(element, "rotate");
        if (value == null) {
            return null;
        }
        List<String> parts = NetText.splitWhitespace(value);
        if (parts.isEmpty()) {
            reports.add("SVG: an empty rotation list is ignored.");
            return null;
        }
        List<Double> result = new ArrayList<>(parts.size());
        for (String part : parts) {
            Double rotation = NetFormat.tryParseDouble(part);
            if (rotation == null) {
                reports.add("SVG: the rotation '" + part + "' is not a number; the text is not rotated.");
                return null;
            }
            result.add(rotation);
        }
        return result;
    }

    private static double rotation(XElement element, List<String> reports) {
        List<Double> list = rotations(element, reports);
        if (list == null) {
            return 0;
        }
        if (list.size() > 1) {
            reports.add("SVG: a rotation per glyph on a tspan is not supported; the text is not rotated.");
            return 0;
        }
        return list.get(0);
    }

    /** The callbacks of a conversion and the shared element budget. */
    private static final class SvgCallbacks {
        final TextRenderer renderText;
        final Function<SvgGradient, String> registerGradient;
        final Function<SvgPattern, String> registerPattern;
        final BiFunction<byte[], ImageMediaType, PdfImageHandle> registerImage;
        final PdfPageRenderer.ContentRegistrar registerForm;
        final PdfPageRenderer.ContentRegistrar registerMask;
        final PdfPageRenderer.ContentRegistrar registerAlphaMask;
        final double boxMinX;
        final double boxMinY;
        final double boxMaxX;
        final double boxMaxY;
        SvgBudget budget = new SvgBudget();

        SvgCallbacks(TextRenderer renderText, Function<SvgGradient, String> registerGradient, Function<SvgPattern, String> registerPattern,
                BiFunction<byte[], ImageMediaType, PdfImageHandle> registerImage, PdfPageRenderer.ContentRegistrar registerForm,
                PdfPageRenderer.ContentRegistrar registerMask, PdfPageRenderer.ContentRegistrar registerAlphaMask) {
            this(renderText, registerGradient, registerPattern, registerImage, registerForm, registerMask, registerAlphaMask, 0, 0, 0, 0);
        }

        SvgCallbacks(TextRenderer renderText, Function<SvgGradient, String> registerGradient, Function<SvgPattern, String> registerPattern,
                BiFunction<byte[], ImageMediaType, PdfImageHandle> registerImage, PdfPageRenderer.ContentRegistrar registerForm,
                PdfPageRenderer.ContentRegistrar registerMask, PdfPageRenderer.ContentRegistrar registerAlphaMask, double boxMinX, double boxMinY, double boxMaxX,
                double boxMaxY) {
            this.renderText = renderText;
            this.registerGradient = registerGradient;
            this.registerPattern = registerPattern;
            this.registerImage = registerImage;
            this.registerForm = registerForm;
            this.registerMask = registerMask;
            this.registerAlphaMask = registerAlphaMask;
            this.boxMinX = boxMinX;
            this.boxMinY = boxMinY;
            this.boxMaxX = boxMaxX;
            this.boxMaxY = boxMaxY;
        }

        SvgCallbacks withBudget(SvgBudget value) {
            budget = value;
            return this;
        }
    }

    /** The number of elements drawn, repeated references included. */
    private static final class SvgBudget {
        static final int MAX_ELEMENTS = 250_000;
        int drawn;
        boolean reported;
    }

    // MARK: - Style sheets

    private record StyleRule(int specificity, int order, String tag, String id, String className, String name, String value) {}

    private record RuleGroup(String selectors, String body) {}

    private record Declaration(String name, String value) {}

    private static List<StyleRule> readStyleSheets(XElement root, List<String> reports) {
        List<StyleRule> rules = new ArrayList<>();
        for (XElement sheet : root.descendants()) {
            if (!isElement(sheet, "style")) {
                continue;
            }
            String type = attr(sheet, "type");
            if (type != null && !type.isEmpty() && !type.equals("text/css")) {
                reports.add("SVG: the style sheet type '" + type + "' is not applied.");
                continue;
            }
            for (RuleGroup group : readStyleRules(removeStyleComments(sheet.value()), reports)) {
                List<Declaration> declarations = readStyleDeclarations(group.body());
                if (declarations.isEmpty()) {
                    continue;
                }
                for (String selector : group.selectors().split(",", -1)) {
                    String text = NetText.trim(selector);
                    Selector parsed = tryReadSelector(text);
                    if (parsed == null) {
                        reports.add("SVG: the style selector '" + text + "' is not applied.");
                        continue;
                    }
                    for (Declaration declaration : declarations) {
                        rules.add(new StyleRule(parsed.specificity(), rules.size(), parsed.tag(), parsed.id(), parsed.className(), declaration.name(), declaration.value()));
                    }
                }
            }
        }
        rules.sort((left, right) -> left.specificity() != right.specificity() ? Integer.compare(left.specificity(), right.specificity())
                : Integer.compare(left.order(), right.order()));
        return rules;
    }

    private static List<RuleGroup> readStyleRules(String text, List<String> reports) {
        List<RuleGroup> groups = new ArrayList<>();
        int position = 0;
        while (position < text.length()) {
            int open = text.indexOf('{', position);
            if (open < 0) {
                break;
            }
            String selectors = NetText.trim(text.substring(position, open));
            int depth = 1;
            int end = open + 1;
            while (end < text.length() && depth > 0) {
                char c = text.charAt(end);
                depth += c == '{' ? 1 : c == '}' ? -1 : 0;
                end++;
            }
            int bodyEnd = depth == 0 ? end - 1 : text.length();
            if (selectors.startsWith("@")) {
                // Conditional groups such as @media need their own evaluation.
                reports.add("SVG: the style sheet group '" + selectors + "' is not applied.");
            } else {
                groups.add(new RuleGroup(selectors, text.substring(open + 1, bodyEnd)));
            }
            position = end;
        }
        return groups;
    }

    private static List<String> splitNonEmpty(String text, char separator) {
        List<String> parts = new ArrayList<>();
        for (String part : text.split(java.util.regex.Pattern.quote(String.valueOf(separator)), -1)) {
            if (!part.isEmpty()) {
                parts.add(part);
            }
        }
        return parts;
    }

    private static List<Declaration> readStyleDeclarations(String body) {
        List<Declaration> declarations = new ArrayList<>();
        for (String part : splitNonEmpty(body, ';')) {
            int separator = part.indexOf(':');
            if (separator <= 0) {
                continue;
            }
            String declarationName = NetText.trim(part.substring(0, separator));
            String value = NetText.trim(part.substring(separator + 1));
            int important = value.indexOf('!');
            if (important >= 0) {
                value = NetText.trim(value.substring(0, important));
            }
            if (!declarationName.isEmpty() && !value.isEmpty()) {
                declarations.add(new Declaration(declarationName, value));
            }
        }
        return declarations;
    }

    private record Selector(String tag, String id, String className, int specificity) {}

    private static Selector tryReadSelector(String selector) {
        String tag = null;
        String id = null;
        String className = null;
        int specificity = 0;
        int position = 0;
        while (position < selector.length() && Character.isLetter(selector.charAt(position))) {
            position++;
        }
        if (position > 0) {
            tag = selector.substring(0, position);
            specificity = 1;
        }
        while (position < selector.length()) {
            int end = position + 1;
            while (end < selector.length() && (Character.isLetterOrDigit(selector.charAt(end)) || selector.charAt(end) == '-' || selector.charAt(end) == '_')) {
                end++;
            }
            char marker = selector.charAt(position);
            String part = selector.substring(position + 1, end);
            if (part.isEmpty() || (marker == '#' && id != null) || (marker == '.' && className != null)) {
                return null;
            }
            switch (marker) {
                case '#' -> {
                    id = part;
                    specificity += 100;
                }
                case '.' -> {
                    className = part;
                    specificity += 10;
                }
                default -> {
                    return null;
                }
            }
            position = end;
        }
        return tag != null || id != null || className != null ? new Selector(tag, id, className, specificity) : null;
    }

    private static String removeStyleComments(String text) {
        int start = text.indexOf("/*");
        if (start < 0) {
            return text;
        }
        StringBuilder result = new StringBuilder();
        int position = 0;
        while (start >= 0) {
            result.append(text, position, start);
            int end = text.indexOf("*/", start + 2);
            if (end < 0) {
                // An unterminated comment reaches the end of the sheet.
                return result.toString();
            }
            position = end + 2;
            start = text.indexOf("/*", position);
        }
        result.append(text, position, text.length());
        return result.toString();
    }

    // MARK: - Style

    /** The inherited style of an element (C# class with MemberwiseClone). */
    private static final class SvgStyle implements Cloneable {
        static final SvgStyle DEFAULT = new SvgStyle();
        Color fill = Color.BLACK;
        Color stroke;
        String strokePaint;
        double strokeWidth = 1;
        double[] dashArray;
        double dashOffset;
        int lineCap;
        int lineJoin;
        double miterLimit = 4;
        boolean evenOdd;
        double fillOpacity = 1;
        double strokeOpacity = 1;
        double fillAlpha = 1;
        double strokeAlpha = 1;
        double groupOpacity = 1;
        Double ownOpacity;
        String mask;
        boolean visible = true;
        boolean displayNone;
        String clipPath;
        String fillGradient;
        String fontFamily;
        double fontSize = 16;
        boolean fontBold;
        boolean fontItalic;
        String textAnchor = "start";
        Matrix ctm = Matrix.IDENTITY;

        SvgStyle copy() {
            try {
                return (SvgStyle) clone();
            } catch (CloneNotSupportedException exception) {
                throw new AssertionError(exception);
            }
        }
    }

    // MARK: - Elements

    private static void renderElement(XElement element, SvgStyle inherited, StringBuilder content, List<String> reports, Function<String, String> alphaState,
            Map<String, XElement> clips, Map<String, XElement> gradients, Map<String, XElement> patterns, Map<String, XElement> ids, List<StyleRule> rules,
            SvgCallbacks callbacks, int depth, SvgStyle forced) {
        if (depth > 32) {
            reports.add("SVG: the nesting is too deep; the rest is not drawn.");
            return;
        }
        if (++callbacks.budget.drawn > SvgBudget.MAX_ELEMENTS) {
            if (!callbacks.budget.reported) {
                callbacks.budget.reported = true;
                reports.add("SVG: the drawing has more than " + SvgBudget.MAX_ELEMENTS + " elements (repeated references included); the rest is not drawn.");
            }
            return;
        }
        SvgStyle style = forced != null ? forced : readStyle(element, inherited, reports, rules);
        if (style.displayNone) {
            return; // hidden layers of Inkscape/Illustrator exports
        }
        Matrix transform = readTransform(attr(element, "transform"), reports);
        style = style.copy();
        style.ctm = Matrix.multiply(style.ctm, transform);
        boolean clipped = style.clipPath != null && applyClip(style.clipPath, clips, element, transform, content, reports);
        if (clipped) {
            transform = Matrix.IDENTITY;
        }
        // OF-B07: a mask is painted as a luminance soft mask over the element's content.
        boolean masked = false;
        XElement maskElement = style.mask != null ? ids.get(style.mask) : null;
        if (style.mask != null && maskElement != null && maskElement.name().localName().equals("mask") && callbacks.registerMask != null) {
            StringBuilder maskContent = new StringBuilder();
            maskContent.append("q\n");
            appendMatrix(maskContent, transform);
            SvgCallbacks maskCallbacks = new SvgCallbacks(null, callbacks.registerGradient, callbacks.registerPattern, null, null, null, null).withBudget(callbacks.budget);
            for (XElement child : maskElement.elements()) {
                renderElement(child, SvgStyle.DEFAULT, maskContent, reports, ignored -> "UNSUPPORTED-MASK", clips, gradients, patterns, ids, rules, maskCallbacks, depth + 1,
                        null);
            }
            maskContent.append("Q\n");
            if (maskContent.toString().contains("UNSUPPORTED-MASK")) {
                reports.add("SVG: a mask that needs unsupported content is not applied.");
            } else {
                String state = callbacks.registerMask.register(maskContent.toString(), callbacks.boxMinX, callbacks.boxMinY, callbacks.boxMaxX, callbacks.boxMaxY);
                content.append("q\n/").append(state).append(" gs\n");
                masked = true;
            }
        } else if (style.mask != null) {
            reports.add("SVG: the mask 'url(#" + style.mask + ")' is not found and is not applied.");
        }
        String name = element.name().localName();
        boolean container = name.equals("svg") || name.equals("g") || name.equals("a") || name.equals("switch") || name.equals("defs");
        if (style.strokePaint != null && !container && !name.equals("text")) {
            if (callbacks.registerAlphaMask != null) {
                renderStrokePaint(element, style, transform, content, reports, alphaState, clips, gradients, patterns, ids, rules, callbacks, depth, style.strokePaint,
                        callbacks.registerAlphaMask);
            } else {
                reports.add("SVG: the stroke paint 'url(#" + style.strokePaint + ")' is not applied.");
            }
        }
        boolean paintDrawn = false;
        if (style.fillGradient != null && !container) {
            paintDrawn = patterns.containsKey(style.fillGradient)
                    ? renderPattern(element, style, transform, content, reports, alphaState, clips, gradients, patterns, ids, rules, style.fillGradient, callbacks, depth)
                    : renderGradient(element, style, transform, content, reports, alphaState, gradients, style.fillGradient, callbacks.registerGradient, callbacks);
        }
        if (paintDrawn) {
            style = style.copy();
            style.fill = null;
        }
        switch (name) {
            case "svg" -> {
                if (depth > 0) {
                    // OF-B07: a nested <svg> is a viewport of its own (x/y/width/height and viewBox).
                    renderViewport(element, style, transform, content, reports, alphaState, clips, gradients, patterns, ids, rules, callbacks, depth, null, null);
                } else {
                    renderGroup(element, style, transform, content, reports, alphaState, clips, gradients, patterns, ids, rules, callbacks, depth);
                }
            }
            case "g", "a", "switch" -> renderGroup(element, style, transform, content, reports, alphaState, clips, gradients, patterns, ids, rules, callbacks, depth);
            case "symbol" -> {
                // Only drawn through a <use> element.
            }
            case "path" -> renderPath(element, style, transform, content, reports, alphaState, ids, rules, callbacks, depth);
            case "rect" -> renderRect(element, style, transform, content, alphaState);
            case "circle" -> renderEllipse(element, style, transform, content, alphaState, true);
            case "ellipse" -> renderEllipse(element, style, transform, content, alphaState, false);
            case "line" -> renderLine(element, style, transform, content, reports, alphaState, ids, rules, callbacks, depth);
            case "polyline", "polygon" -> renderPolyline(element, style, transform, content, reports, alphaState, name.equals("polygon"), ids, rules, callbacks, depth);
            case "defs", "title", "desc", "metadata", "style" -> {
                // No drawing content. The rules of a <style> element are read before the drawing starts.
            }
            case "text" -> renderText(element, style, transform, content, reports, alphaState, callbacks.renderText, rules);
            case "image" -> renderImage(element, content, reports, callbacks.registerImage);
            case "use" -> renderUse(element, style, transform, content, reports, alphaState, clips, gradients, patterns, ids, rules, callbacks, depth);
            default -> reports.add("SVG: the element <" + name + "> is not drawn.");
        }
        // OF-B07: markers are drawn on a path, a line, a polyline and a polygon; other shapes report them.
        if (!(name.equals("path") || name.equals("line") || name.equals("polyline") || name.equals("polygon"))) {
            for (String attribute : new String[] {"marker", "marker-start", "marker-mid", "marker-end"}) {
                String marker = attr(element, attribute);
                if (marker != null && !marker.equals("none")) {
                    reports.add("SVG: the marker '" + marker + "' on a <" + name + "> is not drawn.");
                }
            }
        }
        if (masked) {
            content.append("Q\n");
        }
        if (clipped) {
            content.append("Q\n");
        }
    }

    private static void renderViewport(XElement element, SvgStyle style, Matrix transform, StringBuilder content, List<String> reports,
            Function<String, String> alphaState, Map<String, XElement> clips, Map<String, XElement> gradients, Map<String, XElement> patterns,
            Map<String, XElement> ids, List<StyleRule> rules, SvgCallbacks callbacks, int depth, Double widthOverride, Double heightOverride) {
        double x = orDefault(parseOptionalLength(element.attribute(name("x")), reports, "x"), 0.0);
        double y = orDefault(parseOptionalLength(element.attribute(name("y")), reports, "y"), 0.0);
        Double width = widthOverride != null ? widthOverride : parseOptionalLength(element.attribute(name("width")), reports, "width");
        Double height = heightOverride != null ? heightOverride : parseOptionalLength(element.attribute(name("height")), reports, "height");
        content.append("q\n");
        appendMatrix(content, transform);
        style = style.copy();
        if (x != 0 || y != 0) {
            appendMatrix(content, new Matrix(1, 0, 0, 1, x, y));
            style.ctm = Matrix.multiply(style.ctm, new Matrix(1, 0, 0, 1, x, y));
        }
        List<Double> viewBox = parseNumbers(attr(element, "viewBox"));
        boolean hasViewBox = viewBox != null && viewBox.size() >= 4 && viewBox.get(2) > 0 && viewBox.get(3) > 0;
        if (width != null && height != null && width > 0 && height > 0) {
            double viewportWidth = width;
            double viewportHeight = height;
            // The view box is mapped into the viewport; the scale is the ratio of viewport to view box.
            double minX = hasViewBox ? viewBox.get(0) : 0;
            double minY = hasViewBox ? viewBox.get(1) : 0;
            double userWidth = hasViewBox ? viewBox.get(2) : viewportWidth;
            double userHeight = hasViewBox ? viewBox.get(3) : viewportHeight;
            AspectRatio ratio = parsePreserveAspectRatio(element, reports);
            double scaleX;
            double scaleY;
            if (ratio.align().equals("none")) {
                scaleX = viewportWidth / userWidth;
                scaleY = viewportHeight / userHeight;
            } else {
                scaleX = ratio.mode().equals("slice") ? Math.max(viewportWidth / userWidth, viewportHeight / userHeight)
                        : Math.min(viewportWidth / userWidth, viewportHeight / userHeight);
                scaleY = scaleX;
            }
            // As in .NET, align "none" fails here on substring(5, 8) of "none" (a .NET bug kept for parity).
            double translateX = ((viewportWidth - (userWidth * scaleX)) * alignment(ratio.align().substring(1, 4))) - (minX * scaleX);
            double translateY = ((viewportHeight - (userHeight * scaleY)) * alignment(ratio.align().substring(5, 8))) - (minY * scaleY);
            content.append("0 0 ").append(number(viewportWidth)).append(' ').append(number(viewportHeight)).append(" re W n\n");
            if (scaleX != 1 || scaleY != 1 || translateX != 0 || translateY != 0) {
                content.append(number(scaleX)).append(" 0 0 ").append(number(scaleY)).append(' ').append(number(translateX)).append(' ').append(number(translateY))
                        .append(" cm\n");
                style.ctm = Matrix.multiply(style.ctm, new Matrix(scaleX, 0, 0, scaleY, translateX, translateY));
            }
        } else if (hasViewBox) {
            reports.add("SVG: a view box without a size is not mapped.");
        }
        for (XElement child : element.elements()) {
            renderElement(child, style, content, reports, alphaState, clips, gradients, patterns, ids, rules, callbacks, depth + 1, null);
        }
        content.append("Q\n");
    }

    private static Double parseOptionalLength(XAttribute attribute, List<String> reports, String attributeName) {
        return attribute == null ? null : parseLength(attribute.value(), reports, attributeName, LengthUnit.PIXEL);
    }

    private static void renderGroup(XElement element, SvgStyle style, Matrix transform, StringBuilder content, List<String> reports,
            Function<String, String> alphaState, Map<String, XElement> clips, Map<String, XElement> gradients, Map<String, XElement> patterns,
            Map<String, XElement> ids, List<StyleRule> rules, SvgCallbacks callbacks, int depth) {
        // OF-B07: a group with its own opacity is composited as a unit, so overlapping children do not show through each other.
        if (style.ownOpacity != null && style.ownOpacity < 1 && callbacks.registerForm != null) {
            double alpha = style.ownOpacity;
            StringBuilder group = new StringBuilder();
            SvgStyle inner = style.copy();
            inner.groupOpacity = 1;
            inner.ownOpacity = null;
            inner.ctm = Matrix.IDENTITY; // inside the form, pattern matrices are relative to the form
            for (XElement child : element.elements()) {
                renderElement(child, inner, group, reports, alphaState, clips, gradients, patterns, ids, rules, callbacks, depth + 1, null);
            }
            if (group.length() > 0) {
                String formName = callbacks.registerForm.register(group.toString(), callbacks.boxMinX, callbacks.boxMinY, callbacks.boxMaxX, callbacks.boxMaxY);
                content.append("q\n");
                appendMatrix(content, transform);
                content.append('/').append(alphaState.apply("both:" + number(alpha))).append(" gs\n");
                content.append('/').append(formName).append(" Do\nQ\n");
                return;
            }
        }
        content.append("q\n");
        appendMatrix(content, transform);
        for (XElement child : element.elements()) {
            renderElement(child, style, content, reports, alphaState, clips, gradients, patterns, ids, rules, callbacks, depth + 1, null);
        }
        content.append("Q\n");
    }

    private static void renderUse(XElement element, SvgStyle style, Matrix transform, StringBuilder content, List<String> reports, Function<String, String> alphaState,
            Map<String, XElement> clips, Map<String, XElement> gradients, Map<String, XElement> patterns, Map<String, XElement> ids, List<StyleRule> rules,
            SvgCallbacks callbacks, int depth) {
        String reference = href(element);
        if (reference == null || reference.isEmpty()) {
            reports.add("SVG: a <use> element without a reference is not drawn.");
            return;
        }
        String id = reference.charAt(0) == '#' ? reference.substring(1) : reference;
        XElement target = ids.get(id);
        if (target == null || target == element) {
            reports.add("SVG: the <use> reference '" + reference + "' is not found.");
            return;
        }
        double offsetX = parseLength(orDefault(attr(element, "x"), "0"), reports, "x", LengthUnit.PIXEL);
        double offsetY = parseLength(orDefault(attr(element, "y"), "0"), reports, "y", LengthUnit.PIXEL);
        if (target.name().localName().equals("symbol")) {
            // OF-B07: a symbol is a viewport that the use element places and sizes.
            content.append("q\n");
            appendMatrix(content, transform);
            appendMatrix(content, new Matrix(1, 0, 0, 1, offsetX, offsetY));
            SvgStyle symbolStyle = style.copy();
            symbolStyle.ctm = Matrix.multiply(style.ctm, new Matrix(1, 0, 0, 1, offsetX, offsetY));
            Double width = parseOptionalLength(element.attribute(name("width")), reports, "width");
            if (width == null) {
                width = parseOptionalLength(target.attribute(name("width")), reports, "width");
            }
            Double height = parseOptionalLength(element.attribute(name("height")), reports, "height");
            if (height == null) {
                height = parseOptionalLength(target.attribute(name("height")), reports, "height");
            }
            renderViewport(target, symbolStyle, Matrix.IDENTITY, content, reports, alphaState, clips, gradients, patterns, ids, rules, callbacks, depth + 1, width, height);
            content.append("Q\n");
            return;
        }
        content.append("q\n");
        appendMatrix(content, transform);
        appendMatrix(content, new Matrix(1, 0, 0, 1, offsetX, offsetY));
        SvgStyle useStyle = style.copy();
        useStyle.ctm = Matrix.multiply(style.ctm, new Matrix(1, 0, 0, 1, offsetX, offsetY));
        renderElement(target, useStyle, content, reports, alphaState, clips, gradients, patterns, ids, rules, callbacks, depth + 1, null);
        content.append("Q\n");
    }

    /** C# {@code Convert.FromBase64String}: white space is skipped, anything else invalid throws. */
    private static byte[] fromBase64(String text) {
        StringBuilder compact = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != ' ' && c != '\t' && c != '\r' && c != '\n') {
                compact.append(c);
            }
        }
        if (compact.length() % 4 != 0) {
            throw new IllegalArgumentException("The input is not a valid Base-64 string.");
        }
        return Base64.getDecoder().decode(compact.toString());
    }

    private static void renderImage(XElement element, StringBuilder content, List<String> reports, BiFunction<byte[], ImageMediaType, PdfImageHandle> registerImage) {
        String reference = href(element);
        if (reference == null || reference.isEmpty()) {
            reports.add("SVG: an image without a reference is not drawn.");
            return;
        }
        if (registerImage == null || !reference.regionMatches(true, 0, "data:", 0, 5)) {
            reports.add("SVG: an embedded image with an external reference is not drawn.");
            return;
        }
        int marker = reference.toLowerCase(Locale.ROOT).indexOf(";base64,");
        if (marker < 0) {
            reports.add("SVG: an embedded image that is not base64 encoded is not drawn.");
            return;
        }
        ImageMediaType type = switch (reference.substring(5, marker).toLowerCase(Locale.ROOT)) {
            case "image/png" -> ImageMediaType.PNG;
            case "image/jpeg", "image/jpg" -> ImageMediaType.JPEG;
            default -> null;
        };
        if (type == null) {
            reports.add("SVG: an embedded image of an unsupported type is not drawn.");
            return;
        }
        byte[] bytes;
        try {
            bytes = fromBase64(reference.substring(marker + 8));
        } catch (IllegalArgumentException exception) {
            reports.add("SVG: an embedded image is not valid base64 and is not drawn.");
            return;
        }
        PdfImageHandle handle = registerImage.apply(bytes, type);
        if (handle == null) {
            reports.add("SVG: an embedded image could not be embedded and is not drawn.");
            return;
        }
        double x = attr(element, "x") != null ? parseLength(attr(element, "x"), reports, "x", LengthUnit.PIXEL) : 0;
        double y = attr(element, "y") != null ? parseLength(attr(element, "y"), reports, "y", LengthUnit.PIXEL) : 0;
        // Without a size the image keeps its intrinsic one; the handle is in points.
        double naturalWidth = handle.width() * PIXELS_PER_INCH / 72.0;
        double naturalHeight = handle.height() * PIXELS_PER_INCH / 72.0;
        double width = attr(element, "width") != null ? parseLength(attr(element, "width"), reports, "width", LengthUnit.PIXEL) : 0;
        double height = attr(element, "height") != null ? parseLength(attr(element, "height"), reports, "height", LengthUnit.PIXEL) : 0;
        if (width <= 0 && height <= 0) {
            width = naturalWidth;
            height = naturalHeight;
        } else if (width <= 0) {
            width = height * naturalWidth / naturalHeight;
        } else if (height <= 0) {
            height = width * naturalHeight / naturalWidth;
        }
        if (width <= 0 || height <= 0) {
            reports.add("SVG: an embedded image without a usable size is not drawn.");
            return;
        }
        content.append("q\n");
        content.append(number(x)).append(' ').append(number(y)).append(' ').append(number(width)).append(' ').append(number(height)).append(" re W n\n");
        // The unit square of the image is mapped to the box; the content space grows downwards.
        content.append(number(width)).append(" 0 0 ").append(number(-height)).append(' ').append(number(x)).append(' ').append(number(y + height)).append(" cm\n");
        content.append('/').append(handle.resourceName()).append(" Do\nQ\n");
    }

    /** The text collection state of {@link #renderText}. */
    private static final class TextCollector {
        final List<TextSegment> segments = new ArrayList<>();
        final boolean preserve;
        final double rotate;
        final Double textLength;
        final SvgStyle style;
        final List<String> reports;
        final List<StyleRule> rules;
        boolean started;
        boolean pendingSpace;

        TextCollector(boolean preserve, double rotate, Double textLength, SvgStyle style, List<String> reports, List<StyleRule> rules) {
            this.preserve = preserve;
            this.rotate = rotate;
            this.textLength = textLength;
            this.style = style;
            this.reports = reports;
            this.rules = rules;
        }

        boolean collect(XElement parent, SvgStyle current, int depth) {
            if (depth > 32) {
                return false;
            }
            for (XNode node : parent.nodes()) {
                if (node instanceof XText text) {
                    StringBuilder value = new StringBuilder();
                    for (int i = 0; i < text.value().length(); i++) {
                        char character = text.value().charAt(i);
                        if (!preserve && (character == ' ' || character == '\t' || character == '\r' || character == '\n')) {
                            pendingSpace = started;
                            continue;
                        }
                        if (pendingSpace) {
                            value.append(' ');
                            pendingSpace = false;
                        }
                        value.append(character);
                        started = true;
                    }
                    if (value.length() > 0) {
                        segments.add(new TextSegment(value.toString(), current, null, null, 0, 0, rotate, textLength));
                    }
                } else if (node instanceof XElement span) {
                    if (!isElement(span, "tspan") || span.attributes().stream().anyMatch(attribute -> {
                        String local = attribute.name().localName();
                        return local.equals("rotate") || local.equals("textLength") || local.equals("lengthAdjust") || local.equals("transform")
                                || local.equals("clip-path") || attribute.name().equals(XML_SPACE);
                    })) {
                        return false;
                    }
                    SvgStyle child = readStyle(span, current, reports, rules);
                    if (!child.textAnchor.equals(style.textAnchor) || child.clipPath != null) {
                        return false;
                    }
                    if (!child.displayNone) {
                        int before = segments.size();
                        if (!collect(span, child, depth + 1)) {
                            return false;
                        }
                        if (segments.size() > before) {
                            // x/y place the cursor absolutely, dx/dy shift it; the shift belongs to the first text of the tspan.
                            Double toX = attr(span, "x") != null ? parseLength(attr(span, "x"), reports, "x", LengthUnit.PIXEL) : null;
                            Double toY = attr(span, "y") != null ? parseLength(attr(span, "y"), reports, "y", LengthUnit.PIXEL) : null;
                            double byX = attr(span, "dx") != null ? parseLength(attr(span, "dx"), reports, "dx", LengthUnit.PIXEL) : 0;
                            double byY = attr(span, "dy") != null ? parseLength(attr(span, "dy"), reports, "dy", LengthUnit.PIXEL) : 0;
                            TextSegment first = segments.get(before).copy();
                            first.x = toX != null ? toX : first.x;
                            first.y = toY != null ? toY : first.y;
                            first.dx = byX;
                            first.dy = byY;
                            first.rotate = attr(span, "rotate") != null ? rotation(span, reports) : first.rotate;
                            first.textLength = attr(span, "textLength") != null ? Double.valueOf(parseLength(attr(span, "textLength"), reports, "textLength", LengthUnit.PIXEL))
                                    : first.textLength;
                            segments.set(before, first);
                        }
                    }
                }
            }
            return true;
        }
    }

    private record RenderedText(SvgStyle style, String content, double width) {}

    private static void renderText(XElement element, SvgStyle style, Matrix transform, StringBuilder content, List<String> reports, Function<String, String> alphaState,
            TextRenderer renderText, List<StyleRule> rules) {
        if (element.attributes().stream().anyMatch(attribute -> attribute.name().localName().equals("dx") || attribute.name().localName().equals("dy"))) {
            reports.add("SVG: complex texts are not drawn.");
            return;
        }
        // OF-B07: a single rotation and textLength stretch the text; a rotation list is per glyph.
        List<Double> rotations = rotations(element, reports);
        double rotate = rotations != null && rotations.size() == 1 ? rotations.get(0) : 0;
        Double textLength = attr(element, "textLength") != null ? Double.valueOf(parseLength(attr(element, "textLength"), reports, "textLength", LengthUnit.PIXEL)) : null;
        Double x = attr(element, "x") != null ? parseNumber(attr(element, "x")) : Double.valueOf(0);
        Double y = attr(element, "y") != null ? parseNumber(attr(element, "y")) : Double.valueOf(0);
        XAttribute space = element.attribute(XML_SPACE);
        boolean preserve = space != null && space.value().equals("preserve");
        // OF-B07: a tspan may place the cursor (x/y) or shift it (dx/dy) — the multi-line text pattern.
        TextCollector collector = new TextCollector(preserve, rotate, textLength, style, reports, rules);
        if (!collector.collect(element, style, 0)) {
            reports.add("SVG: complex texts are not drawn.");
            return;
        }
        List<TextSegment> segments = collector.segments;
        if (segments.isEmpty()) {
            return;
        }
        if (rotations != null && rotations.size() > 1) {
            if (textLength != null || segments.stream().anyMatch(segment -> segment.textLength != null)) {
                reports.add("SVG: a rotation per glyph combined with textLength is not supported; the text is not rotated.");
            } else {
                if (segments.stream().anyMatch(segment -> Math.abs(segment.rotate) > 1e-9)) {
                    reports.add("SVG: a tspan rotation combined with a rotation per glyph is not supported; the outer list is used.");
                }
                List<TextSegment> expanded = new ArrayList<>();
                int glyph = 0;
                for (TextSegment segment : segments) {
                    boolean firstInSegment = true;
                    for (String textElement : PdfPageRenderer.textElements(segment.text)) {
                        TextSegment part = segment.copy();
                        part.text = textElement;
                        part.rotate = rotations.get(Math.min(glyph, rotations.size() - 1));
                        part.x = firstInSegment ? segment.x : null;
                        part.y = firstInSegment ? segment.y : null;
                        part.dx = firstInSegment ? segment.dx : 0;
                        part.dy = firstInSegment ? segment.dy : 0;
                        expanded.add(part);
                        firstInSegment = false;
                        glyph++;
                    }
                }
                segments = expanded;
            }
        }
        if (segments.stream().anyMatch(segment -> segment.style.visible && segment.style.stroke != null)) {
            reports.add("SVG: text strokes are not drawn.");
        }
        if (segments.stream().allMatch(segment -> !segment.style.visible || segment.style.fill == null)) {
            return;
        }
        List<RenderedText> rendered = new ArrayList<>();
        for (TextSegment segment : segments) {
            PdfPageRenderer.SvgText part = renderText != null ? renderText.render(segment.text, segment.style.fontFamily, segment.style.fontBold, segment.style.fontItalic,
                    segment.style.fontSize, segment.style.fill != null ? segment.style.fill : Color.BLACK) : null;
            if (part == null) {
                reports.add("SVG: texts with unsupported positioning or characters are not drawn.");
                return;
            }
            rendered.add(new RenderedText(segment.style, part.content(), part.width()));
        }
        if (x == null || y == null) {
            reports.add("SVG: texts with unsupported positioning or characters are not drawn.");
            return;
        }
        // An anchored text is offset as a whole; a tspan that places itself starts on its own.
        double totalWidth = rendered.stream().mapToDouble(RenderedText::width).sum();
        boolean anchored = segments.stream().allMatch(segment -> segment.x == null && segment.y == null);
        double offset = anchored ? switch (style.textAnchor) {
            case "middle" -> totalWidth / 2;
            case "end" -> totalWidth;
            default -> 0;
        } : 0;
        content.append("q\n");
        appendMatrix(content, transform);
        double cursor = x - offset;
        double baseline = y;
        for (int index = 0; index < rendered.size(); index++) {
            RenderedText part = rendered.get(index);
            TextSegment segment = segments.get(index);
            if (segment.x != null) {
                cursor = segment.x;
            }
            if (segment.y != null) {
                baseline = segment.y;
            }
            cursor += segment.dx;
            baseline += segment.dy;
            double advance = segment.textLength != null ? segment.textLength : part.width();
            if (part.style().visible && part.style().fill != null) {
                content.append("q\n");
                appendAlpha(content, alphaState, "fill:", part.style().fillOpacity * part.style().fillAlpha * part.style().groupOpacity);
                if (Math.abs(segment.rotate) > 1e-9) {
                    // SVG rotates clockwise and the content space grows downwards.
                    double radians = segment.rotate * Math.PI / 180.0;
                    content.append(number(Math.cos(radians))).append(' ').append(number(Math.sin(radians))).append(' ').append(number(-Math.sin(radians))).append(' ')
                            .append(number(Math.cos(radians))).append(' ').append(number(cursor)).append(' ').append(number(baseline)).append(" cm\n");
                    content.append("1 0 0 -1 0 0 cm\n");
                } else {
                    content.append("1 0 0 -1 ").append(number(cursor)).append(' ').append(number(baseline)).append(" cm\n");
                }
                if (segment.textLength != null && part.width() > 0) {
                    // lengthAdjust="spacing" widens the gaps; the glyphs are stretched instead.
                    content.append(number(segment.textLength / part.width())).append(" 0 0 1 0 0 cm\n");
                }
                content.append(part.content()).append("Q\n");
            }
            cursor += advance;
        }
        content.append("Q\n");
    }

    // MARK: - Paint servers

    private record StopColor(Color color, double alpha) {}

    private static StopColor stopColor(XElement stop, List<String> reports) {
        String raw = orDefault(clipProperty(stop, "stop-color"), "black");
        double[] alpha = {1};
        Color color = parseColor(raw, reports, alpha);
        if (raw.equalsIgnoreCase("transparent")) {
            color = Color.BLACK;
            alpha[0] = 0;
        }
        String opacityValue = clipProperty(stop, "stop-opacity");
        Double opacity = opacityValue != null ? parseOpacity(opacityValue) : Double.valueOf(1);
        return color != null && opacity != null ? new StopColor(color, alpha[0] * opacity) : null;
    }

    /** A coordinate of a paint server: a number, a percentage of the bounding box, or null when not supported. */
    private static Double coordinate(XElement source, String attributeName, double fallback, String units, boolean pixels) {
        String value = attr(source, attributeName);
        if (value == null) {
            return fallback;
        }
        String[] suffix = new String[1];
        Double number = readNumberPrefix(NetText.trim(value), suffix);
        String unit = NetText.trim(suffix[0]);
        if (unit.isEmpty()) {
            return number;
        }
        if (pixels && unit.equals("px") && units.equals("userSpaceOnUse")) {
            return number;
        }
        if (unit.equals("%") && units.equals("objectBoundingBox")) {
            return number == null ? null : number / 100;
        }
        return null;
    }

    private static boolean renderGradient(XElement target, SvgStyle style, Matrix transform, StringBuilder content, List<String> reports,
            Function<String, String> alphaState, Map<String, XElement> gradients, String id, Function<SvgGradient, String> registerGradient, SvgCallbacks callbacks) {
        if (!style.visible) {
            return true;
        }
        XElement reference = gradients.get(id);
        if (registerGradient == null || reference == null) {
            reports.add("SVG: gradient '" + id + "' is unavailable.");
            return false;
        }
        XElement source = resolvePaintServer(reference, gradients, "gradient", reports);
        if (source == null) {
            return false;
        }
        String spread = orDefault(attr(source, "spreadMethod"), "pad");
        if (!spread.equals("pad") && !spread.equals("reflect") && !spread.equals("repeat")) {
            reports.add("SVG: the gradient spread method '" + spread + "' is not supported.");
            return false;
        }
        List<XElement> stops = source.elements().stream().filter(element -> isElement(element, "stop")).toList();
        List<SvgGradient.Stop> parsedStops = new ArrayList<>();
        Double gradientAlpha = null;
        for (XElement stop : stops) {
            StopColor color = stopColor(stop, reports);
            Double offset = gradientOffset(stop);
            if (color == null || offset == null || !Double.isFinite(offset)) {
                reports.add("SVG: invalid gradient stops are not supported.");
                return false;
            }
            if (gradientAlpha != null && Math.abs(gradientAlpha - color.alpha()) > 1e-9) {
                reports.add("SVG: varying gradient stop opacity is not supported.");
                return false;
            }
            gradientAlpha = color.alpha();
            double position = Math.clamp(offset, 0, 1);
            if (!parsedStops.isEmpty() && position <= parsedStops.get(parsedStops.size() - 1).offset()) {
                reports.add("SVG: repeated or unordered gradient stops are not supported.");
                return false;
            }
            parsedStops.add(new SvgGradient.Stop(position, color.color()));
        }
        if (parsedStops.isEmpty()) {
            return true;
        }
        if (parsedStops.get(0).offset() > 0) {
            parsedStops.add(0, new SvgGradient.Stop(0, parsedStops.get(0).color()));
        }
        if (parsedStops.get(parsedStops.size() - 1).offset() < 1) {
            parsedStops.add(new SvgGradient.Stop(1, parsedStops.get(parsedStops.size() - 1).color()));
        }
        String units = orDefault(attr(source, "gradientUnits"), "objectBoundingBox");
        if (!units.equals("objectBoundingBox") && !units.equals("userSpaceOnUse")) {
            reports.add("SVG: gradient units are not supported.");
            return false;
        }
        Matrix bounds = units.equals("objectBoundingBox") ? clipTargetBounds(target) : Matrix.IDENTITY;
        if (bounds == null) {
            reports.add("SVG: gradient object bounding-box geometry is not supported.");
            return false;
        }
        boolean radial = isElement(source, "radialGradient");
        String[] required = radial ? new String[] {"cx", "cy", "r"} : new String[] {"x1", "y1", "x2", "y2"};
        if (units.equals("userSpaceOnUse") && Arrays.stream(required).anyMatch(attributeName -> attr(source, attributeName) == null)) {
            reports.add("SVG: percentage defaults in user-space gradient coordinates are not supported.");
            return false;
        }
        Double[] values;
        if (radial) {
            Double cx = coordinate(source, "cx", 0.5, units, false);
            Double cy = coordinate(source, "cy", 0.5, units, false);
            Double radius = coordinate(source, "r", 0.5, units, false);
            values = new Double[] {coordinate(source, "fx", cx != null ? cx : 0.5, units, false), coordinate(source, "fy", cy != null ? cy : 0.5, units, false), 0.0, cx,
                cy, radius};
            if (attr(source, "fr") != null || radius == null || !(radius > 0)) {
                values = new Double[0];
            }
        } else {
            values = new Double[] {coordinate(source, "x1", 0, units, false), coordinate(source, "y1", 0, units, false), coordinate(source, "x2", 1, units, false),
                coordinate(source, "y2", 0, units, false)};
        }
        if (values.length == 0 || Arrays.stream(values).anyMatch(value -> value == null || !Double.isFinite(value))
                || (units.equals("userSpaceOnUse") && source.attributes().stream().anyMatch(attribute -> attribute.value().endsWith("%")))) {
            reports.add("SVG: gradient coordinates are not supported.");
            return false;
        }
        if (!radial && values[0].doubleValue() == values[2] && values[1].doubleValue() == values[3]) {
            reports.add("SVG: a gradient with coincident endpoints is not supported.");
            return false;
        }
        if (radial && (Math.pow((values[0] - values[3]) / values[5], 2) + Math.pow((values[1] - values[4]) / values[5], 2) > 1)) {
            reports.add("SVG: a radial gradient focal point outside its circle is not supported.");
            return false;
        }
        String path = paintServerPath(target, reports, "gradients");
        if (path == null) {
            return false;
        }
        double fillAlpha = style.fillOpacity * (gradientAlpha != null ? gradientAlpha : 1) * style.groupOpacity;
        if (!spread.equals("pad")) {
            if (attr(source, "gradientTransform") != null) {
                reports.add("SVG: a repeating gradient with a transform is not supported.");
                return false;
            }
            if (radial) {
                // OF-B07: a repeating radial gradient is one shading whose colour function samples the stops periodically.
                double centerX = values[3];
                double centerY = values[4];
                double radius = values[5];
                if (Math.abs(values[0] - centerX) > 1e-9 || Math.abs(values[1] - centerY) > 1e-9) {
                    reports.add("SVG: a repeating radial gradient with an offset focal point is not supported.");
                    return false;
                }
                Double extent;
                if (units.equals("objectBoundingBox")) {
                    extent = maxDistanceToUnitSquare(centerX, centerY);
                } else {
                    Matrix targetBounds = clipTargetBounds(target);
                    extent = targetBounds != null ? maxDistanceToBounds(targetBounds, centerX, centerY) : null;
                }
                if (extent == null || !(extent > 0) || !Double.isFinite(extent)) {
                    reports.add("SVG: a repeating radial gradient without an extent is not supported.");
                    return false;
                }
                double periods = extent / radius;
                if (periods > 16) {
                    reports.add("SVG: a repeating radial gradient with too many periods is not supported.");
                    return false;
                }
                final int sampleCount = 512;
                List<Color> samples = new ArrayList<>(sampleCount);
                for (int index = 0; index < sampleCount; index++) {
                    double phase = index / (double) (sampleCount - 1) * periods;
                    if (spread.equals("reflect")) {
                        phase %= 2;
                        if (phase > 1) {
                            phase = 2 - phase;
                        }
                    } else {
                        phase -= Math.floor(phase);
                    }
                    samples.add(colorAt(parsedStops, phase));
                }
                SvgGradient repeating = new SvgGradient(true, List.of(centerX, centerY, 0.0, centerX, centerY, extent), parsedStops, true, samples);
                String repeatingName = registerGradient.apply(repeating);
                content.append("q\n");
                appendMatrix(content, transform);
                content.append(path).append(style.evenOdd ? "W* n\n" : "W n\n");
                appendAlpha(content, alphaState, "fill:", fillAlpha);
                appendMatrix(content, bounds);
                content.append('/').append(repeatingName).append(" sh\nQ\n");
                return true;
            }
            // A repeating linear gradient is a tiling pattern whose cell holds the shading; reflect mirrors every second cell.
            if (callbacks.registerPattern == null) {
                reports.add("SVG: a repeating gradient without patterns is not supported.");
                return false;
            }
            double startX = values[0];
            double startY = values[1];
            double endX = values[2];
            double endY = values[3];
            double length = Math.sqrt(Math.pow(endX - startX, 2) + Math.pow(endY - startY, 2));
            if (length <= 0) {
                reports.add("SVG: a repeating gradient without a length is not supported.");
                return false;
            }
            boolean mirror = spread.equals("reflect");
            StringBuilder cell = new StringBuilder();
            String forward = registerGradient.apply(new SvgGradient(false, List.of(0.0, 0.0, length, 0.0), parsedStops, false, null));
            cell.append("q\n/").append(forward).append(" sh\nQ\n");
            if (mirror) {
                String backward = registerGradient.apply(new SvgGradient(false, List.of(2 * length, 0.0, length, 0.0), parsedStops, false, null));
                cell.append("q\n/").append(backward).append(" sh\nQ\n");
            }
            double angle = Math.atan2(endY - startY, endX - startX);
            double cos = Math.cos(angle);
            double sin = Math.sin(angle);
            double cellWidth = mirror ? 2 * length : length;
            // The tile is stretched perpendicular to the gradient axis; an axial shading does not vary there.
            double cellHeight = Math.max(1, length);
            // Pattern space -> form space: the gradient axis (in bounding-box units if needed) under every cm.
            Matrix axis = Matrix.multiply(Matrix.multiply(style.ctm, bounds), new Matrix(cos, sin, -sin, cos, startX, startY));
            String patternName = callbacks.registerPattern.apply(new SvgPattern(0, 0, cellWidth, cellHeight, List.of(axis.a(), axis.b(), axis.c(), axis.d(), axis.e(), axis.f()),
                    cell.toString()));
            content.append("q\n");
            appendMatrix(content, transform);
            appendAlpha(content, alphaState, "fill:", fillAlpha);
            content.append("/Pattern cs\n/").append(patternName).append(" scn\n").append(path).append(style.evenOdd ? "f*\nQ\n" : "f\nQ\n");
            return true;
        }
        List<Double> coordinates = new ArrayList<>();
        for (Double value : values) {
            coordinates.add(value);
        }
        String shading = registerGradient.apply(new SvgGradient(radial, coordinates, parsedStops));
        content.append("q\n");
        appendMatrix(content, transform);
        content.append(path).append(style.evenOdd ? "W* n\n" : "W n\n");
        appendAlpha(content, alphaState, "fill:", fillAlpha);
        appendMatrix(content, bounds);
        appendMatrix(content, readTransform(attr(source, "gradientTransform"), reports));
        content.append('/').append(shading).append(" sh\nQ\n");
        return true;
    }

    private static double maxDistanceToUnitSquare(double x, double y) {
        return Math.max(Math.max(distance(x, y, 0, 0), distance(x, y, 1, 0)), Math.max(distance(x, y, 0, 1), distance(x, y, 1, 1)));
    }

    private static double maxDistanceToBounds(Matrix bounds, double x, double y) {
        return Math.max(Math.max(distance(x, y, bounds.e(), bounds.f()), distance(x, y, bounds.e() + bounds.a(), bounds.f())),
                Math.max(distance(x, y, bounds.e(), bounds.f() + bounds.d()), distance(x, y, bounds.e() + bounds.a(), bounds.f() + bounds.d())));
    }

    private static double distance(double x1, double y1, double x2, double y2) {
        return Math.sqrt(Math.pow(x2 - x1, 2) + Math.pow(y2 - y1, 2));
    }

    private static Color colorAt(List<SvgGradient.Stop> stops, double offset) {
        if (offset <= stops.get(0).offset()) {
            return stops.get(0).color();
        }
        for (int index = 1; index < stops.size(); index++) {
            if (offset > stops.get(index).offset()) {
                continue;
            }
            SvgGradient.Stop previous = stops.get(index - 1);
            SvgGradient.Stop next = stops.get(index);
            double span = next.offset() - previous.offset();
            double t = span <= 0 ? 0 : (offset - previous.offset()) / span;
            return new Color((int) Math.rint(previous.color().red() + (next.color().red() - previous.color().red()) * t) & 0xFF,
                    (int) Math.rint(previous.color().green() + (next.color().green() - previous.color().green()) * t) & 0xFF,
                    (int) Math.rint(previous.color().blue() + (next.color().blue() - previous.color().blue()) * t) & 0xFF);
        }
        return stops.get(stops.size() - 1).color();
    }

    private static String paintServerPath(XElement target, List<String> reports, String description) {
        StringBuilder path = new StringBuilder();
        String local = target.name().localName();
        String data = attr(target, "d");
        if (local.equals("rect") && attr(target, "rx") == null && attr(target, "ry") == null) {
            Matrix rect = clipTargetBounds(target);
            if (rect == null) {
                return null;
            }
            path.append(number(rect.e())).append(' ').append(number(rect.f())).append(' ').append(number(rect.a())).append(' ').append(number(rect.d())).append(" re\n");
        } else if (local.equals("circle") || local.equals("ellipse")) {
            Matrix ellipse = clipTargetBounds(target);
            if (ellipse == null) {
                return null;
            }
            appendEllipse(path, ellipse.e() + ellipse.a() / 2, ellipse.f() + ellipse.d() / 2, ellipse.a() / 2, ellipse.d() / 2);
        } else if (local.equals("path") && data != null && !data.isEmpty()) {
            buildPath(data, path, reports, null);
        } else {
            reports.add("SVG: " + description + " on <" + local + "> are not supported.");
            return null;
        }
        return path.toString();
    }

    private static Double gradientOffset(XElement stop) {
        String value = orDefault(attr(stop, "offset"), "0");
        String[] suffix = new String[1];
        Double number = readNumberPrefix(NetText.trim(value), suffix);
        String unit = NetText.trim(suffix[0]);
        if (unit.isEmpty()) {
            return number;
        }
        return unit.equals("%") ? (number == null ? null : number / 100) : null;
    }

    private static boolean renderPattern(XElement target, SvgStyle style, Matrix transform, StringBuilder content, List<String> reports,
            Function<String, String> alphaState, Map<String, XElement> clips, Map<String, XElement> gradients, Map<String, XElement> patterns,
            Map<String, XElement> ids, List<StyleRule> rules, String id, SvgCallbacks callbacks, int depth) {
        if (!style.visible) {
            return true;
        }
        XElement source = resolvePaintServer(patterns.get(id), patterns, "pattern", reports);
        if (source == null) {
            return false;
        }
        String units = orDefault(attr(source, "patternUnits"), "objectBoundingBox");
        String contentUnits = orDefault(attr(source, "patternContentUnits"), "userSpaceOnUse");
        if (callbacks.registerPattern == null || !(units.equals("userSpaceOnUse") || units.equals("objectBoundingBox"))
                || !(contentUnits.equals("userSpaceOnUse") || contentUnits.equals("objectBoundingBox"))
                || (units.equals("objectBoundingBox") && attr(source, "patternTransform") != null) || attr(source, "viewBox") != null) {
            reports.add("SVG: this pattern's units, reference or view box are not supported.");
            return false;
        }
        Double x = coordinate(source, "x", 0, units, true);
        Double y = coordinate(source, "y", 0, units, true);
        Double width = coordinate(source, "width", 0, units, true);
        Double height = coordinate(source, "height", 0, units, true);
        Matrix bounds = units.equals("objectBoundingBox") || contentUnits.equals("objectBoundingBox") ? clipTargetBounds(target) : Matrix.IDENTITY;
        if (bounds == null) {
            reports.add("SVG: pattern object bounding-box geometry is not supported.");
            return false;
        }
        if (units.equals("objectBoundingBox")) {
            x = x == null ? null : bounds.e() + x * bounds.a();
            y = y == null ? null : bounds.f() + y * bounds.d();
            width = width == null ? null : width * bounds.a();
            height = height == null ? null : height * bounds.d();
        }
        if (x == null || y == null || width == null || !(width > 0) || height == null || !(height > 0) || !Double.isFinite(x + width) || !Double.isFinite(y + height)) {
            reports.add("SVG: pattern dimensions are not supported.");
            return false;
        }
        String path = paintServerPath(target, reports, "patterns");
        if (path == null) {
            return false;
        }
        StringBuilder inner = new StringBuilder();
        List<String> innerReports = new ArrayList<>();
        SvgStyle patternStyle = readStyle(source, SvgStyle.DEFAULT, innerReports, rules);
        if (contentUnits.equals("objectBoundingBox")) {
            inner.append("q\n");
            appendMatrix(inner, bounds);
        }
        // A tile may hold an image or a gradient of its own (OF-B07); its resources are the page's.
        SvgCallbacks tileCallbacks = new SvgCallbacks(null, callbacks.registerGradient, callbacks.registerPattern, callbacks.registerImage, null, null, null)
                .withBudget(callbacks.budget);
        for (XElement child : source.elements()) {
            renderElement(child, patternStyle, inner, innerReports, ignored -> "UNSUPPORTED", clips, gradients, patterns, ids, rules, tileCallbacks, depth + 1, null);
        }
        if (contentUnits.equals("objectBoundingBox")) {
            inner.append("Q\n");
        }
        if (!innerReports.isEmpty() || inner.toString().contains("/UNSUPPORTED gs")) {
            reports.add("SVG: pattern content requiring unsupported elements or opacity is not drawn.");
            reports.addAll(innerReports);
            return false;
        }
        Matrix matrix = Matrix.multiply(style.ctm, readTransform(attr(source, "patternTransform"), innerReports));
        if (!innerReports.isEmpty()) {
            reports.addAll(innerReports);
            return false;
        }
        String patternName = callbacks.registerPattern.apply(new SvgPattern(x, y, width, height, List.of(matrix.a(), matrix.b(), matrix.c(), matrix.d(), matrix.e(), matrix.f()),
                inner.toString()));
        content.append("q\n");
        appendMatrix(content, transform);
        appendAlpha(content, alphaState, "fill:", style.fillOpacity * style.groupOpacity);
        content.append("/Pattern cs\n/").append(patternName).append(" scn\n").append(path).append(style.evenOdd ? "f*\nQ\n" : "f\nQ\n");
        return true;
    }

    // MARK: - Clipping

    private static boolean applyClip(String reference, Map<String, XElement> clips, XElement target, Matrix transform, StringBuilder content, List<String> reports) {
        return applyClipCore(reference, clips, target, transform, content, reports, false, 0);
    }

    private static XElement clipOf(String reference, Map<String, XElement> clips) {
        if (!reference.startsWith("url(#") || !reference.endsWith(")")) {
            return null;
        }
        return clips.get(reference.substring(5, reference.length() - 1));
    }

    private static boolean applyClipCore(String reference, Map<String, XElement> clips, XElement target, Matrix transform, StringBuilder content, List<String> reports,
            boolean transformApplied, int depth) {
        if (depth > 16) {
            reports.add("SVG: clipping paths are nested too deeply.");
            return false;
        }
        XElement clip = clipOf(reference, clips);
        if (clip == null) {
            reports.add("SVG: clipping path '" + reference + "' is not found or supported.");
            return false;
        }
        List<XElement> children = clip.elements();
        String units = orDefault(attr(clip, "clipPathUnits"), "userSpaceOnUse");
        if (!units.equals("userSpaceOnUse") && !units.equals("objectBoundingBox")) {
            reports.add("SVG: this clipping path needs unsupported units.");
            return false;
        }
        if (children.isEmpty()) {
            reports.add("SVG: an empty clipping path is not supported.");
            return false;
        }
        List<String> nested = children.stream().map(shape -> clipProperty(shape, "clip-path")).filter(value -> value != null && !value.equals("none")).toList();
        Matrix bounds = units.equals("objectBoundingBox") ? clipTargetBounds(target) : Matrix.IDENTITY;
        if (bounds == null) {
            reports.add("SVG: this clipping path needs unsupported object bounding-box geometry.");
            return false;
        }
        StringBuilder path = new StringBuilder();
        for (XElement shape : children) {
            if (!tryAppendClipShape(shape, path, reports)) {
                return false;
            }
        }
        String rule = clipProperty(children.get(0), "clip-rule");
        if (rule == null) {
            rule = clipProperty(clip, "clip-rule");
        }
        if (children.stream().anyMatch(shape -> "evenodd".equals(clipProperty(shape, "clip-rule")))) {
            rule = "evenodd";
        }
        String clipOperator = "evenodd".equals(rule) ? "W* n\n" : "W n\n";
        if (!nested.isEmpty() && children.size() > 1) {
            // ⋃ᵢ (shapeᵢ ∩ nestedᵢ) = ⋂ over every choice of shapeᵢ or nestedᵢ of the union of the chosen terms.
            String[] terms = new String[children.size()];
            List<String> clipped = new ArrayList<>();
            for (int index = 0; index < children.size(); index++) {
                String own = clipProperty(children.get(index), "clip-path");
                if (own != null && !own.equals("none")) {
                    terms[index] = own;
                    clipped.add(own);
                }
            }
            if (clipped.size() > 4) {
                reports.add("SVG: too many nested clipping paths in a multi-shape clipping path are not supported.");
                return false;
            }
            if (!transformApplied) {
                content.append("q\n");
                appendMatrix(content, transform);
            }
            Matrix clipTransform = readTransform(attr(clip, "transform"), reports);
            for (int mask = 0; mask < 1 << clipped.size(); mask++) {
                StringBuilder clause = new StringBuilder();
                int clippedIndex = 0;
                for (int index = 0; index < children.size(); index++) {
                    if (terms[index] != null && (mask & (1 << clippedIndex)) != 0) {
                        if (!tryAppendNestedClipGeometry(terms[index], clips, clause, reports, depth + 1)) {
                            return false;
                        }
                    } else if (!tryAppendClipShape(children.get(index), clause, reports)) {
                        return false;
                    }
                    if (terms[index] != null) {
                        clippedIndex++;
                    }
                }
                content.append("q\n");
                appendMatrix(content, bounds);
                appendMatrix(content, clipTransform);
                content.append(clause);
                content.append("Q\n");
                content.append(clipOperator);
            }
            return true;
        }
        if (nested.size() == 1) {
            // The only shape is clipped by another path: apply the inner clip first, then the shape's own path.
            if (!applyClipCore(nested.get(0), clips, target, transform, content, reports, transformApplied, depth + 1)) {
                return false;
            }
            content.append("q\n");
            appendMatrix(content, bounds);
            appendMatrix(content, readTransform(attr(clip, "transform"), reports));
            content.append(path);
            content.append("Q\n");
            content.append(clipOperator);
            return true;
        }
        if (!transformApplied) {
            content.append("q\n");
            appendMatrix(content, transform);
        }
        content.append("q\n");
        appendMatrix(content, bounds);
        appendMatrix(content, readTransform(attr(clip, "transform"), reports));
        content.append(path);
        content.append("Q\n");
        content.append(clipOperator);
        return true;
    }

    private static boolean tryAppendNestedClipGeometry(String reference, Map<String, XElement> clips, StringBuilder path, List<String> reports, int depth) {
        if (depth > 16) {
            reports.add("SVG: clipping paths are nested too deeply.");
            return false;
        }
        XElement clip = clipOf(reference, clips);
        if (clip == null) {
            reports.add("SVG: clipping path '" + reference + "' is not found or supported.");
            return false;
        }
        List<XElement> children = clip.elements();
        if (children.isEmpty()) {
            reports.add("SVG: an empty clipping path is not supported.");
            return false;
        }
        if (children.stream().anyMatch(shape -> {
            String value = clipProperty(shape, "clip-path");
            return value != null && !value.equals("none");
        })) {
            reports.add("SVG: nested clipping paths inside a multi-shape clipping path are not supported.");
            return false;
        }
        if (!orDefault(attr(clip, "clipPathUnits"), "userSpaceOnUse").equals("userSpaceOnUse")) {
            reports.add("SVG: object bounding-box units in a nested multi-shape clipping path are not supported.");
            return false;
        }
        StringBuilder geometry = new StringBuilder();
        for (XElement shape : children) {
            if (!tryAppendClipShape(shape, geometry, reports)) {
                return false;
            }
        }
        path.append("q\n");
        appendMatrix(path, readTransform(attr(clip, "transform"), reports));
        path.append(geometry);
        path.append("Q\n");
        return true;
    }

    private static final Set<String> CLIP_LENGTHS = Set.of("x", "y", "width", "height", "cx", "cy", "r", "rx", "ry");

    private static boolean tryAppendClipShape(XElement shape, StringBuilder path, List<String> reports) {
        for (XAttribute attribute : shape.attributes()) {
            if (!CLIP_LENGTHS.contains(attribute.name().localName())) {
                continue;
            }
            String[] suffix = new String[1];
            Double number = readNumberPrefix(NetText.trim(attribute.value()), suffix);
            String unit = NetText.trim(suffix[0]);
            if (number == null || !(unit.isEmpty() || unit.equals("px"))) {
                reports.add("SVG: clipping length '" + attribute.value() + "' is not supported.");
                return false;
            }
        }
        String visibility = clipProperty(shape, "visibility");
        if ("none".equals(clipProperty(shape, "display")) || "hidden".equals(visibility) || "collapse".equals(visibility)) {
            return true;
        }
        String transform = attr(shape, "transform");
        if (transform != null) {
            path.append("q\n");
            appendMatrix(path, readTransform(transform, reports));
        }
        boolean appended = tryAppendClipShapeBody(shape, path, reports);
        if (transform != null) {
            path.append("Q\n");
        }
        return appended;
    }

    private static boolean tryAppendClipShapeBody(XElement shape, StringBuilder path, List<String> reports) {
        String local = shape.name().localName();
        String data = attr(shape, "d");
        if (local.equals("path") && data != null && !data.isEmpty()) {
            buildPath(data, path, reports, null);
            return true;
        }
        switch (local) {
            case "rect" -> {
                double x = orDefault(parseNumber(attr(shape, "x")), 0.0);
                double y = orDefault(parseNumber(attr(shape, "y")), 0.0);
                double width = orDefault(parseNumber(attr(shape, "width")), 0.0);
                double height = orDefault(parseNumber(attr(shape, "height")), 0.0);
                if (width <= 0 || height <= 0) {
                    return true;
                }
                Double rx = parseNumber(attr(shape, "rx"));
                Double ry = parseNumber(attr(shape, "ry"));
                double radiusX = Math.max(0, rx != null ? rx : ry != null ? ry : 0);
                double radiusY = Math.max(0, ry != null ? ry : rx != null ? rx : 0);
                if (radiusX > 0 && radiusY > 0) {
                    appendRoundedRectangle(path, x, y, width, height, Math.min(radiusX, width / 2), Math.min(radiusY, height / 2));
                } else {
                    path.append(number(x)).append(' ').append(number(y)).append(' ').append(number(width)).append(' ').append(number(height)).append(" re\n");
                }
                return true;
            }
            case "circle", "ellipse" -> {
                double cx = orDefault(parseNumber(attr(shape, "cx")), 0.0);
                double cy = orDefault(parseNumber(attr(shape, "cy")), 0.0);
                double rx = orDefault(parseNumber(attr(shape, local.equals("circle") ? "r" : "rx")), 0.0);
                double ry = local.equals("circle") ? rx : orDefault(parseNumber(attr(shape, "ry")), 0.0);
                if (rx > 0 && ry > 0) {
                    appendEllipse(path, cx, cy, rx, ry);
                }
                return true;
            }
            default -> {
                reports.add("SVG: clipping shape <" + local + "> is not supported.");
                return false;
            }
        }
    }

    private static Double boundsValue(XElement target, String attributeName) {
        String value = attr(target, attributeName);
        if (value == null) {
            return 0.0;
        }
        String[] suffix = new String[1];
        Double number = readNumberPrefix(NetText.trim(value), suffix);
        String unit = NetText.trim(suffix[0]);
        return unit.isEmpty() || unit.equals("px") ? number : null;
    }

    private static Double minus(Double a, Double b) {
        return a == null || b == null ? null : a - b;
    }

    private static Double times(Double a, double factor) {
        return a == null ? null : a * factor;
    }

    private static Matrix clipTargetBounds(XElement target) {
        Double x;
        Double y;
        Double width;
        Double height;
        String local = target.name().localName();
        switch (local) {
            case "rect" -> {
                x = boundsValue(target, "x");
                y = boundsValue(target, "y");
                width = boundsValue(target, "width");
                height = boundsValue(target, "height");
            }
            case "circle", "ellipse" -> {
                Double cx = boundsValue(target, "cx");
                Double cy = boundsValue(target, "cy");
                Double rx = boundsValue(target, local.equals("circle") ? "r" : "rx");
                Double ry = local.equals("circle") ? rx : boundsValue(target, "ry");
                x = minus(cx, rx);
                y = minus(cy, ry);
                width = times(rx, 2);
                height = times(ry, 2);
            }
            case "path" -> {
                List<List<double[]>> subpaths = new ArrayList<>();
                buildPath(orDefault(attr(target, "d"), ""), new StringBuilder(), new ArrayList<>(), subpaths);
                List<double[]> points = new ArrayList<>();
                subpaths.forEach(points::addAll);
                if (points.isEmpty()) {
                    return null;
                }
                double minX = points.stream().mapToDouble(point -> point[0]).min().orElseThrow();
                double minY = points.stream().mapToDouble(point -> point[1]).min().orElseThrow();
                x = minX;
                y = minY;
                width = points.stream().mapToDouble(point -> point[0]).max().orElseThrow() - minX;
                height = points.stream().mapToDouble(point -> point[1]).max().orElseThrow() - minY;
            }
            case "polyline", "polygon" -> {
                List<Double> numbers = parseNumbers(attr(target, "points"));
                if (numbers == null || numbers.size() < 4) {
                    return null;
                }
                double minX = Double.POSITIVE_INFINITY;
                double maxX = Double.NEGATIVE_INFINITY;
                double minY = Double.POSITIVE_INFINITY;
                double maxY = Double.NEGATIVE_INFINITY;
                for (int index = 0; index < numbers.size(); index++) {
                    double value = numbers.get(index);
                    if (index % 2 == 0) {
                        minX = Math.min(minX, value);
                        maxX = Math.max(maxX, value);
                    } else {
                        minY = Math.min(minY, value);
                        maxY = Math.max(maxY, value);
                    }
                }
                x = minX;
                y = minY;
                width = maxX - minX;
                height = maxY - minY;
            }
            case "line" -> {
                double x1 = orDefault(boundsValue(target, "x1"), 0.0);
                double y1 = orDefault(boundsValue(target, "y1"), 0.0);
                double x2 = orDefault(boundsValue(target, "x2"), 0.0);
                double y2 = orDefault(boundsValue(target, "y2"), 0.0);
                x = Math.min(x1, x2);
                y = Math.min(y1, y2);
                width = Math.abs(x2 - x);
                height = Math.abs(y2 - y);
            }
            default -> {
                return null;
            }
        }
        return x != null && y != null && width != null && width > 0 && height != null && height > 0 && Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(width)
                && Double.isFinite(height) ? new Matrix(width, 0, 0, height, x, y) : null;
    }

    private static String clipProperty(XElement element, String propertyName) {
        String value = attr(element, propertyName);
        for (String declaration : splitNonEmpty(orDefault(attr(element, "style"), ""), ';')) {
            int separator = declaration.indexOf(':');
            if (separator >= 0 && NetText.trim(declaration.substring(0, separator)).equals(propertyName)) {
                value = NetText.trim(declaration.substring(separator + 1));
            }
        }
        return value;
    }

    // MARK: - Shapes

    private static void renderPath(XElement element, SvgStyle style, Matrix transform, StringBuilder content, List<String> reports, Function<String, String> alphaState,
            Map<String, XElement> ids, List<StyleRule> rules, SvgCallbacks callbacks, int depth) {
        String data = attr(element, "d");
        if (data == null || NetText.trim(data).isEmpty()) {
            return;
        }
        content.append("q\n");
        appendMatrix(content, transform);
        StringBuilder path = new StringBuilder();
        List<List<double[]>> subpaths = new ArrayList<>();
        buildPath(data, path, reports, subpaths);
        content.append(path);
        paint(content, style, alphaState, true);
        content.append("Q\n");
        // OF-B07: markers sit in the untransformed user space of the path.
        renderMarkers(element, style, transform, content, reports, ids, rules, markerVertices(subpaths), callbacks, depth);
    }

    private static void renderRect(XElement element, SvgStyle style, Matrix transform, StringBuilder content, Function<String, String> alphaState) {
        double x = orDefault(parseNumber(attr(element, "x")), 0.0);
        double y = orDefault(parseNumber(attr(element, "y")), 0.0);
        double width = orDefault(parseNumber(attr(element, "width")), 0.0);
        double height = orDefault(parseNumber(attr(element, "height")), 0.0);
        Double rx = parseNumber(attr(element, "rx"));
        Double ry = parseNumber(attr(element, "ry"));
        if (width <= 0 || height <= 0) {
            return;
        }
        content.append("q\n");
        appendMatrix(content, transform);
        if (rx != null && ry != null && rx > 0 && ry > 0) {
            appendRoundedRectangle(content, x, y, width, height, Math.min(rx, width / 2), Math.min(ry, height / 2));
        } else if (rx != null && rx > 0) {
            appendRoundedRectangle(content, x, y, width, height, Math.min(rx, width / 2), Math.min(rx, height / 2));
        } else {
            content.append(number(x)).append(' ').append(number(y)).append(' ').append(number(width)).append(' ').append(number(height)).append(" re\n");
        }
        paint(content, style, alphaState, true);
        content.append("Q\n");
    }

    private static void renderEllipse(XElement element, SvgStyle style, Matrix transform, StringBuilder content, Function<String, String> alphaState, boolean circle) {
        double centerX = orDefault(parseNumber(attr(element, "cx")), 0.0);
        double centerY = orDefault(parseNumber(attr(element, "cy")), 0.0);
        double radiusX;
        double radiusY;
        if (circle) {
            radiusX = orDefault(parseNumber(attr(element, "r")), 0.0);
            radiusY = radiusX;
        } else {
            radiusX = orDefault(parseNumber(attr(element, "rx")), 0.0);
            radiusY = orDefault(parseNumber(attr(element, "ry")), 0.0);
        }
        if (radiusX <= 0 || radiusY <= 0) {
            return;
        }
        content.append("q\n");
        appendMatrix(content, transform);
        appendEllipse(content, centerX, centerY, radiusX, radiusY);
        paint(content, style, alphaState, true);
        content.append("Q\n");
    }

    private static void renderLine(XElement element, SvgStyle style, Matrix transform, StringBuilder content, List<String> reports, Function<String, String> alphaState,
            Map<String, XElement> ids, List<StyleRule> rules, SvgCallbacks callbacks, int depth) {
        double x1 = orDefault(parseNumber(attr(element, "x1")), 0.0);
        double y1 = orDefault(parseNumber(attr(element, "y1")), 0.0);
        double x2 = orDefault(parseNumber(attr(element, "x2")), 0.0);
        double y2 = orDefault(parseNumber(attr(element, "y2")), 0.0);
        content.append("q\n");
        appendMatrix(content, transform);
        content.append(number(x1)).append(' ').append(number(y1)).append(" m\n");
        content.append(number(x2)).append(' ').append(number(y2)).append(" l\n");
        paint(content, style, alphaState, false);
        content.append("Q\n");
        renderMarkers(element, style, transform, content, reports, ids, rules,
                List.of(new SvgVertex(x1, y1, 0, 0, x2 - x1, y2 - y1, true, false), new SvgVertex(x2, y2, x2 - x1, y2 - y1, 0, 0, false, true)), callbacks, depth);
    }

    private static void renderPolyline(XElement element, SvgStyle style, Matrix transform, StringBuilder content, List<String> reports,
            Function<String, String> alphaState, boolean close, Map<String, XElement> ids, List<StyleRule> rules, SvgCallbacks callbacks, int depth) {
        List<Double> points = parseNumbers(attr(element, "points"));
        if (points == null || points.size() < 4) {
            return;
        }
        content.append("q\n");
        appendMatrix(content, transform);
        content.append(number(points.get(0))).append(' ').append(number(points.get(1))).append(" m\n");
        for (int index = 2; index + 1 < points.size(); index += 2) {
            content.append(number(points.get(index))).append(' ').append(number(points.get(index + 1))).append(" l\n");
        }
        if (close) {
            content.append("h\n");
        }
        paint(content, style, alphaState, true);
        content.append("Q\n");
        renderMarkers(element, style, transform, content, reports, ids, rules, coordinateVertices(points), callbacks, depth);
    }

    // MARK: - Painting

    private static void paint(StringBuilder content, SvgStyle style, Function<String, String> alphaState, boolean withFill) {
        Color fillColor = withFill && style.visible ? style.fill : null;
        Color strokeColor = style.visible && style.strokeWidth > 0 ? style.stroke : null; // width 0 means no stroke
        if (fillColor == null && strokeColor == null) {
            content.append("n\n"); // end the path without painting (a path must be closed by an operator)
            return;
        }
        if (fillColor != null) {
            content.append(number(fillColor.red() / 255.0)).append(' ').append(number(fillColor.green() / 255.0)).append(' ').append(number(fillColor.blue() / 255.0))
                    .append(" rg\n");
        }
        if (strokeColor != null) {
            content.append(number(strokeColor.red() / 255.0)).append(' ').append(number(strokeColor.green() / 255.0)).append(' ').append(number(strokeColor.blue() / 255.0))
                    .append(" RG\n");
            content.append(number(style.strokeWidth)).append(" w\n");
            appendStrokeSettings(content, style);
        }
        // One graphics state carries both opacities: two separate ones would reset each other.
        double fillOpacity = fillColor == null ? 1 : style.fillOpacity * style.fillAlpha * style.groupOpacity;
        double strokeOpacity = strokeColor == null ? 1 : style.strokeOpacity * style.strokeAlpha * style.groupOpacity;
        if (fillOpacity < 1 || strokeOpacity < 1) {
            content.append('/').append(alphaState.apply("pair:" + number(fillOpacity) + ":" + number(strokeOpacity))).append(" gs\n");
        }
        if (fillColor != null && strokeColor != null) {
            content.append(style.evenOdd ? "B*\n" : "B\n");
        } else if (fillColor != null) {
            content.append(style.evenOdd ? "f*\n" : "f\n");
        } else {
            content.append("S\n");
        }
    }

    private static void appendStrokeSettings(StringBuilder content, SvgStyle style) {
        if (style.dashArray != null && style.dashArray.length > 0) {
            content.append('[');
            for (int index = 0; index < style.dashArray.length; index++) {
                if (index > 0) {
                    content.append(' ');
                }
                content.append(number(style.dashArray[index]));
            }
            content.append("] ").append(number(style.dashOffset)).append(" d\n");
        }
        if (style.lineCap != 0) {
            content.append(style.lineCap).append(" J\n");
        }
        if (style.lineJoin != 0) {
            content.append(style.lineJoin).append(" j\n");
        }
        if (style.miterLimit != 4) {
            content.append(number(style.miterLimit)).append(" M\n");
        }
    }

    private static void appendAlpha(StringBuilder content, Function<String, String> alphaState, String kind, double opacity) {
        if (opacity < 1) {
            content.append('/').append(alphaState.apply(kind + number(opacity))).append(" gs\n");
        }
    }

    // MARK: - Geometry

    private static void appendEllipse(StringBuilder content, double centerX, double centerY, double radiusX, double radiusY) {
        double kappaX = radiusX * ELLIPSE_KAPPA;
        double kappaY = radiusY * ELLIPSE_KAPPA;
        content.append(number(centerX + radiusX)).append(' ').append(number(centerY)).append(" m\n");
        appendCurve(content, centerX + radiusX, centerY + kappaY, centerX + kappaX, centerY + radiusY, centerX, centerY + radiusY);
        appendCurve(content, centerX - kappaX, centerY + radiusY, centerX - radiusX, centerY + kappaY, centerX - radiusX, centerY);
        appendCurve(content, centerX - radiusX, centerY - kappaY, centerX - kappaX, centerY - radiusY, centerX, centerY - radiusY);
        appendCurve(content, centerX + kappaX, centerY - radiusY, centerX + radiusX, centerY - kappaY, centerX + radiusX, centerY);
        content.append("h\n");
    }

    private static void appendRoundedRectangle(StringBuilder content, double x, double y, double width, double height, double radiusX, double radiusY) {
        double kappaX = radiusX * ELLIPSE_KAPPA;
        double kappaY = radiusY * ELLIPSE_KAPPA;
        content.append(number(x + radiusX)).append(' ').append(number(y)).append(" m\n");
        content.append(number(x + width - radiusX)).append(' ').append(number(y)).append(" l\n");
        appendCurve(content, x + width - radiusX + kappaX, y, x + width, y + radiusY - kappaY, x + width, y + radiusY);
        content.append(number(x + width)).append(' ').append(number(y + height - radiusY)).append(" l\n");
        appendCurve(content, x + width, y + height - radiusY + kappaY, x + width - radiusX + kappaX, y + height, x + width - radiusX, y + height);
        content.append(number(x + radiusX)).append(' ').append(number(y + height)).append(" l\n");
        appendCurve(content, x + radiusX - kappaX, y + height, x, y + height - radiusY + kappaY, x, y + height - radiusY);
        content.append(number(x)).append(' ').append(number(y + radiusY)).append(" l\n");
        appendCurve(content, x, y + radiusY - kappaY, x + radiusX - kappaX, y, x + radiusX, y);
        content.append("h\n");
    }

    private static void buildPath(String data, StringBuilder content, List<String> reports, List<List<double[]>> subpaths) {
        PathScanner scanner = new PathScanner(data);
        double currentX = 0.0;
        double currentY = 0.0;
        double startX = 0.0;
        double startY = 0.0;
        double lastControlX = 0.0;
        double lastControlY = 0.0;
        boolean hasControl = false;
        char previous = '\0';
        char command;
        while ((command = scanner.readCommand()) != '\0') {
            boolean relative = Character.getType(command) == Character.LOWERCASE_LETTER;
            char upper = Character.toUpperCase(command);
            boolean first = true;
            do {
                double[] n;
                switch (upper) {
                    case 'M' -> {
                        if ((n = scanner.readNumbers(2)) == null) {
                            return;
                        }
                        double x = n[0] + (relative ? currentX : 0);
                        double y = n[1] + (relative ? currentY : 0);
                        if (first) {
                            content.append(number(x)).append(' ').append(number(y)).append(" m\n");
                            currentX = x;
                            currentY = y;
                            startX = x;
                            startY = y;
                            if (subpaths != null) {
                                List<double[]> points = new ArrayList<>();
                                points.add(new double[] {x, y});
                                subpaths.add(points);
                            }
                        } else {
                            // Further pairs after a moveto are line commands.
                            content.append(number(x)).append(' ').append(number(y)).append(" l\n");
                            currentX = x;
                            currentY = y;
                        }
                    }
                    case 'L' -> {
                        if ((n = scanner.readNumbers(2)) == null) {
                            return;
                        }
                        double x = n[0] + (relative ? currentX : 0);
                        double y = n[1] + (relative ? currentY : 0);
                        content.append(number(x)).append(' ').append(number(y)).append(" l\n");
                        currentX = x;
                        currentY = y;
                    }
                    case 'H' -> {
                        if ((n = scanner.readNumbers(1)) == null) {
                            return;
                        }
                        double x = n[0] + (relative ? currentX : 0);
                        content.append(number(x)).append(' ').append(number(currentY)).append(" l\n");
                        currentX = x;
                    }
                    case 'V' -> {
                        if ((n = scanner.readNumbers(1)) == null) {
                            return;
                        }
                        double y = n[0] + (relative ? currentY : 0);
                        content.append(number(currentX)).append(' ').append(number(y)).append(" l\n");
                        currentY = y;
                    }
                    case 'C' -> {
                        if ((n = scanner.readNumbers(6)) == null) {
                            return;
                        }
                        double dx = relative ? currentX : 0;
                        double dy = relative ? currentY : 0;
                        double x2 = n[2] + dx;
                        double y2 = n[3] + dy;
                        double x = n[4] + dx;
                        double y = n[5] + dy;
                        appendCurve(content, n[0] + dx, n[1] + dy, x2, y2, x, y);
                        lastControlX = x2;
                        lastControlY = y2;
                        hasControl = true;
                        currentX = x;
                        currentY = y;
                    }
                    case 'S' -> {
                        if ((n = scanner.readNumbers(4)) == null) {
                            return;
                        }
                        double dx = relative ? currentX : 0;
                        double dy = relative ? currentY : 0;
                        double x2 = n[0] + dx;
                        double y2 = n[1] + dy;
                        double x = n[2] + dx;
                        double y = n[3] + dy;
                        boolean smooth = (previous == 'C' || previous == 'S') && hasControl;
                        double x1 = smooth ? 2 * currentX - lastControlX : currentX;
                        double y1 = smooth ? 2 * currentY - lastControlY : currentY;
                        appendCurve(content, x1, y1, x2, y2, x, y);
                        lastControlX = x2;
                        lastControlY = y2;
                        hasControl = true;
                        currentX = x;
                        currentY = y;
                    }
                    case 'Q' -> {
                        if ((n = scanner.readNumbers(4)) == null) {
                            return;
                        }
                        double dx = relative ? currentX : 0;
                        double dy = relative ? currentY : 0;
                        double qx = n[0] + dx;
                        double qy = n[1] + dy;
                        double x = n[2] + dx;
                        double y = n[3] + dy;
                        appendQuadratic(content, currentX, currentY, qx, qy, x, y);
                        lastControlX = qx;
                        lastControlY = qy;
                        hasControl = true;
                        currentX = x;
                        currentY = y;
                    }
                    case 'T' -> {
                        if ((n = scanner.readNumbers(2)) == null) {
                            return;
                        }
                        double x = n[0] + (relative ? currentX : 0);
                        double y = n[1] + (relative ? currentY : 0);
                        boolean smooth = (previous == 'Q' || previous == 'T') && hasControl;
                        double qx = smooth ? 2 * currentX - lastControlX : currentX;
                        double qy = smooth ? 2 * currentY - lastControlY : currentY;
                        appendQuadratic(content, currentX, currentY, qx, qy, x, y);
                        lastControlX = qx;
                        lastControlY = qy;
                        hasControl = true;
                        currentX = x;
                        currentY = y;
                    }
                    case 'A' -> {
                        if ((n = scanner.readNumbers(7)) == null) {
                            return;
                        }
                        double x = n[5] + (relative ? currentX : 0);
                        double y = n[6] + (relative ? currentY : 0);
                        appendArc(content, currentX, currentY, n[0], n[1], n[2], n[3] != 0, n[4] != 0, x, y);
                        currentX = x;
                        currentY = y;
                    }
                    case 'Z' -> {
                        content.append("h\n");
                        currentX = startX;
                        currentY = startY;
                        hasControl = false;
                    }
                    default -> {
                        reports.add("SVG: an unknown path command was ignored.");
                        return;
                    }
                }
                // The on-curve point of the segment, for markers.
                if (subpaths != null && !subpaths.isEmpty() && "LHVCSQTA".indexOf(upper) >= 0) {
                    List<double[]> points = subpaths.get(subpaths.size() - 1);
                    if (points.isEmpty() || points.get(points.size() - 1)[0] != currentX || points.get(points.size() - 1)[1] != currentY) {
                        points.add(new double[] {currentX, currentY});
                    }
                }
                first = false;
                previous = upper; // per segment, so a repeated S/T reflects its own predecessor
            } while (upper != 'Z' && scanner.peekNumber()); // every command except Z repeats while coordinates follow (SVG 1.1, 8.3.2)
        }
    }

    private static List<SvgVertex> markerVertices(List<List<double[]>> subpaths) {
        List<SvgVertex> vertices = new ArrayList<>();
        for (List<double[]> points : subpaths) {
            vertices.addAll(subpathVertices(points));
        }
        return vertices;
    }

    private static List<SvgVertex> subpathVertices(List<double[]> points) {
        List<SvgVertex> vertices = new ArrayList<>();
        if (points.size() < 2) {
            return vertices;
        }
        for (int index = 0; index < points.size(); index++) {
            double[] point = points.get(index);
            double[] previousPoint = index == 0 ? points.get(0) : points.get(index - 1);
            double[] next = index == points.size() - 1 ? point : points.get(index + 1);
            double inX = index == 0 ? points.get(1)[0] - points.get(0)[0] : point[0] - previousPoint[0];
            double inY = index == 0 ? points.get(1)[1] - points.get(0)[1] : point[1] - previousPoint[1];
            double outX = index == points.size() - 1 ? inX : next[0] - point[0];
            double outY = index == points.size() - 1 ? inY : next[1] - point[1];
            vertices.add(new SvgVertex(point[0], point[1], inX, inY, outX, outY, index == 0, index == points.size() - 1));
        }
        return vertices;
    }

    private static List<SvgVertex> coordinateVertices(List<Double> coordinates) {
        List<double[]> points = new ArrayList<>();
        for (int index = 0; index + 1 < coordinates.size(); index += 2) {
            points.add(new double[] {coordinates.get(index), coordinates.get(index + 1)});
        }
        return subpathVertices(points);
    }

    private static void appendCurve(StringBuilder content, double x1, double y1, double x2, double y2, double x, double y) {
        content.append(number(x1)).append(' ').append(number(y1)).append(' ').append(number(x2)).append(' ').append(number(y2)).append(' ').append(number(x)).append(' ')
                .append(number(y)).append(" c\n");
    }

    private static void appendQuadratic(StringBuilder content, double startX, double startY, double controlX, double controlY, double endX, double endY) {
        double x1 = startX + 2.0 / 3.0 * (controlX - startX);
        double y1 = startY + 2.0 / 3.0 * (controlY - startY);
        double x2 = endX + 2.0 / 3.0 * (controlX - endX);
        double y2 = endY + 2.0 / 3.0 * (controlY - endY);
        appendCurve(content, x1, y1, x2, y2, endX, endY);
    }

    private static void appendArc(StringBuilder content, double startX, double startY, double radiusX, double radiusY, double rotation, boolean largeArc, boolean sweep,
            double endX, double endY) {
        if (radiusX == 0 || radiusY == 0) {
            // A degenerate arc is a straight line.
            content.append(number(endX)).append(' ').append(number(endY)).append(" l\n");
            return;
        }
        double radians = rotation * Math.PI / 180.0;
        double cosRotation = Math.cos(radians);
        double sinRotation = Math.sin(radians);
        // Endpoint to center parameterization (SVG 1.1, appendix F.6.5).
        double dx = (startX - endX) / 2.0;
        double dy = (startY - endY) / 2.0;
        double x1 = cosRotation * dx + sinRotation * dy;
        double y1 = -sinRotation * dx + cosRotation * dy;
        double lambda = (x1 * x1) / (radiusX * radiusX) + (y1 * y1) / (radiusY * radiusY);
        if (lambda > 1) {
            double scale = Math.sqrt(lambda);
            radiusX *= scale;
            radiusY *= scale;
        }
        double sign = largeArc == sweep ? -1.0 : 1.0;
        double numerator = radiusX * radiusX * radiusY * radiusY - radiusX * radiusX * y1 * y1 - radiusY * radiusY * x1 * x1;
        double denominator = radiusX * radiusX * y1 * y1 + radiusY * radiusY * x1 * x1;
        double coefficient = denominator == 0 ? 0 : sign * Math.sqrt(Math.max(0, numerator / denominator));
        double centerXPrime = coefficient * (radiusX * y1 / radiusY);
        double centerYPrime = -coefficient * (radiusY * x1 / radiusX);
        double centerX = cosRotation * centerXPrime - sinRotation * centerYPrime + (startX + endX) / 2.0;
        double centerY = sinRotation * centerXPrime + cosRotation * centerYPrime + (startY + endY) / 2.0;
        double startAngle = Math.atan2((y1 - centerYPrime) / radiusY, (x1 - centerXPrime) / radiusX);
        double endAngle = Math.atan2((-y1 - centerYPrime) / radiusY, (-x1 - centerXPrime) / radiusX);
        double delta = endAngle - startAngle;
        if (!sweep && delta > 0) {
            delta -= 2 * Math.PI;
        } else if (sweep && delta < 0) {
            delta += 2 * Math.PI;
        }
        int segments = (int) Math.ceil(Math.abs(delta) / (Math.PI / 2));
        if (segments < 1) {
            segments = 1;
        }
        double deltaAngle = delta / segments;
        double alpha = 4.0 / 3.0 * Math.tan(deltaAngle / 4.0);
        double angle = startAngle;
        double pointX = startX;
        double pointY = startY;
        for (int segment = 0; segment < segments; segment++) {
            double nextAngle = angle + deltaAngle;
            double cosA = Math.cos(angle);
            double sinA = Math.sin(angle);
            double cosB = Math.cos(nextAngle);
            double sinB = Math.sin(nextAngle);
            double nextX = centerX + cosRotation * radiusX * cosB - sinRotation * radiusY * sinB;
            double nextY = centerY + sinRotation * radiusX * cosB + cosRotation * radiusY * sinB;
            double derivativeX1 = -cosRotation * radiusX * sinA - sinRotation * radiusY * cosA;
            double derivativeY1 = -sinRotation * radiusX * sinA + cosRotation * radiusY * cosA;
            double derivativeX2 = -cosRotation * radiusX * sinB - sinRotation * radiusY * cosB;
            double derivativeY2 = -sinRotation * radiusX * sinB + cosRotation * radiusY * cosB;
            appendCurve(content, pointX + alpha * derivativeX1, pointY + alpha * derivativeY1, nextX - alpha * derivativeX2, nextY - alpha * derivativeY2, nextX, nextY);
            pointX = nextX;
            pointY = nextY;
            angle = nextAngle;
        }
    }

    // MARK: - Transformations

    /** An affine matrix; equality as in .NET (doubles compared with ==, NaN equal to NaN). */
    private record Matrix(double a, double b, double c, double d, double e, double f) {
        static final Matrix IDENTITY = new Matrix(1, 0, 0, 1, 0, 0);

        static Matrix multiply(Matrix left, Matrix right) {
            return new Matrix(left.a * right.a + left.c * right.b, left.b * right.a + left.d * right.b, left.a * right.c + left.c * right.d,
                    left.b * right.c + left.d * right.d, left.a * right.e + left.c * right.f + left.e, left.b * right.e + left.d * right.f + left.f);
        }

        private static boolean same(double x, double y) {
            return x == y || (Double.isNaN(x) && Double.isNaN(y));
        }

        boolean sameAs(Matrix other) {
            return same(a, other.a) && same(b, other.b) && same(c, other.c) && same(d, other.d) && same(e, other.e) && same(f, other.f);
        }
    }

    private static void appendMatrix(StringBuilder content, Matrix matrix) {
        if (matrix.sameAs(Matrix.IDENTITY)) {
            return;
        }
        content.append(number(matrix.a())).append(' ').append(number(matrix.b())).append(' ').append(number(matrix.c())).append(' ').append(number(matrix.d())).append(' ')
                .append(number(matrix.e())).append(' ').append(number(matrix.f())).append(" cm\n");
    }

    private static Matrix readTransform(String value, List<String> reports) {
        if (value == null || NetText.trim(value).isEmpty()) {
            return Matrix.IDENTITY;
        }
        Matrix result = Matrix.IDENTITY;
        int position = 0;
        String text = value;
        while (position < text.length()) {
            while (position < text.length() && (NetChar.isWhiteSpace(text.charAt(position)) || text.charAt(position) == ',')) {
                position++;
            }
            int nameStart = position;
            while (position < text.length() && Character.isLetter(text.charAt(position))) {
                position++;
            }
            if (nameStart == position) {
                break;
            }
            String transformName = text.substring(nameStart, position);
            while (position < text.length() && NetChar.isWhiteSpace(text.charAt(position))) {
                position++;
            }
            if (position >= text.length() || text.charAt(position) != '(') {
                break;
            }
            int end = text.indexOf(')', position);
            if (end < 0) {
                break;
            }
            List<Double> arguments = parseNumbers(text.substring(position + 1, end));
            if (arguments == null) {
                arguments = List.of();
            }
            position = end + 1;
            Matrix matrix = switch (transformName) {
                case "translate" -> arguments.size() >= 1 ? new Matrix(1, 0, 0, 1, arguments.get(0), arguments.size() > 1 ? arguments.get(1) : 0) : Matrix.IDENTITY;
                case "scale" -> arguments.size() >= 1 ? new Matrix(arguments.get(0), 0, 0, arguments.size() > 1 ? arguments.get(1) : arguments.get(0), 0, 0) : Matrix.IDENTITY;
                case "rotate" -> arguments.size() >= 1 ? rotate(arguments) : Matrix.IDENTITY;
                case "matrix" -> arguments.size() >= 6 ? new Matrix(arguments.get(0), arguments.get(1), arguments.get(2), arguments.get(3), arguments.get(4), arguments.get(5))
                        : Matrix.IDENTITY;
                case "skewX" -> arguments.size() >= 1 ? new Matrix(1, 0, Math.tan(arguments.get(0) * Math.PI / 180.0), 1, 0, 0) : Matrix.IDENTITY;
                case "skewY" -> arguments.size() >= 1 ? new Matrix(1, Math.tan(arguments.get(0) * Math.PI / 180.0), 0, 1, 0, 0) : Matrix.IDENTITY;
                default -> Matrix.IDENTITY;
            };
            if (matrix.sameAs(Matrix.IDENTITY) && !transformName.equals("matrix")) {
                reports.add("SVG: the transformation '" + transformName + "' is not supported.");
            }
            Matrix combined = Matrix.multiply(result, matrix);
            if (!Double.isFinite(combined.a()) || !Double.isFinite(combined.b()) || !Double.isFinite(combined.c()) || !Double.isFinite(combined.d())
                    || !Double.isFinite(combined.e()) || !Double.isFinite(combined.f())) {
                reports.add("SVG: a transformation exceeds the supported numeric range.");
                return Matrix.IDENTITY;
            }
            result = combined;
        }
        return result;
    }

    private static Matrix rotate(List<Double> arguments) {
        double radians = arguments.get(0) * Math.PI / 180.0;
        double cos = Math.cos(radians);
        double sin = Math.sin(radians);
        if (arguments.size() < 3) {
            return new Matrix(cos, sin, -sin, cos, 0, 0);
        }
        double centerX = arguments.get(1);
        double centerY = arguments.get(2);
        return Matrix.multiply(Matrix.multiply(new Matrix(1, 0, 0, 1, centerX, centerY), new Matrix(cos, sin, -sin, cos, 0, 0)), new Matrix(1, 0, 0, 1, -centerX, -centerY));
    }

    // MARK: - Style attributes

    private static void applyStyle(SvgStyle style, String propertyName, String rawValue, List<String> reports) {
        if (rawValue == null) {
            return;
        }
        String value = NetText.trim(rawValue);
        switch (propertyName) {
            case "font-family" -> {
                String family = NetText.trim(value.split(",", -1)[0]);
                int start = 0;
                int end = family.length();
                while (start < end && (family.charAt(start) == '\'' || family.charAt(start) == '"')) {
                    start++;
                }
                while (end > start && (family.charAt(end - 1) == '\'' || family.charAt(end - 1) == '"')) {
                    end--;
                }
                style.fontFamily = family.substring(start, end);
            }
            case "font-size" -> {
                String[] unit = new String[1];
                Double fontSize = readNumberPrefix(value, unit);
                double factor = switch (NetText.trim(unit[0])) {
                    case "", "px" -> 1;
                    case "pt" -> 96.0 / 72;
                    case "pc" -> 16;
                    case "in" -> 96;
                    case "cm" -> 96.0 / 2.54;
                    case "mm" -> 96.0 / 25.4;
                    case "em" -> style.fontSize;
                    case "%" -> style.fontSize / 100;
                    default -> 0;
                };
                Double resolvedSize = fontSize == null ? null : fontSize * factor;
                if (resolvedSize != null && resolvedSize > 0 && Double.isFinite(resolvedSize)) {
                    style.fontSize = resolvedSize;
                } else {
                    reports.add("SVG: font size '" + value + "' is not supported.");
                }
            }
            case "font-weight" -> {
                Integer weight = NetFormat.tryParseInt(value);
                if (value.equals("bold") || (weight != null && weight >= 600)) {
                    style.fontBold = true;
                } else if (value.equals("normal") || weight != null) {
                    style.fontBold = false;
                } else {
                    reports.add("SVG: font weight '" + value + "' is not supported.");
                }
            }
            case "font-style" -> {
                if (value.equals("normal") || value.equals("italic") || value.equals("oblique")) {
                    style.fontItalic = !value.equals("normal");
                } else {
                    reports.add("SVG: font style '" + value + "' is not supported.");
                }
            }
            case "text-anchor" -> {
                if (value.equals("start") || value.equals("middle") || value.equals("end")) {
                    style.textAnchor = value;
                } else {
                    reports.add("SVG: text anchor '" + value + "' is not supported.");
                }
            }
            case "letter-spacing", "word-spacing" -> {
                if (!(value.equals("normal") || value.equals("0") || value.equals("0px"))) {
                    reports.add("SVG: " + propertyName + " is not supported.");
                }
            }
            case "clip-path" -> style.clipPath = value.equals("none") ? null : value;
            case "filter" -> {
                // A filter needs a second rendering pass: the shape is drawn without it.
                if (!value.equals("none")) {
                    reports.add("SVG: the filter '" + value + "' is not applied.");
                }
            }
            case "mask" -> style.mask = value.equals("none") ? null : reference(value); // OF-B07: a luminance soft mask
            case "marker", "marker-start", "marker-mid", "marker-end" -> {
                // Drawn with the shape (renderMarkers); a missing target is reported there.
            }
            case "fill" -> {
                if (value.startsWith("url(#") && value.endsWith(")")) {
                    style.fillGradient = value.substring(5, value.length() - 1);
                    style.fill = null;
                    style.fillAlpha = 1;
                } else {
                    style.fillGradient = null;
                    double[] alpha = {1};
                    style.fill = parseColor(value, reports, alpha);
                    style.fillAlpha = alpha[0];
                }
            }
            case "stroke" -> {
                if (value.startsWith("url(#") && value.endsWith(")")) {
                    // OF-B07: the paint server is applied to the stroke through an alpha mask.
                    style.strokePaint = reference(value);
                    style.stroke = null;
                    style.strokeAlpha = 1;
                } else {
                    double[] alpha = {1};
                    style.stroke = parseColor(value, reports, alpha);
                    style.strokeAlpha = alpha[0];
                }
            }
            case "display" -> style.displayNone = value.equalsIgnoreCase("none");
            case "visibility" -> style.visible = !(value.equalsIgnoreCase("hidden") || value.equalsIgnoreCase("collapse"));
            case "stroke-width" -> {
                Double width = parseNumber(value);
                if (width != null && width >= 0) {
                    style.strokeWidth = width;
                }
            }
            case "stroke-dasharray" -> style.dashArray = parseDashArray(value, reports);
            case "stroke-dashoffset" -> {
                Double offset = parseNumber(value);
                if (offset != null && offset >= 0 && Double.isFinite(offset)) {
                    style.dashOffset = offset;
                } else {
                    reports.add("SVG: the stroke dash offset '" + value + "' is not supported.");
                }
            }
            case "stroke-linecap" -> {
                switch (value.toLowerCase(Locale.ROOT)) {
                    case "butt" -> style.lineCap = 0;
                    case "round" -> style.lineCap = 1;
                    case "square" -> style.lineCap = 2;
                    default -> reports.add("SVG: the stroke line cap '" + value + "' is not supported.");
                }
            }
            case "stroke-linejoin" -> {
                switch (value.toLowerCase(Locale.ROOT)) {
                    case "miter" -> style.lineJoin = 0;
                    case "round" -> style.lineJoin = 1;
                    case "bevel" -> style.lineJoin = 2;
                    default -> reports.add("SVG: the stroke line join '" + value + "' is not supported.");
                }
            }
            case "stroke-miterlimit" -> {
                Double miter = parseNumber(value);
                if (miter != null && miter >= 1 && Double.isFinite(miter)) {
                    style.miterLimit = miter;
                } else {
                    reports.add("SVG: the stroke miter limit '" + value + "' is not supported.");
                }
            }
            case "fill-rule" -> style.evenOdd = value.equalsIgnoreCase("evenodd");
            case "fill-opacity" -> {
                Double fillOpacity = parseOpacity(value);
                if (fillOpacity != null) {
                    style.fillOpacity = fillOpacity;
                }
            }
            case "stroke-opacity" -> {
                Double strokeOpacity = parseOpacity(value);
                if (strokeOpacity != null) {
                    style.strokeOpacity = strokeOpacity;
                }
            }
            case "opacity" -> {
                // OF-B07: a group with its own opacity becomes a transparency group; for an element it multiplies.
                Double elementOpacity = parseOpacity(value);
                if (elementOpacity != null) {
                    style.groupOpacity *= elementOpacity;
                    style.ownOpacity = style.ownOpacity != null ? style.ownOpacity * elementOpacity : elementOpacity;
                } else {
                    reports.add("SVG: the opacity '" + value + "' is not supported.");
                }
            }
            default -> {
            }
        }
    }

    private static SvgStyle readStyle(XElement element, SvgStyle inherited, List<String> reports, List<StyleRule> rules) {
        SvgStyle style = inherited.copy();
        style.clipPath = null;
        // A rule of a <style> element comes before the presentation attributes and before the inline style.
        if (!rules.isEmpty()) {
            String id = attr(element, "id");
            String classValue = attr(element, "class");
            List<String> classes = null;
            if (classValue != null) {
                classes = new ArrayList<>();
                for (String part : classValue.split("[ \t\n\r]", -1)) {
                    if (!part.isEmpty()) {
                        classes.add(part);
                    }
                }
            }
            for (StyleRule rule : rules) {
                if ((rule.tag() == null || isElement(element, rule.tag())) && (rule.id() == null || rule.id().equals(id))
                        && (rule.className() == null || (classes != null && classes.contains(rule.className())))) {
                    applyStyle(style, rule.name(), rule.value(), reports);
                }
            }
        }
        for (XAttribute attribute : element.attributes()) {
            if (attribute.isNamespaceDeclaration() || attribute.name().namespace() != XNamespace.NONE) {
                continue;
            }
            applyStyle(style, attribute.name().localName(), attribute.value(), reports);
        }
        String inline = attr(element, "style");
        if (inline != null && !NetText.trim(inline).isEmpty()) {
            for (String declaration : splitNonEmpty(inline, ';')) {
                int separator = declaration.indexOf(':');
                if (separator <= 0) {
                    continue;
                }
                applyStyle(style, NetText.trim(declaration.substring(0, separator)), NetText.trim(declaration.substring(separator + 1)), reports);
            }
        }
        return style;
    }

    private static boolean allHex(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (!NetChar.isAsciiHexDigit(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** A colour, or null for none or an unsupported value; {@code alpha[0]} receives its alpha. */
    private static Color parseColor(String value, List<String> reports, double[] alpha) {
        alpha[0] = 1;
        if (value.equalsIgnoreCase("none") || value.equalsIgnoreCase("transparent")) {
            return null;
        }
        if (value.equalsIgnoreCase("currentColor")) {
            return Color.BLACK;
        }
        if (value.startsWith("#")) {
            String hex = value.substring(1);
            if (hex.length() == 3 && allHex(hex)) {
                return new Color(Character.digit(hex.charAt(0), 16) * 17, Character.digit(hex.charAt(1), 16) * 17, Character.digit(hex.charAt(2), 16) * 17);
            }
            if (hex.length() == 6 && allHex(hex)) {
                return Color.fromHex(hex);
            }
            if (hex.length() == 8 && allHex(hex)) {
                alpha[0] = Integer.parseInt(hex.substring(6), 16) / 255.0;
                return Color.fromHex(hex.substring(0, 6));
            }
            reports.add("SVG: the color '" + value + "' is not supported.");
            return null;
        }
        int open = value.indexOf('(');
        if (open > 0 && value.endsWith(")")) {
            String function = NetText.trim(value.substring(0, open));
            if (function.equalsIgnoreCase("rgb") || function.equalsIgnoreCase("rgba")) {
                // rgb(255,0,0), rgb(100%,0%,0%), rgba(255,0,0,0.5); a fourth part is the alpha in both forms.
                String[] raw = value.substring(open + 1, value.length() - 1).split(",", -1);
                String[] parts = new String[raw.length];
                for (int i = 0; i < raw.length; i++) {
                    parts[i] = NetText.trim(raw[i]);
                }
                if (parts.length == 3 || parts.length == 4) {
                    Integer red = channel(parts[0]);
                    Integer green = channel(parts[1]);
                    Integer blue = channel(parts[2]);
                    if (red != null && green != null && blue != null && (parts.length == 3 || parseOpacity(parts[3]) != null)) {
                        alpha[0] = parts.length == 4 ? parseOpacity(parts[3]) : 1;
                        return new Color(red, green, blue);
                    }
                }
            }
        }
        Color named = NAMED_COLORS.get(value);
        if (named != null) {
            return named;
        }
        reports.add("SVG: the color '" + value + "' is not supported.");
        return null;
    }

    private static Integer channel(String part) {
        boolean percent = part.endsWith("%");
        Double value = NetFormat.tryParseDouble(percent ? part.substring(0, part.length() - 1) : part);
        if (value == null || !Double.isFinite(value)) {
            return null;
        }
        return (int) Math.rint(Math.clamp(percent ? value * 2.55 : value, 0, 255));
    }

    private static double[] parseDashArray(String value, List<String> reports) {
        if (value.isEmpty() || value.equalsIgnoreCase("none")) {
            return null;
        }
        List<Double> lengths = parseNumbers(value);
        if (lengths == null || lengths.isEmpty() || lengths.stream().anyMatch(length -> length < 0 || !Double.isFinite(length))) {
            reports.add("SVG: the stroke dash pattern '" + value + "' is not supported.");
            return null;
        }
        // A pattern of only zeros draws nothing; a PDF renderer would show a solid line instead.
        if (lengths.stream().allMatch(length -> length == 0)) {
            return null;
        }
        List<Double> pattern = new ArrayList<>(lengths);
        if (lengths.size() % 2 != 0) {
            pattern.addAll(lengths);
        }
        return pattern.stream().mapToDouble(Double::doubleValue).toArray();
    }

    private static Double parseOpacity(String value) {
        if (value.endsWith("%")) {
            Double percent = NetFormat.tryParseDouble(value.substring(0, value.length() - 1));
            if (percent != null && Double.isFinite(percent)) {
                return Math.clamp(percent / 100.0, 0, 1);
            }
        }
        Double number = NetFormat.tryParseDouble(value);
        if (number != null && Double.isFinite(number)) {
            return Math.clamp(number, 0, 1);
        }
        return null;
    }

    private static final Map<String, Color> NAMED_COLORS = namedColors();

    private static Map<String, Color> namedColors() {
        Map<String, Color> colors = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        colors.put("black", Color.BLACK);
        colors.put("white", Color.WHITE);
        colors.put("red", new Color(255, 0, 0));
        colors.put("green", new Color(0, 128, 0));
        colors.put("lime", new Color(0, 255, 0));
        colors.put("blue", new Color(0, 0, 255));
        colors.put("yellow", new Color(255, 255, 0));
        colors.put("cyan", new Color(0, 255, 255));
        colors.put("aqua", new Color(0, 255, 255));
        colors.put("magenta", new Color(255, 0, 255));
        colors.put("fuchsia", new Color(255, 0, 255));
        colors.put("gray", new Color(128, 128, 128));
        colors.put("grey", new Color(128, 128, 128));
        colors.put("silver", new Color(192, 192, 192));
        colors.put("maroon", new Color(128, 0, 0));
        colors.put("olive", new Color(128, 128, 0));
        colors.put("navy", new Color(0, 0, 128));
        colors.put("teal", new Color(0, 128, 128));
        colors.put("purple", new Color(128, 0, 128));
        colors.put("orange", new Color(255, 165, 0));
        colors.put("pink", new Color(255, 192, 203));
        colors.put("brown", new Color(165, 42, 42));
        return colors;
    }

    // MARK: - Numbers and lengths

    private enum LengthUnit {
        PIXEL,
        POINT,
        MILLIMETER,
        CENTIMETER,
        INCH,
        PICA
    }

    private static double parseLength(String value, List<String> reports, String lengthName, LengthUnit unit) {
        String text = NetText.trim(value);
        if (text.endsWith("%")) {
            // Percentages need a reference size that is not known here.
            reports.add("SVG: the relative length '" + lengthName + "' is not supported.");
            return 0;
        }
        String[] rest = new String[1];
        Double number = readNumberPrefix(text, rest);
        if (number == null) {
            reports.add("SVG: the length '" + value + "' is not valid.");
            return 0;
        }
        double factor = unit == null ? 72.0 / PIXELS_PER_INCH : switch (unit) {
            case POINT -> 1.0;
            case MILLIMETER -> 72.0 / 25.4;
            case CENTIMETER -> 72.0 / 2.54;
            case INCH -> 72.0;
            case PICA -> 12.0;
            default -> 72.0 / PIXELS_PER_INCH;
        };
        String suffix = NetText.trim(rest[0]).toLowerCase(Locale.ROOT);
        switch (suffix) {
            case "", "px" -> {
            }
            case "pt" -> factor = 1.0;
            case "mm" -> factor = 72.0 / 25.4;
            case "cm" -> factor = 72.0 / 2.54;
            case "in" -> factor = 72.0;
            case "pc" -> factor = 12.0;
            default -> reports.add("SVG: the unit '" + suffix + "' is not supported.");
        }
        double points = number * factor;
        return unit == LengthUnit.PIXEL ? points * PIXELS_PER_INCH / 72.0 : points;
    }

    /** The number at the start of a text; {@code rest[0]} receives the text after it (the whole text without a number). */
    private static Double readNumberPrefix(String text, String[] rest) {
        int[] end = new int[1];
        Double number = readNumberAt(text, 0, end);
        rest[0] = number == null ? text : text.substring(end[0]);
        return number;
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static Double readNumberAt(String text, int start, int[] end) {
        int position = start;
        if (position < text.length() && (text.charAt(position) == '-' || text.charAt(position) == '+')) {
            position++;
        }
        int digitsStart = position;
        boolean seenDot = false;
        while (position < text.length() && (isAsciiDigit(text.charAt(position)) || (text.charAt(position) == '.' && !seenDot))) {
            seenDot |= text.charAt(position) == '.';
            position++;
        }
        if (position == digitsStart || (position == digitsStart + 1 && seenDot)) {
            end[0] = start;
            return null;
        }
        // An exponent belongs to the number (SVG path numbers allow it).
        if (position < text.length() && (text.charAt(position) == 'e' || text.charAt(position) == 'E')) {
            int exponent = position;
            position++;
            if (position < text.length() && (text.charAt(position) == '+' || text.charAt(position) == '-')) {
                position++;
            }
            int digits = position;
            while (position < text.length() && isAsciiDigit(text.charAt(position))) {
                position++;
            }
            if (position == digits) {
                position = exponent;
            }
        }
        Double value = NetFormat.tryParseDouble(text.substring(start, position));
        if (value != null && Double.isFinite(value)) {
            end[0] = position;
            return value;
        }
        end[0] = start;
        return null;
    }

    private static Double parseNumber(String value) {
        return value == null ? null : readNumberPrefix(NetText.trim(value), new String[1]);
    }

    private static List<Double> parseNumbers(String value) {
        if (value == null || NetText.trim(value).isEmpty()) {
            return null;
        }
        List<Double> numbers = new ArrayList<>();
        int position = 0;
        int[] end = new int[1];
        while (position < value.length()) {
            while (position < value.length() && (NetChar.isWhiteSpace(value.charAt(position)) || value.charAt(position) == ',')) {
                position++;
            }
            if (position >= value.length()) {
                break;
            }
            Double number = readNumberAt(value, position, end);
            position = end[0];
            if (number == null) {
                return null;
            }
            numbers.add(number);
        }
        return numbers;
    }

    /** {@code value.ToString("0.####")}; overflowing arithmetic must not write "Infinity" or "NaN". */
    private static String number(double value) {
        if (!Double.isFinite(value) || Math.abs(value) < 0.00005) {
            value = 0;
        }
        return NetFormat.fixed(value, 4);
    }

    private static boolean isElement(XElement element, String localName) {
        return element.name().localName().equals(localName);
    }

    /** Reads the commands and numbers of path data. */
    private static final class PathScanner {
        private final String text;
        private int position;

        PathScanner(String text) {
            this.text = text;
        }

        /** The next command letter, or '\0' at the end or before something else. */
        char readCommand() {
            while (position < text.length()) {
                char character = text.charAt(position);
                if (NetChar.isWhiteSpace(character) || character == ',') {
                    position++;
                    continue;
                }
                if (Character.isLetter(character)) {
                    position++;
                    return character;
                }
                return '\0';
            }
            return '\0';
        }

        /** {@code count} numbers, or null as soon as one is missing. */
        double[] readNumbers(int count) {
            double[] values = new double[count];
            for (int i = 0; i < count; i++) {
                Double value = readNumber();
                if (value == null) {
                    return null;
                }
                values[i] = value;
            }
            return values;
        }

        private Double readNumber() {
            while (position < text.length()) {
                char character = text.charAt(position);
                if (NetChar.isWhiteSpace(character) || character == ',') {
                    position++;
                    continue;
                }
                break;
            }
            if (position >= text.length()) {
                return null;
            }
            int[] end = new int[1];
            Double number = readNumberAt(text, position, end);
            if (number == null) {
                return null;
            }
            position = end[0];
            return number;
        }

        boolean peekNumber() {
            int at = position;
            while (at < text.length()) {
                char character = text.charAt(at);
                if (NetChar.isWhiteSpace(character) || character == ',') {
                    at++;
                    continue;
                }
                break;
            }
            if (at >= text.length()) {
                return false;
            }
            char next = text.charAt(at);
            return Character.isDigit(next) || next == '-' || next == '+' || next == '.';
        }
    }
}
