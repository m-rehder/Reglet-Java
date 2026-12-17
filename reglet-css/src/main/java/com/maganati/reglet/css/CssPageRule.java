package com.maganati.reglet.css;

import java.util.List;
import java.util.Map;

/**
 * An {@code @page} rule (CSS Paged Media, 3): its selector, its page-context declarations and its margin boxes.
 *
 * @param name the page name it selects (lower case); null for any page
 * @param first selects the first page only
 * @param side selects left pages (1) or right pages (2) only; 0 for both
 * @param blank selects blank pages only, which this layout does not make
 * @param context the declarations of the page context other than size and margins, inherited by its margin boxes
 * @param boxes the declarations of its margin boxes by name ({@code top-center} and the others)
 * @param pageBox its {@code size} and {@code margin} declarations in order
 */
record CssPageRule(String name, boolean first, int side, boolean blank, String context, Map<String, String> boxes, List<Map.Entry<String, String>> pageBox) {
    /** The specificity of 3.4: a page name over pseudo-classes, :first and :blank over :left and :right. */
    int specificity() {
        return (name == null ? 0 : 100) + (first ? 10 : 0) + (blank ? 10 : 0) + (side != 0 ? 1 : 0);
    }

    /** Whether the rule applies to the page at {@code index} (0 is the first, a right page) named {@code pageName}. */
    boolean matches(int index, String pageName) {
        return !blank && (name == null || name.equals(pageName)) && (!first || index == 0) && (side == 0 || side == (index % 2 == 0 ? 2 : 1));
    }
}
