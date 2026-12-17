package com.maganati.reglet.internal;

import com.maganati.reglet.ListKind;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import java.util.HashMap;
import java.util.Map;

/**
 * The running numbers of list items as Word counts them: lists of one numbering definition continue each other, and an
 * item resets the deeper levels below it. Internal API.
 */
public final class ListCounters {
    /** The current number of every level of a definition, by its name; null where no item has come yet. */
    private final Map<String, Integer[]> counters = new HashMap<>();

    /**
     * The marker of the next item at {@code level} (0-based): its label (see {@link ListNumbers#label}), or the level's
     * own bullet, else {@code bullet}.
     */
    public String next(NumberingDefinition definition, int level, String bullet) {
        Integer[] numbers = counters.computeIfAbsent(definition.name(), name -> new Integer[NumberingDefinition.MAX_LEVELS]);
        for (int deeper = level + 1; deeper < numbers.length; deeper++) {
            numbers[deeper] = null;
        }
        NumberingLevel spec = definition.levels().get(level);
        if (spec.kind() == ListKind.BULLET) {
            return spec.label() != null ? spec.label() : bullet;
        }
        numbers[level] = numbers[level] == null ? spec.start() : numbers[level] + 1;
        // A level above that has no item yet counts as its start, as Word shows it.
        return ListNumbers.label(definition, level, at -> numbers[at] == null ? definition.levels().get(at).start() : numbers[at]);
    }
}
