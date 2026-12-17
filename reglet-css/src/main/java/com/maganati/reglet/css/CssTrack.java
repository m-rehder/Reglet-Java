package com.maganati.reglet.css;

import com.maganati.reglet.internal.NetText;
import java.util.function.Function;

/** A track of a grid: its {@code minmax()} (css-grid-1, 7.2); a size alone is both sides of it. */
record CssTrack(Size min, Size max) {
    enum Kind { LENGTH, MIN_CONTENT, MAX_CONTENT, AUTO, FLEX, FIT_CONTENT }

    /** One side of a track's size: a length or percentage, a keyword, a factor ({@code fr}) or {@code fit-content()} with its limit. */
    record Size(Kind kind, CssLength length, double factor) {
        Size(Kind kind, CssLength length) {
            this(kind, length, 0);
        }

        boolean isLength() {
            return kind == Kind.LENGTH;
        }

        boolean isFlex() {
            return kind == Kind.FLEX;
        }
    }

    private static final Size AUTO_SIZE = new Size(Kind.AUTO, CssLength.AUTO);

    static final CssTrack AUTO = new CssTrack(AUTO_SIZE, AUTO_SIZE);

    /** A track size as written; null when it is none. */
    static CssTrack parse(String word, Function<String, CssLength> lengths) {
        var comma = word.indexOf(',');
        if (word.startsWith("minmax(") && word.endsWith(")") && comma > 0) {
            var least = side(NetText.trim(word.substring(7, comma)), lengths);
            var most = side(NetText.trim(word.substring(comma + 1, word.length() - 1)), lengths);
            return least == null || least.isFlex() || most == null ? null : new CssTrack(least, most);
        }

        if (word.startsWith("fit-content(") && word.endsWith(")")) {
            var limit = side(NetText.trim(word.substring(12, word.length() - 1)), lengths);
            return limit != null && limit.isLength() ? new CssTrack(AUTO_SIZE, new Size(Kind.FIT_CONTENT, limit.length)) : null;
        }

        var size = side(word, lengths);
        return size == null ? null : new CssTrack(size.isFlex() ? AUTO_SIZE : size, size);
    }

    private static Size side(String word, Function<String, CssLength> lengths) {
        switch (word) {
            case "auto":
                return AUTO_SIZE;
            case "min-content":
                return new Size(Kind.MIN_CONTENT, CssLength.AUTO);
            case "max-content":
                return new Size(Kind.MAX_CONTENT, CssLength.AUTO);
            default:
        }

        if (word.endsWith("fr")) {
            // Cut at 10^6 as the flex factors are, so a hostile factor gives a big track, not an overflow.
            var factor = CssValues.number(word.substring(0, word.length() - 2));
            return factor != null && factor >= 0 ? new Size(Kind.FLEX, CssLength.AUTO, Math.min(factor, 1_000_000)) : null;
        }

        var given = lengths.apply(word);
        return given != null && (given.isPoints() || given.isPercent()) && given.value() >= 0 ? new Size(Kind.LENGTH, given) : null;
    }
}
