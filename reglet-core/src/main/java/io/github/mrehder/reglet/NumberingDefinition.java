package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.xml.XmlParser;
import java.util.ArrayList;
import java.util.List;

/**
 * A named multi-level numbering definition. Lists reference it by name ({@link ListBlock#numberingName()}),
 * so several lists share format, start value and number formatting; the level is selected by the
 * nesting depth.
 *
 * @param name unique name of the definition; it is also the ODT list style name
 * @param levels the nine levels, level 1 first; levels above the given ones repeat the last
 */
public record NumberingDefinition(String name, List<NumberingLevel> levels) {
    /** Maximum number of levels (Word and ODF both define nine). */
    public static final int MAX_LEVELS = 9;

    /**
     * Creates a definition; missing levels repeat the last one.
     *
     * @throws IllegalArgumentException the name is not a valid NCName or there are not 1 to 9 levels
     */
    public NumberingDefinition {
        if (!isNcName(name)) {
            throw new IllegalArgumentException("The name must be a valid NCName.");
        }
        List<NumberingLevel> items = List.copyOf(levels);
        if (items.isEmpty() || items.size() > MAX_LEVELS) {
            throw new IllegalArgumentException("A numbering definition needs 1 to " + MAX_LEVELS + " levels.");
        }
        // A deeper list repeats the last level, so every definition carries all nine levels.
        List<NumberingLevel> all = new ArrayList<>(items);
        while (all.size() < MAX_LEVELS) {
            all.add(items.get(items.size() - 1));
        }
        levels = List.copyOf(all);
    }

    /** Whether the name is a valid XML name without a namespace prefix. Internal API. */
    public static boolean isNcName(String name) {
        return XmlParser.isNcName(name);
    }
}
