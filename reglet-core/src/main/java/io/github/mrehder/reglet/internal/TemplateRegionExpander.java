package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.DocumentValidationException;
import io.github.mrehder.reglet.ResourceLimits;
import io.github.mrehder.reglet.TemplateContent;
import io.github.mrehder.reglet.TemplateRegionRow;
import io.github.mrehder.reglet.internal.xml.XElement;
import io.github.mrehder.reglet.internal.xml.XName;
import io.github.mrehder.reglet.internal.xml.XNode;
import io.github.mrehder.reglet.internal.xml.XText;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;
import java.util.function.UnaryOperator;

/** Expands standalone repeat markers within a common XML parent. Internal API. */
public final class TemplateRegionExpander {
    private static final class UnexpandedRegion {}

    private final Map<String, List<TemplateRegionRow>> repeats;
    private final Map<String, TemplateContent> bindings;
    private final Predicate<XElement> candidate;
    private final Predicate<XElement> tableCell;
    private final Function<XElement, List<XText>> textNodes;
    private final Function<XElement, List<XText>> cloneTextNodes;
    private final BiPredicate<XElement, Boolean> unsafeToClone;
    private final Consumer<XElement> prepareAdditionalClone;
    private final UnaryOperator<String> protect;
    private final ToLongFunction<String> restoredLength;
    private final Consumer<String> report;
    private final ResourceLimits limits;
    private final Predicate<List<XElement>> unsafeRegion;
    private final TemplateTextBudget budget;
    private final Set<String> knownRegionNames;
    private long expandedBlocks;
    private long expandedCells;

    /**
     * Creates the expander.
     *
     * @param unsafeRegion whether a region as a whole cannot be duplicated (null: never)
     * @param budget the shared text budget (null: a new one from the limits)
     */
    public TemplateRegionExpander(Map<String, List<TemplateRegionRow>> repeats, Map<String, TemplateContent> bindings,
        Predicate<XElement> candidate, Predicate<XElement> tableCell, Function<XElement, List<XText>> textNodes,
        Function<XElement, List<XText>> cloneTextNodes, BiPredicate<XElement, Boolean> unsafeToClone,
        Consumer<XElement> prepareAdditionalClone, UnaryOperator<String> protect, ToLongFunction<String> restoredLength,
        Consumer<String> report, ResourceLimits limits, Predicate<List<XElement>> unsafeRegion, TemplateTextBudget budget) {
        this.repeats = repeats;
        this.bindings = bindings;
        this.candidate = candidate;
        this.tableCell = tableCell;
        this.textNodes = textNodes;
        this.cloneTextNodes = cloneTextNodes;
        this.unsafeToClone = unsafeToClone;
        this.prepareAdditionalClone = prepareAdditionalClone;
        this.protect = protect;
        this.restoredLength = restoredLength;
        this.report = report;
        this.limits = limits;
        this.unsafeRegion = unsafeRegion;
        this.budget = budget != null ? budget : new TemplateTextBudget(limits.maxTemplateCharacters());
        this.knownRegionNames = collectNames(repeats);
    }

    public void expand(XElement container) {
        expand(container, repeats);
    }

    private void expand(XElement container, Map<String, List<TemplateRegionRow>> scope) {
        int position = 0;
        List<XElement> elements = container.elements();
        // Swapped in at the end: inserting or removing a single XML node walks the child list.
        Map<XElement, List<XElement>> replaced = new IdentityHashMap<>();
        while (position < elements.size()) {
            XElement element = elements.get(position);
            if (isProtected(element)) {
                position++;
                continue;
            }
            String marker = marker(element);
            if (marker == null || !marker.startsWith("Repeat:")) {
                if (marker == null) {
                    expand(element, scope);
                }
                position++;
                continue;
            }
            String name = NetText.trim(marker.substring(7));
            int end = findEnd(elements, position);
            List<TemplateRegionRow> rows = scope.get(name);
            if (end < 0 || name.isEmpty() || rows == null) {
                report.accept("Template: repeat region '" + name + "' is unclosed or has no data; it is left unchanged.");
                preserve(elements, position, end < 0 ? elements.size() - 1 : end);
                position = end < 0 ? elements.size() : end + 1;
                continue;
            }
            List<XElement> region = elements.subList(position + 1, end);
            if (unsafeToClone.test(element, true) || unsafeToClone.test(elements.get(end), true)
                || (rows.size() > 1 && (region.stream().anyMatch(item -> unsafeToClone.test(item, false))
                    || (unsafeRegion != null && unsafeRegion.test(region))))) {
                report.accept("Template: repeat region '" + name + "' contains content that cannot safely be duplicated; it is left unchanged.");
                preserve(elements, position, end);
                position = end + 1;
                continue;
            }
            long blockCount = 0;
            long cellCount = 0;
            long size = 0;
            for (XElement item : region) {
                for (XElement descendant : item.descendantsAndSelf()) {
                    blockCount += candidate.test(descendant) ? 1 : 0;
                    cellCount += tableCell.test(descendant) ? 1 : 0;
                }
                size += TemplateTextBudget.sizeOf(item);
            }
            if (blockCount * rows.size() > limits.maxBlocks() - expandedBlocks) {
                throw new DocumentValidationException("Repeated template regions exceed the limit of " + limits.maxBlocks() + " blocks.");
            }
            if (cellCount * rows.size() > limits.maxTableCells() - expandedCells) {
                throw new DocumentValidationException("Repeated template regions exceed the limit of " + limits.maxTableCells() + " table cells.");
            }
            expandedBlocks += blockCount * rows.size();
            expandedCells += cellCount * rows.size();
            budget.charge(size * rows.size());
            List<XElement> output = new ArrayList<>();
            for (int rowIndex = 0; !region.isEmpty() && rowIndex < rows.size(); rowIndex++) {
                TemplateRegionRow row = rows.get(rowIndex);
                // Placeholder names compare ordinally, whatever map the data source used.
                Map<String, String> values = new LinkedHashMap<>(row.values());
                List<XElement> clones = new ArrayList<>();
                for (XElement source : region) {
                    clones.add(new XElement(source));
                }
                XElement wrapper = new XElement(XName.of("region"), clones);
                if (rowIndex > 0) {
                    prepareAdditionalClone.accept(wrapper);
                }
                Map<String, List<TemplateRegionRow>> nested = new LinkedHashMap<>(scope);
                nested.putAll(row.regions());
                expand(wrapper, nested);
                for (XElement clone : wrapper.elements()) {
                    for (XText text : cloneTextNodes.apply(clone)) {
                        XElement parent = text.parent();
                        if (parent != null && isProtected(parent)) {
                            continue;
                        }
                        long length = restoredLength.applyAsLong(text.value());
                        for (TemplatePlaceholders.Match match : TemplatePlaceholders.find(text.value())) {
                            String value = values.get(match.name());
                            if (value != null) {
                                length += (long) value.length() - (match.end() - match.start());
                            }
                        }
                        if (length > limits.maxTextLength()) {
                            throw new DocumentValidationException("A repeated text run exceeds the limit of " + limits.maxTextLength() + " characters.");
                        }
                        budget.charge(Math.max(0, length - restoredLength.applyAsLong(text.value())));
                        text.setValue(TemplatePlaceholders.replaceFields(text.value(), "", values, protect));
                    }
                    clone.remove();
                    output.add(clone);
                }
            }
            replaced.put(element, output);
            for (int index = position + 1; index <= end; index++) {
                replaced.put(elements.get(index), List.of());
            }
            position = end + 1;
        }
        if (!replaced.isEmpty()) {
            List<XNode> nodes = new ArrayList<>();
            for (XNode node : container.nodes()) {
                List<XElement> clones = node instanceof XElement item ? replaced.get(item) : null;
                if (clones != null) {
                    nodes.addAll(clones);
                } else {
                    nodes.add(node);
                }
            }
            container.replaceNodes(nodes);
        }
    }

    private static Set<String> collectNames(Map<String, List<TemplateRegionRow>> regions) {
        Set<String> names = new HashSet<>();
        addNames(regions, names);
        return names;
    }

    private static void addNames(Map<String, List<TemplateRegionRow>> groups, Set<String> names) {
        for (Map.Entry<String, List<TemplateRegionRow>> entry : groups.entrySet()) {
            names.add(entry.getKey());
            for (TemplateRegionRow row : entry.getValue()) {
                addNames(row.regions(), names);
            }
        }
    }

    public static boolean isProtected(XElement element) {
        for (XElement node : element.ancestorsAndSelf()) {
            if (node.annotation(UnexpandedRegion.class) != null) {
                return true;
            }
        }
        return false;
    }

    public static boolean containsProtected(XElement element) {
        if (isProtected(element)) {
            return true;
        }
        for (XElement node : element.descendants()) {
            if (node.annotation(UnexpandedRegion.class) != null) {
                return true;
            }
        }
        return false;
    }

    public static void protect(XElement element) {
        element.addAnnotation(new UnexpandedRegion());
    }

    private static void preserve(List<XElement> elements, int start, int end) {
        for (int index = start; index <= end; index++) {
            protect(elements.get(index));
        }
    }

    private String marker(XElement element) {
        if (!candidate.test(element)) {
            return null;
        }
        StringBuilder builder = new StringBuilder();
        for (XText node : textNodes.apply(element)) {
            builder.append(node.value());
        }
        String text = NetText.trim(builder.toString());
        if (!text.startsWith("{{") || !text.endsWith("}}") || text.length() < 4) {
            return null;
        }
        String marker = text.substring(2, text.length() - 2);
        if (marker.indexOf('{') >= 0 || marker.indexOf('}') >= 0) {
            return null;
        }
        if (marker.startsWith("Repeat:") && !knownRegionNames.contains(NetText.trim(marker.substring(7))) && bindings.containsKey(marker)) {
            return null;
        }
        return marker.equals("EndRepeat") || marker.startsWith("Repeat:") ? marker : null;
    }

    private int findEnd(List<XElement> elements, int start) {
        int depth = 0;
        for (int index = start + 1; index < elements.size(); index++) {
            String marker = marker(elements.get(index));
            if (marker != null && marker.startsWith("Repeat:")) {
                depth++;
            } else if ("EndRepeat".equals(marker)) {
                if (depth-- == 0) {
                    return index;
                }
            }
        }
        return -1;
    }
}
