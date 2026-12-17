package com.maganati.reglet.internal;

import com.maganati.reglet.ImageException;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.internal.Metafile.Box;
import com.maganati.reglet.internal.Metafile.Brush;
import com.maganati.reglet.internal.Metafile.Font;
import com.maganati.reglet.internal.Metafile.Pen;
import com.maganati.reglet.internal.Metafile.Point;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Plays GDI drawing calls in logical coordinates into SVG in output coordinates (device pixels for EMF, the placeable
 * bounds for WMF). Arcs and ellipses become Bézier curves before the transformation, so every mapping, sheared or not,
 * stays exact.
 */
final class MetafileCanvas {
    private static final int MAX_CLIPS = 16;
    private static final int MAX_SAVED = 1024;
    private static final String SYMBOL_UPPER = "ΑΒΧΔΕΦΓΗΙϑΚΛΜΝΟΠΘΡΣΤΥςΩΞΨΖ";
    private static final String SYMBOL_LOWER = "αβχδεφγηιϕκλμνοπθρστυϖωξψζ";

    private final StringBuilder body = new StringBuilder();
    private final StringBuilder defs = new StringBuilder();
    private final Set<String> reported = new HashSet<>();
    private final Deque<MetafileState> saved = new ArrayDeque<>();
    private final Map<String, String> hatches = new HashMap<>();
    private final Consumer<String> warn;
    private final ReaderGuard.MediaBudget media;
    private final double viewX;
    private final double viewY;
    private final double viewWidth;
    private final double viewHeight;
    private final double widthPoints;
    private final double heightPoints;
    /** One device pixel in output units: the width of a cosmetic pen. */
    private final double devicePixel;
    private final double pixelsPerMmX;
    private final double pixelsPerMmY;
    private MetafileState state = new MetafileState();
    private List<String> openClip;
    private StringBuilder path;
    private boolean figure;
    private int ids;
    private long pixels;
    private int elements;
    private Box extent;

    /**
     * Creates a canvas.
     *
     * @param view the picture in output units: left, top, width and height
     * @param pixelsPerMmX device pixels a millimetre, for the fixed map modes of EMF
     * @param media the budget of the document the picture is read for; its bitmaps count against it
     */
    MetafileCanvas(Consumer<String> warn, double viewX, double viewY, double viewWidth, double viewHeight, double widthPoints, double heightPoints,
            double devicePixel, double pixelsPerMmX, double pixelsPerMmY, ReaderGuard.MediaBudget media) {
        this.warn = warn;
        this.viewX = viewX;
        this.viewY = viewY;
        this.viewWidth = viewWidth;
        this.viewHeight = viewHeight;
        this.widthPoints = widthPoints;
        this.heightPoints = heightPoints;
        this.devicePixel = devicePixel;
        this.pixelsPerMmX = pixelsPerMmX;
        this.pixelsPerMmY = pixelsPerMmY;
        this.media = media;
    }

    MetafileState state() {
        return state;
    }

    int elements() {
        return elements;
    }

    void report(String what) {
        if (reported.add(what)) {
            warn.accept(what);
        }
    }

    /** Stops a picture whose translation grows beyond the image size limit (the SVG must still be written). */
    void checkSize() {
        if ((long) body.length() + defs.length() + (path == null ? 0 : path.length()) > ResourceLimits.DEFAULT.maxImageBytes()) {
            throw new ImageException("The translated drawing exceeds the image size limit.");
        }
    }

    byte[] finish() {
        closeClipGroups();
        StringBuilder svg = new StringBuilder(body.length() + defs.length() + 256);
        svg.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(n(widthPoints)).append("pt\" height=\"")
            .append(n(heightPoints)).append("pt\" viewBox=\"").append(n(viewX)).append(' ').append(n(viewY)).append(' ')
            .append(n(viewWidth)).append(' ').append(n(viewHeight)).append("\" preserveAspectRatio=\"none\">\n");
        if (!defs.isEmpty()) {
            svg.append("<defs>\n").append(defs).append("</defs>\n");
        }
        return svg.append(body).append("</svg>\n").toString().getBytes(StandardCharsets.UTF_8);
    }

    // ---- state ----

    void save() {
        if (saved.size() >= MAX_SAVED) {
            report("device contexts saved too deeply are not kept");
            return;
        }
        saved.push(state.copy());
    }

    /** RestoreDC: a negative number counts back from the last save, a positive one names the save. */
    void restore(int which) {
        int count = which < 0 ? -which : saved.size() - which + 1;
        if (count <= 0 || count > saved.size()) {
            return;
        }
        for (int index = 0; index < count; index++) {
            state = saved.pop();
        }
    }

    Affine transform() {
        double scaleX;
        double scaleY;
        switch (state.mapMode) {
            case 2, 3, 4, 5, 6 -> {
                double unit = switch (state.mapMode) {
                    case 2 -> 0.1;
                    case 3 -> 0.01;
                    case 4 -> 0.254;
                    case 5 -> 0.0254;
                    default -> 0;
                };
                scaleX = state.mapMode == 6 ? pixelsPerMmX * 25.4 / 1440 : pixelsPerMmX * unit;
                scaleY = state.mapMode == 6 ? -pixelsPerMmY * 25.4 / 1440 : -pixelsPerMmY * unit;
            }
            case 7, 8 -> {
                scaleX = state.viewportWidth / state.windowWidth;
                scaleY = state.viewportHeight / state.windowHeight;
                if (state.mapMode == 7) {
                    double scale = Math.min(Math.abs(scaleX), Math.abs(scaleY));
                    scaleX = Math.copySign(scale, scaleX);
                    scaleY = Math.copySign(scale, scaleY);
                }
            }
            default -> {
                scaleX = 1;
                scaleY = 1;
            }
        }
        return new Affine(scaleX, 0, 0, scaleY, state.viewportX - state.windowX * scaleX, state.viewportY - state.windowY * scaleY).after(state.world);
    }

    // ---- clipping ----

    void resetClip() {
        state.clip = List.of();
    }

    void intersectClip(double left, double top, double right, double bottom) {
        addClip(rectanglePath(left, top, right, bottom), false, false);
    }

    void excludeClip(double left, double top, double right, double bottom) {
        addClip(outsidePath() + rectanglePath(left, top, right, bottom), true, false);
    }

    /** RGN_AND (1), RGN_DIFF (4) and RGN_COPY (5) with a path in output coordinates; the others are reported. */
    void clip(String outputPath, int mode, boolean evenOdd) {
        switch (mode) {
            case 1 -> addClip(outputPath, evenOdd, false);
            case 4 -> addClip(outsidePath() + outputPath, true, false);
            case 5 -> addClip(outputPath, evenOdd, true);
            default -> report("clipping regions combined by union or exclusive or are left out");
        }
    }

    private void addClip(String clip, boolean evenOdd, boolean replace) {
        if (!replace && state.clip.size() >= MAX_CLIPS) {
            report("more than 16 nested clipping regions are left out");
            return;
        }
        String id = "c" + ++ids;
        defs.append("<clipPath id=\"").append(id).append("\"><path d=\"").append(clip).append('"')
            .append(evenOdd ? " clip-rule=\"evenodd\"" : "").append("/></clipPath>\n");
        List<String> clips = new ArrayList<>(replace ? List.of() : state.clip);
        clips.add(id);
        state.clip = clips;
    }

    private String outsidePath() {
        double margin = 10 * Math.max(viewWidth, viewHeight);
        return rect(viewX - margin, viewY - margin, viewX + viewWidth + margin, viewY + viewHeight + margin);
    }

    private static String rect(double left, double top, double right, double bottom) {
        return "M" + n(left) + " " + n(top) + "H" + n(right) + "V" + n(bottom) + "H" + n(left) + "Z";
    }

    /** Rectangles in output coordinates (a region of an EMF clip) as one path. */
    static String regionPath(List<Box> rectangles) {
        return rectangles.stream().map(box -> rect(box.left(), box.top(), box.right(), box.bottom())).collect(Collectors.joining());
    }

    private void syncClip() {
        if (openClip == state.clip || openClip == null && state.clip.isEmpty()) {
            return;
        }
        closeClipGroups();
        for (String id : state.clip) {
            body.append("<g clip-path=\"url(#").append(id).append(")\">\n");
        }
        openClip = state.clip;
    }

    private void closeClipGroups() {
        if (openClip != null) {
            body.append("</g>\n".repeat(openClip.size()));
            openClip = null;
        }
    }

    // ---- paths ----

    void beginPath() {
        path = new StringBuilder();
        figure = false;
    }

    void abortPath() {
        path = null;
    }

    void closeFigure() {
        if (path != null && figure) {
            path.append('Z');
            figure = false;
        }
    }

    /** The path of the last bracket in output coordinates, taken (null without one). */
    String takePath() {
        String taken = path == null || path.isEmpty() ? null : path.toString();
        path = null;
        return taken;
    }

    void moveTo(double x, double y) {
        state.x = x;
        state.y = y;
        if (path != null) {
            path.append('M').append(point(x, y));
            figure = true;
        }
    }

    void lineTo(double x, double y) {
        polyTo(List.of(new Point(x, y)), false);
    }

    /** PolylineTo and PolyBezierTo: from the current position, which moves to the last point. */
    void polyTo(List<Point> points, boolean bezier) {
        if (points.isEmpty() || bezier && points.size() % 3 != 0) {
            return;
        }
        String segments = segments(points, 0, bezier);
        if (path != null) {
            startFigure();
            path.append(segments);
        } else {
            shape("M" + point(state.x, state.y) + segments, false, true);
        }
        Point last = points.get(points.size() - 1);
        state.x = last.x();
        state.y = last.y();
    }

    /** Polyline, Polygon, PolyBezier, PolyPolyline and PolyPolygon. */
    void poly(List<List<Point>> figures, boolean closed, boolean bezier) {
        StringBuilder result = new StringBuilder();
        for (List<Point> points : figures) {
            if (points.size() < 2 || bezier && (points.size() - 1) % 3 != 0) {
                continue;
            }
            result.append('M').append(point(points.get(0).x(), points.get(0).y())).append(segments(points, 1, bezier));
            if (closed) {
                result.append('Z');
            }
        }
        figure(result.toString(), closed);
    }

    /** PolyDraw: points with the types move (6), line (2) and Bézier (4, three at a time), each perhaps closing (1). */
    void polyDraw(List<Point> points, byte[] types) {
        boolean own = path == null;
        if (own) {
            // A line or curve first starts at the current position (startFigure).
            beginPath();
        }
        for (int index = 0; index < points.size(); index++) {
            int type = types[index] & 0xFE;
            if (type == 6) {
                moveTo(points.get(index).x(), points.get(index).y());
            } else if (type == 2) {
                lineTo(points.get(index).x(), points.get(index).y());
            } else if (type == 4 && index + 2 < points.size()) {
                polyTo(points.subList(index, index + 3), true);
                index += 2;
            } else {
                continue;
            }
            if ((types[index] & 1) != 0) {
                closeFigure();
            }
        }
        String drawn = own ? takePath() : null;
        if (drawn != null) {
            shape(drawn, false, true);
        }
    }

    void rectangle(double left, double top, double right, double bottom) {
        figure(rectanglePath(left, top, right, bottom), true);
    }

    void roundRectangle(double x1, double y1, double x2, double y2, double width, double height) {
        double left = Math.min(x1, x2);
        double right = Math.max(x1, x2);
        double top = Math.min(y1, y2);
        double bottom = Math.max(y1, y2);
        double rx = Math.min(Math.abs(width) / 2, (right - left) / 2);
        double ry = Math.min(Math.abs(height) / 2, (bottom - top) / 2);
        if (rx <= 0 || ry <= 0) {
            rectangle(left, top, right, bottom);
            return;
        }
        StringBuilder result = new StringBuilder();
        result.append('M').append(point(right - rx, top));
        arc(result, right - rx, top + ry, rx, ry, Math.PI / 2, -Math.PI / 2);
        result.append('L').append(point(right, bottom - ry));
        arc(result, right - rx, bottom - ry, rx, ry, 0, -Math.PI / 2);
        result.append('L').append(point(left + rx, bottom));
        arc(result, left + rx, bottom - ry, rx, ry, -Math.PI / 2, -Math.PI / 2);
        result.append('L').append(point(left, top + ry));
        arc(result, left + rx, top + ry, rx, ry, Math.PI, -Math.PI / 2);
        figure(result.append('Z').toString(), true);
    }

    void ellipse(double left, double top, double right, double bottom) {
        double cx = (left + right) / 2;
        double cy = (top + bottom) / 2;
        double rx = Math.abs(right - left) / 2;
        double ry = Math.abs(bottom - top) / 2;
        StringBuilder result = new StringBuilder();
        result.append('M').append(point(cx + rx, cy));
        arc(result, cx, cy, rx, ry, 0, 2 * Math.PI);
        figure(result.append('Z').toString(), true);
    }

    enum ArcKind { ARC, ARC_TO, CHORD, PIE }

    /** Arc, ArcTo, Chord and Pie: the radials through the start and end points cut the ellipse of the box. */
    void arc(ArcKind kind, double left, double top, double right, double bottom, double startX, double startY, double endX, double endY) {
        double cx = (left + right) / 2;
        double cy = (top + bottom) / 2;
        double rx = Math.abs(right - left) / 2;
        double ry = Math.abs(bottom - top) / 2;
        if (rx <= 0 || ry <= 0) {
            return;
        }
        double start = Math.atan2(-(startY - cy) / ry, (startX - cx) / rx);
        double end = Math.atan2(-(endY - cy) / ry, (endX - cx) / rx);
        double sweep = end - start;
        while (sweep <= 0) {
            sweep += 2 * Math.PI;
        }
        // Counterclockwise as seen on the page; a mirroring mapping turns the logical sense round.
        if (state.clockwise != transform().determinant() < 0) {
            sweep -= 2 * Math.PI;
            if (sweep == 0) {
                sweep = -2 * Math.PI;
            }
        }
        String first = point(cx + rx * Math.cos(start), cy - ry * Math.sin(start));
        StringBuilder result = new StringBuilder();
        if (kind == ArcKind.PIE) {
            result.append('M').append(point(cx, cy)).append('L').append(first);
        } else if (kind == ArcKind.ARC_TO) {
            if (path == null) {
                result.append('M').append(point(state.x, state.y));
            } else {
                startFigure();
            }
            result.append('L').append(first);
        } else {
            result.append('M').append(first);
        }
        arc(result, cx, cy, rx, ry, start, sweep);
        boolean closed = kind == ArcKind.CHORD || kind == ArcKind.PIE;
        if (closed) {
            result.append('Z');
        }
        if (kind == ArcKind.ARC_TO) {
            state.x = cx + rx * Math.cos(start + sweep);
            state.y = cy - ry * Math.sin(start + sweep);
            if (path != null) {
                path.append(result);
                return;
            }
        }
        figure(result.toString(), closed);
    }

    /** AngleArc: a line from the current position to the start of a circular arc (degrees, counterclockwise). */
    void angleArc(double cx, double cy, double radius, double startDegrees, double sweepDegrees) {
        double start = startDegrees * Math.PI / 180;
        double sweep = Math.clamp(sweepDegrees, -360.0, 360.0) * Math.PI / 180;
        if (transform().determinant() < 0) {
            start = -start;
            sweep = -sweep;
        }
        StringBuilder result = new StringBuilder();
        String first = point(cx + radius * Math.cos(start), cy - radius * Math.sin(start));
        if (path == null) {
            result.append('M').append(point(state.x, state.y));
        } else {
            startFigure();
        }
        result.append('L').append(first);
        arc(result, cx, cy, radius, radius, start, sweep);
        state.x = cx + radius * Math.cos(start + sweep);
        state.y = cy - radius * Math.sin(start + sweep);
        if (path != null) {
            path.append(result);
        } else {
            shape(result.toString(), false, true);
        }
    }

    /** SetPixel: one device pixel of a colour. */
    void pixel(double x, double y, int color) {
        Affine transform = transform();
        emit("<rect x=\"" + n(transform.x(x, y)) + "\" y=\"" + n(transform.y(x, y)) + "\" width=\"" + n(devicePixel) + "\" height=\"" + n(devicePixel)
            + "\" fill=\"" + color(color) + "\"/>");
    }

    /** A rectangle filled with a brush or a colour and no outline (PatBlt, BitBlt without a source, FillRgn). */
    void fillArea(String outputPath, Brush brush) {
        String fill = fill(brush);
        if (fill != null) {
            emit("<path d=\"" + outputPath + "\" fill=\"" + fill + "\"/>");
        }
    }

    String rectanglePath(double left, double top, double right, double bottom) {
        return "M" + point(left, top) + "L" + point(right, top) + "L" + point(right, bottom) + "L" + point(left, bottom) + "Z";
    }

    private void figure(String drawn, boolean closed) {
        if (drawn.isEmpty()) {
            return;
        }
        if (path != null) {
            path.append(drawn);
            figure = !closed;
            return;
        }
        shape(drawn, closed, true);
    }

    private void startFigure() {
        if (!figure) {
            path.append('M').append(point(state.x, state.y));
            figure = true;
        }
    }

    private String segments(List<Point> points, int from, boolean bezier) {
        StringBuilder segments = new StringBuilder();
        for (int index = from; index < points.size(); index++) {
            segments.append(!bezier ? 'L' : (index - from) % 3 == 0 ? 'C' : ' ').append(point(points.get(index).x(), points.get(index).y()));
        }
        return segments.toString();
    }

    /** Bézier segments of at most a quarter turn along the ellipse (angles counterclockwise on a y-down page). */
    private void arc(StringBuilder result, double cx, double cy, double rx, double ry, double start, double sweep) {
        int parts = Math.max(1, (int) Math.ceil(Math.abs(sweep) / (Math.PI / 2) - 1e-9));
        double step = sweep / parts;
        double k = 4.0 / 3 * Math.tan(step / 4);
        for (int part = 0; part < parts; part++) {
            double a = start + part * step;
            double b = a + step;
            double ax = cx + rx * Math.cos(a);
            double ay = cy - ry * Math.sin(a);
            double bx = cx + rx * Math.cos(b);
            double by = cy - ry * Math.sin(b);
            result.append('C').append(point(ax - k * rx * Math.sin(a), ay - k * ry * Math.cos(a)))
                .append(' ').append(point(bx + k * rx * Math.sin(b), by + k * ry * Math.cos(b)))
                .append(' ').append(point(bx, by));
        }
    }

    // ---- painting ----

    /** A path filled with the brush and outlined with the pen (also FillPath, StrokePath and StrokeAndFillPath). */
    void shape(String drawn, boolean fill, boolean stroke) {
        String fillValue = fill ? fill(state.brush) : null;
        String strokeValue = stroke ? stroke(state.pen) : null;
        if (fillValue == null && strokeValue == null) {
            return;
        }
        StringBuilder element = new StringBuilder("<path d=\"").append(drawn).append("\" fill=\"").append(fillValue == null ? "none" : fillValue).append('"');
        if (fillValue != null) {
            element.append(state.evenOdd ? " fill-rule=\"evenodd\"" : " fill-rule=\"nonzero\"");
        }
        emit(element.append(strokeValue == null ? "" : strokeValue).append("/>").toString());
    }

    private String fill(Brush brush) {
        if (brush.style() == 0) {
            return color(brush.color());
        }
        if (brush.style() == 1) {
            return null;
        }
        if (brush.style() == 2 && brush.hatch() >= 0 && brush.hatch() <= 5) {
            return hatch(brush.hatch(), brush.color());
        }
        report("pattern brushes are left out");
        return null;
    }

    private String hatch(int style, int color) {
        String background = state.opaque ? color(state.backColor) : null;
        String key = style + ":" + color + ":" + background;
        String known = hatches.get(key);
        if (known != null) {
            return "url(#" + known + ")";
        }
        String id = "h" + ++ids;
        hatches.put(key, id);
        double size = 8 * devicePixel;
        String half = n(size / 2);
        String full = n(size);
        String lines = switch (style) {
            case 0 -> "M0 " + half + "H" + full;
            case 1 -> "M" + half + " 0V" + full;
            case 2 -> "M0 0L" + full + " " + full;
            case 3 -> "M0 " + full + "L" + full + " 0";
            case 4 -> "M0 " + half + "H" + full + "M" + half + " 0V" + full;
            default -> "M0 0L" + full + " " + full + "M0 " + full + "L" + full + " 0";
        };
        defs.append("<pattern id=\"").append(id).append("\" patternUnits=\"userSpaceOnUse\" width=\"").append(full)
            .append("\" height=\"").append(full).append("\">");
        if (background != null) {
            defs.append("<rect width=\"").append(full).append("\" height=\"").append(full).append("\" fill=\"").append(background).append("\"/>");
        }
        defs.append("<path d=\"").append(lines).append("\" fill=\"none\" stroke=\"").append(color(color))
            .append("\" stroke-width=\"").append(n(devicePixel)).append("\"/></pattern>\n");
        return "url(#" + id + ")";
    }

    private String stroke(Pen pen) {
        if (pen.isNull()) {
            return null;
        }
        double width = pen.cosmetic() || pen.width() <= 0 ? devicePixel : pen.width() * scale();
        StringBuilder result = new StringBuilder(" stroke=\"").append(color(pen.color())).append("\" stroke-width=\"").append(n(width)).append('"');
        result.append(" stroke-linecap=\"").append(switch (pen.style() & 0xF00) {
            case 0x100 -> "square";
            case 0x200 -> "butt";
            default -> "round";
        }).append('"');
        String join = switch (pen.style() & 0xF000) {
            case 0x1000 -> "bevel";
            case 0x2000 -> "miter";
            default -> "round";
        };
        result.append(" stroke-linejoin=\"").append(join).append('"');
        if (join.equals("miter")) {
            result.append(" stroke-miterlimit=\"").append(n(Math.max(1, state.miterLimit))).append('"');
        }
        // GDI draws cosmetic dashes in device pixels and geometric ones in multiples of the width.
        double unit = pen.cosmetic() || pen.width() <= 0 ? devicePixel : width;
        double[] dashes = switch (pen.style() & 0xF) {
            case 1 -> pen.cosmetic() ? new double[] {18, 6} : new double[] {3, 1};
            case 2 -> pen.cosmetic() ? new double[] {3, 3} : new double[] {1, 1};
            case 3 -> pen.cosmetic() ? new double[] {9, 6, 3, 6} : new double[] {3, 1, 1, 1};
            case 4 -> pen.cosmetic() ? new double[] {9, 3, 3, 3, 3, 3} : new double[] {3, 1, 1, 1, 1, 1};
            case 7 -> {
                double scale = scale();
                yield pen.dashes() == null ? null : Arrays.stream(pen.dashes()).map(value -> value * scale / unit).toArray();
            }
            default -> null;
        };
        if (dashes != null && Arrays.stream(dashes).anyMatch(value -> value > 0)) {
            result.append(" stroke-dasharray=\"")
                .append(Arrays.stream(dashes).mapToObj(value -> n(Math.max(0, value) * unit)).collect(Collectors.joining(" "))).append('"');
        }
        return result.toString();
    }

    /** The length scale of the current mapping (for pen widths). */
    private double scale() {
        return Math.sqrt(Math.abs(transform().determinant()));
    }

    private String color(int reference) {
        int value = reference;
        if (value >>> 24 == 1) {
            if (state.palette == null || (value & 0xFFFF) >= state.palette.length) {
                report("colours of a palette that is not selected are drawn black");
                return "#000000";
            }
            value = state.palette[value & 0xFFFF];
        }
        return String.format("#%02x%02x%02x", value & 0xFF, value >> 8 & 0xFF, value >> 16 & 0xFF);
    }

    private void emit(String element) {
        syncClip();
        body.append(element).append('\n');
        elements++;
    }

    private String point(double x, double y) {
        Affine transform = transform();
        double px = transform.x(x, y);
        double py = transform.y(x, y);
        track(px, py);
        return n(px) + " " + n(py);
    }

    /** The bounds, in output units, of what was drawn (the size of a WMF that sets no window); null for nothing. */
    Box extent() {
        return extent;
    }

    private void track(double x, double y) {
        if (Double.isFinite(x) && Double.isFinite(y)) {
            extent = extent == null ? new Box(x, y, x, y)
                : new Box(Math.min(extent.left(), x), Math.min(extent.top(), y), Math.max(extent.right(), x), Math.max(extent.bottom(), y));
        }
    }

    private static String n(double value) {
        return number(value, 3);
    }

    private static String n6(double value) {
        return number(value, 6);
    }

    private static String number(double value, int digits) {
        return Double.isFinite(value) ? NetFormat.fixed(NetMath.round(Math.clamp(value, -1e9, 1e9), digits) + 0.0, digits) : "0";
    }

    // ---- text ----

    /** The text of bytes in the code page of the selected font. */
    String decode(byte[] bytes) {
        int codePage = Charsets.codePage(state.font.charset());
        return Charsets.decode(codePage == 0 ? 1252 : codePage, bytes);
    }

    /**
     * ExtTextOut and TextOut at a reference point in logical units. {@code advances} are the cell widths (the text is
     * stretched to their sum), {@code rises} the vertical offsets of ETO_PDY; {@code opaque} is filled with the background
     * first, {@code clip} clips the text. All of them may be null.
     */
    void text(double x, double y, String text, double[] advances, double[] rises, Box opaque, Box clip) {
        List<String> clips = state.clip;
        if (clip != null) {
            intersectClip(clip.left(), clip.top(), clip.right(), clip.bottom());
        }
        if (opaque != null) {
            emit("<path d=\"" + rectanglePath(opaque.left(), opaque.top(), opaque.right(), opaque.bottom()) + "\" fill=\"" + color(state.backColor) + "\"/>");
        }
        List<Integer> kept = new ArrayList<>(text.length());
        String clean = clean(text, state.font, kept);
        if (!clean.isEmpty()) {
            drawText(x, y, clean, kept, text.length(), advances != null && advances.length >= text.length() ? advances : null, rises);
        }
        state.clip = clips;
    }

    private void drawText(double startX, double startY, String text, List<Integer> kept, int count, double[] advances, double[] rises) {
        Font font = state.font;
        Affine transform = transform();
        // shortcut: a positive height is the cell height, taken as 1.15 em, and the ascent and descent as 0.9 and 0.2 em (Arial); fine until a font's own metrics are wanted.
        double em = font.height() < 0 ? -font.height() : font.height() > 0 ? font.height() / 1.15 : 12 * devicePixel / Math.max(1e-9, scale());
        double sum = 0;
        boolean apart = false;
        if (advances != null) {
            for (int index = 0; index < count; index++) {
                sum += advances[index];
                // Widths that jump (backwards, or far beyond a glyph) and vertical offsets place each character on its own.
                apart |= advances[index] < 0 || advances[index] > 3 * em;
            }
            apart |= rises != null && Arrays.stream(rises).anyMatch(rise -> rise != 0);
        }
        double x = startX;
        double y = startY;
        if ((state.textAlign & 1) != 0) {
            // TA_UPDATECP: the text starts at the current position and moves it on (by half an em a character when the widths are not given).
            x = state.x;
            y = state.y;
            state.x += advances != null ? sum : 0.5 * em * text.length();
        }
        double baseline = switch (state.textAlign & 24) {
            case 24 -> 0;
            case 8 -> -0.2 * em;
            default -> 0.9 * em;
        };
        String anchor = switch (state.textAlign & 6) {
            case 6 -> "middle";
            case 2 -> "end";
            default -> "start";
        };
        // The glyphs stand upright on the page whatever the mapping mirrors; the escapement turns them counterclockwise.
        double mirror = transform.determinant() < 0 ? -1 : 1;
        Affine linear = new Affine(transform.a(), transform.b(), mirror * transform.c(), mirror * transform.d(), 0, 0);
        double angle = font.escapement() / 10.0 * Math.PI / 180;
        Affine matrix = linear.after(new Affine(Math.cos(angle), -Math.sin(angle), Math.sin(angle), Math.cos(angle), 0, 0));
        double originX = transform.x(x, y);
        double originY = transform.y(x, y);
        track(originX, originY);
        String matrixText = "matrix(" + n6(matrix.a()) + " " + n6(matrix.b()) + " " + n6(matrix.c()) + " " + n6(matrix.d()) + " " + n(originX) + " " + n(originY) + ")";
        String color = color(state.textColor);
        double left = start(anchor, sum);
        if (apart) {
            // Running sums: the widths before each kept character.
            double offset = 0;
            double rise = 0;
            int summed = 0;
            for (int index = 0; index < kept.size(); index++) {
                int source = kept.get(index);
                for (; summed < source && summed < advances.length; summed++) {
                    offset += advances[summed];
                    rise += rises != null && summed < rises.length ? rises[summed] : 0;
                }
                int length = index + 1 < kept.size() && kept.get(index + 1) == source + 1 && Character.isHighSurrogate(text.charAt(index)) ? 2 : 1;
                emit(textElement(text.substring(index, index + length), left + offset, baseline - rise, "start", 0, matrixText, font, em, color));
                checkSize();
                index += length - 1;
            }
        } else {
            emit(textElement(text, 0, baseline, anchor, sum, matrixText, font, em, color));
        }
        if (font.underline() || font.strikeOut()) {
            // shortcut: without character widths the line is half an em a character long; measuring the font would make it exact.
            double lineWidth = sum > 0 ? sum : 0.5 * em * text.length();
            for (double offset : new double[] {font.underline() ? 0.1 : Double.NaN, font.strikeOut() ? -0.3 : Double.NaN}) {
                if (!Double.isNaN(offset)) {
                    emit("<rect x=\"" + n6(start(anchor, lineWidth)) + "\" y=\"" + n6(baseline + offset * em) + "\" width=\"" + n6(lineWidth) + "\" height=\""
                        + n6(0.06 * em) + "\" transform=\"" + matrixText + "\" fill=\"" + color + "\"/>");
                }
            }
        }
    }

    private static double start(String anchor, double width) {
        return anchor.equals("middle") ? -width / 2 : anchor.equals("end") ? -width : 0;
    }

    /** A text element; a {@code length} of 0 or less leaves the glyphs where the font puts them. */
    private static String textElement(String text, double x, double y, String anchor, double length, String matrix, Font font, double em, String color) {
        StringBuilder element = new StringBuilder("<text x=\"").append(n6(x)).append("\" y=\"").append(n6(y)).append("\" transform=\"").append(matrix)
            .append("\" font-family=\"").append(escape(font.face().isEmpty() ? "Arial" : font.face())).append("\" font-size=\"").append(n6(em)).append('"');
        if (font.weight() >= 600) {
            element.append(" font-weight=\"bold\"");
        }
        if (font.italic()) {
            element.append(" font-style=\"italic\"");
        }
        if (!anchor.equals("start")) {
            element.append(" text-anchor=\"").append(anchor).append('"');
        }
        if (length > 0) {
            element.append(" textLength=\"").append(n6(length)).append("\" lengthAdjust=\"spacing\"");
        }
        return element.append(" fill=\"").append(color).append("\" xml:space=\"preserve\">").append(escape(text)).append("</text>").toString();
    }

    /**
     * Text cut at a NUL, without control characters, the Symbol font's letters as the Greek ones they show; {@code kept}
     * gets the index in the original text of each character kept.
     */
    private String clean(String text, Font font, List<Integer> kept) {
        boolean symbol = font.face().equalsIgnoreCase("Symbol");
        if (font.charset() == 2 && !symbol) {
            report("text in a symbol font is drawn with a substitute font");
        }
        StringBuilder result = new StringBuilder(text.length());
        for (int index = 0; index < text.length(); index++) {
            char raw = text.charAt(index);
            if (raw == 0) {
                break;
            }
            char character = symbol && raw >= 0xF020 && raw <= 0xF0FF ? (char) (raw - 0xF000) : raw;
            if (character < ' ') {
                continue;
            }
            result.append(symbol ? greek(character) : character);
            kept.add(index);
        }
        return result.toString();
    }

    // shortcut: only the Greek letters and the common operators of the Symbol font are mapped; the rest keeps its code.
    private static char greek(char character) {
        if (character >= 'A' && character <= 'Z') {
            return SYMBOL_UPPER.charAt(character - 'A');
        }
        if (character >= 'a' && character <= 'z') {
            return SYMBOL_LOWER.charAt(character - 'a');
        }
        return switch (character) {
            case 0xA3 -> '≤';
            case 0xA5 -> '∞';
            case 0xAC -> '←';
            case 0xAE -> '→';
            case 0xB1 -> '±';
            case 0xB3 -> '≥';
            case 0xB4 -> '×';
            case 0xB6 -> '∂';
            case 0xB9 -> '≠';
            case 0xBB -> '≈';
            case 0xD6 -> '√';
            case 0xD7 -> '⋅';
            case 0xE5 -> '∑';
            case 0xF2 -> '∫';
            case 0xB8 -> '÷';
            case 0xCE -> '∈';
            case 0xC6 -> '∅';
            case 0xA2 -> '′';
            default -> character;
        };
    }

    /** XML text: markup escaped, characters XML does not allow (lone surrogates) as U+FFFD. */
    private static String escape(String text) {
        StringBuilder result = new StringBuilder(text.length());
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (Character.isHighSurrogate(character) && index + 1 < text.length() && Character.isLowSurrogate(text.charAt(index + 1))) {
                result.append(character).append(text.charAt(++index));
                continue;
            }
            switch (character) {
                case '&' -> result.append("&amp;");
                case '<' -> result.append("&lt;");
                case '>' -> result.append("&gt;");
                case '"' -> result.append("&quot;");
                case '\t', '\n', '\r' -> result.append(character);
                default -> result.append(Character.isSurrogate(character) || character >= 0xFFFE || character < ' ' ? '\uFFFD' : character);
            }
        }
        return result.toString();
    }

    // ---- pictures ----

    /** The raster operations a bitmap is drawn with: copy, or AND and OR, which a clear colour stands in for. */
    enum ColorKey { NONE, WHITE, BLACK }

    /** The colour key of a raster operation with a source, null for one that is not translated. */
    static ColorKey bitmapKey(int operation) {
        return switch (operation) {
            case 0xCC0020 -> ColorKey.NONE;
            case 0x8800C6 -> ColorKey.WHITE;
            case 0xEE0086 -> ColorKey.BLACK;
            default -> null;
        };
    }

    private static int bitmapWidth(byte[] info) {
        return LittleEndian.i32(info, 0) == 12 ? LittleEndian.u16(info, 4) : LittleEndian.i32(info, 4);
    }

    private static int bitmapHeight(byte[] info) {
        return LittleEndian.i32(info, 0) == 12 ? LittleEndian.i16(info, 6) : LittleEndian.i32(info, 8);
    }

    /**
     * A device-independent bitmap (its BITMAPINFO and bits) drawn into a logical rectangle; {@code sourceX} to
     * {@code sourceHeight} are the part of the bitmap (from its top row), {@code alpha} keeps the alpha of a 32-bit bitmap
     * (AlphaBlend, premultiplied).
     */
    void picture(byte[] info, byte[] bits, int sourceX, int sourceY, int sourceWidth, int sourceHeight,
            double x, double y, double width, double height, boolean alpha, double opacity, ColorKey key) {
        if (info.length < 12) {
            report("a bitmap without a header is left out");
            return;
        }
        boolean core = LittleEndian.i32(info, 0) == 12;
        int compression = core || info.length < 20 ? 0 : LittleEndian.i32(info, 16);
        String mime = "image/png";
        byte[] picture;
        if (compression == 4 || compression == 5) {
            // BI_JPEG and BI_PNG: the bits are the file.
            mime = compression == 4 ? "image/jpeg" : mime;
            picture = bits;
        } else {
            ImageReading.Raster raster = decode(info, bits);
            if (raster == null) {
                return;
            }
            byte[] data = raster.pixels();
            boolean hasAlpha = raster.hasAlpha();
            if (alpha && !core && LittleEndian.u16(info, 14) == 32 && compression == 0) {
                hasAlpha = unpremultiply(data, bits, raster.width(), raster.height(), bitmapHeight(info) > 0);
            }
            int cropWidth = raster.width();
            int cropHeight = raster.height();
            if (sourceX != 0 || sourceY != 0 || sourceWidth != cropWidth || sourceHeight != cropHeight) {
                int left = Math.clamp(sourceX, 0, raster.width());
                int top = Math.clamp(sourceY, 0, raster.height());
                cropWidth = Math.clamp(Math.absExact(sourceWidth), 0, raster.width() - left);
                cropHeight = Math.clamp(Math.absExact(sourceHeight), 0, raster.height() - top);
                if (cropWidth == 0 || cropHeight == 0) {
                    return;
                }
                byte[] cropped = new byte[cropWidth * cropHeight * 4];
                for (int row = 0; row < cropHeight; row++) {
                    System.arraycopy(data, ((top + row) * raster.width() + left) * 4, cropped, row * cropWidth * 4, cropWidth * 4);
                }
                data = cropped;
            }
            if (key != ColorKey.NONE) {
                // SRCAND leaves the page where the bitmap is white, SRCPAINT where it is black: those pixels become clear.
                byte clear = key == ColorKey.WHITE ? (byte) 255 : 0;
                for (int pixel = 0; pixel < data.length; pixel += 4) {
                    if (data[pixel] == clear && data[pixel + 1] == clear && data[pixel + 2] == clear) {
                        data[pixel + 3] = 0;
                        hasAlpha = true;
                    }
                }
            }
            picture = PngEncoder.encode(cropWidth, cropHeight, data, hasAlpha);
        }
        Affine place = transform().after(new Affine(width, 0, 0, height, x, y));
        track(place.e(), place.f());
        track(place.e() + place.a() + place.c(), place.f() + place.b() + place.d());
        // The SVG converter places an image through its group's transformation.
        StringBuilder element = new StringBuilder("<g transform=\"matrix(")
            .append(n6(place.a())).append(' ').append(n6(place.b())).append(' ').append(n6(place.c())).append(' ').append(n6(place.d())).append(' ')
            .append(n(place.e())).append(' ').append(n(place.f())).append(")\"><image x=\"0\" y=\"0\" width=\"1\" height=\"1\" preserveAspectRatio=\"none\"");
        if (opacity < 1) {
            element.append(" opacity=\"").append(n6(Math.max(0, opacity))).append('"');
        }
        element.append(" href=\"data:").append(mime).append(";base64,").append(Base64.getEncoder().encodeToString(picture)).append("\"/></g>");
        emit(element.toString());
    }

    /** A DIB decoded within the picture's pixel budget; null (reported) when it cannot be. */
    private ImageReading.Raster decode(byte[] info, byte[] bits) {
        long count = Math.abs((long) bitmapWidth(info) * bitmapHeight(info));
        pixels += Math.max(0, count);
        if (count <= 0 || pixels > ResourceLimits.DEFAULT.maxImagePixels()) {
            report("bitmaps beyond the pixel limit are left out");
            return null;
        }
        byte[] file = new byte[Math.addExact(14 + info.length, bits.length)];
        file[0] = 'B';
        file[1] = 'M';
        for (int index = 0; index < 4; index++) {
            file[2 + index] = (byte) (file.length >> 8 * index);
            file[10 + index] = (byte) (14 + info.length >> 8 * index);
        }
        System.arraycopy(info, 0, file, 14, info.length);
        System.arraycopy(bits, 0, file, 14 + info.length, bits.length);
        try {
            return ImageReading.decode(file, media);
        } catch (ImageException exception) {
            report("a damaged bitmap is left out");
            return null;
        }
    }

    /** PatBlt and a blit without a bitmap: the brush, black or white over a logical rectangle. */
    void fill(int operation, double x, double y, double width, double height) {
        String area = rectanglePath(x, y, x + width, y + height);
        switch (operation) {
            case 0xF00021 -> fillArea(area, state.brush);
            case 0x000042 -> fillArea(area, new Brush(0, 0, 0));
            case 0xFF0062 -> fillArea(area, Brush.WHITE);
            case 0xAA0029 -> { }
            default -> report("raster operations other than copy are left out");
        }
    }

    /** A pattern brush as the average colour of its bitmap (reported when the pattern is not one colour). */
    Brush patternBrush(byte[] info, byte[] bits) {
        ImageReading.Raster raster = info.length < 12 ? null : decode(info, bits);
        if (raster == null) {
            return new Brush(3, 0, 0);
        }
        byte[] data = raster.pixels();
        long[] sums = new long[3];
        boolean uniform = true;
        for (int pixel = 0; pixel < data.length; pixel += 4) {
            for (int channel = 0; channel < 3; channel++) {
                sums[channel] += data[pixel + channel] & 0xFF;
                uniform &= data[pixel + channel] == data[channel];
            }
        }
        if (!uniform) {
            report("pattern brushes are drawn in the average colour of their pattern");
        }
        int count = data.length / 4;
        return new Brush(0, (int) (sums[0] / count | sums[1] / count << 8 | sums[2] / count << 16), 0);
    }

    /** The alpha of premultiplied 32-bit rows (BGRA, bottom-up unless the height is negative) into RGBA pixels from the top. */
    private static boolean unpremultiply(byte[] data, byte[] bits, int width, int height, boolean bottomUp) {
        int stride = width * 4;
        boolean any = false;
        for (int row = 0; row < height; row++) {
            int source = (bottomUp ? height - 1 - row : row) * stride;
            if (source + stride > bits.length) {
                break;
            }
            for (int column = 0; column < width; column++) {
                int a = bits[source + column * 4 + 3] & 0xFF;
                int target = (row * width + column) * 4;
                if (a > 0 && a < 255) {
                    for (int channel = 0; channel < 3; channel++) {
                        data[target + channel] = (byte) Math.min(255, (data[target + channel] & 0xFF) * 255 / a);
                    }
                }
                data[target + 3] = (byte) a;
                any |= a != 255;
            }
        }
        return any;
    }
}
