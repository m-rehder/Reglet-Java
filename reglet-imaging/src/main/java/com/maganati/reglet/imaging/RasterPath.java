package com.maganati.reglet.imaging;

import com.maganati.reglet.internal.Affine;
import java.util.ArrayList;
import java.util.List;

/** A PDF path in user space: subpaths of lines and cubic Béziers. */
final class RasterPath {
    /** The most points one path keeps; a hostile stream could otherwise grow it without end. */
    static final int MAX_POINTS = 1_000_000;

    private final List<Figure> figures = new ArrayList<>();
    private int points;

    /** Ends at {@code to}; a curve has its two control points too. */
    record Segment(Point c1, Point c2, Point to, boolean curve) {}

    static final class Figure {
        final Point start;
        final List<Segment> segments = new ArrayList<>();
        boolean closed;

        Figure(Point start) {
            this.start = start;
        }
    }

    boolean isEmpty() {
        return figures.isEmpty();
    }

    boolean overflowed;

    /** The points the path holds (curves count their control points). */
    int pointCount() {
        return points;
    }

    private Point current;

    Point current() {
        return current;
    }

    List<Figure> figures() {
        return figures;
    }

    void moveTo(double x, double y) {
        if (count(1)) {
            figures.add(new Figure(new Point(x, y)));
            current = new Point(x, y);
        }
    }

    void lineTo(double x, double y) {
        if (current == null) {
            return;
        }

        if (count(1)) {
            open().segments.add(new Segment(current, current, new Point(x, y), false));
            current = new Point(x, y);
        }
    }

    void curveTo(double x1, double y1, double x2, double y2, double x3, double y3) {
        if (current == null) {
            return;
        }

        if (count(3)) {
            open().segments.add(new Segment(new Point(x1, y1), new Point(x2, y2), new Point(x3, y3), true));
            current = new Point(x3, y3);
        }
    }

    void close() {
        if (figures.size() > 0 && current != null) {
            figures.get(figures.size() - 1).closed = true;
            current = figures.get(figures.size() - 1).start;
        }
    }

    void rectangle(double x, double y, double width, double height) {
        moveTo(x, y);
        lineTo(x + width, y);
        lineTo(x + width, y + height);
        lineTo(x, y + height);
        close();
    }

    /** Adds the figures of another path through a mapping (a glyph placed on the page). */
    void append(RasterPath other, Affine map) {
        for (var figure : other.figures) {
            if (overflowed) {
                return;
            }

            var start = Point.map(map, figure.start.x(), figure.start.y());
            moveTo(start.x(), start.y());
            for (var segment : figure.segments) {
                var c1 = segment.c1;
                var c2 = segment.c2;
                var to = segment.to;
                var curve = segment.curve;
                var end = Point.map(map, to.x(), to.y());
                if (curve) {
                    var p1 = Point.map(map, c1.x(), c1.y());
                    var p2 = Point.map(map, c2.x(), c2.y());
                    curveTo(p1.x(), p1.y(), p2.x(), p2.y(), end.x(), end.y());
                } else {
                    lineTo(end.x(), end.y());
                }
            }

            if (figure.closed) {
                close();
            }
        }
    }

    private Figure open() {
        // A segment after a closed figure starts a new one at the point it closed at.
        if (figures.get(figures.size() - 1).closed) {
            figures.add(new Figure(figures.get(figures.size() - 1).start));
        }

        return figures.get(figures.size() - 1);
    }

    private boolean count(int points) {
        if (this.points + points > MAX_POINTS) {
            overflowed = true;
            return false;
        }

        this.points += points;
        return true;
    }

    /**
     * The figures as polylines through {@code map}, curves split so that no chord strays more than {@code tolerance}
     * (in the units after mapping) from the curve.
     */
    // Null when the figures would flatten to more than maxPoints points.
    List<Polyline> flatten(Affine map, double tolerance) {
        return flatten(map, tolerance, Integer.MAX_VALUE);
    }

    List<Polyline> flatten(Affine map, double tolerance, int maxPoints) {
        var result = new ArrayList<Polyline>(figures.size());
        long total = 0;
        for (var figure : figures) {
            var points = new ArrayList<Point>();
            points.add(Point.map(map, figure.start.x(), figure.start.y()));
            for (var segment : figure.segments) {
                var c1 = segment.c1;
                var c2 = segment.c2;
                var to = segment.to;
                var curve = segment.curve;
                var end = Point.map(map, to.x(), to.y());
                if (curve) {
                    addCurve(points, points.get(points.size() - 1), Point.map(map, c1.x(), c1.y()), Point.map(map, c2.x(), c2.y()), end, tolerance);
                } else {
                    points.add(end);
                }

                // Checked a segment: one figure of many curves would else be flattened whole first.
                if (total + points.size() > maxPoints) {
                    return null;
                }
            }

            total += points.size();
            if (total > maxPoints) {
                return null;
            }

            result.add(new Polyline(points, figure.closed));
        }

        return result;
    }

    private static void addCurve(
        List<Point> points, Point p0, Point p1, Point p2, Point p3, double tolerance) {
        // The second differences bound how far the chords stray (as in most rasterizers).
        var dd = Math.max(
            Math.sqrt(square(p0.x() - 2 * p1.x() + p2.x()) + square(p0.y() - 2 * p1.y() + p2.y())),
            Math.sqrt(square(p1.x() - 2 * p2.x() + p3.x()) + square(p1.y() - 2 * p2.y() + p3.y())));
        var steps = Double.isFinite(dd) ? (int) Math.clamp(Math.ceil(Math.sqrt(0.75 * dd / tolerance)), 1, 256) : 1;
        for (var step = 1; step <= steps; step++) {
            var t = (double) step / steps;
            var u = 1 - t;
            points.add(new Point(
                u * u * u * p0.x() + 3 * u * u * t * p1.x() + 3 * u * t * t * p2.x() + t * t * t * p3.x(),
                u * u * u * p0.y() + 3 * u * u * t * p1.y() + 3 * u * t * t * p2.y() + t * t * t * p3.y()));
        }
    }

    private static double square(double value) {
        return value * value;
    }
}
