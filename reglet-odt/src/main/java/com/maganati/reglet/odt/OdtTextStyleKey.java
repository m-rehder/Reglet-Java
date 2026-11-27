package com.maganati.reglet.odt;

import com.maganati.reglet.TextBaseline;
import com.maganati.reglet.TextEffects;
import com.maganati.reglet.TextStrikethrough;
import com.maganati.reglet.TextUnderlineStyle;

/** Formatting key for deduplicated automatic text styles. */
record OdtTextStyleKey(
        Boolean bold,
        Boolean italic,
        TextUnderlineStyle underlineStyle,
        String underlineColorHex,
        TextStrikethrough strikethrough,
        TextBaseline baseline,
        Double positionPercent,
        Boolean allCaps,
        Boolean smallCaps,
        TextEffects effects,
        String backgroundHex,
        Boolean kerning,
        Double characterSpacingPoints,
        Double horizontalScaling,
        String fontFamily,
        String eastAsianFontFamily,
        Double fontSizePoints,
        String colorHex,
        Boolean hidden,
        String border,
        String styleName) {}
