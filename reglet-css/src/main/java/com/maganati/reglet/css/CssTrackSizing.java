package com.maganati.reglet.css;

import com.maganati.reglet.css.CssTrack.Kind;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import java.util.function.IntPredicate;
import java.util.function.IntToDoubleFunction;
import java.util.function.ToDoubleFunction;

/** The sizes of the tracks of one axis (css-grid-1, 11). */
final class CssTrackSizing {
    /**
     * What an item asks of the tracks it stands in: its outer minimum, min-content and max-content sizes, and its size without
     * content ({@code floor}) when the minimum is automatic (css-grid-1, 6.6), null when it is given.
     */
    record Demand(int start, int span, double minimum, double min, double max, Double floor) {}

    private interface Adder {
        void add(int track, double more);
    }

    private final List<CssTrack> tracks;
    private final List<Demand> items;
    private final Double available;
    private final double gap;
    private final int n;

    // Of each track: the kinds of its two sides, its size so far, its growth limit, the limit of fit-content(), the planned growth
    // of a step (-1 for a track it does not touch), and whether its limit was made finite in the last step and may still grow freely.
    private final Kind[] least;
    private final Kind[] most;
    private final double[] size;
    private final double[] limit;
    private final double[] cap;
    private final double[] planned;
    private final boolean[] open;

    private CssTrackSizing(List<CssTrack> tracks, List<Demand> items, Double available, double gap) {
        this.tracks = tracks;
        this.items = items;
        this.available = available;
        this.gap = gap;
        n = tracks.size();
        least = new Kind[n];
        most = new Kind[n];
        size = new double[n];
        limit = new double[n];
        cap = new double[n];
        planned = new double[n];
        open = new boolean[n];
    }

    /**
     * The sizes of the tracks.
     *
     * @param available the space of the axis; null for one that is sized by its content
     * @param maxContent without a space: the tracks at their largest content, else at their smallest
     * @param stretch tracks of size auto share what is left of the space
     */
    static double[] size(List<CssTrack> tracks, List<Demand> items, Double available, double gap, boolean maxContent, boolean stretch) {
        var sizing = new CssTrackSizing(tracks, items, available, gap);
        sizing.initialize();
        sizing.content();
        if (available != null) {
            sizing.fill(available, stretch);
        } else if (maxContent) {
            sizing.largest();
        }

        return sizing.size;
    }

    private static boolean intrinsic(Kind kind) {
        return kind != Kind.LENGTH && kind != Kind.FLEX;
    }

    private static boolean isContent(Kind kind) {
        return kind == Kind.MIN_CONTENT || kind == Kind.MAX_CONTENT;
    }

    private double factor(int track) {
        return tracks.get(track).max().factor();
    }

    /** A percentage of an unknown size is auto. */
    private Kind kind(CssTrack.Size side) {
        return side.length().isPercent() && available == null ? Kind.AUTO : side.kind();
    }

    private void initialize() {
        var space = available == null ? 0 : available;
        for (var t = 0; t < n; t++) {
            var min = tracks.get(t).min();
            var max = tracks.get(t).max();
            least[t] = kind(min);
            most[t] = kind(max);
            size[t] = least[t] == Kind.LENGTH ? min.length().resolve(space) : 0;
            cap[t] = most[t] == Kind.FIT_CONTENT ? max.length().resolve(space) : Double.POSITIVE_INFINITY;
            limit[t] = most[t] == Kind.LENGTH ? Math.max(size[t], max.length().resolve(space)) : Double.POSITIVE_INFINITY;
        }
    }

    /** The content of the items (11.5): those of one track, then the spanning ones from the narrowest, at last those across flexible tracks. */
    private void content() {
        var crossing = new ArrayList<Demand>();
        var spanning = new TreeMap<Integer, List<Demand>>();
        var grown = new double[n];
        Arrays.fill(grown, -1);
        for (var given : items) {
            var flex = false;
            var fixedMost = 0.0;
            for (var t = given.start; t < given.start + given.span; t++) {
                flex |= most[t] == Kind.FLEX;
                fixedMost += most[t] == Kind.LENGTH ? limit[t] : Double.POSITIVE_INFINITY;
            }

            // The automatic minimum: none across flexible tracks, and no more than fixed tracks hold.
            var item = given;
            if (given.floor != null) {
                var minimum = given.span > 1 && flex ? given.floor : Math.min(given.minimum, Math.max(given.floor, fixedMost + gap * (given.span - 1)));
                item = new Demand(given.start, given.span, minimum, given.min, given.max, given.floor);
            }

            if (item.span > 1) {
                (flex ? crossing : spanning.computeIfAbsent(item.span, span -> new ArrayList<>())).add(item);
                continue;
            }

            var only = item.start;
            size[only] = Math.max(size[only], switch (least[only]) {
                case MIN_CONTENT -> item.min;
                case MAX_CONTENT -> item.max;
                case AUTO -> item.minimum;
                default -> 0;
            });
            if (intrinsic(most[only])) {
                grown[only] = Math.max(grown[only], most[only] == Kind.MIN_CONTENT ? item.min : Math.min(item.max, cap[only]));
            }
        }

        for (var t = 0; t < n; t++) {
            limit[t] = Math.max(size[t], grown[t] >= 0 ? grown[t] : limit[t]);
        }

        for (var group : spanning.values()) {
            grow(group, Demand::minimum, t -> intrinsic(least[t]), false, false);
            grow(group, Demand::min, t -> isContent(least[t]), false, false);
            grow(group, Demand::max, t -> least[t] == Kind.MAX_CONTENT, false, false);
            grow(group, Demand::min, t -> intrinsic(most[t]), true, false);
            grow(group, Demand::max, t -> intrinsic(most[t]) && most[t] != Kind.MIN_CONTENT, true, false);
        }

        // Items across flexible tracks grow those alone, by their factors.
        grow(crossing, Demand::minimum, t -> most[t] == Kind.FLEX && intrinsic(least[t]), false, true);
        grow(crossing, Demand::min, t -> most[t] == Kind.FLEX && isContent(least[t]), false, true);
        for (var t = 0; t < n; t++) {
            limit[t] = Double.isInfinite(limit[t]) ? size[t] : Math.max(size[t], Math.min(limit[t], Math.max(cap[t], size[t])));
        }
    }

    /** Maximises the tracks in a space (11.6), then the flexible ones (11.7), then stretches those of size auto (11.8). */
    private void fill(double available, boolean stretch) {
        var space = available - gap * Math.max(0, n - 1);
        var all = new ArrayList<Integer>();
        var auto = new ArrayList<Integer>();
        for (var t = 0; t < n; t++) {
            all.add(t);
            if (most[t] == Kind.AUTO) {
                auto.add(t);
            }
        }

        share(all, space - sum(), t -> limit[t] - size[t], (t, more) -> size[t] += more);
        flex(fraction(0, n, space));
        var free = space - sum();
        if (stretch && free > 0) {
            auto.forEach(t -> size[t] += free / auto.size());
        }
    }

    /** The tracks at their largest content, without a space to fill. */
    private void largest() {
        var fraction = 0.0;
        for (var t = 0; t < n; t++) {
            size[t] = limit[t];
            fraction = most[t] == Kind.FLEX ? Math.max(fraction, size[t] / Math.max(1, factor(t))) : fraction;
        }

        for (var item : items) {
            var flexible = false;
            for (var t = item.start; t < item.start + item.span && !flexible; t++) {
                flexible = most[t] == Kind.FLEX;
            }

            fraction = flexible ? Math.max(fraction, fraction(item.start, item.span, item.max - gap * (item.span - 1))) : fraction;
        }

        flex(fraction);
    }

    // Added up in order, as .NET does.
    private double sum() {
        var sum = 0.0;
        for (var value : size) {
            sum += value;
        }

        return sum;
    }

    private void flex(double fraction) {
        for (var t = 0; t < n; t++) {
            size[t] = most[t] == Kind.FLEX ? Math.max(size[t], fraction * factor(t)) : size[t];
        }
    }

    /** The size of one fr (11.7.1): flexible tracks whose content is larger than their share count as fixed. */
    private double fraction(int start, int count, double space) {
        var flexible = new ArrayList<Integer>();
        var room = space;
        var factors = 0.0;
        for (var t = start; t < start + count; t++) {
            if (most[t] == Kind.FLEX && factor(t) > 0) {
                flexible.add(t);
                factors += factor(t);
            } else {
                room -= size[t];
            }
        }

        flexible.sort((a, b) -> Double.compare(size[b] / factor(b), size[a] / factor(a)));
        for (var t : flexible) {
            if (size[t] <= room / Math.max(1, factors) * factor(t)) {
                break;
            }

            room -= size[t];
            factors -= factor(t);
        }

        return factors > 1e-9 ? Math.max(0, room / Math.max(1, factors)) : 0;
    }

    /**
     * Distributes what the items ask beyond the tracks they span (11.5.1) to the affected tracks: up to their limits first, then
     * beyond. Items of one step are taken together: each track grows by the most one of them asks.
     */
    private void grow(List<Demand> group, ToDoubleFunction<Demand> demand, IntPredicate affects, boolean limits, boolean byFactor) {
        Arrays.fill(planned, -1);
        for (var item : group) {
            var affected = new ArrayList<Integer>();
            var free = demand.applyAsDouble(item) - gap * (item.span - 1);
            var factors = 0.0;
            for (var t = item.start; t < item.start + item.span; t++) {
                free -= limits && !Double.isInfinite(limit[t]) ? limit[t] : size[t];
                if (affects.test(t)) {
                    affected.add(t);
                    planned[t] = Math.max(planned[t], 0);
                    factors += byFactor ? factor(t) : 0;
                }
            }

            if (free <= 0 || affected.isEmpty()) {
                continue;
            }

            var share = new double[item.span];
            Adder add = (t, more) -> share[t - item.start] += more;
            if (factors > 0) {
                for (var t : affected) {
                    add.add(t, free * factor(t) / factors);
                }
            } else {
                var left = share(affected, free, t -> !limits ? limit[t] - size[t] : Double.isInfinite(limit[t]) ? cap[t] - size[t] : open[t] ? cap[t] - limit[t] : 0, add);
                var beyond = limits ? affected : affected.stream().filter(t -> intrinsic(most[t])).toList();

                // Beyond the limits without end, but fit-content() ends at its own.
                share(beyond.isEmpty() ? affected : beyond, left,
                    t -> limits ? cap[t] - share[t - item.start] - (Double.isInfinite(limit[t]) ? size[t] : limit[t]) : Double.POSITIVE_INFINITY, add);
            }

            for (var t : affected) {
                planned[t] = Math.max(planned[t], share[t - item.start]);
            }
        }

        for (var t = 0; t < n; t++) {
            if (limits) {
                var infinite = Double.isInfinite(limit[t]);
                open[t] = infinite && planned[t] >= 0;
                limit[t] = planned[t] < 0 ? limit[t] : (infinite ? size[t] : limit[t]) + planned[t];
            } else if (planned[t] > 0) {
                size[t] += planned[t];
                limit[t] = Math.max(limit[t], size[t]);
            }
        }
    }

    /** Shares space out equally, no track beyond its room; returns what is left. */
    private static double share(List<Integer> tracks, double given, IntToDoubleFunction room, Adder add) {
        record Room(int track, double most) {}

        if (given <= 0) {
            return 0;
        }

        // The room of each track before any is added to.
        var rooms = new ArrayList<Room>();
        for (var track : tracks) {
            rooms.add(new Room(track, Math.max(0, room.applyAsDouble(track))));
        }

        rooms.sort(Comparator.comparingDouble(Room::most));
        var space = given;
        var left = rooms.size();
        for (var entry : rooms) {
            var more = Math.min(entry.most, space / left--);
            space -= more;
            add.add(entry.track, more);
        }

        return space;
    }
}
