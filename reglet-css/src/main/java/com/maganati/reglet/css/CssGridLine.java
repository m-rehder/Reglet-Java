package com.maganati.reglet.css;

/** A grid line an item names (css-grid-1, 8.3): a number, a name, both, or a {@code span} of them; {@link #AUTO} has neither. */
record CssGridLine(Integer number, String name, boolean span) {
    static final CssGridLine AUTO = new CssGridLine(null, null, false);

    /** Names a place (not auto, not a span). */
    boolean isLine() {
        return (number != null || name != null) && !span;
    }

    /** A line as written; null when it is not valid. */
    static CssGridLine parse(String value) {
        Integer number = null;
        String name = null;
        var span = false;
        for (var word : CssValues.words(value)) {
            var given = number == null ? CssValues.integer(word) : null;
            var first = word.charAt(0);
            if (word.equals("span") && !span) {
                span = true;
            } else if (given != null) {
                number = Math.clamp(given, -CssGrid.MAX_TRACKS, CssGrid.MAX_TRACKS);
            } else if (name == null && (Character.isLetter(first) || first == '_' || first == '-') && word.indexOf('(') < 0) {
                name = word;
            } else {
                return null;
            }
        }

        var auto = "auto".equals(name);
        if ((number != null && number == 0) || (span && (number == null ? name == null : number < 0)) || (auto && (span || number != null))) {
            return null;
        }

        return auto ? AUTO : new CssGridLine(number, name, span);
    }
}
