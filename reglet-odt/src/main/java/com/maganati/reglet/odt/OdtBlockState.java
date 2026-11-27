package com.maganati.reglet.odt;

import com.maganati.reglet.Chart;
import com.maganati.reglet.EmbeddedObject;
import com.maganati.reglet.Equation;
import com.maganati.reglet.FormField;
import java.util.HashMap;
import java.util.Map;

/**
 * The mutable state of one ODT content pass (OF-B02): the running table number and the lists that were already
 * written, so a later list with the same numbering definition continues it through {@code text:continue-list}.
 */
final class OdtBlockState {
    private record ListKey(String name, int level) {}

    private final Map<ListKey, String> lastListIds = new HashMap<>();
    private int listId;
    private int tableIndex;

    /** The control ids of the form fields of the body (ADR-0024). */
    Map<FormField, String> forms = Map.of();
    /** The object names of the charts of the body (ADR-0025). */
    Map<Chart, String> charts = Map.of();
    /** The part names of the embedded objects of the body (ADR-0029). */
    Map<EmbeddedObject, String> objects = Map.of();
    /** The object names of the equations of the body (ADR-0031). */
    Map<Equation, String> equations = Map.of();

    OdtBlockState(int tableIndexStart) {
        tableIndex = tableIndexStart;
    }

    /** The index of the last table that was written; tables are named "Table{index}". */
    int tableIndex() {
        return tableIndex;
    }

    /** The next table number (tables are numbered per document, also across bands). */
    int nextTableIndex() {
        return ++tableIndex;
    }

    /** Reserves the ODT id of a list (a valid NCName). */
    String nextListId() {
        return "List" + (++listId);
    }

    /** The id of the last list with the given definition and level, or null when this is the first list of that definition. */
    String lastListId(String definitionName, int level) {
        return lastListIds.get(new ListKey(definitionName, level));
    }

    /** Remembers the id of a written list, so the next one can continue it. */
    void setLastListId(String definitionName, int level, String id) {
        lastListIds.put(new ListKey(definitionName, level), id);
    }
}
