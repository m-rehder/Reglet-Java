package com.maganati.reglet.css;

import com.maganati.reglet.internal.NetText;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/** The properties of grids and their items (css-grid-1, 7, 8) in the cascade; a declaration that is not valid is left out. */
final class CssGridProperties {
    /** A track list as written: {@code none} is a value without a list. */
    private record Tracks(CssTrackList list) {}

    private CssGridProperties() {}

    /** The places in {@code gridLines} a property sets; null when it sets none. */
    private static int[] linesOf(String property) {
        return switch (property) {
            case "grid-row-start" -> new int[] {0};
            case "grid-column-start" -> new int[] {1};
            case "grid-row-end" -> new int[] {2};
            case "grid-column-end" -> new int[] {3};
            case "grid-row" -> new int[] {0, 2};
            case "grid-column" -> new int[] {1, 3};
            case "grid-area" -> new int[] {0, 1, 2, 3};
            default -> null;
        };
    }

    private static Tracks tracks(String value, Function<String, CssLength> lengths) {
        var list = value.equals("none") ? null : CssTrackList.parse(value, lengths);
        return list == null && !value.equals("none") ? null : new Tracks(list);
    }

    private static List<CssTrack> sizes(String value, Function<String, CssLength> lengths, List<CssTrack> current) {
        var list = CssTrackList.parse(value, lengths);
        return list != null && list.repeat() == null && !list.head().tracks.isEmpty() ? list.head().tracks : current;
    }

    static void apply(CssStyle style, String property, String keyword, Function<String, CssLength> lengths, Consumer<String> warn) {
        if (CssTrackList.tokens(keyword).stream().anyMatch(word -> word.equals("subgrid") || word.equals("masonry"))) {
            warn.accept("HTML to PDF: subgrid and masonry are not supported; the tracks of the grid itself are used.");
            return;
        }

        switch (property) {
            case "grid-template-columns" -> {
                var columns = tracks(keyword, lengths);
                style.gridColumns = columns == null ? style.gridColumns : columns.list;
            }
            case "grid-template-rows" -> {
                var rows = tracks(keyword, lengths);
                style.gridRows = rows == null ? style.gridRows : rows.list;
            }
            case "grid-template-areas" -> {
                var areas = CssGrid.areas(keyword);
                style.gridAreas = areas != null || keyword.equals("none") ? areas : style.gridAreas;
            }
            case "grid-auto-columns" -> style.gridAutoColumns = sizes(keyword, lengths, style.gridAutoColumns);
            case "grid-auto-rows" -> style.gridAutoRows = sizes(keyword, lengths, style.gridAutoRows);
            case "grid-auto-flow" -> {
                var words = CssValues.words(keyword);
                if (words.stream().allMatch(word -> word.equals("row") || word.equals("column") || word.equals("dense"))) {
                    style.gridFlowColumn = words.contains("column");
                    style.gridDense = words.contains("dense");
                }
            }
            case "grid-template", "grid" -> template(style, property.equals("grid"), keyword, lengths);
            default -> {
                var places = linesOf(property);
                if (places != null) {
                    lines(style, places, Arrays.stream(keyword.split("/", -1)).map(part -> CssGridLine.parse(NetText.trim(part))).toList());
                }
            }
        }
    }

    private static void lines(CssStyle style, int[] places, List<CssGridLine> given) {
        if (given.size() > places.length || given.stream().anyMatch(line -> line == null)) {
            return;
        }

        // A line left out is the one before it on its axis when that is a name alone, else auto.
        var lines = new ArrayList<>(style.gridLines);
        for (var index = 0; index < places.length; index++) {
            var other = lines.get(places[Math.max(0, index - 2)]);
            lines.set(places[index], index < given.size() ? given.get(index) : other.number() == null && !other.span() ? other : CssGridLine.AUTO);
        }

        style.gridLines = lines;
    }

    /**
     * {@code grid-template}: rows / columns, or areas with the sizes of their rows / columns; {@code grid}: the same, or one side
     * filled by auto-flow.
     */
    private static void template(CssStyle style, boolean all, String value, Function<String, CssLength> lengths) {
        var slash = value.lastIndexOf('/');
        var before = slash < 0 ? value : NetText.trim(value.substring(0, slash));
        var after = slash < 0 ? "none" : NetText.trim(value.substring(slash + 1));
        Tracks rows;
        Tracks columns;
        List<List<String>> areas = null;
        var autoRows = List.of(CssTrack.AUTO);
        var autoColumns = autoRows;
        var flowColumn = false;
        var dense = false;
        var inRows = before.contains("auto-flow");
        if (all && slash >= 0 && (inRows || after.contains("auto-flow"))) {
            var words = CssValues.words(inRows ? before : after);
            dense = words.remove("dense");
            flowColumn = !inRows;
            var other = words.remove("auto-flow") ? tracks(inRows ? after : before, lengths) : null;
            var sizes = words.isEmpty() ? autoRows : sizes(String.join(" ", words), lengths, null);
            if (other == null || sizes == null) {
                return;
            }

            rows = inRows ? new Tracks(null) : other;
            columns = inRows ? other : new Tracks(null);
            autoRows = inRows ? sizes : autoRows;
            autoColumns = inRows ? autoColumns : sizes;
        } else {
            var named = before.indexOf('"') >= 0 || before.indexOf('\'') >= 0;
            areas = named ? CssGrid.areas(before) : null;
            rows = named && areas == null ? null : tracks(named ? rowsOfAreas(before) : before, lengths);
            columns = tracks(after, lengths);
            if (rows == null || columns == null) {
                return;
            }
        }

        style.gridRows = rows.list;
        style.gridColumns = columns.list;
        style.gridAreas = areas;
        if (all) {
            style.gridAutoRows = autoRows;
            style.gridAutoColumns = autoColumns;
            style.gridFlowColumn = flowColumn;
            style.gridDense = dense;
        }
    }

    /** The track list of rows written with their areas: each is a track, of the size after it or auto; names in brackets stay. */
    private static String rowsOfAreas(String value) {
        var list = new ArrayList<String>();
        var open = false;
        var names = false;
        for (var word : CssTrackList.tokens(CssGrid.STRINGS.matcher(value).replaceAll(" \" "))) {
            names = word.equals("[") || (names && !word.equals("]"));
            if (word.equals("\"") || word.equals("[")) {
                if (open) {
                    list.add("auto");
                }

                open = word.equals("\"");
                if (open) {
                    continue;
                }
            } else if (!names && !word.equals("]")) {
                open = false;
            }

            list.add(word);
        }

        if (open) {
            list.add("auto");
        }

        return String.join(" ", list);
    }

    /** Takes a property of {@code source} over, for {@code inherit}, {@code initial} and {@code unset}. */
    static void copy(CssStyle style, CssStyle source, String property) {
        var all = property.equals("grid");
        var template = all || property.equals("grid-template");
        if (template || property.equals("grid-template-columns")) {
            style.gridColumns = source.gridColumns;
        }

        if (template || property.equals("grid-template-rows")) {
            style.gridRows = source.gridRows;
        }

        if (template || property.equals("grid-template-areas")) {
            style.gridAreas = source.gridAreas;
        }

        if (all || property.equals("grid-auto-columns")) {
            style.gridAutoColumns = source.gridAutoColumns;
        }

        if (all || property.equals("grid-auto-rows")) {
            style.gridAutoRows = source.gridAutoRows;
        }

        if (all || property.equals("grid-auto-flow")) {
            style.gridFlowColumn = source.gridFlowColumn;
            style.gridDense = source.gridDense;
        }

        var places = linesOf(property);
        if (places != null) {
            var lines = new ArrayList<>(style.gridLines);
            for (var place : places) {
                lines.set(place, source.gridLines.get(place));
            }

            style.gridLines = lines;
        }
    }
}
