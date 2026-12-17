package com.maganati.reglet.css;

import com.maganati.reglet.html.internal.HtmlStyles;
import com.maganati.reglet.internal.NetText;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * A track list (css-grid-1, 7.2): the tracks before and after its {@code repeat(auto-fill | auto-fit)}, and the tracks that one
 * repeats (null without one). Names are compared without regard to case.
 */
record CssTrackList(Sequence head, Sequence repeat, Sequence tail, boolean fit) {
    /** Tracks in a row and the names of the lines around them (one set of names more than tracks). */
    static final class Sequence {
        final List<CssTrack> tracks = new ArrayList<>();
        final List<List<String>> names = new ArrayList<>();

        Sequence() {
            names.add(new ArrayList<>());
        }

        void add(CssTrack track) {
            tracks.add(track);
            names.add(new ArrayList<>());
        }

        List<String> lastNames() {
            return names.get(names.size() - 1);
        }

        void append(Sequence other) {
            lastNames().addAll(other.names.get(0));
            for (var index = 0; index < other.tracks.size() && tracks.size() < CssGrid.MAX_TRACKS; index++) {
                add(other.tracks.get(index));
                lastNames().addAll(other.names.get(index + 1));
            }
        }
    }

    /** Reads a track list; {@link #read} is false when it is not valid. */
    private static final class Reader {
        private final Function<String, CssLength> lengths;
        private final Sequence head = new Sequence();
        private final Sequence tail = new Sequence();
        private Sequence repeat;
        private boolean fit;

        Reader(Function<String, CssLength> lengths) {
            this.lengths = lengths;
        }

        boolean read(String text, Sequence first, boolean nested) {
            var inNames = false;
            for (var word : tokens(text)) {
                var target = repeat == null || nested ? first : tail;
                var comma = word.indexOf(',');
                if (word.equals("[") || word.equals("]")) {
                    if (inNames == word.equals("[")) {
                        return false;
                    }

                    inNames = !inNames;
                } else if (inNames) {
                    target.lastNames().add(word);
                } else if (word.startsWith("repeat(") && word.endsWith(")") && comma > 0 && !nested) {
                    if (!repeat(NetText.trim(word.substring(7, comma)), word.substring(comma + 1, word.length() - 1), target)) {
                        return false;
                    }
                } else {
                    var track = CssTrack.parse(word, lengths);
                    if (track == null) {
                        return false;
                    }

                    if (target.tracks.size() < CssGrid.MAX_TRACKS) {
                        target.add(track);
                    }
                }
            }

            return !inNames;
        }

        private boolean repeat(String count, String text, Sequence target) {
            var tracks = new Sequence();
            if (!read(text, tracks, true) || tracks.tracks.isEmpty()) {
                return false;
            }

            if (count.equals("auto-fill") || count.equals("auto-fit")) {
                if (repeat != null) {
                    return false;
                }

                repeat = tracks;
                fit = count.equals("auto-fit");
                return true;
            }

            var times = HtmlStyles.digits(count);
            if (times == null || times <= 0) {
                return false;
            }

            for (var round = 0; round < times && target.tracks.size() < CssGrid.MAX_TRACKS; round++) {
                target.append(tracks);
            }

            return true;
        }
    }

    /** A track list as written (lower case); null when it is none or not valid. */
    static CssTrackList parse(String value, Function<String, CssLength> lengths) {
        var reader = new Reader(lengths);
        return reader.read(value, reader.head, false) ? new CssTrackList(reader.head, reader.repeat, reader.tail, reader.fit) : null;
    }

    /** The words of a track list, its brackets apart. */
    static List<String> tokens(String text) {
        return CssValues.words(text.replace("[", " [ ").replace("]", " ] "));
    }

    Sequence expand(int repetitions) {
        var all = new Sequence();
        all.append(head);
        for (var round = 0; repeat != null && round < repetitions && all.tracks.size() < CssGrid.MAX_TRACKS; round++) {
            all.append(repeat);
        }

        all.append(tail);
        return all;
    }

    private static double fixed(CssTrack track, double space) {
        var least = track.min().isLength() ? track.min().length().resolve(space) : 0;
        return track.max().isLength() ? Math.max(track.max().length().resolve(space), least) : least;
    }

    /** How often the automatic repeat fits the space (css-grid-1, 7.2.3.2); once without a definite one (null). */
    static int repetitions(CssTrackList list, Double available, double gap) {
        if (list == null || list.repeat == null || available == null) {
            return 1;
        }

        var others = 0.0;
        for (var sequence : List.of(list.head, list.tail)) {
            for (var track : sequence.tracks) {
                others += fixed(track, available) + gap;
            }
        }

        var each = 0.0;
        for (var track : list.repeat.tracks) {
            each += fixed(track, available) + gap;
        }

        // A repeated track takes at least a pixel, so that no division by zero gives endless tracks (7.2.3.2).
        return (int) Math.clamp(Math.floor((available + gap - others + 0.001) / Math.max(each, CssValues.PIXEL)), 1.0, CssGrid.MAX_TRACKS);
    }
}
