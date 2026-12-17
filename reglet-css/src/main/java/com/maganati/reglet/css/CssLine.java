package com.maganati.reglet.css;

import java.util.ArrayList;
import java.util.List;

/** A line box: its atoms, its height above and below the baseline, and where it starts. */
final class CssLine {
    final List<CssAtom> atoms = new ArrayList<>();

    /** Floats and positioned boxes met after the line's first content: placed below the line. */
    final List<CssAtom> floats = new ArrayList<>();
    double top;
    double bottom;

    /** Offset of the first atom from the content edge (indent and alignment). */
    double left;
    boolean forced;

    /** The {@code clear} of the forced break that ends the line. */
    String clear = "none";

    /** Holds more than anchors. */
    boolean hasContent;

    double height() {
        return top + bottom;
    }

    /** The index of the last atom that is no space (and no anchor with {@code skipAnchors}), or -1. */
    int lastContent(boolean skipAnchors) {
        var last = atoms.size() - 1;
        while (last >= 0 && (atoms.get(last).kind == CssAtom.Kind.SPACE || (skipAnchors && atoms.get(last).kind == CssAtom.Kind.ANCHOR))) {
            last--;
        }

        return last;
    }
}
