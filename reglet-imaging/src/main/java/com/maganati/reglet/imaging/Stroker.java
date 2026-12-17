package com.maganati.reglet.imaging;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Stroke outlines as polygons that all turn the same way, so that the non-zero rule unites them. */
final class Stroker {
    /** The most dash pieces one stroke is cut into; more draw the line solid. */
    private static final int MAX_DASH_PIECES = 200_000;

    // budget counts down the points made; below 0 the outline was cut short.
    static List<List<Point>> outline(
        List<Polyline> lines,
        double width,
        int cap,
        int join,
        double miterLimit,
        double[] dashes,
        double phase,
        double tolerance,
        int[] budget) {
        var half = width / 2;
        var polygons = new ArrayList<List<Point>>();
        for (var figure : lines) {
            var closed = figure.closed();
            if (budget[0] < 0) {
                break;
            }

            var points = distinct(figure.points());
            if (closed && points.size() > 1 && points.get(0).same(points.get(points.size() - 1))) {
                points.remove(points.size() - 1);
            }

            if (points.size() == 1) {
                // A zero-length subpath draws a dot with round and square caps.
                if (cap == 1) {
                    polygons.add(circle(points.get(0), half, tolerance));
                    budget[0] -= polygons.get(polygons.size() - 1).size();
                } else if (cap == 2) {
                    var ux = points.get(0);
                    var x = ux.x();
                    var y = ux.y();
                    polygons.add(Arrays.asList(new Point(x - half, y - half), new Point(x + half, y - half), new Point(x + half, y + half), new Point(x - half, y + half)));
                    budget[0] -= 4;
                }

                continue;
            }

            if (dashes.length > 0) {
                var path = new ArrayList<Point>(points);
                if (closed) {
                    path.add(points.get(0));
                }

                for (var piece : dash(path, dashes, phase, budget[0])) {
                    line(polygons, piece, false, half, cap, join, miterLimit, tolerance, budget);
                    if (budget[0] < 0) {
                        break;
                    }
                }
            } else {
                line(polygons, points, closed, half, cap, join, miterLimit, tolerance, budget);
            }
        }

        for (var polygon : polygons) {
            if (area(polygon) < 0) {
                Collections.reverse(polygon);
            }
        }

        return polygons;
    }

    private static void line(
        List<List<Point>> polygons, List<Point> points, boolean closed, double half, int cap, int join, double miterLimit, double tolerance, int[] budget) {
        if (points.size() < 2) {
            return;
        }

        var before = polygons.size();

        // The budget is counted as the polygons are made: one long line would else build them all before it is cut short.
        var segments = closed ? points.size() : points.size() - 1;
        for (var index = 0; index < segments && budget[0] >= 0; index++, budget[0] -= 4) {
            var a = points.get(index);
            var b = points.get((index + 1) % points.size());
            var unx = normal(a, b);
            var nx = unx.x();
            var ny = unx.y();
            polygons.add(Arrays.asList(new Point(a.x() + nx * half, a.y() + ny * half), new Point(b.x() + nx * half, b.y() + ny * half), new Point(b.x() - nx * half, b.y() - ny * half), new Point(a.x() - nx * half, a.y() - ny * half)));
        }

        // Joins at the inner points, and where a closed line meets itself.
        before = polygons.size();
        for (var index = closed ? 0 : 1; index < (closed ? points.size() : points.size() - 1) && budget[0] >= 0; index++) {
            var previous = points.get((index - 1 + points.size()) % points.size());
            join(polygons, previous, points.get(index), points.get((index + 1) % points.size()), half, join, miterLimit, tolerance);
            for (; before < polygons.size(); before++) {
                budget[0] -= polygons.get(before).size();
            }
        }

        if (!closed) {
            cap(polygons, points.get(1), points.get(0), half, cap, tolerance);
            cap(polygons, points.get(points.size() - 2), points.get(points.size() - 1), half, cap, tolerance);
        }

        for (var index = before; index < polygons.size(); index++) {
            budget[0] -= polygons.get(index).size();
        }
    }

    private static void join(
        List<List<Point>> polygons, Point a, Point p, Point b, double half, int join, double miterLimit, double tolerance) {
        var un0x = normal(a, p);
        var n0x = un0x.x();
        var n0y = un0x.y();
        var un1x = normal(p, b);
        var n1x = un1x.x();
        var n1y = un1x.y();
        var d0x = n0y;
        var d0y = -n0x;
        var d1x = n1y;
        var d1y = -n1x;
        var cross = d0x * d1y - d0y * d1x;
        var dot = d0x * d1x + d0y * d1y;
        if (Math.abs(cross) < 1e-9 && dot > 0) {
            return;
        }

        if (join == 1) {
            polygons.add(circle(p, half, tolerance));
            return;
        }

        // The outer side is right of a left turn (the normal points left of the direction).
        var side = cross > 0 ? -1 : 1;
        var outer0 = new Point(p.x() + side * n0x * half, p.y() + side * n0y * half);
        var outer1 = new Point(p.x() + side * n1x * half, p.y() + side * n1y * half);

        // The miter's length over the line width is 1 / sin(θ/2), θ the angle between the segments (cos θ = -dot).
        var sinHalf = Math.sqrt(Math.max(0, (1 + dot) / 2));
        if (join == 0 && sinHalf > 1e-9 && 1 / sinHalf <= miterLimit) {
            var scale = half / (1 + n0x * n1x + n0y * n1y);
            var tip = new Point(p.x() + side * (n0x + n1x) * scale, p.y() + side * (n0y + n1y) * scale);
            polygons.add(Arrays.asList(p, outer0, tip, outer1));
        } else {
            polygons.add(Arrays.asList(p, outer0, outer1));
            if (Math.abs(cross) < 1e-9) {
                polygons.add(Arrays.asList(p, new Point(p.x() - side * n0x * half, p.y() - side * n0y * half), new Point(p.x() - side * n1x * half, p.y() - side * n1y * half)));
            }
        }
    }

    private static void cap(List<List<Point>> polygons, Point from, Point end, double half, int cap, double tolerance) {
        if (cap == 1) {
            polygons.add(circle(end, half, tolerance));
        } else if (cap == 2) {
            var unx = normal(from, end);
            var nx = unx.x();
            var ny = unx.y();
            var dx = ny;
            var dy = -nx;
            polygons.add(Arrays.asList(
                new Point(end.x() + nx * half, end.y() + ny * half), new Point(end.x() + nx * half + dx * half, end.y() + ny * half + dy * half),
                new Point(end.x() - nx * half + dx * half, end.y() - ny * half + dy * half), new Point(end.x() - nx * half, end.y() - ny * half)));
        }
    }

    /** The unit normal left of the direction from {@code a} to {@code b}. */
    private static Point normal(Point a, Point b) {
        var dx = b.x() - a.x();
        var dy = b.y() - a.y();
        var length = Math.sqrt(dx * dx + dy * dy);
        return length > 0 ? new Point(-dy / length, dx / length) : new Point(0, 0);
    }

    static List<Point> circle(Point center, double radius, double tolerance) {
        var steps = radius > tolerance
            ? (int) Math.clamp(Math.ceil(Math.PI / Math.acos(1 - tolerance / radius)), 8, 256)
            : 8;
        var points = new ArrayList<Point>(steps);
        for (var step = 0; step < steps; step++) {
            var angle = 2 * Math.PI * step / steps;
            points.add(new Point(center.x() + radius * Math.cos(angle), center.y() + radius * Math.sin(angle)));
        }

        return points;
    }

    private static List<List<Point>> dash(List<Point> points, double[] dashes, double phase, int budget) {
        var period = Arrays.stream(dashes).sum();
        var length = 0.0;
        for (var index = 1; index < points.size(); index++) {
            length += distance(points.get(index - 1), points.get(index));
        }

        // Too many pieces (a tiny pattern on a long line) are as good as a solid line.
        if (!(period > 0) || length / period * dashes.length > Math.min(MAX_DASH_PIECES, budget / 4)) {
            return List.of(points);
        }

        var at = phase % period;
        if (at < 0) {
            at += period;
        }

        var dash = 0;
        while (at >= dashes[dash]) {
            at -= dashes[dash];
            dash = (dash + 1) % dashes.length;
        }

        var left = dashes[dash] - at;
        var on = dash % 2 == 0;
        var pieces = new ArrayList<List<Point>>();
        var current = on ? new ArrayList<>(List.of(points.get(0))) : null;
        for (var index = 1; index < points.size(); index++) {
            var from = points.get(index - 1);
            var to = points.get(index);
            var segment = distance(from, to);
            var done = 0.0;
            while (segment - done > left) {
                done += left;
                var t = done / segment;
                var point = new Point(from.x() + (to.x() - from.x()) * t, from.y() + (to.y() - from.y()) * t);
                if (on) {
                    current.add(point);
                    pieces.add(current);
                    current = null;
                } else {
                    current = new ArrayList<>(List.of(point));
                }

                on = !on;
                dash = (dash + 1) % dashes.length;
                left = dashes[dash];
            }

            left -= segment - done;
            if (current != null) {
                current.add(to);
            }
        }

        if (current != null && current.size() > 1) {
            pieces.add(current);
        }

        return pieces;
    }

    private static List<Point> distinct(List<Point> points) {
        var result = new ArrayList<Point>(points.size());
        for (var point : points) {
            if (result.size() == 0 || !result.get(result.size() - 1).same(point)) {
                result.add(point);
            }
        }

        return result;
    }

    private static double distance(Point a, Point b) {
        return Math.sqrt((b.x() - a.x()) * (b.x() - a.x()) + (b.y() - a.y()) * (b.y() - a.y()));
    }

    private static double area(List<Point> polygon) {
        var sum = 0.0;
        for (var index = 0; index < polygon.size(); index++) {
            var ux0 = polygon.get(index);
            var x0 = ux0.x();
            var y0 = ux0.y();
            var ux1 = polygon.get((index + 1) % polygon.size());
            var x1 = ux1.x();
            var y1 = ux1.y();
            sum += x0 * y1 - x1 * y0;
        }

        return sum;
    }
}
