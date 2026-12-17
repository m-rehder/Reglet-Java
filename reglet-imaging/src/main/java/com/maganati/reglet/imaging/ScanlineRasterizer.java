package com.maganati.reglet.imaging;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Turns polygons in device pixels into coverage: 16 sample lines a pixel row, each crossed exactly in x, with the
 * non-zero or even-odd rule (ADR-0053 phase 7a).
 */
final class ScanlineRasterizer {
    private static final int SAMPLES = 16;
    private static final float SAMPLE_WEIGHT = 1f / SAMPLES;

    private final int width;
    private final int height;
    private final float[] cover;
    private final float[] run;
    private final List<Edge> edges = new ArrayList<>();
    // The edges the sample line crosses, the first activeCount of it.
    private int[] active = new int[16];
    // The crossings of a sample line: x and winding step.
    private double[] crossingX = new double[16];
    private int[] crossingStep = new int[16];

    ScanlineRasterizer(int width, int height) {
        this.width = width;
        this.height = height;
        cover = new float[width + 2];
        this.run = new float[width + 2];
    }

    /** A pixel row with the coverage of its pixels x0 to x1. */
    interface Row {
        void accept(int y, int x0, int x1, float[] cover);
    }

    /** The number of edges of the current shape. */
    int edgeCount() {
        return edges.size();
    }

    private record Edge(double x0, double y0, double x1, double y1, int winding) {
        double xAt(double y) {
            return x0 + (y - y0) * (x1 - x0) / (y1 - y0);
        }
    }

    void clear() {
        edges.clear();
    }

    /** Adds a closed polygon in device pixels. */
    void addPolygon(List<Point> points) {
        for (var index = 0; index < points.size(); index++) {
            addLine(points.get(index), points.get((index + 1) % points.size()));
        }
    }

    void addLine(Point from, Point to) {
        // Coordinates beyond a trillion pixels are garbage; their differences would overflow to infinity.
        if (from.y() == to.y() || !(Math.abs(from.x()) < 1e12 && Math.abs(from.y()) < 1e12 && Math.abs(to.x()) < 1e12 && Math.abs(to.y()) < 1e12)) {
            return;
        }

        edges.add(from.y() < to.y() ? new Edge(from.x(), from.y(), to.x(), to.y(), 1) : new Edge(to.x(), to.y(), from.x(), from.y(), -1));
    }

    /**
     * Calls {@code row} for every pixel row the shape touches with the coverage (0 to 1) of the pixels {@code x0} to
     * {@code x1}; returns the pixels visited, the work it cost.
     */
    long fill(boolean evenOdd, Row row) {
        return fill(evenOdd, row, Long.MAX_VALUE);
    }

    long fill(boolean evenOdd, Row row, long budget) {
        if (edges.size() == 0) {
            return 0;
        }

        edges.sort(Comparator.comparingDouble(Edge::y0));
        if (active.length < edges.size()) {
            active = new int[edges.size()];
            crossingX = new double[edges.size()];
            crossingStep = new int[edges.size()];
        }

        var minY = Math.max(0, (int) Math.floor(edges.get(0).y0));
        var maxY = Double.NEGATIVE_INFINITY;
        for (var edge : edges) {
            maxY = Math.max(maxY, edge.y1);
        }

        var lastRow = (int) Math.min(this.height - 1, Math.ceil(maxY));
        var next = 0;
        long work = 0;
        var activeCount = 0;
        for (var y = minY; y <= lastRow && work <= budget; y++) {
            // Rows that no edge reaches are skipped.
            if (activeCount == 0 && next < edges.size() && edges.get(next).y0 >= y + 1) {
                y = (int) Math.min(lastRow, Math.floor(edges.get(next).y0));
            }

            work += SAMPLES;
            int left = Integer.MAX_VALUE, right = -1;
            for (var sample = 0; sample < SAMPLES; sample++) {
                var sampleY = y + (sample + 0.5) / SAMPLES;
                while (next < edges.size() && edges.get(next).y0 <= sampleY) {
                    active[activeCount++] = next++;
                }

                var kept = 0;
                for (var at = 0; at < activeCount; at++) {
                    if (edges.get(active[at]).y1 > sampleY) {
                        active[kept++] = active[at];
                    }
                }

                activeCount = kept;
                if (activeCount == 0) {
                    if (next >= edges.size()) {
                        break;
                    }

                    continue;
                }

                var crossings = 0;
                for (var at = 0; at < activeCount; at++) {
                    var edge = edges.get(active[at]);
                    if (edge.y0 <= sampleY) {
                        crossingX[crossings] = edge.xAt(sampleY);
                        crossingStep[crossings++] = edge.winding;
                    }
                }

                work += crossings;
                sortByX(crossings);
                var winding = 0;
                var start = 0.0;
                for (var crossing = 0; crossing < crossings; crossing++) {
                    var wasInside = evenOdd ? (winding & 1) != 0 : winding != 0;
                    winding += crossingStep[crossing];
                    var isInside = evenOdd ? (winding & 1) != 0 : winding != 0;
                    if (!wasInside && isInside) {
                        start = crossingX[crossing];
                    } else if (wasInside && !isInside) {
                        var from = Math.clamp(start, 0.0, this.width);
                        var to = Math.clamp(crossingX[crossing], 0.0, this.width);
                        if (to > from) {
                            span(from, to);
                            left = Math.min(left, (int) from);
                            right = Math.max(right, Math.min((int) to, this.width - 1));
                        }
                    }
                }
            }

            if (right < left) {
                continue;
            }

            // Whole pixels were counted as a running sum, partial ones directly.
            var run = 0f;
            for (var x = left; x <= right; x++) {
                run += this.run[x];
                var value = cover[x] + run;
                cover[x] = value < 0 ? 0 : value > 1 ? 1 : value;
                this.run[x] = 0;
            }

            this.run[right + 1] = 0;
            row.accept(y, left, right, cover);
            Arrays.fill(cover, left, right + 1, 0);
            work += right - left + 1;
        }

        return work;
    }

    /** Insertion sort for the usual few crossings of a row, a full sort for many. */
    private void sortByX(int count) {
        if (count > 16) {
            var order = new Integer[count];
            Arrays.setAll(order, index -> index);
            Arrays.sort(order, Comparator.comparingDouble(index -> crossingX[index]));
            var x = Arrays.copyOf(crossingX, count);
            var step = Arrays.copyOf(crossingStep, count);
            for (var index = 0; index < count; index++) {
                crossingX[index] = x[order[index]];
                crossingStep[index] = step[order[index]];
            }

            return;
        }

        for (var index = 1; index < count; index++) {
            var x = crossingX[index];
            var step = crossingStep[index];
            var at = index - 1;
            while (at >= 0 && crossingX[at] > x) {
                crossingX[at + 1] = crossingX[at];
                crossingStep[at + 1] = crossingStep[at];
                at--;
            }

            crossingX[at + 1] = x;
            crossingStep[at + 1] = step;
        }
    }

    private void span(double from, double to) {
        var first = (int) from;
        var last = (int) to;
        if (first == last) {
            cover[first] += (float) (to - from) * SAMPLE_WEIGHT;
        } else {
            cover[first] += (float) (first + 1 - from) * SAMPLE_WEIGHT;
            if (last > first + 1) {
                this.run[first + 1] += SAMPLE_WEIGHT;
                this.run[last] -= SAMPLE_WEIGHT;
            }

            if (last < this.width) {
                cover[last] += (float) (to - last) * SAMPLE_WEIGHT;
            }
        }
    }
}
