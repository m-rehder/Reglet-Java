package com.maganati.reglet.imaging;

/** How one axis of an image maps to its scaled size, for the output indices from 0 to a bound. */
final class AxisMap {
    int[] start = {};
    int[] end = {};
    double[] fraction = {};
    boolean bilinear;

    /**
     * Splash's scaling: shrinking takes the source samples a Bresenham step covers; growing repeats each sample
     * for its step; bilinear accumulates the source position step by step, as Splash's expandRow does.
     */
    static AxisMap create(int source, long scaled, long from, int count, boolean bilinear) {
        var map = new AxisMap();
        map.bilinear = bilinear;
        map.start = new int[count];
        map.end = new int[count];
        if (bilinear) {
            // Splash accumulates the position from 0; far into a huge image the product stands in.
            map.fraction = new double[count];
            var step = (double) source / scaled;
            var position = 0.0;
            if (from <= 1 << 20) {
                for (var skipped = 0L; skipped < from; skipped++) {
                    position += step;
                }
            } else {
                position = from * step;
            }

            for (var index = 0; index < count; index++) {
                var whole = Math.floor(position);
                map.start[index] = (int) Math.clamp(whole, 0.0, source - 1);
                map.end[index] = Math.min(map.start[index] + 1, source - 1);
                map.fraction[index] = position - whole;
                position += step;
            }

            return map;
        }

        if (scaled < source) {
            var p = source / scaled;
            var q = source % scaled;
            for (var index = 0; index < count; index++) {
                var output = from + index;
                map.start[index] = (int) (output * p + output * q / scaled);
                map.end[index] = (int) ((output + 1) * p + (output + 1) * q / scaled);
            }

            return map;
        }

        // Growing: sample j fills the outputs from j·p + ⌊j·q/source⌋ on; the first visible one found by division.
        var pp = scaled / source;
        var qq = scaled % source;
        var current = (long) Math.clamp(from * source / scaled, 0, source - 1);
        while (current > 0 && first(current, pp, qq, source) > from) {
            current--;
        }

        for (var index = 0; index < count; index++) {
            while (current + 1 < source && first(current + 1, pp, qq, source) <= from + index) {
                current++;
            }

            map.start[index] = (int) current;
            map.end[index] = (int) current + 1;
        }

        return map;
    }

    private static long first(long sample, long pp, long qq, int source) {
        return sample * pp + sample * qq / source;
    }
}
