package com.maganati.reglet.css;

/** A length as CSS gives it before layout: points, a percentage of the containing block, or {@code auto}. */
record CssLength(double value, Kind kind) {
    enum Kind { POINTS, PERCENT, AUTO, NONE }

    static final CssLength ZERO = new CssLength(0, Kind.POINTS);
    static final CssLength AUTO = new CssLength(0, Kind.AUTO);
    static final CssLength NONE = new CssLength(0, Kind.NONE);

    static CssLength points(double value) {
        return new CssLength(value, Kind.POINTS);
    }

    boolean isAuto() {
        return kind == Kind.AUTO;
    }

    boolean isNone() {
        return kind == Kind.NONE;
    }

    boolean isPoints() {
        return kind == Kind.POINTS;
    }

    boolean isPercent() {
        return kind == Kind.PERCENT;
    }

    /** The length in points; a percentage of {@code reference}, auto and none as 0. */
    double resolve(double reference) {
        return resolve(reference, 0);
    }

    /** The length in points; a percentage of {@code reference}, auto and none as {@code fallback}. */
    double resolve(double reference, double fallback) {
        return switch (kind) {
            case POINTS -> value;
            // Nested percentages multiply; the result stays within the largest length, so no infinity reaches the PDF.
            case PERCENT -> Math.clamp(value * reference / 100, -CssValues.MAX_LENGTH, CssValues.MAX_LENGTH);
            default -> fallback;
        };
    }
}
