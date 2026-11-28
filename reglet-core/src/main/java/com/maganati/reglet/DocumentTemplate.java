package com.maganati.reglet;

import com.maganati.reglet.internal.NetChar;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A template for DOCX and ODT: an existing file whose named placeholders {@code {{Name}}} are bound with
 * format-neutral content when writing. The writers adopt the template unchanged and patch a copy, so that
 * styles and layout are preserved. The template is the immutable byte snapshot of a file; it is not read
 * into the document model. Placeholder names are compared case-sensitively. Every binding method returns
 * a new template.
 */
public final class DocumentTemplate {
    /** Opening identifier of a placeholder (<code>&#123;&#123;</code>). */
    public static final String OPENING_DELIMITER = "{{";
    /** Closing identifier of a placeholder (<code>&#125;&#125;</code>). */
    public static final String CLOSING_DELIMITER = "}}";

    private static final Pattern NUMBER = Pattern.compile("[+-]?([0-9]+\\.?[0-9]*|\\.[0-9]+)([eE][+-]?[0-9]+)?");
    private static final Pattern ISO_DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
    private static final BigDecimal DECIMAL_MAX = new BigDecimal("79228162514264337593543950335");

    private final byte[] data;
    private final Map<String, TemplateContent> map;
    private final String bodyPlaceholder;
    private final Map<String, Boolean> conditions;
    private final Map<String, List<Map<String, String>>> repeats;
    private final Map<String, List<Map<String, String>>> regions;
    private final Map<String, List<TemplateRegionRow>> nestedRegions;
    private final Map<String, TemplatePlaceholderType> types;

    private DocumentTemplate(byte[] data, Map<String, TemplateContent> map, String bodyPlaceholder, Map<String, Boolean> conditions,
        Map<String, List<Map<String, String>>> repeats, Map<String, List<Map<String, String>>> regions,
        Map<String, List<TemplateRegionRow>> nestedRegions, Map<String, TemplatePlaceholderType> types) {
        this.data = data;
        this.map = Collections.unmodifiableMap(map);
        this.bodyPlaceholder = bodyPlaceholder;
        this.conditions = Collections.unmodifiableMap(conditions);
        this.repeats = Collections.unmodifiableMap(repeats);
        this.regions = Collections.unmodifiableMap(regions);
        this.nestedRegions = Collections.unmodifiableMap(nestedRegions);
        this.types = Collections.unmodifiableMap(types);
    }

    /**
     * Creates a template from the bytes of an existing DOCX or ODT file; the bytes are copied.
     *
     * @throws IllegalArgumentException the data is empty
     */
    public static DocumentTemplate fromBytes(byte[] data) {
        if (data.length == 0) {
            throw new IllegalArgumentException("Template data must not be empty.");
        }
        return new DocumentTemplate(data.clone(), new LinkedHashMap<>(), null, new LinkedHashMap<>(), new LinkedHashMap<>(),
            new LinkedHashMap<>(), new LinkedHashMap<>(), new LinkedHashMap<>());
    }

    /** The template bytes as a defensive copy. */
    public byte[] data() {
        return data.clone();
    }

    /** Internal API: the template bytes without a copy for the writers; do not modify. */
    public byte[] rawData() {
        return data;
    }

    /** The name of the placeholder that receives the document's blocks; null appends them at the end. */
    public String bodyPlaceholder() {
        return bodyPlaceholder;
    }

    /** The bound placeholders (name → content). */
    public Map<String, TemplateContent> placeholders() {
        return map;
    }

    /** Declared placeholder types; names are compared ordinally. */
    public Map<String, TemplatePlaceholderType> placeholderTypes() {
        return types;
    }

    /** The conditions of the {@code {{If Name}}} regions (phase AB, AB02). */
    public Map<String, Boolean> conditions() {
        return conditions;
    }

    /** The row repetitions (phase AB, AB03): placeholder → data rows. */
    public Map<String, List<Map<String, String>>> repeats() {
        return repeats;
    }

    /** Named data sets for repeated regions. */
    public Map<String, List<Map<String, String>>> regionRepeats() {
        return regions;
    }

    /** Named repeated-region data with per-row nested data sets. */
    public Map<String, List<TemplateRegionRow>> nestedRegionRepeats() {
        return nestedRegions;
    }

    /**
     * Declares a type and validates existing bindings and repeat rows for the name.
     *
     * @throws IllegalArgumentException the name is the body placeholder or a binding has the wrong type
     */
    public DocumentTemplate declare(String name, TemplatePlaceholderType type) {
        name = validateName(name);
        Objects.requireNonNull(type, "type");
        if (name.equals(bodyPlaceholder)) {
            throw new IllegalArgumentException("A body placeholder cannot have a declared type.");
        }
        TemplateContent content = map.get(name);
        if (content != null) {
            validateContent(name, type, content);
        }
        Map<String, TemplatePlaceholderType> single = Map.of(name, type);
        validateRows(allRows(), single);
        validateNestedRows(nestedRows(nestedRegions.values()), single);
        Map<String, TemplatePlaceholderType> newTypes = new LinkedHashMap<>(types);
        newTypes.put(name, type);
        return new DocumentTemplate(data, copy(), bodyPlaceholder, new LinkedHashMap<>(conditions), new LinkedHashMap<>(repeats),
            new LinkedHashMap<>(regions), new LinkedHashMap<>(nestedRegions), newTypes);
    }

    /** Repeats the table row that contains the placeholder once per data row (phase AB, AB03). */
    public DocumentTemplate repeatRows(String name, Collection<? extends Map<String, String>> rows) {
        List<Map<String, String>> snapshot = snapshotRows(rows);
        validateRows(snapshot, types);
        Map<String, List<Map<String, String>>> newRepeats = new LinkedHashMap<>(repeats);
        newRepeats.put(validateName(name), snapshot);
        return new DocumentTemplate(data, copy(), bodyPlaceholder, new LinkedHashMap<>(conditions), newRepeats,
            new LinkedHashMap<>(regions), new LinkedHashMap<>(nestedRegions), new LinkedHashMap<>(types));
    }

    /**
     * Sets the rows for a region delimited by standalone {@code {{Repeat:Name}}} and {@code {{EndRepeat}}}
     * paragraphs or table rows. Regions may be nested.
     */
    public DocumentTemplate repeatRegion(String name, Collection<? extends Map<String, String>> rows) {
        name = validateName(name);
        List<Map<String, String>> snapshot = snapshotRows(rows);
        validateRows(snapshot, types);
        Map<String, List<Map<String, String>>> newRegions = new LinkedHashMap<>(regions);
        newRegions.put(name, snapshot);
        Map<String, List<TemplateRegionRow>> nested = new LinkedHashMap<>(nestedRegions);
        nested.remove(name);
        return new DocumentTemplate(data, copy(), bodyPlaceholder, new LinkedHashMap<>(conditions), new LinkedHashMap<>(repeats),
            newRegions, nested, new LinkedHashMap<>(types));
    }

    /**
     * Sets rows whose nested regions can have different data for each parent row. A nested data set
     * overrides a shared one with the same name; an absent set falls back to it.
     */
    public DocumentTemplate repeatNestedRegion(String name, Collection<TemplateRegionRow> rows) {
        name = validateName(name);
        List<TemplateRegionRow> snapshot = List.copyOf(rows);
        validateNestedRows(snapshot, types);
        Map<String, List<TemplateRegionRow>> nested = new LinkedHashMap<>(nestedRegions);
        nested.put(name, snapshot);
        Map<String, List<Map<String, String>>> newRegions = new LinkedHashMap<>(regions);
        newRegions.remove(name);
        return new DocumentTemplate(data, copy(), bodyPlaceholder, new LinkedHashMap<>(conditions), new LinkedHashMap<>(repeats),
            newRegions, nested, new LinkedHashMap<>(types));
    }

    /** Sets the condition of an {@code {{If Name}}…{{EndIf}}} region; a false (or absent) one is removed when writing. */
    public DocumentTemplate condition(String name, boolean value) {
        Map<String, Boolean> newConditions = new LinkedHashMap<>(conditions);
        newConditions.put(validateName(name), value);
        return new DocumentTemplate(data, copy(), bodyPlaceholder, newConditions, new LinkedHashMap<>(repeats),
            new LinkedHashMap<>(regions), new LinkedHashMap<>(nestedRegions), new LinkedHashMap<>(types));
    }

    /** Binds a placeholder to empty block content, removing its paragraph (phase AB, AB02). */
    public DocumentTemplate bindEmpty(String name) {
        return bind(name, TemplateContent.fromBlocks(List.of()));
    }

    /**
     * Sets which placeholder receives the document's blocks. If the template contains it once in each of
     * several sections, the writers bind the model section at the same position.
     */
    public DocumentTemplate body(String placeholderName) {
        placeholderName = validateName(placeholderName);
        if (types.containsKey(placeholderName)) {
            throw new IllegalArgumentException("A typed placeholder cannot receive the document body.");
        }
        return new DocumentTemplate(data, copy(), placeholderName, new LinkedHashMap<>(conditions), new LinkedHashMap<>(repeats),
            new LinkedHashMap<>(regions), new LinkedHashMap<>(nestedRegions), new LinkedHashMap<>(types));
    }

    /** Binds a placeholder to content; an already bound name is replaced. */
    public DocumentTemplate bind(String name, TemplateContent content) {
        Objects.requireNonNull(content, "content");
        name = validateName(name);
        TemplatePlaceholderType type = types.get(name);
        if (type != null) {
            validateContent(name, type, content);
        }
        Map<String, TemplateContent> copy = copy();
        copy.put(name, content);
        return new DocumentTemplate(data, copy, bodyPlaceholder, new LinkedHashMap<>(conditions), new LinkedHashMap<>(repeats),
            new LinkedHashMap<>(regions), new LinkedHashMap<>(nestedRegions), new LinkedHashMap<>(types));
    }

    /** Binds a placeholder to exactly one inline element. */
    public DocumentTemplate bind(String name, Inline inline) {
        return bind(name, TemplateContent.fromInline(inline));
    }

    /** Binds a placeholder to exactly one block element. */
    public DocumentTemplate bind(String name, Block block) {
        return bind(name, TemplateContent.fromBlock(block));
    }

    /** Binds a placeholder to inline content. */
    public DocumentTemplate bindInlines(String name, Collection<? extends Inline> inlines) {
        return bind(name, TemplateContent.fromInlines(inlines));
    }

    /** Binds a placeholder to block content. */
    public DocumentTemplate bindBlocks(String name, Collection<? extends Block> blocks) {
        return bind(name, TemplateContent.fromBlocks(blocks));
    }

    /** Binds a placeholder to plain text. */
    public DocumentTemplate bindText(String name, String text) {
        return bind(name, new TextRun(Objects.requireNonNull(text, "text")));
    }

    /** Binds all placeholders named in {@code values} to their text value (mail merge); a null value is skipped. */
    public DocumentTemplate bind(Map<String, String> values) {
        Map<String, TemplateContent> copy = copy();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (entry.getValue() == null) {
                continue;
            }
            TemplateContent content = TemplateContent.fromInline(new TextRun(entry.getValue()));
            TemplatePlaceholderType type = types.get(entry.getKey());
            if (type != null) {
                validateContent(entry.getKey(), type, content);
            }
            copy.put(validateName(entry.getKey()), content);
        }
        return new DocumentTemplate(data, copy, bodyPlaceholder, new LinkedHashMap<>(conditions), new LinkedHashMap<>(repeats),
            new LinkedHashMap<>(regions), new LinkedHashMap<>(nestedRegions), new LinkedHashMap<>(types));
    }

    /** Forms the identifier of a placeholder, e.g. {@code {{Title}}}. */
    public static String marker(String name) {
        return OPENING_DELIMITER + validateName(name) + CLOSING_DELIMITER;
    }

    /** Internal API: checks every repeat row against the declared types. */
    public void validateTypes() {
        validateRows(allRows(), types);
        validateNestedRows(nestedRows(nestedRegions.values()), types);
    }

    /** Internal API: the shared and the nested region data as region rows. */
    public Map<String, List<TemplateRegionRow>> regionData() {
        Map<String, List<TemplateRegionRow>> result = new LinkedHashMap<>(nestedRegions);
        for (Map.Entry<String, List<Map<String, String>>> entry : regions.entrySet()) {
            List<TemplateRegionRow> rows = new ArrayList<>();
            for (Map<String, String> row : entry.getValue()) {
                rows.add(new TemplateRegionRow(row));
            }
            result.put(entry.getKey(), List.copyOf(rows));
        }
        return result;
    }

    /** Internal API: whether a data column can name a placeholder at all. */
    public static boolean isValidName(String name) {
        return !NetChar.isNullOrWhiteSpace(name) && name.indexOf('{') < 0 && name.indexOf('}') < 0;
    }

    private Map<String, TemplateContent> copy() {
        return new LinkedHashMap<>(map);
    }

    private List<Map<String, String>> allRows() {
        List<Map<String, String>> rows = new ArrayList<>();
        for (List<Map<String, String>> list : repeats.values()) {
            rows.addAll(list);
        }
        for (List<Map<String, String>> list : regions.values()) {
            rows.addAll(list);
        }
        return rows;
    }

    private static List<TemplateRegionRow> nestedRows(Collection<List<TemplateRegionRow>> groups) {
        List<TemplateRegionRow> rows = new ArrayList<>();
        for (List<TemplateRegionRow> list : groups) {
            rows.addAll(list);
        }
        return rows;
    }

    /**
     * Internal API: an unmodifiable copy of a data row that keeps the row's key comparison (a .NET dictionary keeps its
     * comparer, so a case-insensitive row still finds {@code Amount} under {@code amount}).
     */
    public static Map<String, String> copyRow(Map<String, String> row) {
        Map<String, String> copy = row instanceof java.util.SortedMap<String, String> sorted && sorted.comparator() != null
            ? new java.util.TreeMap<>(sorted.comparator()) : new LinkedHashMap<>();
        copy.putAll(row);
        return Collections.unmodifiableMap(copy);
    }

    private static List<Map<String, String>> snapshotRows(Collection<? extends Map<String, String>> rows) {
        List<Map<String, String>> snapshot = new ArrayList<>();
        for (Map<String, String> row : rows) {
            snapshot.add(copyRow(Objects.requireNonNull(row, "row")));
        }
        return Collections.unmodifiableList(snapshot);
    }

    private static void validateNestedRows(List<TemplateRegionRow> rows, Map<String, TemplatePlaceholderType> types) {
        if (types.isEmpty()) {
            return;
        }
        for (TemplateRegionRow row : rows) {
            validateRows(List.of(row.values()), types);
            validateNestedRows(nestedRows(row.regions().values()), types);
        }
    }

    private static void validateRows(List<Map<String, String>> rows, Map<String, TemplatePlaceholderType> types) {
        if (types.isEmpty()) {
            return;
        }
        for (Map<String, String> row : rows) {
            Objects.requireNonNull(row, "row");
            for (Map.Entry<String, TemplatePlaceholderType> entry : types.entrySet()) {
                String value = row.get(entry.getKey());
                if (value != null) {
                    validateContent(entry.getKey(), entry.getValue(), TemplateContent.fromInline(new TextRun(value)));
                }
            }
        }
    }

    private static void validateContent(String name, TemplatePlaceholderType type, TemplateContent content) {
        String text = null;
        if (content.kind() == TemplateContentKind.INLINE && content.inlines().stream().allMatch(inline -> inline instanceof TextRun)) {
            StringBuilder builder = new StringBuilder();
            for (Inline inline : content.inlines()) {
                builder.append(((TextRun) inline).text());
            }
            text = builder.toString();
        }
        boolean single = content.inlines().size() == 1;
        boolean valid = switch (type) {
            case TEXT -> text != null;
            case DATE -> (text != null && isIsoDate(text))
                || (single && content.inlines().get(0) instanceof DateField date && date.value() != null);
            case NUMBER -> text != null && isDecimal(text);
            case IMAGE -> content.blocks().size() == 1 && content.blocks().get(0) instanceof ImageBlock;
            case FIELD -> single && isField(content.inlines().get(0));
        };
        if (!valid) {
            throw new IllegalArgumentException("Placeholder '" + name + "' requires a " + displayName(type) + " value.");
        }
    }

    private static boolean isField(Inline inline) {
        return inline instanceof Field || inline instanceof DateField || inline instanceof PageNumberField || inline instanceof PageCountField
            || inline instanceof PageRefField || inline instanceof DocPropertyField || inline instanceof DocVariableField;
    }

    /** .NET {@code DateOnly.TryParseExact(text, "yyyy-MM-dd")}. */
    private static boolean isIsoDate(String text) {
        if (!ISO_DATE.matcher(text).matches()) {
            return false;
        }
        try {
            LocalDate.parse(text);
            return true;
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    /** .NET {@code decimal.TryParse} with leading sign, decimal point and exponent: also the decimal range. */
    private static boolean isDecimal(String text) {
        if (!NUMBER.matcher(text).matches()) {
            return false;
        }
        try {
            return new BigDecimal(text).abs().compareTo(DECIMAL_MAX) <= 0;
        } catch (NumberFormatException | ArithmeticException e) {
            return false;
        }
    }

    /** The C# enum name, which the message shows. */
    private static String displayName(TemplatePlaceholderType type) {
        String name = type.name();
        return name.charAt(0) + name.substring(1).toLowerCase(java.util.Locale.ROOT);
    }

    private static String validateName(String name) {
        Objects.requireNonNull(name, "name");
        if (NetChar.isNullOrWhiteSpace(name)) {
            throw new IllegalArgumentException("name must not be empty or whitespace.");
        }
        if (name.indexOf('{') >= 0 || name.indexOf('}') >= 0) {
            throw new IllegalArgumentException("A placeholder name must not contain curly braces.");
        }
        return name;
    }
}
