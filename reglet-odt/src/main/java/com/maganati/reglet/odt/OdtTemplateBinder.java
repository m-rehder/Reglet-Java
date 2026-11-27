package com.maganati.reglet.odt;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.Inline;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.TemplateContent;
import com.maganati.reglet.TemplateContentKind;
import com.maganati.reglet.TemplateRegionRow;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetText;
import com.maganati.reglet.internal.NumberingLookup;
import com.maganati.reglet.internal.TemplateBlockConditions;
import com.maganati.reglet.internal.TemplateLiteralValues;
import com.maganati.reglet.internal.TemplatePlaceholders;
import com.maganati.reglet.internal.TemplateRegionExpander;
import com.maganati.reglet.internal.TemplateTextBudget;
import com.maganati.reglet.internal.TemplateTextCuts;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.internal.XmlFragment;
import com.maganati.reglet.internal.XmlText;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XNode;
import com.maganati.reglet.internal.xml.XText;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Binds the {@code {{Name}}} placeholders in the loaded {@code content.xml} of an ODT template. Inline content replaces
 * the placeholder text within its paragraph, block content replaces the whole paragraph. The paragraph style at the
 * placeholder is applied to inserted paragraphs without their own style; inserting within a {@code text:span} preserves
 * its text style.
 */
final class OdtTemplateBinder {
    private static final XNamespace OFFICE = XNamespace.get(OdtNamespaces.OFFICE);
    private static final XNamespace TEXT = XNamespace.get(OdtNamespaces.TEXT);
    private static final XNamespace TABLE = XNamespace.get(OdtNamespaces.TABLE);
    private static final XNamespace DRAW = XNamespace.get(OdtNamespaces.DRAW);
    private static final XNamespace XLINK = XNamespace.get(OdtNamespaces.XLINK);
    private static final XName XML_ID = XNamespace.XML.name("id");

    /** Namespaces of the ODF fragments. */
    static final XmlFragment.Namespace[] FRAGMENT_NAMESPACES = {
        new XmlFragment.Namespace("office", OdtNamespaces.OFFICE),
        new XmlFragment.Namespace("text", OdtNamespaces.TEXT),
        new XmlFragment.Namespace("table", OdtNamespaces.TABLE),
        new XmlFragment.Namespace("style", OdtNamespaces.STYLE),
        new XmlFragment.Namespace("fo", OdtNamespaces.FO),
        new XmlFragment.Namespace("draw", OdtNamespaces.DRAW),
        new XmlFragment.Namespace("svg", OdtNamespaces.SVG),
        new XmlFragment.Namespace("xlink", OdtNamespaces.XLINK),
    };

    private final Map<OdtTextStyleKey, String> textStyles;
    private final OdtParagraphStyles paragraphStyles;
    private final Map<ImageBlock, OdtImageResource> images;
    private final double availableWidth;
    private final InvalidXmlCharacterBehavior xmlBehavior;
    private final Map<String, String> renameMap;
    private final Map<String, Boolean> conditions;
    private final Map<String, List<Map<String, String>>> repeats;
    private final Map<String, List<TemplateRegionRow>> regions;
    private final List<NumberingDefinition> numbering;
    private final UnsupportedFeatureHandler handler;
    private final Set<String> reported = new HashSet<>();
    private final TemplateLiteralValues literalValues = new TemplateLiteralValues();
    private final TemplateTextBudget budget;
    private final ResourceLimits limits;
    private final Set<String> tableNames = new HashSet<>();
    private final Set<String> bookmarkNames = new HashSet<>();
    private final Set<String> duplicateBookmarkNames = new HashSet<>();
    private final Map<String, Integer> bookmarkSuffixes = new HashMap<>();
    private final Set<String> noteIdSet = new HashSet<>();
    private final Set<String> drawIdSet = new HashSet<>();
    private final XDocument content;
    private final Set<String> changeIdSet = new HashSet<>();
    private final OdtBlockState state = new OdtBlockState(0);
    private int noteIds;
    private int drawIds;
    private int changeIds;

    OdtTemplateBinder(XDocument content, Map<OdtTextStyleKey, String> textStyles, OdtParagraphStyles paragraphStyles,
            Map<ImageBlock, OdtImageResource> images, double availableWidth, InvalidXmlCharacterBehavior xmlBehavior, Map<String, String> renameMap,
            Map<String, Boolean> conditions, Map<String, List<Map<String, String>>> repeats, Map<String, List<TemplateRegionRow>> regions,
            List<NumberingDefinition> numbering, UnsupportedFeatureHandler handler, ResourceLimits limits) {
        this.textStyles = textStyles;
        this.paragraphStyles = paragraphStyles;
        this.images = images;
        this.availableWidth = availableWidth;
        this.xmlBehavior = xmlBehavior;
        this.renameMap = renameMap;
        this.conditions = conditions;
        this.repeats = repeats;
        this.regions = regions;
        this.numbering = numbering;
        this.handler = handler;
        this.limits = limits;
        this.budget = new TemplateTextBudget(limits.maxTemplateCharacters());
        this.content = content;
        for (XElement region : content.descendants(TEXT.name("changed-region"))) {
            String id = region.attributeValue(TEXT.name("id"));
            if (id != null) {
                changeIdSet.add(id);
            }
        }
        for (XElement table : content.descendants(TABLE.name("table"))) {
            String name = table.attributeValue(TABLE.name("name"));
            if (name != null) {
                tableNames.add(name);
            }
        }
        for (XElement element : content.descendants()) {
            String id = element.attributeValue(XML_ID);
            if (id != null) {
                drawIdSet.add(id);
            }
            if (element.name() == TEXT.name("bookmark") || element.name() == TEXT.name("bookmark-start")) {
                String name = element.attributeValue(TEXT.name("name"));
                if (name != null && !bookmarkNames.add(name)) {
                    duplicateBookmarkNames.add(name);
                }
            }
        }

        // A copied note gets a new text:id above the ids the template already uses (OF-D03).
        List<XElement> notes = content.descendants(TEXT.name("note"));
        for (XElement note : notes) {
            String id = note.attributeValue(TEXT.name("id"));
            if (id != null) {
                noteIdSet.add(id);
            }
        }
        noteIds = notes.size() + 1;
    }

    /** Replaces all bound placeholders; returns the names actually replaced. */
    Set<String> bind(XDocument document, Map<String, TemplateContent> bindings) {
        return bind(body(document), bindings);
    }

    Set<String> bind(XElement body, Map<String, TemplateContent> bindings) {
        Set<String> found = new HashSet<>();
        joinSplitPlaceholders(body);
        if (!regions.isEmpty()) {
            new TemplateRegionExpander(regions, bindings, OdtTemplateBinder::isRegionElement, element -> element.name() == TABLE.name("table-cell"),
                    OdtTemplateBinder::regionText, OdtTemplateBinder::allText, this::unsafeToClone, this::prepareAdditionalClone,
                    this::protectValue, literalValues::restoredLength, this::report, limits, null, null).expand(body);
        }
        expandRepeats(body);
        expandBlockConditions(body);
        Set<XElement> emptyTables = Collections.newSetFromMap(new IdentityHashMap<>());
        for (XElement table : body.descendants(TABLE.name("table"))) {
            if (table.descendants(TABLE.name("table-row")).isEmpty()) {
                emptyTables.add(table);
            }
        }
        if (!emptyTables.isEmpty()) {
            TemplateBlockConditions.remove(emptyTables);
            report("ODT: a table without rows after binding is removed.");
        }

        List<XElement> paragraphs = new ArrayList<>();
        for (XElement element : body.descendants()) {
            if ((element.name() == TEXT.name("p") || element.name() == TEXT.name("h")) && !TemplateRegionExpander.isProtected(element)) {
                paragraphs.add(element);
            }
        }
        for (XElement paragraph : paragraphs) {
            bindParagraph(paragraph, bindings, found);
        }

        for (XText text : allText(body)) {
            String restored = literalValues.restore(text.value());
            if (!restored.equals(text.value())) {
                // A value may hold line breaks, tabs and runs of spaces, which plain text cannot carry.
                text.replaceWith(XmlFragment.write(writer -> OdtContentWriter.writeText(writer, restored, xmlBehavior), FRAGMENT_NAMESPACES).toArray());
            }
        }
        return found;
    }

    /** {@code element.DescendantNodes().OfType<XText>()}. */
    private static List<XText> allText(XElement element) {
        List<XText> result = new ArrayList<>();
        for (XNode node : element.descendantNodes()) {
            if (node instanceof XText text) {
                result.add(text);
            }
        }
        return result;
    }

    private static boolean isRegionElement(XElement element) {
        return element.name() == TEXT.name("p") || element.name() == TEXT.name("h") || element.name() == TABLE.name("table-row");
    }

    /** The nearest table row around a node (itself included), or null. */
    private static XElement rowOf(XElement element) {
        for (XElement ancestor = element; ancestor != null; ancestor = ancestor.parent()) {
            if (ancestor.name() == TABLE.name("table-row")) {
                return ancestor;
            }
        }
        return null;
    }

    private static List<XText> regionText(XElement element) {
        List<XText> result = new ArrayList<>();
        for (XText text : allText(element)) {
            if (element.name() != TABLE.name("table-row") || (text.parent() != null && rowOf(text.parent()) == element)) {
                result.add(text);
            }
        }
        return result;
    }

    private boolean unsafeToClone(XElement element, boolean marker) {
        return element.descendantsAndSelf().stream().anyMatch(node -> unsafeNode(node, marker));
    }

    private boolean unsafeRowToClone(XElement element) {
        return element.descendantsAndSelf().stream().anyMatch(node -> unsafeNode(node, false));
    }

    /**
     * Whether an element must not be duplicated. Self-contained content is copied: a drawing (inline or anchored), a
     * table (its name is made unique), an inline note (only {@code text:id} is renumbered), a tracked-change range and a
     * bookmark that closes inside the region (OF-D03). A section stays reported: its name and page setup must not be
     * duplicated.
     */
    private boolean unsafeNode(XElement node, boolean marker) {
        XName name = node.name();
        String bookmarkName = node.attributeValue(TEXT.name("name"));
        return (node.attribute(XML_ID) != null && name.namespace() != DRAW)
                || (name.namespace() == DRAW && !isSafeDrawingNode(node))
                || name == TEXT.name("section")
                || name == OFFICE.name("annotation")
                || (name == TEXT.name("bookmark") && (marker || bookmarkName == null || bookmarkName.isEmpty() || duplicateBookmarkNames.contains(bookmarkName)))
                || (name.namespace() == TEXT && List.of("bookmark-start", "bookmark-end", "reference-mark", "reference-mark-start", "reference-mark-end")
                        .contains(name.localName()));
    }

    private static boolean isSafeDrawingNode(XElement node) {
        if (node.name() == DRAW.name("image")) {
            return node.attribute(XLINK.name("href")) != null && !node.hasElements();
        }
        if (node.name() != DRAW.name("frame")) {
            return true;
        }
        return node.elements(DRAW.name("image")).size() <= 1;
    }

    private void prepareAdditionalClone(XElement clone) {
        Map<String, String> renamed = new HashMap<>();
        for (XElement bookmark : clone.descendantsAndSelf(TEXT.name("bookmark"))) {
            String oldName = bookmark.attributeValue(TEXT.name("name"));
            int number = bookmarkSuffixes.getOrDefault(oldName, 2);
            String name;
            do {
                if (number == Integer.MAX_VALUE) {
                    throw new DocumentValidationException("ODT: no bookmark name is available.");
                }
                name = oldName + "_" + number++;
            } while (!bookmarkNames.add(name));
            bookmarkSuffixes.put(oldName, number);
            bookmark.setAttributeValue(TEXT.name("name"), name);
            // A name that occurs twice in the template makes the clone unsafe, so each name comes once here.
            renamed.put(oldName, name);
        }
        for (XElement reference : clone.descendantsAndSelf()) {
            boolean isLink = reference.name() == TEXT.name("a");
            XAttribute attribute = reference.name() == TEXT.name("bookmark-ref") ? reference.attribute(TEXT.name("ref-name"))
                    : isLink ? reference.attribute(XLINK.name("href")) : null;
            if (attribute == null || (isLink && !attribute.value().startsWith("#"))) {
                continue;
            }
            String target = isLink ? attribute.value().substring(1) : attribute.value();
            String name = renamed.get(target);
            if (name != null) {
                attribute.setValue(isLink ? "#" + name : name);
            }
        }
        Map<String, String> renamedDrawIds = new HashMap<>();
        for (XElement element : clone.descendantsAndSelf()) {
            if (element.name().namespace() != DRAW) {
                continue;
            }
            XAttribute drawName = element.attribute(DRAW.name("name"));
            if (drawName != null) {
                drawName.remove();
            }
            XAttribute drawId = element.attribute(DRAW.name("id"));
            if (drawId != null) {
                drawId.remove();
            }
            XAttribute id = element.attribute(XML_ID);
            if (id != null) {
                String name;
                do {
                    name = "draw" + drawIds++;
                } while (!drawIdSet.add(name));
                renamedDrawIds.put(id.value(), name);
                id.setValue(name);
            }
        }

        if (!renamedDrawIds.isEmpty()) {
            for (XElement reference : clone.descendantsAndSelf()) {
                for (XName attributeName : new XName[] {DRAW.name("copy-of"), DRAW.name("caption-id")}) {
                    XAttribute attribute = reference.attribute(attributeName);
                    if (attribute != null && renamedDrawIds.containsKey(attribute.value())) {
                        attribute.setValue(renamedDrawIds.get(attribute.value()));
                    }
                }
            }
        }

        // OF-D03: a tracked-change range gets a fresh region in the document's tracked changes.
        Map<String, String> changedIds = new HashMap<>();
        List<XElement> markers = new ArrayList<>();
        for (XElement item : clone.descendants()) {
            if (item.name() == TEXT.name("change-start") || item.name() == TEXT.name("change-end") || item.name() == TEXT.name("change")) {
                markers.add(item);
            }
        }
        for (XElement marker : markers) {
            String oldId = marker.attributeValue(TEXT.name("change-id"));
            if (oldId == null) {
                continue;
            }
            String newId = changedIds.get(oldId);
            if (newId == null) {
                XElement region = null;
                for (XElement item : content.descendants(TEXT.name("changed-region"))) {
                    if (oldId.equals(item.attributeValue(TEXT.name("id")))) {
                        region = item;
                        break;
                    }
                }
                if (region == null) {
                    report("ODT: the changed region '" + oldId + "' in a repeated region is missing; the marker remains shared.");
                    continue;
                }
                do {
                    newId = "ct" + changeIds++;
                } while (!changeIdSet.add(newId));
                XElement regionClone = new XElement(region);
                regionClone.setAttributeValue(TEXT.name("id"), newId);
                if (!appendChangedRegion(regionClone)) {
                    continue;
                }
                changedIds.put(oldId, newId);
            }
            marker.setAttributeValue(TEXT.name("change-id"), newId);
        }

        // OF-D03: a table copies with a unique name, an inline note with a unique text:id.
        ensureUniqueTableNames(List.of(clone));
        for (XElement note : clone.descendantsAndSelf(TEXT.name("note"))) {
            String prefix = "endnote".equals(note.attributeValue(TEXT.name("note-class"))) ? "end" : "ftn";
            String id;
            do {
                id = prefix + noteIds++;
            } while (!noteIdSet.add(id));
            note.setAttributeValue(TEXT.name("id"), id);
        }
    }

    /** Appends a copied changed region to the document's tracked changes. */
    private boolean appendChangedRegion(XElement region) {
        List<XElement> texts = content.root() != null ? content.root().descendants(OFFICE.name("text")) : List.of();
        if (texts.isEmpty()) {
            report("ODT: a tracked-change region in a band cannot be duplicated.");
            return false;
        }
        XElement textBody = texts.get(0);
        XElement tracked = textBody.element(TEXT.name("tracked-changes"));
        if (tracked == null) {
            tracked = new XElement(TEXT.name("tracked-changes"));
            textBody.add(tracked);
        }
        tracked.add(region);
        return true;
    }

    /** Joins placeholders that were split over several spans, so rows and markers are found. */
    private static void joinSplitPlaceholders(XElement body) {
        for (XElement paragraph : body.descendants()) {
            if (paragraph.name() != TEXT.name("p") && paragraph.name() != TEXT.name("h")) {
                continue;
            }
            List<XText> nodes = allText(paragraph);
            if (nodes.size() < 2) {
                continue;
            }
            String[] values = new String[nodes.size()];
            for (int index = 0; index < values.length; index++) {
                values[index] = nodes.get(index).value();
            }
            if (!TemplatePlaceholders.joinSplitPlaceholders(values)) {
                continue;
            }
            for (int index = 0; index < nodes.size(); index++) {
                nodes.get(index).setValue(values[index]);
            }
        }
    }

    /** Repeats the table row containing a row-repeat placeholder (phase AB, AB03). */
    private void expandRepeats(XElement body) {
        for (Map.Entry<String, List<Map<String, String>>> entry : repeats.entrySet()) {
            String placeholder = entry.getKey();
            List<Map<String, String>> rows = entry.getValue();
            String marker = DocumentTemplate.marker(placeholder);
            for (XElement row : body.descendants(TABLE.name("table-row"))) {
                if (TemplateRegionExpander.containsProtected(row)) {
                    continue;
                }

                boolean contains = false;
                for (XText text : allText(row)) {
                    if (text.parent() != null && rowOf(text.parent()) == row && text.value().contains(marker)) {
                        contains = true;
                        break;
                    }
                }
                if (!contains) {
                    continue;
                }

                if (rows.size() > 1 && unsafeRowToClone(row)) {
                    report("ODT: repeated row '" + placeholder + "' contains content that cannot safely be duplicated; it is left unchanged.");
                    TemplateRegionExpander.protect(row);
                    continue;
                }

                List<XElement> clones = new ArrayList<>();
                for (Map<String, String> data : rows) {
                    clones.add(cloneRow(row, marker, data));
                }
                for (XElement clone : clones.subList(Math.min(1, clones.size()), clones.size())) {
                    ensureUniqueTableNames(List.of(clone));
                    prepareAdditionalClone(clone);
                }
                row.replaceWith(clones.toArray());
            }
        }
    }

    /** Makes a data value safe for XML and keeps it opaque until binding has finished. */
    private String protectValue(String value) {
        return literalValues.protect(XmlText.clean(value, xmlBehavior));
    }

    private XElement cloneRow(XElement row, String marker, Map<String, String> data) {
        budget.charge(TemplateTextBudget.sizeOf(row));
        Map<String, String> ordinal = new HashMap<>(data); // placeholder names are ordinal
        XElement clone = new XElement(row);
        for (XText text : allText(clone)) {
            long before = literalValues.restoredLength(text.value());
            text.setValue(TemplatePlaceholders.replaceFields(text.value(), marker, ordinal, this::protectValue));
            budget.charge(Math.max(0, literalValues.restoredLength(text.value()) - before));
        }
        return clone;
    }

    /** Appends blocks at the end of the body. */
    void append(XDocument document, List<Block> blocks) {
        if (blocks.isEmpty()) {
            return;
        }
        XElement body = body(document);
        List<XElement> generated = generateBlocks(blocks);
        if (generated.isEmpty()) {
            return;
        }
        List<XElement> sections = body.elements(TEXT.name("section"));
        if (!sections.isEmpty()) {
            sections.get(sections.size() - 1).add(generated.toArray());
            return;
        }
        body.add(generated.toArray());
    }

    private static XElement body(XDocument document) {
        XElement officeBody = document.root() != null ? document.root().element(OFFICE.name("body")) : null;
        XElement text = officeBody != null ? officeBody.element(OFFICE.name("text")) : null;
        if (text == null) {
            throw new DocumentValidationException("The ODT template contains no body (office:text).");
        }
        return text;
    }

    private record Operation(int start, int end, String name) {}

    private record Tail(int index, String text) {}

    private void bindParagraph(XElement paragraph, Map<String, TemplateContent> bindings, Set<String> found) {
        List<XText> textNodes = allText(paragraph);
        if (textNodes.isEmpty()) {
            return;
        }

        List<String> values = new ArrayList<>();
        StringBuilder joined = new StringBuilder();
        for (XText node : textNodes) {
            values.add(node.value());
            joined.append(node.value());
        }
        TemplateTextCuts cuts = new TemplateTextCuts(values);
        List<Tail> tails = new ArrayList<>();
        String text = joined.toString();
        reportUnsetConditions(text);
        TemplatePlaceholders.Resolution resolution = TemplatePlaceholders.resolve(text, conditions);
        List<TemplatePlaceholders.Range> deletions = resolution.deletions();
        List<TemplatePlaceholders.Match> matches = resolution.placeholders();
        if (deletions.isEmpty() && matches.isEmpty()) {
            return;
        }

        if (deletions.isEmpty() && matches.size() == 1) {
            TemplatePlaceholders.Match match = matches.get(0);
            TemplateContent content = bindings.get(match.name());
            if (NetChar.isNullOrWhiteSpace(text.substring(0, match.start())) && NetChar.isNullOrWhiteSpace(text.substring(match.end()))
                    && content != null && content.kind() == TemplateContentKind.BLOCK) {
                replaceParagraph(paragraph, content.blocks());
                found.add(match.name());
                return;
            }
        }

        List<Operation> operations = new ArrayList<>();
        for (TemplatePlaceholders.Range deletion : deletions) {
            operations.add(new Operation(deletion.start(), deletion.end(), null));
        }
        for (TemplatePlaceholders.Match match : matches) {
            operations.add(new Operation(match.start(), match.end(), match.name()));
        }
        // List.Sort is not stable; the starts of the operations are distinct, so the order is the same.
        operations.sort((left, right) -> Integer.compare(right.start(), left.start()));

        for (Operation operation : operations) {
            if (operation.name() == null) {
                replaceInline(textNodes, cuts, tails, operation.start(), operation.end(), List.of());
                continue;
            }
            TemplateContent content = bindings.get(operation.name());
            if (content == null) {
                report("ODT: placeholder '{{" + operation.name() + "}}' is unbound and remains.");
                continue;
            }
            if (content.kind() == TemplateContentKind.BLOCK) {
                report("ODT: placeholder '{{" + operation.name() + "}}' shares a paragraph with other text; block content is omitted.");
                continue;
            }
            replaceInline(textNodes, cuts, tails, operation.start(), operation.end(), content.inlines());
            found.add(operation.name());
        }

        cuts.apply((index, value) -> textNodes.get(index).setValue(value));
        for (Tail tail : tails) {
            textNodes.get(tail.index()).setValue(tail.text());
        }
    }

    private void replaceParagraph(XElement paragraph, List<Block> blocks) {
        String baseStyle = paragraph.attributeValue(TEXT.name("style-name"));
        List<XElement> generated = generateBlocks(blocks);

        if (baseStyle != null) {
            for (XElement element : generated) {
                if ((element.name() == TEXT.name("p") || element.name() == TEXT.name("h")) && element.attribute(TEXT.name("style-name")) == null) {
                    element.setAttributeValue(TEXT.name("style-name"), baseStyle);
                }
            }
        }

        XElement parent = paragraph.parent();
        if (parent == null) {
            throw new DocumentValidationException("ODT: placeholder paragraph without a parent element.");
        }

        if (parent.name() == TEXT.name("list-item") && generated.stream().anyMatch(element -> element.name() == TABLE.name("table"))) {
            replaceInListItem(paragraph, parent, generated);
            return;
        }

        for (XElement element : generated) {
            element.remove();
            paragraph.addBeforeSelf(element);
        }

        if (parent.name() == TABLE.name("table-cell") && (generated.isEmpty() || generated.get(generated.size() - 1).name() != TEXT.name("p"))) {
            paragraph.addBeforeSelf(new XElement(TEXT.name("p")));
        }

        paragraph.remove();
    }

    /** ODF has no table in a list item (LibreOffice drops it), so the list ends before the table and continues after it. */
    private void replaceInListItem(XElement paragraph, XElement item, List<XElement> generated) {
        XElement list = item.parent();
        int firstTable = 0;
        while (generated.get(firstTable).name() != TABLE.name("table")) {
            firstTable++;
        }
        for (XElement element : generated.subList(0, firstTable)) {
            element.remove();
            paragraph.addBeforeSelf(element);
        }

        List<XElement> rest = new ArrayList<>(generated.subList(firstTable, generated.size()));
        for (XElement element : rest) {
            element.remove();
        }

        XElement outer = list;
        for (XElement ancestor : list.ancestorsAndSelf()) {
            if (ancestor.name() == TEXT.name("list")) {
                outer = ancestor;
            }
        }
        if (outer != list) {
            // shortcut: from a nested list the content moves behind the whole list; split each level if that order matters.
            report("ODT: a table in a nested list item is moved behind the list.");
            paragraph.remove();
            outer.addAfterSelf(rest.toArray());
            return;
        }

        XElement tail = new XElement(list.name());
        for (XAttribute attribute : list.attributes()) {
            if (attribute.name() != XML_ID) {
                tail.add(new XAttribute(attribute.name(), attribute.value()));
            }
        }
        tail.setAttributeValue(TEXT.name("continue-numbering"), "true");
        List<XNode> remainder = new ArrayList<>(paragraph.nodesAfterSelf());
        if (!remainder.isEmpty()) {
            for (XNode node : remainder) {
                node.remove();
            }
            tail.add(new XElement(TEXT.name("list-item"), remainder.toArray()));
        }

        List<XElement> following = new ArrayList<>(item.elementsAfterSelf());
        for (XElement node : following) {
            node.remove();
        }
        tail.add(following.toArray());
        paragraph.remove();
        if (!item.hasElements()) {
            item.remove();
        }

        if (tail.hasElements()) {
            list.addAfterSelf(tail);
        }

        list.addAfterSelf(rest.toArray());
        if (!list.hasElements()) {
            list.remove();
        }
    }

    /** Generated notes and bookmarks must not take an id or name the template already uses. */
    private void makeNamesUnique(List<XNode> fragment) {
        List<XElement> elements = new ArrayList<>();
        for (XNode node : fragment) {
            if (node instanceof XElement element) {
                elements.addAll(element.descendantsAndSelf());
            }
        }
        for (XElement note : elements) {
            if (note.name() != TEXT.name("note")) {
                continue;
            }
            String current = note.attributeValue(TEXT.name("id"));
            if (current != null && !noteIdSet.add(current)) {
                String prefix = "endnote".equals(note.attributeValue(TEXT.name("note-class"))) ? "end" : "ftn";
                String id;
                do {
                    id = prefix + noteIds++;
                } while (!noteIdSet.add(id));
                note.setAttributeValue(TEXT.name("id"), id);
            }
        }

        Map<String, String> renamed = new HashMap<>();
        for (XElement bookmark : elements) {
            if (bookmark.name() != TEXT.name("bookmark") && bookmark.name() != TEXT.name("bookmark-start")) {
                continue;
            }
            String oldName = bookmark.attributeValue(TEXT.name("name"));
            if (oldName == null || bookmarkNames.add(oldName)) {
                continue;
            }
            int number = bookmarkSuffixes.getOrDefault(oldName, 2);
            String name;
            do {
                name = oldName + "_" + number++;
            } while (!bookmarkNames.add(name));
            bookmarkSuffixes.put(oldName, number);
            renamed.put(oldName, name);
            bookmark.setAttributeValue(TEXT.name("name"), name);
            report("ODT: the bookmark '" + oldName + "' already exists in the template; the inserted one is named '" + name + "'.");
        }

        if (renamed.isEmpty()) {
            return;
        }
        for (XElement reference : elements) {
            XAttribute attribute = reference.name() == TEXT.name("bookmark-end") ? reference.attribute(TEXT.name("name"))
                    : reference.name() == TEXT.name("bookmark-ref") ? reference.attribute(TEXT.name("ref-name"))
                    : reference.name() == TEXT.name("a") ? reference.attribute(XLINK.name("href")) : null;
            if (attribute == null) {
                continue;
            }
            boolean isLink = reference.name() == TEXT.name("a") && attribute.value().startsWith("#");
            String name = renamed.get(isLink ? attribute.value().substring(1) : attribute.value());
            if (name != null) {
                attribute.setValue(isLink ? "#" + name : name);
            }
        }
    }

    private void replaceInline(List<XText> textNodes, TemplateTextCuts cuts, List<Tail> tails, int start, int end, List<Inline> inlines) {
        TemplateTextCuts.Cut cut = cuts.cut(start, end);
        XNode insertAfter = textNodes.get(cut.first());
        for (XNode node : generateInlines(inlines)) {
            // Detach first, so the inserted node is the node itself and not a copy.
            node.remove();
            insertAfter.addAfterSelf(node);
            insertAfter = node;
        }
        if (cut.first() != cut.last()) {
            // The last node carries the remainder; nodes in between become empty.
            tails.add(new Tail(cut.last(), cut.suffix()));
        } else if (!cut.suffix().isEmpty()) {
            insertAfter.addAfterSelf(new XText(cut.suffix()));
        }
    }

    private List<XElement> generateBlocks(List<Block> blocks) {
        List<XElement> fragment = new ArrayList<>();
        for (XNode node : XmlFragment.write(writer -> OdtContentWriter.writeTemplateBlocks(writer, blocks, textStyles, paragraphStyles, images,
                availableWidth, xmlBehavior, state, new NumberingLookup(numbering), null), FRAGMENT_NAMESPACES)) {
            if (node instanceof XElement element) {
                fragment.add(element);
            }
        }
        long size = 0;
        for (XElement element : fragment) {
            size += TemplateTextBudget.sizeOf(element);
        }
        budget.charge(size);
        applyRenames(new ArrayList<>(fragment));
        ensureUniqueTableNames(fragment);
        makeNamesUnique(new ArrayList<>(fragment));
        return fragment;
    }

    private List<XNode> generateInlines(List<Inline> inlines) {
        List<XNode> fragment = XmlFragment.write(writer -> OdtContentWriter.writeInlines(writer, inlines, textStyles, xmlBehavior, paragraphStyles, null, null, null),
                FRAGMENT_NAMESPACES);
        long size = 0;
        for (XNode node : fragment) {
            size += node instanceof XElement element ? TemplateTextBudget.sizeOf(element) : node instanceof XText text ? text.value().length() : 0L;
        }
        budget.charge(size);
        applyRenames(fragment);
        makeNamesUnique(fragment);
        return fragment;
    }

    private void applyRenames(List<XNode> fragment) {
        if (renameMap.isEmpty()) {
            return;
        }
        for (XNode node : fragment) {
            if (node instanceof XElement element) {
                for (XElement descendant : element.descendantsAndSelf()) {
                    for (XAttribute attribute : descendant.attributes()) {
                        String mapped = attribute.name().localName().equals("style-name") ? renameMap.get(attribute.value()) : null;
                        if (mapped != null) {
                            attribute.setValue(mapped);
                        }
                    }
                }
            }
        }
    }

    private void ensureUniqueTableNames(List<XElement> fragment) {
        for (XElement element : fragment) {
            for (XElement table : element.descendantsAndSelf()) {
                if (table.name() != TABLE.name("table")) {
                    continue;
                }
                XAttribute name = table.attribute(TABLE.name("name"));
                if (name == null || tableNames.add(name.value())) {
                    continue;
                }
                for (int index = 2;; index++) {
                    String candidate = name.value() + index;
                    if (tableNames.add(candidate)) {
                        name.setValue(candidate);
                        break;
                    }
                }
            }
        }
    }

    private void expandBlockConditions(XElement container) {
        TemplateBlockConditions.apply(
                new ArrayList<>(container.elements()),
                OdtTemplateBinder::textOf,
                element -> element.name() == TEXT.name("p") || element.name() == TEXT.name("h"),
                (element, text) -> {
                    if (element.name() == TEXT.name("section")) {
                        expandBlockConditions(element);
                    } else if (element.name() == TABLE.name("table")) {
                        expandBlockConditionsInTable(element);
                    } else if (element.name() == TEXT.name("list")) {
                        expandBlockConditionsInList(element);
                        return element.elements(TEXT.name("list-item")).isEmpty();
                    } else if ((element.name() == TEXT.name("p") || element.name() == TEXT.name("h")) && text.equals("{{EndIf}}")) {
                        report("ODT: {{EndIf}} without a matching {{If}} is ignored.");
                    }
                    return false;
                },
                this::reportUnclosedCondition,
                this::conditionValue,
                null,
                null);
    }

    private void expandBlockConditionsInTable(XElement table) {
        // Rows of nested tables are handled through their cell.
        List<XElement> rows = new ArrayList<>();
        for (XElement row : table.descendants(TABLE.name("table-row"))) {
            XElement owner = row.parent();
            while (owner != null && owner.name() != TABLE.name("table")) {
                owner = owner.parent();
            }
            if (owner == table) {
                rows.add(row);
            }
        }
        TemplateBlockConditions.apply(
                rows,
                OdtTemplateBinder::textOf,
                row -> true,
                (row, text) -> {
                    for (XElement cell : row.elements(TABLE.name("table-cell"))) {
                        expandBlockConditions(cell);
                    }
                    return false;
                },
                this::reportUnclosedCondition,
                this::conditionValue,
                null,
                null);
    }

    private void expandBlockConditionsInList(XElement list) {
        boolean matched = TemplateBlockConditions.apply(
                new ArrayList<>(list.elements(TEXT.name("list-item"))),
                OdtTemplateBinder::textOf,
                item -> true,
                (item, text) -> {
                    expandBlockConditions(item);
                    return false;
                },
                this::reportUnclosedCondition,
                this::conditionValue,
                item -> {
                    removeMarkerParagraph(item);
                    return item.elements().isEmpty();
                },
                null);

        if (matched) {
            Set<XElement> empty = Collections.newSetFromMap(new IdentityHashMap<>());
            for (XElement item : list.elements(TEXT.name("list-item"))) {
                if (item.elements().isEmpty()) {
                    empty.add(item);
                }
            }
            TemplateBlockConditions.remove(empty);
        }
    }

    private static void removeMarkerParagraph(XElement item) {
        List<XElement> paragraphs = new ArrayList<>(item.elements(TEXT.name("p")));
        paragraphs.addAll(item.elements(TEXT.name("h")));
        for (XElement paragraph : paragraphs) {
            String text = NetText.trim(paragraph.value());
            if (text.equals("{{EndIf}}") || TemplatePlaceholders.ifMarker(text) != null) {
                paragraph.remove();
            }
        }
    }

    private void reportUnclosedCondition(String condition) {
        report("ODT: condition '{{If:" + condition + "}}' is not closed; the marker is ignored.");
    }

    private boolean conditionValue(String condition) {
        Boolean value = conditions.get(condition);
        if (value != null) {
            return value;
        }
        if (reported.add("condition:" + condition)) {
            report("ODT: condition '{{If:" + condition + "}}' is not set; false is used.");
        }
        return false;
    }

    private static String textOf(XElement element) {
        StringBuilder text = new StringBuilder();
        for (XElement node : element.descendantsAndSelf()) {
            if (node.name() == TEXT.name("p") || node.name() == TEXT.name("h")) {
                for (XText value : allText(node)) {
                    text.append(value.value());
                }
            }
        }
        return text.toString();
    }

    private void reportUnsetConditions(String text) {
        for (TemplatePlaceholders.Match match : TemplatePlaceholders.find(text)) {
            String name = match.name();
            if (!name.startsWith("If:") && !name.startsWith("If ")) {
                continue;
            }
            String condition = NetText.trim(name.substring(3));
            if (!condition.isEmpty() && !conditions.containsKey(condition) && reported.add("condition:" + condition)) {
                report("ODT: condition '{{If:" + condition + "}}' is not set; false is used.");
            }
        }
    }

    private void report(String message) {
        if (reported.add(message)) {
            handler.report(message);
        }
    }
}
