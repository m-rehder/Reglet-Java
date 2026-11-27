package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.internal.xml.XElement;
import io.github.mrehder.reglet.internal.xml.XNode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Resolves {@code {{If:Name}}} and {@code {{EndIf}}} markers that stand alone in sibling elements. The
 * markers are paired once and the elements are removed together at the end. Internal API.
 */
public final class TemplateBlockConditions {
    private TemplateBlockConditions() {}

    /**
     * Walks the elements and removes the markers and every region whose condition is false.
     *
     * @param consumeMarker whether a marker element goes away (null: always)
     * @param mustStay whether an element of a false region stays (null: never)
     */
    public static boolean apply(List<XElement> elements, Function<XElement, String> textOf, Predicate<XElement> isMarker,
        BiPredicate<XElement, String> visit, Consumer<String> unclosed, Predicate<String> keep, Predicate<XElement> consumeMarker,
        Predicate<XElement> mustStay) {
        List<String> texts = new ArrayList<>();
        for (XElement element : elements) {
            texts.add(NetText.trim(textOf.apply(element)));
        }
        int[] ends = matchEnds(texts);
        Set<XElement> removed = Collections.newSetFromMap(new IdentityHashMap<>());
        boolean matched = false;
        for (int index = 0; index < elements.size(); index++) {
            XElement element = elements.get(index);
            if (removed.contains(element) || TemplateRegionExpander.isProtected(element)) {
                continue;
            }
            // A stray {{EndIf}} goes away like a paired one instead of leaving an empty paragraph.
            if (isMarker.test(element) && texts.get(index).equals("{{EndIf}}")) {
                if (consumeMarker == null || consumeMarker.test(element)) {
                    removed.add(element);
                }
                continue;
            }
            String condition = isMarker.test(element) ? TemplatePlaceholders.ifMarker(texts.get(index)) : null;
            if (condition == null) {
                if (visit.test(element, texts.get(index))) {
                    removed.add(element);
                }
                continue;
            }
            int end = ends[index];
            if (end < 0) {
                // Reported, and the marker goes away like a closed one; the elements after it stay.
                unclosed.accept(condition);
                if (consumeMarker == null || consumeMarker.test(element)) {
                    removed.add(element);
                }
                continue;
            }
            matched = true;
            if (!keep.test(condition)) {
                for (int item = index; item <= end; item++) {
                    if (mustStay == null || !mustStay.test(elements.get(item))) {
                        removed.add(elements.get(item));
                    }
                }
                index = end;
                continue;
            }
            for (XElement marker : new XElement[] {elements.get(index), elements.get(end)}) {
                if (consumeMarker == null || consumeMarker.test(marker)) {
                    removed.add(marker);
                }
            }
            if (!removed.contains(element) && visit.test(element, "")) {
                removed.add(element);
            }
        }
        remove(removed);
        return matched;
    }

    /** Removes elements from their parents in one pass per parent. */
    public static void remove(Set<XElement> removed) {
        Set<XElement> parents = Collections.newSetFromMap(new IdentityHashMap<>());
        List<XElement> ordered = new ArrayList<>();
        for (XElement element : removed) {
            XElement parent = element.parent();
            if (parent != null && parents.add(parent)) {
                ordered.add(parent);
            }
        }
        for (XElement parent : ordered) {
            List<XNode> kept = new ArrayList<>();
            for (XNode node : parent.nodes()) {
                if (!(node instanceof XElement element) || !removed.contains(element)) {
                    kept.add(node);
                }
            }
            parent.replaceNodes(kept);
        }
    }

    /** The index of the {@code {{EndIf}}} for each {@code {{If}}}, or -1 when it is not closed. */
    private static int[] matchEnds(List<String> texts) {
        int[] ends = new int[texts.size()];
        Arrays.fill(ends, -1);
        Deque<Integer> open = new ArrayDeque<>();
        for (int index = 0; index < texts.size(); index++) {
            if (TemplatePlaceholders.ifMarker(texts.get(index)) != null) {
                open.push(index);
            } else if (texts.get(index).equals("{{EndIf}}") && !open.isEmpty()) {
                ends[open.pop()] = index;
            }
        }
        return ends;
    }
}
