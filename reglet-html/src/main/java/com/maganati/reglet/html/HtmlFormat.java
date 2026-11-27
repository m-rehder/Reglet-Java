package com.maganati.reglet.html;

import com.maganati.reglet.Color;
import com.maganati.reglet.TextBaseline;

/** The character formatting while walking the tree. */
record HtmlFormat(boolean bold, boolean italic, boolean underline, boolean strike, TextBaseline baseline, Color color,
                  Color background, String family, Double size, boolean preformatted) {
    static final HtmlFormat NONE = new HtmlFormat(false, false, false, false, null, null, null, null, null, false);

    HtmlFormat withBold(boolean value) {
        return new HtmlFormat(value, italic, underline, strike, baseline, color, background, family, size, preformatted);
    }

    HtmlFormat withItalic(boolean value) {
        return new HtmlFormat(bold, value, underline, strike, baseline, color, background, family, size, preformatted);
    }

    HtmlFormat withUnderline(boolean value) {
        return new HtmlFormat(bold, italic, value, strike, baseline, color, background, family, size, preformatted);
    }

    HtmlFormat withStrike(boolean value) {
        return new HtmlFormat(bold, italic, underline, value, baseline, color, background, family, size, preformatted);
    }

    HtmlFormat withBaseline(TextBaseline value) {
        return new HtmlFormat(bold, italic, underline, strike, value, color, background, family, size, preformatted);
    }

    HtmlFormat withColor(Color value) {
        return new HtmlFormat(bold, italic, underline, strike, baseline, value, background, family, size, preformatted);
    }

    HtmlFormat withBackground(Color value) {
        return new HtmlFormat(bold, italic, underline, strike, baseline, color, value, family, size, preformatted);
    }

    HtmlFormat withFamily(String value) {
        return new HtmlFormat(bold, italic, underline, strike, baseline, color, background, value, size, preformatted);
    }

    HtmlFormat withSize(Double value) {
        return new HtmlFormat(bold, italic, underline, strike, baseline, color, background, family, value, preformatted);
    }

    HtmlFormat withPreformatted(boolean value) {
        return new HtmlFormat(bold, italic, underline, strike, baseline, color, background, family, size, value);
    }
}
