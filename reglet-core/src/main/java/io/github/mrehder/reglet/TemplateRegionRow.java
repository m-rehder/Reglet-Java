package io.github.mrehder.reglet;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** A repeated-region row and its per-row nested data sets. */
public final class TemplateRegionRow {
    private final Map<String, String> values;
    private final Map<String, List<TemplateRegionRow>> regions;

    /** Creates a row without nested data sets. */
    public TemplateRegionRow(Map<String, String> values) {
        this(values, null);
    }

    /**
     * Creates a row; nested lists are snapshotted and the values are checked when writing.
     *
     * @param values the field values (a null value keeps its placeholder)
     * @param regions per-row data sets for nested regions, or null
     */
    public TemplateRegionRow(Map<String, String> values, Map<String, ? extends List<TemplateRegionRow>> regions) {
        Objects.requireNonNull(values, "values");
        this.values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
        Map<String, List<TemplateRegionRow>> children = new LinkedHashMap<>();
        if (regions != null) {
            for (Map.Entry<String, ? extends List<TemplateRegionRow>> entry : regions.entrySet()) {
                DocumentTemplate.marker(entry.getKey());
                children.put(entry.getKey(), List.copyOf(Objects.requireNonNull(entry.getValue(), "regions")));
            }
        }
        this.regions = Collections.unmodifiableMap(children);
    }

    /** Field values for this row. */
    public Map<String, String> values() {
        return values;
    }

    /** Per-row data sets for nested regions; names are case-sensitive. */
    public Map<String, List<TemplateRegionRow>> regions() {
        return regions;
    }
}
