package com.maganati.reglet.odt;

import com.maganati.reglet.Comment;
import com.maganati.reglet.CommentEnd;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.internal.MarkScan;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.internal.XmlText;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XNode;
import com.maganati.reglet.internal.xml.XText;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Comments in ODT (ADR-0026): {@code office:annotation} at the start of the range and {@code office:annotation-end}
 * at its end; a reply is an annotation that names its parent in {@code loext:parent-name}, the done flag is
 * {@code loext:resolved} (LibreOffice 7.x writes and reads both).
 */
final class OdtComments {
    static final String LIBRE_OFFICE_EXTENSION = "urn:org:documentfoundation:names:experimental:office:xmlns:loext:1.0";

    private static final XNamespace OFFICE = XNamespace.get(OdtNamespaces.OFFICE);
    private static final XNamespace TEXT = XNamespace.get(OdtNamespaces.TEXT);
    private static final XNamespace DC = XNamespace.get(OdtNamespaces.DUBLIN_CORE);
    private static final XNamespace META = XNamespace.get(OdtNamespaces.META);
    private static final XNamespace LOEXT = XNamespace.get(LIBRE_OFFICE_EXTENSION);
    private static final DateTimeFormatter UTC_SECONDS = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss", Locale.ROOT);

    private OdtComments() {}

    /** A comment read from ODT; a reply shares the anchor of its parent and adds none. */
    record Entry(Comment comment, boolean isReply) {}

    /** The comments of a document by their {@code office:annotation} element and by their name. */
    record Comments(Map<XElement, Entry> byElement, Map<String, Entry> byName) {
        static final Comments EMPTY = new Comments(new IdentityHashMap<>(), new HashMap<>());
    }

    /** Gives every comment of the body its annotation name (a comment first, then its replies). */
    static void prepare(OdtParagraphStyles styles, MarkScan.MarkInfo<Comment> info) {
        // Not the "__Annotation__N_hash" names of LibreOffice, so they cannot clash with preserved source annotations.
        int next = 0;
        for (Comment comment : info.body()) {
            styles.commentNames.put(comment, "__Annotation__pd" + next++);
            for (Comment reply : comment.replies()) {
                styles.commentNames.put(reply, "__Annotation__pd" + next++);
            }
        }
        styles.commentEnded = info.endedIds();
    }

    /** Writes the start of a commented range (a point comment has no end). */
    static void writeStart(XmlWriter writer, Comment comment, OdtParagraphStyles styles, InvalidXmlCharacterBehavior xmlBehavior) {
        String name = styles.commentNames.get(comment);
        if (name == null) {
            return;
        }

        // The order LibreOffice writes: the replies, then the comment they belong to.
        for (Comment reply : comment.replies()) {
            writeAnnotation(writer, reply, styles.commentNames.get(reply), name, xmlBehavior);
        }

        writeAnnotation(writer, comment, name, null, xmlBehavior);
        if (styles.commentEnded.contains(comment.id())) {
            styles.openComments.put(comment.id(), comment);
        }
    }

    /** Writes the end of a commented range. */
    static void writeEnd(XmlWriter writer, CommentEnd end, OdtParagraphStyles styles, UnsupportedFeatureHandler handler) {
        Comment comment = styles.openComments.remove(end.id());
        if (comment == null) {
            if (handler != null) {
                handler.report("ODT: the end of the comment " + end.id() + " has no start; it is omitted.");
            }
            return;
        }

        List<Comment> all = new ArrayList<>();
        all.add(comment);
        all.addAll(comment.replies());
        for (Comment each : all) {
            writer.writeStartElement("office", "annotation-end", OdtNamespaces.OFFICE);
            writer.writeAttributeString("office", "name", OdtNamespaces.OFFICE, styles.commentNames.get(each));
            writer.writeEndElement();
        }
    }

    private static void writeAnnotation(XmlWriter writer, Comment comment, String name, String parentName, InvalidXmlCharacterBehavior xmlBehavior) {
        writer.writeStartElement("office", "annotation", OdtNamespaces.OFFICE);
        writer.writeAttributeString("office", "name", OdtNamespaces.OFFICE, name);
        if (parentName != null) {
            writer.writeAttributeString("loext", "parent-name", LIBRE_OFFICE_EXTENSION, parentName);
        }

        if (comment.resolved()) {
            writer.writeAttributeString("loext", "resolved", LIBRE_OFFICE_EXTENSION, "true");
        }

        writer.writeElementString("dc", "creator", OdtNamespaces.DUBLIN_CORE, XmlText.clean(comment.author(), xmlBehavior));
        if (comment.date() != null) {
            writer.writeElementString("dc", "date", OdtNamespaces.DUBLIN_CORE, utc(comment.date()));
        }

        if (comment.initials() != null && !comment.initials().isEmpty()) {
            writer.writeElementString("meta", "creator-initials", OdtNamespaces.META, XmlText.clean(comment.initials(), xmlBehavior));
        }

        for (String paragraph : comment.paragraphs()) {
            writer.writeStartElement("text", "p", OdtNamespaces.TEXT);
            OdtContentWriter.writeText(writer, paragraph, xmlBehavior);
            writer.writeEndElement();
        }

        writer.writeEndElement();
    }

    /** {@code date.UtcDateTime.ToString("yyyy-MM-dd'T'HH:mm:ss")}. */
    static String utc(OffsetDateTime date) {
        return date.withOffsetSameInstant(ZoneOffset.UTC).format(UTC_SECONDS);
    }

    /**
     * Reads every {@code office:annotation} of {@code content.xml} (ids by position), so a reply written before its
     * parent (LibreOffice does) still finds it.
     */
    static Comments read(XElement content, Consumer<String> warn) {
        List<XElement> annotations = content.descendants(OFFICE.name("annotation"));
        if (annotations.isEmpty()) {
            return Comments.EMPTY;
        }

        Map<String, XElement> names = new HashMap<>();
        Map<XElement, Integer> ids = new IdentityHashMap<>();
        for (int index = 0; index < annotations.size(); index++) {
            XElement element = annotations.get(index);
            ids.put(element, index);
            if (nameOf(element) != null && parentOf(element) == null) {
                names.putIfAbsent(nameOf(element), element);
            }
        }

        Map<XElement, Entry> byElement = new IdentityHashMap<>();
        Map<String, Entry> byName = new HashMap<>();
        Map<XElement, List<Comment>> replyLists = new IdentityHashMap<>();
        for (XElement element : annotations) {
            String parent = parentOf(element);
            if (parent == null || !names.containsKey(parent)) {
                continue;
            }
            Comment reply = build(element, null, ids, warn);
            replyLists.computeIfAbsent(names.get(parent), key -> new ArrayList<>()).add(reply);
            Entry entry = new Entry(reply, true);
            byElement.put(element, entry);
            if (nameOf(element) != null) {
                byName.put(nameOf(element), entry);
            }
        }

        for (XElement element : annotations) {
            if (byElement.containsKey(element)) {
                continue;
            }
            Entry entry = new Entry(build(element, replyLists.get(element), ids, warn), false);
            byElement.put(element, entry);
            if (nameOf(element) != null) {
                byName.put(nameOf(element), entry);
            }
        }

        return new Comments(byElement, byName);
    }

    private static String nameOf(XElement element) {
        return element.attributeValue(OFFICE.name("name"));
    }

    private static String parentOf(XElement element) {
        return element.attributeValue(LOEXT.name("parent-name"));
    }

    private static Comment build(XElement element, List<Comment> replies, Map<XElement, Integer> ids, Consumer<String> warn) {
        XElement creator = element.element(DC.name("creator"));
        String author = creator != null ? creator.value().strip() : null;
        List<String> paragraphs = new ArrayList<>();
        for (XElement paragraph : element.elements(TEXT.name("p"))) {
            paragraphs.add(readText(paragraph));
        }
        if (paragraphs.isEmpty()) {
            paragraphs.add("");
        }

        for (XElement child : element.elements()) {
            var name = child.name();
            if (name != DC.name("creator") && name != DC.name("date") && name != META.name("creator-initials")
                    && name != META.name("date-string") && name != LOEXT.name("sender-initials") && name != TEXT.name("p")) {
                warn.accept("ODT: a list, table or other content in the comment by '" + author + "' is not mapped.");
                break;
            }
        }

        XElement initialsElement = element.element(META.name("creator-initials"));
        if (initialsElement == null) {
            initialsElement = element.element(LOEXT.name("sender-initials"));
        }
        String initials = initialsElement != null ? initialsElement.value() : null;
        XElement dateElement = element.element(DC.name("date"));
        Comment comment = new Comment(ids.get(element), author == null || NetChar.isNullOrWhiteSpace(author) ? "Unknown" : author, paragraphs)
                .withInitials(initials == null || initials.isEmpty() ? null : initials)
                // LibreOffice writes 0000-00-00T00:00:00 for an unknown date; that does not parse and stays null.
                .withDate(dateElement != null ? OdtDates.tryParse(dateElement.value()) : null)
                .withResolved("true".equals(element.attributeValue(LOEXT.name("resolved"))));
        return replies != null && !replies.isEmpty() ? comment.withReplies(replies) : comment;
    }

    private static String readText(XElement paragraph) {
        StringBuilder text = new StringBuilder();
        append(paragraph.nodes(), text);
        return text.toString();
    }

    private static void append(List<XNode> nodes, StringBuilder text) {
        for (XNode node : nodes) {
            if (node instanceof XText value) {
                text.append(value.value());
            } else if (node instanceof XElement element) {
                if (element.name() == TEXT.name("tab")) {
                    text.append('\t');
                } else if (element.name() == TEXT.name("line-break")) {
                    text.append('\n');
                } else if (element.name() == TEXT.name("s")) {
                    Integer count = parseCount(element.attributeValue(TEXT.name("c")));
                    text.append(" ".repeat(Math.max(1, count != null ? count : 1)));
                } else {
                    append(element.nodes(), text);
                }
            }
        }
    }

    /** {@code int.TryParse(value, NumberStyles.None, …)}: digits only, null when absent or malformed. */
    static Integer parseCount(String value) {
        if (value == null || value.isEmpty() || !value.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return null;
        }
        return NetFormat.tryParseInt(value);
    }
}
