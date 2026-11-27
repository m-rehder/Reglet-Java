package com.maganati.reglet.internal;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Resolves the numbering level of a list against the definitions of a document. A name that does not
 * resolve is a model error and is reported instead of guessed. Internal API.
 */
public final class NumberingLookup {
    private final Map<String, NumberingDefinition> definitions = new HashMap<>();

    public NumberingLookup(List<NumberingDefinition> definitions) {
        for (NumberingDefinition definition : definitions) {
            this.definitions.putIfAbsent(definition.name(), definition);
        }
    }

    /** The level of the list at the nesting depth (1 = top level); a deeper depth repeats the last level. */
    public NumberingLevel level(ListBlock list, int depth) {
        return definition(list).levels().get(Math.clamp(depth, 1, NumberingDefinition.MAX_LEVELS) - 1);
    }

    /** The definition a list references. */
    public NumberingDefinition definition(ListBlock list) {
        NumberingDefinition definition = definitions.get(list.numberingName());
        if (definition == null) {
            throw new DocumentValidationException("The list references the unknown numbering definition '" + list.numberingName() + "'.");
        }
        return definition;
    }
}
