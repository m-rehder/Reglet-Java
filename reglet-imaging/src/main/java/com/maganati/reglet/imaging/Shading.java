package com.maganati.reglet.imaging;

import com.maganati.reglet.internal.Affine;
import java.util.Arrays;

/**
 * Shadings as pixel sources. As poppler's Splash does, an axial, radial or function-based shading takes its colour at
 * each pixel's corner mapped back into shading space; meshes are filled triangle by triangle, every pixel each touches.
 */
abstract class Shading extends PixelSource {
    /** The colours a univariate shading samples along its axis, interpolated between. */
    static final int SAMPLES = 1024;

    private static final int OPAQUE = 0xFF000000;

    /** From device to shading space, and the shading's box there or null. */
    Affine inverse;
    Box box;

    @Override
    int get(int x, int y) {
        var u = inverse.x(x, y);
        var v = inverse.y(x, y);
        return outside(u, v) ? 0 : at(u, v);
    }

    final boolean outside(double u, double v) {
        return box != null && (u < box.x0() || u > box.x1() || v < box.y0() || v > box.y1());
    }

    /** The colour at a point of shading space. */
    abstract int at(double u, double v);

    /** A shading's colours: its components (or its function's outputs) to RGB bytes as poppler quantizes them. */
    static final class Colors {
        private final PdfPagePainter painter;
        private final ColorSpace space;
        private final PdfFunction function;
        private final double[] components;
        private boolean warned;

        Colors(PdfPagePainter painter, ColorSpace space, PdfFunction function) {
            this.painter = painter;
            this.space = space;
            this.function = function;
            components = new double[Math.max(space.components(), function == null ? 0 : function.outputs())];
        }

        int inputs() {
            return function == null ? space.components() : function.inputs();
        }

        int convert(double... values) {
            if (function != null) {
                function.evaluate(values, components);
            } else {
                System.arraycopy(values, 0, components, 0, Math.min(values.length, components.length));
            }

            var color = space.toRgb(components, warned ? null : painter::warn);
            warned = true;
            return color.packed();
        }

        /** The colours along an axis of one input, from one value to another. */
        int[] along(double from, double to) {
            var samples = new int[SAMPLES];
            for (var index = 0; index < SAMPLES; index++) {
                samples[index] = convert(from + index * (to - from) / (SAMPLES - 1));
            }

            return samples;
        }
    }

    /** A shading pattern's shading over its /Background. */
    static final class Backed extends PixelSource {
        private final PixelSource inner;
        private final int background;

        Backed(PixelSource inner, Rgb background) {
            this.inner = inner;
            this.background = OPAQUE | background.packed();
            bytes = inner.bytes;
        }

        @Override
        int get(int x, int y) {
            var color = inner.get(x, y);
            return color >>> 24 > 0 ? color : background;
        }
    }

    /** Type 1: a function of the point over its domain. */
    static final class Function extends Shading {
        private final Colors colors;
        private final Affine toDomain;
        private final double[] domain;

        Function(Colors colors, Affine toDomain, double[] domain) {
            this.colors = colors;
            this.toDomain = toDomain;
            this.domain = domain;
        }

        @Override
        int at(double u, double v) {
            // The shading's own matrix maps its domain into shading space; the point goes back through it.
            var s = toDomain.x(u, v);
            var t = toDomain.y(u, v);
            return s < domain[0] || s > domain[1] || t < domain[2] || t > domain[3] ? 0 : OPAQUE | colors.convert(s, t);
        }
    }

    /** Types 2 and 3: colours along an axis or between two circles, sampled at {@link #SAMPLES} places. */
    private abstract static class Univariate extends Shading {
        final double[] c;
        private final boolean before;
        private final boolean after;
        private final int[] samples;

        Univariate(double[] c, boolean before, boolean after, int[] samples) {
            this.c = c;
            this.before = before;
            this.after = after;
            this.samples = samples;
        }

        final boolean paints(double s) {
            return Double.isFinite(s) && (s >= 0 || before) && (s <= 1 || after);
        }

        /** The colour at s (0 to 1 along the shading), the samples interpolated. */
        final int color(double s) {
            var position = Math.clamp(s, 0.0, 1.0) * (samples.length - 1);
            var low = (int) position;
            var high = Math.min(low + 1, samples.length - 1);
            var color = 0xFF;
            for (var shift = 16; shift >= 0; shift -= 8) {
                var a = samples[low] >> shift & 0xFF;
                var b = samples[high] >> shift & 0xFF;
                color = color << 8 | (int) (a + (b - a) * (position - low) + 0.5);
            }

            return color;
        }
    }

    static final class Axial extends Univariate {
        private final double length;

        Axial(double[] c, boolean before, boolean after, int[] samples) {
            super(c, before, after, samples);
            length = (c[2] - c[0]) * (c[2] - c[0]) + (c[3] - c[1]) * (c[3] - c[1]);
        }

        @Override
        int at(double u, double v) {
            var s = length == 0 ? 0 : ((u - c[0]) * (c[2] - c[0]) + (v - c[1]) * (c[3] - c[1])) / length;
            return paints(s) ? color(s) : 0;
        }
    }

    /** The largest s whose circle passes through the point and has no negative radius (ISO 32000-1, 8.7.4.5.4). */
    static final class Radial extends Univariate {
        Radial(double[] c, boolean before, boolean after, int[] samples) {
            super(c, before, after, samples);
        }

        @Override
        int at(double u, double v) {
            var dx = c[3] - c[0];
            var dy = c[4] - c[1];
            var dr = c[5] - c[2];
            var px = u - c[0];
            var py = v - c[1];
            var a = dx * dx + dy * dy - dr * dr;
            var b = px * dx + py * dy + c[2] * dr;
            var k = px * px + py * py - c[2] * c[2];
            double first;
            double second;
            if (Math.abs(a) < 1e-12) {
                if (b == 0) {
                    return 0;
                }

                first = k / (2 * b);
                second = first;
            } else {
                var discriminant = b * b - a * k;
                if (discriminant < 0) {
                    return 0;
                }

                var root = Math.sqrt(discriminant);
                first = (b + root) / a;
                second = (b - root) / a;
                if (first < second) {
                    var greater = second;
                    second = first;
                    first = greater;
                }
            }

            return usable(first, dr) ? color(first) : usable(second, dr) ? color(second) : 0;
        }

        private boolean usable(double s, double dr) {
            return paints(s) && c[2] + s * dr >= 0;
        }
    }

    /** A vertex of a mesh: device position and colour values (components, or the function's input). */
    record Vertex(double x, double y, double[] values) {}

    /** Reads a mesh's packed values: flags, coordinates (through the matrix to device) and colour values. */
    static final class MeshReader {
        private final byte[] data;
        private final int coordinateBits;
        private final int componentBits;
        private final int flagBits;
        private final double[] decode;
        private final int values;
        private final Affine matrix;
        private long bit;

        MeshReader(byte[] data, int coordinateBits, int componentBits, int flagBits, double[] decode, int values, Affine matrix) {
            this.data = data;
            this.coordinateBits = coordinateBits;
            this.componentBits = componentBits;
            this.flagBits = flagBits;
            this.decode = decode;
            this.values = values;
            this.matrix = matrix;
        }

        boolean hasMore() {
            return bit + 8 <= data.length * 8L;
        }

        /** The next bits, or -1 past the end. */
        private long bits(int count) {
            if (bit + count > data.length * 8L) {
                bit = data.length * 8L;
                return -1;
            }

            var value = 0L;
            for (var taken = 0; taken < count; taken++, bit++) {
                value = value << 1 | (data[(int) (bit >> 3)] >> (7 - (int) (bit & 7))) & 1;
            }

            return value;
        }

        void align() {
            bit = (bit + 7) / 8 * 8;
        }

        int flag() {
            return (int) Math.max(bits(flagBits), 0);
        }

        private static double decoded(long raw, int bits, double low, double high) {
            return low + raw * (high - low) / ((1L << bits) - 1);
        }

        Point point() {
            var x = bits(coordinateBits);
            var y = x < 0 ? -1 : bits(coordinateBits);
            return y < 0 ? null : Point.map(matrix, decoded(x, coordinateBits, decode[0], decode[1]), decoded(y, coordinateBits, decode[2], decode[3]));
        }

        double[] values() {
            var result = new double[values];
            for (var index = 0; index < values; index++) {
                var raw = bits(componentBits);
                if (raw < 0) {
                    return null;
                }

                result[index] = decoded(raw, componentBits, decode[4 + 2 * index], decode[5 + 2 * index]);
            }

            return result;
        }

        Vertex vertex() {
            var point = point();
            var color = point == null ? null : values();
            return color == null ? null : new Vertex(point.x(), point.y(), color);
        }
    }

    /**
     * A mesh's triangles filled into a buffer over the visible pixels, as Splash does (measured with pdftoppm): every
     * pixel a triangle touches, from the floor of its extent to the floor of the other end, as images are placed; the
     * values affine across the triangle, taken at the pixel's top left corner and kept within the triangle.
     */
    static final class Mesh extends Shading {
        private final PdfPagePainter painter;
        private final Area area;
        private final byte[] rgb;
        private final byte[] set;
        private final Colors colors;
        private final double[] functionRange;
        private final int[] samples;

        // A function of one input is sampled along its range, as for axial shadings.
        Mesh(PdfPagePainter painter, Area area, Colors colors, double[] functionRange) {
            this.painter = painter;
            this.area = area;
            this.colors = colors;
            this.functionRange = functionRange;
            set = new byte[Math.multiplyExact(area.width(), area.height())];
            rgb = new byte[Math.multiplyExact(set.length, 3)];
            bytes = 4L * set.length;
            samples = functionRange == null ? null : colors.along(functionRange[0], functionRange[1]);
        }

        boolean covers(int x0, int y0, int x1, int y1) {
            return x0 >= area.x() && y0 >= area.y() && x1 <= area.x() + area.width() && y1 <= area.y() + area.height();
        }

        @Override
        int get(int x, int y) {
            if (x < area.x() || x >= area.x() + area.width() || y < area.y() || y >= area.y() + area.height()) {
                return 0;
            }

            var index = (y - area.y()) * area.width() + (x - area.x());
            if (set[index] == 0 || box != null && outside(inverse.x(x + 0.5, y + 0.5), inverse.y(x + 0.5, y + 0.5))) {
                return 0;
            }

            return OPAQUE | (rgb[index * 3] & 0xFF) << 16 | (rgb[index * 3 + 1] & 0xFF) << 8 | (rgb[index * 3 + 2] & 0xFF);
        }

        @Override
        int at(double u, double v) {
            throw new UnsupportedOperationException();
        }

        void triangle(Vertex a, Vertex b, Vertex c) {
            var size = (b.x - a.x) * (c.y - a.y) - (c.x - a.x) * (b.y - a.y);
            if (!Double.isFinite(size) || Math.abs(size) < 1e-12) {
                return;
            }

            var minY = Math.min(a.y, Math.min(b.y, c.y));
            var maxY = Math.max(a.y, Math.max(b.y, c.y));
            var left = area.x();
            var top = area.y();
            var y0 = (int) Math.clamp(Math.floor(minY), (double) top, top + area.height());
            var y1 = (int) Math.clamp(Math.floor(maxY) + 1, (double) top, top + area.height());
            var values = new double[a.values.length];
            var extent = new double[2];
            for (var y = y0; y < y1; y++) {
                // The triangle's extent across the row's band: every pixel it touches, from floor to floor.
                var low = Math.max(y, minY);
                var high = Math.min(y + 1, maxY);
                extent[0] = Double.POSITIVE_INFINITY;
                extent[1] = Double.NEGATIVE_INFINITY;
                extend(a, b, low, high, extent);
                extend(b, c, low, high, extent);
                extend(c, a, low, high, extent);
                if (!Double.isFinite(extent[0])) {
                    continue;
                }

                var x0 = (int) Math.clamp(Math.floor(extent[0]), (double) left, left + area.width());
                var x1 = (int) Math.clamp(Math.floor(extent[1]) + 1, (double) left, left + area.width());
                painter.spend(2L * (x1 - x0) + 4);
                for (var x = x0; x < x1; x++) {
                    // Barycentric weights of the pixel's corner.
                    var wb = Math.max((((double) x - a.x) * (c.y - a.y) - (c.x - a.x) * ((double) y - a.y)) / size, 0);
                    var wc = Math.max(((b.x - a.x) * ((double) y - a.y) - ((double) x - a.x) * (b.y - a.y)) / size, 0);
                    var wa = 1 - wb - wc;
                    if (wa < 0) {
                        var sum = wb + wc;
                        wb = wb / sum;
                        wc = wc / sum;
                        wa = 0;
                    }

                    for (var k = 0; k < values.length; k++) {
                        values[k] = wa * a.values[k] + wb * b.values[k] + wc * c.values[k];
                    }

                    int color;
                    if (samples != null) {
                        var range = functionRange[1] - functionRange[0];
                        var position = range == 0 ? 0 : Math.clamp((values[0] - functionRange[0]) / range, 0.0, 1.0) * (SAMPLES - 1);
                        color = samples[(int) (position + 0.5)];
                    } else {
                        color = colors.convert(values);
                    }

                    var index = (y - top) * area.width() + (x - left);
                    rgb[index * 3] = (byte) (color >> 16);
                    rgb[index * 3 + 1] = (byte) (color >> 8);
                    rgb[index * 3 + 2] = (byte) color;
                    set[index] = 1;
                }
            }
        }

        /** Widens the extent by where an edge runs within the band of rows from low to high. */
        private static void extend(Vertex p, Vertex q, double low, double high, double[] extent) {
            var top = Math.min(p.y, q.y);
            var bottom = Math.max(p.y, q.y);
            if (bottom < low || top > high) {
                return;
            }

            if (p.y == q.y) {
                extent[0] = Math.min(extent[0], Math.min(p.x, q.x));
                extent[1] = Math.max(extent[1], Math.max(p.x, q.x));
                return;
            }

            for (var end = 0; end < 2; end++) {
                var y = end == 0 ? Math.max(top, low) : Math.min(bottom, high);
                var x = p.x + (y - p.y) * (q.x - p.x) / (q.y - p.y);
                extent[0] = Math.min(extent[0], x);
                extent[1] = Math.max(extent[1], x);
            }
        }
    }

    /** Types 4 to 7 into a mesh; {@code perRow} is a lattice's vertices a row. */
    static void fill(int type, MeshReader reader, Mesh mesh, int perRow) {
        switch (type) {
            case 4 -> freeFormTriangles(reader, mesh);
            case 5 -> latticeTriangles(reader, mesh, perRow);
            default -> patches(reader, mesh, type == 7);
        }
    }

    private static void freeFormTriangles(MeshReader reader, Mesh mesh) {
        Vertex a = null;
        Vertex b = null;
        Vertex c = null;
        while (!mesh.painter.stopped() && reader.hasMore()) {
            var flag = reader.flag();
            var vertex = reader.vertex();
            if (vertex == null) {
                break;
            }

            reader.align();
            if (flag == 0) {
                // A new triangle: this vertex and the next two (whose flags do not matter).
                reader.flag();
                var second = reader.vertex();
                reader.align();
                reader.flag();
                var third = reader.vertex();
                reader.align();
                if (second == null || third == null) {
                    return;
                }

                a = vertex;
                b = second;
                c = third;
            } else if (flag == 1 && b != null) {
                a = b;
                b = c;
                c = vertex;
            } else if (flag == 2 && a != null) {
                b = c;
                c = vertex;
            } else {
                continue;
            }

            mesh.triangle(a, b, c);
        }
    }

    private static void latticeTriangles(MeshReader reader, Mesh mesh, int perRow) {
        Vertex[] previous = null;
        while (!mesh.painter.stopped() && reader.hasMore()) {
            var row = new Vertex[perRow];
            for (var index = 0; index < perRow; index++) {
                // Each vertex starts on a byte, as poppler reads them.
                row[index] = reader.vertex();
                if (row[index] == null) {
                    return;
                }

                reader.align();
            }

            if (previous != null) {
                for (var index = 0; index + 1 < perRow; index++) {
                    mesh.triangle(previous[index], previous[index + 1], row[index]);
                    mesh.triangle(previous[index + 1], row[index + 1], row[index]);
                }
            }

            previous = row;
        }
    }

    // Points in the file's order, as u·4 + v: around the edge from (0, 0) up, across, down and back, then the inner four.
    private static final int[] ORDER = {0, 1, 2, 3, 7, 11, 15, 14, 13, 12, 8, 4, 5, 6, 10, 9};

    /** Coons (12 points) and tensor-product (16) patches, cut into a grid of triangles fine enough to look smooth. */
    private static void patches(MeshReader reader, Mesh mesh, boolean tensor) {
        Point[] last = null;
        double[][] lastColors = null;
        var count = tensor ? 16 : 12;
        while (!mesh.painter.stopped() && reader.hasMore()) {
            var flag = reader.flag();
            var points = new Point[16];
            var colors = new double[4][];
            var first = 0;
            if (flag != 0 && last != null) {
                // The new patch shares an edge of the last one (ISO 32000-1, table 85).
                var edge = flag == 1 || flag == 2 ? flag : 3;
                for (var index = 0; index < 4; index++) {
                    points[index] = last[(edge * 3 + index) % 12];
                }

                colors[0] = lastColors[edge];
                colors[1] = lastColors[(edge + 1) % 4];
                first = 4;
            }

            for (var index = first; index < count; index++) {
                points[index] = reader.point();
                if (points[index] == null) {
                    return;
                }
            }

            for (var index = first == 0 ? 0 : 2; index < 4; index++) {
                colors[index] = reader.values();
                if (colors[index] == null) {
                    return;
                }
            }

            reader.align();
            var grid = new Point[16];
            for (var index = 0; index < count; index++) {
                grid[ORDER[index]] = points[index];
            }

            if (!tensor) {
                for (var i = 1; i <= 2; i++) {
                    for (var j = 1; j <= 2; j++) {
                        grid[i * 4 + j] = new Point(coonsInner(grid, i, j, true), coonsInner(grid, i, j, false));
                    }
                }
            }

            last = points;
            lastColors = colors;
            drawPatch(grid, colors, mesh);
        }
    }

    /** A coordinate of an inner point of a Coons patch from its boundary (ISO 32000-1, 8.7.4.5.8). */
    private static double coonsInner(Point[] p, int i, int j, boolean x) {
        // p11 from its corner p00, the edge points beside it and the far corners, mirrored for the others.
        var ci = i == 1 ? 0 : 3;
        var cj = j == 1 ? 0 : 3;
        var fi = 3 - ci;
        var fj = 3 - cj;
        return (-4 * c(p, ci, cj, x) + 6 * (c(p, ci, j, x) + c(p, i, cj, x)) - 2 * (c(p, ci, fj, x) + c(p, fi, cj, x)) + 3 * (c(p, fi, j, x) + c(p, i, fj, x)) - c(p, fi, fj, x)) / 9;
    }

    private static double c(Point[] p, int i, int j, boolean x) {
        return x ? p[i * 4 + j].x() : p[i * 4 + j].y();
    }

    private static double bernstein(int i, double t) {
        return switch (i) {
            case 0 -> (1 - t) * (1 - t) * (1 - t);
            case 1 -> 3 * t * (1 - t) * (1 - t);
            case 2 -> 3 * t * t * (1 - t);
            default -> t * t * t;
        };
    }

    private static void drawPatch(Point[] p, double[][] colors, Mesh mesh) {
        // Fine enough that each cell is about two pixels across its control points' extent, at most 64 a side.
        var xs = Arrays.stream(p).mapToDouble(Point::x).summaryStatistics();
        var ys = Arrays.stream(p).mapToDouble(Point::y).summaryStatistics();
        var extent = Math.max(xs.getMax() - xs.getMin(), ys.getMax() - ys.getMin());
        var n = Double.isFinite(extent) ? (int) Math.clamp(Math.ceil(extent / 2), 1.0, 64) : 1;
        mesh.painter.spend((long) n * n * 8);
        var vertices = new Vertex[n + 1][n + 1];
        for (var iu = 0; iu <= n; iu++) {
            for (var iv = 0; iv <= n; iv++) {
                var u = (double) iu / n;
                var v = (double) iv / n;
                var x = 0.0;
                var y = 0.0;
                for (var i = 0; i < 4; i++) {
                    for (var j = 0; j < 4; j++) {
                        var weight = bernstein(i, u) * bernstein(j, v);
                        x += weight * p[i * 4 + j].x();
                        y += weight * p[i * 4 + j].y();
                    }
                }

                // The colour is bilinear in u and v between the corners c1 (0, 0), c2 (0, 1), c3 (1, 1), c4 (1, 0).
                var values = new double[colors[0].length];
                for (var k = 0; k < values.length; k++) {
                    values[k] = (1 - u) * (1 - v) * colors[0][k] + (1 - u) * v * colors[1][k] + u * v * colors[2][k] + u * (1 - v) * colors[3][k];
                }

                vertices[iu][iv] = new Vertex(x, y, values);
            }
        }

        for (var iu = 0; iu < n && !mesh.painter.stopped(); iu++) {
            for (var iv = 0; iv < n; iv++) {
                mesh.triangle(vertices[iu][iv], vertices[iu + 1][iv], vertices[iu][iv + 1]);
                mesh.triangle(vertices[iu + 1][iv], vertices[iu + 1][iv + 1], vertices[iu][iv + 1]);
            }
        }
    }
}
