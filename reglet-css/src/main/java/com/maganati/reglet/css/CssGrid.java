package com.maganati.reglet.css;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.internal.NetText;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongConsumer;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/**
 * A grid container's items in their places and the tracks they need, explicit and implicit (css-grid-1, 8). The items are in the
 * order they show ({@code order}).
 */
record CssGrid(List<Item> items, List<CssTrack> columns, List<CssTrack> rows) {
    /** The most explicit tracks, and the farthest line an item can name. */
    static final int MAX_TRACKS = 10_000;

    /** A quoted string in {@code grid-template-areas}. */
    static final Pattern STRINGS = Pattern.compile("\"[^\"]*+\"|'[^']*+'");

    // Cells looked at while placing the items of one grid.
    private static final long MAX_STEPS = 50_000_000;

    /** An item in its grid: its place in the document, the first row and column it takes, and how many. */
    record Item(CssBlock box, int index, int row, int rowSpan, int column, int columnSpan) {}

    /** The first track (null when it is left open) and the number of tracks. */
    private record Extent(Integer start, int span) {
        int end() {
            return (start == null ? 0 : start) + span;
        }
    }

    /** The tracks of an axis and where each of them went. */
    private record Tracks(List<CssTrack> tracks, int[] map) {}

    /** The rows of {@code grid-template-areas} as written; null unless all are as long. */
    static List<List<String>> areas(String value) {
        var rows = STRINGS.matcher(value).results().map(MatchResult::group).map(text -> NetText.splitWhitespace(text.substring(1, text.length() - 1))).toList();
        if (rows.isEmpty() || rows.size() > MAX_TRACKS) {
            return null;
        }

        var length = rows.get(0).size();
        return length == 0 || length > MAX_TRACKS || rows.stream().anyMatch(row -> row.size() != length) ? null : rows;
    }

    /** Places the items; {@code spend} counts the cells they take. */
    static CssGrid build(CssBlock box, int columnRepetitions, int rowRepetitions, LongConsumer spend) {
        return new Builder(box, columnRepetitions, rowRepetitions, spend).build();
    }

    private static final class Place {
        final CssBlock box;
        final int index;
        Extent major;
        Extent minor;

        Place(CssBlock box, int index, Extent major, Extent minor) {
            this.box = box;
            this.index = index;
            this.major = major;
            this.minor = minor;
        }
    }

    /** css-grid-1, 8.5 in the terms of {@code grid-auto-flow: row}, where the major axis is the rows; column turns the axes. */
    private static final class Builder {
        private final CssStyle style;
        private final boolean turned;
        private final Axis major;
        private final Axis minor;
        private final LongConsumer spend;
        private final List<Place> items = new ArrayList<>();
        private final Set<Long> taken = new HashSet<>();
        private long steps;

        Builder(CssBlock box, int columnRepetitions, int rowRepetitions, LongConsumer spend) {
            this.spend = spend;
            style = box.style;
            turned = style.gridFlowColumn;
            var columns = new Axis(style.gridColumns, columnRepetitions, style.gridAreas, false);
            var rows = new Axis(style.gridRows, rowRepetitions, style.gridAreas, true);
            major = turned ? columns : rows;
            minor = turned ? rows : columns;
            for (var child : box.children) {
                if (!child.outsideFlex()) {
                    var lines = child.style.gridLines;
                    var row = rows.resolve(lines.get(0), lines.get(2));
                    var column = columns.resolve(lines.get(1), lines.get(3));
                    items.add(new Place(child, items.size(), turned ? column : row, turned ? row : column));
                }
            }

            items.sort(Comparator.comparingInt(item -> item.box.style.order));
        }

        // The factor spreads the hash of neighbouring cells, which would else be row ^ column; being odd, it keeps them apart.
        private static long cell(int atMajor, int atMinor) {
            return ((long) atMajor << 32 | atMinor) * 0x9E3779B97F4A7C15L;
        }

        private boolean free(int atMajor, int atMinor, Place item) {
            for (var i = atMajor; i < atMajor + item.major.span; i++) {
                for (var j = atMinor; j < atMinor + item.minor.span; j++) {
                    if (++steps > MAX_STEPS) {
                        throw new DocumentValidationException("An HTML grid has too many items and tracks.", "html");
                    }

                    if (taken.contains(cell(i, j))) {
                        return false;
                    }
                }
            }

            return true;
        }

        private void take(Place item, int atMajor, int atMinor) {
            spend.accept((long) item.major.span * item.minor.span);
            item.major = new Extent(atMajor, item.major.span);
            item.minor = new Extent(atMinor, item.minor.span);
            for (var i = atMajor; i < item.major.end(); i++) {
                for (var j = atMinor; j < item.minor.end(); j++) {
                    taken.add(cell(i, j));
                }
            }
        }

        private static Extent moved(Extent extent, int lead) {
            return extent.start == null ? extent : new Extent(extent.start + lead, extent.span);
        }

        CssGrid build() {
            // Lines before the first explicit one move everything down by as many tracks.
            var leadMajor = 0;
            var leadMinor = 0;
            for (var item : items) {
                leadMajor = Math.max(leadMajor, item.major.start == null ? 0 : -item.major.start);
                leadMinor = Math.max(leadMinor, item.minor.start == null ? 0 : -item.minor.start);
            }

            for (var item : items) {
                item.major = moved(item.major, leadMajor);
                item.minor = moved(item.minor, leadMinor);
            }

            var open = items.stream().filter(item -> item.major.start == null).toList();
            var inMajor = items.stream().filter(item -> item.major.start != null && item.minor.start == null).toList();
            for (var item : items) {
                if (item.major.start != null && item.minor.start != null) {
                    take(item, item.major.start, item.minor.start);
                }
            }

            // Items that name their row only: the first free columns in it, after those placed there before (unless dense).
            var inRow = new HashMap<Integer, Integer>();
            for (var item : inMajor) {
                int at = item.major.start;
                int next = style.gridDense ? 0 : inRow.getOrDefault(at, 0);
                while (!free(at, next, item)) {
                    next++;
                }

                take(item, at, next);
                inRow.put(at, item.minor.end());
            }

            var width = leadMinor + minor.count;
            for (var item : items) {
                width = Math.max(width, item.minor.end());
            }

            placeOpen(open, width);
            var height = leadMajor + major.count;
            for (var item : items) {
                height = Math.max(height, item.major.end());
            }

            var majors = major.tracks(turned ? style.gridAutoColumns : style.gridAutoRows, leadMajor, height, items.stream().map(item -> item.major).toList());
            var minors = minor.tracks(turned ? style.gridAutoRows : style.gridAutoColumns, leadMinor, width, items.stream().map(item -> item.minor).toList());
            var placed = new ArrayList<Item>();
            for (var item : items) {
                var m = majors.map[item.major.start];
                var n = minors.map[item.minor.start];
                placed.add(turned ? new Item(item.box, item.index, n, item.minor.span, m, item.major.span) : new Item(item.box, item.index, m, item.major.span, n, item.minor.span));
            }

            return new CssGrid(placed, turned ? majors.tracks : minors.tracks, turned ? minors.tracks : majors.tracks);
        }

        /**
         * Places the items that leave their row open by the cursor. Dense starts over for each item; as cells only fill up, an item
         * of a size and column seen before goes on where that one was found.
         */
        private void placeOpen(List<Place> open, int width) {
            var cursorMajor = 0;
            var cursorMinor = 0;
            var found = new HashMap<List<Extent>, int[]>();
            for (var item : open) {
                var shape = List.of(item.major, item.minor);
                if (style.gridDense) {
                    var last = found.getOrDefault(shape, new int[2]);
                    cursorMajor = last[0];
                    cursorMinor = last[1];
                }

                if (item.minor.start != null) {
                    int column = item.minor.start;
                    cursorMajor += column < cursorMinor ? 1 : 0;
                    cursorMinor = column;
                    while (!free(cursorMajor, cursorMinor, item)) {
                        cursorMajor++;
                    }
                } else {
                    while (cursorMinor + item.minor.span > width || !free(cursorMajor, cursorMinor, item)) {
                        if (++cursorMinor + item.minor.span > width) {
                            cursorMajor++;
                            cursorMinor = 0;
                        }
                    }
                }

                take(item, cursorMajor, cursorMinor);
                found.put(shape, new int[] {cursorMajor, cursorMinor});
            }
        }
    }

    /** The explicit tracks and named lines of one axis. */
    private static final class Axis {
        private final CssTrackList.Sequence explicit;
        private final Map<String, List<Integer>> lines = new HashMap<>();

        // The tracks of auto-fit, which go when no item stands in them.
        private final int fittedFrom;
        private final int fittedTo;
        private final int count;

        Axis(CssTrackList list, int repetitions, List<List<String>> areas, boolean byRow) {
            explicit = list == null ? new CssTrackList.Sequence() : list.expand(repetitions);
            var fits = list != null && list.fit();
            fittedFrom = fits ? list.head().tracks.size() : 0;
            fittedTo = fits ? Math.min(explicit.tracks.size(), fittedFrom + list.repeat().tracks.size() * repetitions) : 0;
            for (var line = 0; line < explicit.names.size(); line++) {
                for (var name : explicit.names.get(line)) {
                    name(name, line);
                }
            }

            if (areas == null) {
                count = explicit.tracks.size();
            } else {
                count = Math.max(explicit.tracks.size(), byRow ? areas.size() : areas.get(0).size());
                var extents = new HashMap<String, int[]>();
                for (var row = 0; row < areas.size(); row++) {
                    for (var column = 0; column < areas.get(row).size(); column++) {
                        var at = byRow ? row : column;
                        var known = extents.computeIfAbsent(areas.get(row).get(column), name -> new int[] {at, at});
                        known[0] = Math.min(known[0], at);
                        known[1] = Math.max(known[1], at);
                    }
                }

                extents.forEach((name, extent) -> {
                    if (name.charAt(0) != '.') {
                        name(name + "-start", extent[0]);
                        name(name + "-end", extent[1] + 1);
                    }
                });
            }

            lines.values().forEach(Collections::sort);
        }

        private void name(String name, int line) {
            lines.computeIfAbsent(name, key -> new ArrayList<>()).add(line);
        }

        /** The tracks between two lines (css-grid-1, 8.3); no start when they leave it open. */
        Extent resolve(CssGridLine start, CssGridLine given) {
            var end = start.span() && given.span() ? CssGridLine.AUTO : given;
            if (!start.isLine() && !end.isLine()) {
                var span = start.span() ? start : end;
                return new Extent(null, span.name() == null && span.number() != null ? span.number() : 1);
            }

            var from = start.isLine() ? line(start, "-start") : 0;
            var to = end.isLine() ? line(end, "-end") : 0;
            if (!end.isLine()) {
                to = !end.span() ? from + 1 : end.name() == null ? from + end.number() : next(end, from, 1);
            } else if (!start.isLine()) {
                from = !start.span() ? to - 1 : start.name() == null ? to - start.number() : next(start, to, -1);
            }

            return new Extent(Math.min(from, to), Math.max(1, Math.abs(to - from)));
        }

        private int line(CssGridLine line, String side) {
            if (line.name() == null) {
                return line.number() > 0 ? line.number() - 1 : count + 1 + line.number();
            }

            if (line.number() == null && lines.containsKey(line.name() + side)) {
                return lines.get(line.name() + side).get(0);
            }

            // All implicit lines count as having the name.
            var named = lines.getOrDefault(line.name(), List.of());
            int number = line.number() == null ? 1 : line.number();
            if (number > 0) {
                return number <= named.size() ? named.get(number - 1) : count + number - named.size();
            }

            return -number <= named.size() ? named.get(named.size() + number) : number + named.size();
        }

        /** The line a span of a name reaches from another line, forwards or backwards. */
        private int next(CssGridLine span, int from, int direction) {
            var named = lines.getOrDefault(span.name(), List.of()).stream().filter(line -> direction > 0 ? line > from : line < from).toList();
            int number = span.number() == null ? 1 : span.number();
            if (number > named.size()) {
                return direction > 0 ? Math.max(count, from) + number - named.size() : Math.min(0, from) - number + named.size();
            }

            return named.get(direction > 0 ? number - 1 : named.size() - number);
        }

        /** The tracks of the axis with the implicit ones around the explicit, and where each track went (empty ones of auto-fit go). */
        Tracks tracks(List<CssTrack> implicit, int lead, int all, List<Extent> items) {
            var used = new int[all + 1];
            for (var item : items) {
                used[item.start]++;
                used[item.end()]--;
            }

            var tracks = new ArrayList<CssTrack>(all);
            var map = new int[all];
            var inside = 0;
            for (var index = 0; index < all; index++) {
                inside += used[index];
                map[index] = tracks.size();
                var at = index - lead;
                if (at >= fittedFrom && at < fittedTo && inside == 0) {
                    continue;
                }

                tracks.add(at >= 0 && at < explicit.tracks.size() ? explicit.tracks.get(at) : implicit.get(Math.floorMod(at < 0 ? at : at - explicit.tracks.size(), implicit.size())));
            }

            return new Tracks(tracks, map);
        }
    }
}
