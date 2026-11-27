package com.maganati.reglet.odt;

import com.maganati.reglet.Block;
import com.maganati.reglet.Heading;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.Inline;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TrackedChange;
import com.maganati.reglet.TrackedChangeEnd;
import com.maganati.reglet.TrackedChangeKind;
import com.maganati.reglet.internal.MarkScan;
import com.maganati.reglet.internal.XmlText;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Tracked changes in ODT (ADR-0027). ODF keeps the changes in {@code text:tracked-changes} at the start of the text
 * and marks them in the text: an insertion by {@code text:change-start}/{@code text:change-end}, a deletion by a
 * {@code text:change} point (the deleted text lives in the region). The regions come first in the file, so a plan over
 * the body is made before anything is written; the writer then follows the plan for each paragraph.
 */
final class OdtRevisions {
    private OdtRevisions() {}

    /** One step in a paragraph: an inline, or the start, end or point of a changed region. */
    sealed interface Op permits Content, Start, End, Point {}

    record Content(Inline inline) implements Op {}

    record Start(String name) implements Op {}

    record End(String name) implements Op {}

    record Point(String name) implements Op {}

    /** A changed region; a deletion carries the deleted inlines of its paragraph. */
    record Region(String name, TrackedChange change, List<Inline> deleted) {}

    /** What the writer does with the paragraphs of the body, and the reports of the planning. */
    static final class Plan {
        final List<Region> regions = new ArrayList<>();
        /** The steps of every paragraph that contains a change or lies inside a deletion, by its inline list. */
        final Map<List<Inline>, List<Op>> paragraphs = new IdentityHashMap<>();
        final List<String> messages = new ArrayList<>();
    }

    private static final class Open {
        final TrackedChange change;
        Region region;

        Open(TrackedChange change, Region region) {
            this.change = change;
            this.region = region;
        }
    }

    /** Plans the tracked changes of the body. */
    static Plan makePlan(PortableDocument document) {
        MarkScan.MarkInfo<TrackedChange> info = MarkScan.revisions(document);
        Plan plan = new Plan();
        if (info.elsewhere() > 0) {
            plan.messages.add("ODT: a tracked change in a header, footer or note is not written.");
        }

        if (info.body().isEmpty()) {
            return plan;
        }

        Set<TrackedChange> body = Collections.newSetFromMap(new IdentityHashMap<>());
        body.addAll(info.body());
        State state = new State(plan, body, info.endedIds());
        for (Section section : document.sections()) {
            state.blocks(section.blocks());
        }
        return plan;
    }

    private static final class State {
        private final Plan plan;
        private final Set<TrackedChange> body;
        private final Set<Integer> ended;
        private final List<Open> open = new ArrayList<>();
        private final Set<Integer> dropped = new HashSet<>();
        private int next;

        State(Plan plan, Set<TrackedChange> body, Set<Integer> ended) {
            this.plan = plan;
            this.body = body;
            this.ended = ended;
        }

        void blocks(List<Block> blocks) {
            for (Block block : blocks) {
                if (block instanceof Paragraph paragraph) {
                    paragraph(paragraph.inlines());
                } else if (block instanceof Heading heading) {
                    paragraph(heading.inlines());
                } else if (block instanceof ListBlock list) {
                    for (ListItem item : list.items()) {
                        blocks(item.blocks());
                    }
                } else if (block instanceof TableBlock table) {
                    for (TableRow row : table.rows()) {
                        for (TableCell cell : row.cells()) {
                            blocks(cell.blocks());
                        }
                    }
                }
            }
        }

        private Region newRegion(TrackedChange change) {
            Region region = new Region("ct" + (++next), change, new ArrayList<>());
            plan.regions.add(region);
            return region;
        }

        private static boolean touches(List<Inline> inlines) {
            return inlines.stream().anyMatch(inline -> inline instanceof TrackedChange || inline instanceof TrackedChangeEnd
                    || (inline instanceof Hyperlink link && touches(link.inlines())));
        }

        private boolean deleting() {
            return open.stream().anyMatch(o -> o.change.kind() == TrackedChangeKind.DELETION);
        }

        private void paragraph(List<Inline> inlines) {
            boolean deleting = deleting();
            if (!deleting && !touches(inlines)) {
                return;
            }

            List<Inline> flat = flatten(inlines, deleting);
            List<Op> ops = new ArrayList<>();

            // A deletion that goes on from the previous paragraph is a region of its own here.
            for (Open o : open) {
                if (o.change.kind() == TrackedChangeKind.DELETION) {
                    o.region = newRegion(o.change);
                    ops.add(new Point(o.region.name()));
                }
            }

            for (Inline inline : flat) {
                if (inline instanceof TrackedChange change) {
                    if (!body.contains(change) || !ended.contains(change.id())) {
                        if (body.contains(change)) {
                            plan.messages.add("ODT: the tracked change " + change.id() + " has no end; it is omitted.");
                            dropped.add(change.id());
                        }
                    } else if (deleting()) {
                        plan.messages.add("ODT: a tracked change inside a deleted text is not written.");
                        dropped.add(change.id());
                    } else {
                        Region region = newRegion(change);
                        ops.add(change.kind() == TrackedChangeKind.INSERTION ? new Start(region.name()) : new Point(region.name()));
                        open.add(new Open(change, region));
                    }
                } else if (inline instanceof TrackedChangeEnd end) {
                    int index = -1;
                    for (int i = 0; i < open.size(); i++) {
                        if (open.get(i).change.id() == end.id()) {
                            index = i;
                            break;
                        }
                    }
                    if (index >= 0) {
                        if (open.get(index).change.kind() == TrackedChangeKind.INSERTION) {
                            ops.add(new End(open.get(index).region.name()));
                        }
                        open.remove(index);
                    } else if (!dropped.remove(end.id())) {
                        plan.messages.add("ODT: the end of the tracked change " + end.id() + " has no start; it is omitted.");
                    }
                } else {
                    Open deletion = null;
                    for (Open o : open) {
                        if (o.change.kind() == TrackedChangeKind.DELETION) {
                            deletion = o;
                        }
                    }
                    if (deletion != null) {
                        deletion.region.deleted().add(inline);
                    } else {
                        ops.add(new Content(inline));
                    }
                }
            }

            plan.paragraphs.put(inlines, ops);
        }

        /** A hyperlink that holds a change, or lies inside a deletion, is replaced by its content (the link is dropped). */
        private List<Inline> flatten(List<Inline> inlines, boolean deleting) {
            List<Inline> result = new ArrayList<>();
            for (Inline inline : inlines) {
                if (inline instanceof Hyperlink link && (deleting || touches(link.inlines()))) {
                    plan.messages.add("ODT: a hyperlink inside or across a tracked change is written as text.");
                    result.addAll(flatten(link.inlines(), deleting));
                } else {
                    result.add(inline);
                }
            }
            return result;
        }
    }

    /** Writes {@code text:tracked-changes}, if the body has changes. */
    static void writeRegions(XmlWriter writer, Plan plan, BiConsumer<XmlWriter, List<Inline>> writeInlines, InvalidXmlCharacterBehavior xmlBehavior) {
        if (plan.regions.isEmpty()) {
            return;
        }

        writer.writeStartElement("text", "tracked-changes", OdtNamespaces.TEXT);
        for (Region region : plan.regions) {
            writer.writeStartElement("text", "changed-region", OdtNamespaces.TEXT);
            // ODF 1.2+ identifies the region by xml:id; text:id stays for older consumers (LibreOffice writes both).
            writer.writeAttributeString("xml", "id", null, region.name());
            writer.writeAttributeString("text", "id", OdtNamespaces.TEXT, region.name());
            boolean insertion = region.change().kind() == TrackedChangeKind.INSERTION;
            writer.writeStartElement("text", insertion ? "insertion" : "deletion", OdtNamespaces.TEXT);
            writer.writeStartElement("office", "change-info", OdtNamespaces.OFFICE);
            writer.writeStartElement("dc", "creator", OdtNamespaces.DUBLIN_CORE);
            writer.writeString(XmlText.clean(region.change().author(), xmlBehavior));
            writer.writeEndElement();
            writer.writeStartElement("dc", "date", OdtNamespaces.DUBLIN_CORE);
            writer.writeString(timestamp(region.change().date()));
            writer.writeEndElement();
            writer.writeEndElement();
            if (!insertion) {
                writer.writeStartElement("text", "p", OdtNamespaces.TEXT);
                writeInlines.accept(writer, region.deleted());
                writer.writeEndElement();
            }
            writer.writeEndElement();
            writer.writeEndElement();
        }
        writer.writeEndElement();
    }

    /** The date as LibreOffice writes it; an unknown date is zeros. */
    static String timestamp(OffsetDateTime date) {
        return date != null ? OdtComments.utc(date) : "0000-00-00T00:00:00";
    }

    /** A changed region read from {@code text:tracked-changes}. */
    record SourceRegion(TrackedChangeKind kind, String author, OffsetDateTime date, XElement element) {}

    /** The regions of {@code text:tracked-changes} by their id, and the model ids given to them while reading. */
    static final class Source {
        final Map<String, SourceRegion> regions = new HashMap<>();
        /** The model id of an insertion region whose start was read, so its end finds it. */
        final Map<String, Integer> started = new HashMap<>();
        int next;
    }

    /** Reads the regions of {@code text:tracked-changes}. */
    static Source read(XElement content) {
        XNamespace text = XNamespace.get(OdtNamespaces.TEXT);
        XNamespace office = XNamespace.get(OdtNamespaces.OFFICE);
        XNamespace dc = XNamespace.get(OdtNamespaces.DUBLIN_CORE);
        Source source = new Source();
        for (XElement changes : content.descendants(text.name("tracked-changes"))) {
            for (XElement region : changes.elements(text.name("changed-region"))) {
                String id = region.attributeValue(text.name("id"));
                if (id == null) {
                    id = region.attributeValue(XNamespace.XML.name("id"));
                }
                List<XElement> children = region.elements();
                if (id == null || id.isEmpty() || children.isEmpty()) {
                    continue;
                }

                XElement kindElement = children.get(0);
                TrackedChangeKind kind = kindElement.name() == text.name("insertion") ? TrackedChangeKind.INSERTION
                        : kindElement.name() == text.name("deletion") ? TrackedChangeKind.DELETION : null;
                XElement info = kindElement.element(office.name("change-info"));
                XElement creator = info != null ? info.element(dc.name("creator")) : null;
                String author = creator != null ? creator.value().strip() : null;
                XElement date = info != null ? info.element(dc.name("date")) : null;
                source.regions.putIfAbsent(id, new SourceRegion(kind, author == null || author.isEmpty() ? "Unknown" : author,
                        date != null ? OdtDates.tryParse(date.value()) : null, kindElement));
            }
        }
        return source;
    }

    /** Writes one step of a paragraph that is not an inline. */
    static void writeMarker(XmlWriter writer, Op op) {
        String element;
        String name;
        if (op instanceof Start start) {
            element = "change-start";
            name = start.name();
        } else if (op instanceof End end) {
            element = "change-end";
            name = end.name();
        } else if (op instanceof Point point) {
            element = "change";
            name = point.name();
        } else {
            return;
        }
        writer.writeStartElement("text", element, OdtNamespaces.TEXT);
        writer.writeAttributeString("text", "change-id", OdtNamespaces.TEXT, name);
        writer.writeEndElement();
    }
}
