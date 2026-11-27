package com.maganati.reglet.docx;

import com.maganati.reglet.Comment;
import com.maganati.reglet.CommentEnd;
import com.maganati.reglet.internal.MarkScan;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.XmlText;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Comments in DOCX (ADR-0026): the anchors in the body, {@code word/comments.xml} and, for replies and the "done" flag,
 * {@code word/commentsExtended.xml}.
 */
final class DocxComments {
    private static final String WORD2012_NAMESPACE = "http://schemas.microsoft.com/office/word/2012/wordml";
    private static final String WML = DocxConstants.WORDPROCESSING_ML;

    private static final XNamespace W = XNamespace.get(WML);
    private static final XNamespace W14 = XNamespace.get(DocxConstants.WORD2010_NAMESPACE);
    private static final XNamespace W15 = XNamespace.get(WORD2012_NAMESPACE);

    private DocxComments() {}

    /** A comment read from DOCX; a reply shares the anchor of its parent and adds none. */
    record Entry(Comment comment, boolean isReply) {}

    /** Gives every comment of the body its id in the comments part (a parent first, then its replies). */
    static void prepare(DocxWriteContext context, MarkScan.MarkInfo<Comment> info) {
        int next = 0;
        for (Comment comment : info.body()) {
            context.commentWordIds.put(comment, next++);
            for (Comment reply : comment.replies()) {
                context.commentWordIds.put(reply, next++);
            }
        }
        context.commentEnded = info.endedIds();
    }

    /** Writes the start of a commented range (a point comment is closed right away). */
    static void writeStart(XmlWriter writer, Comment comment, DocxWriteContext context) {
        if (!context.commentWordIds.containsKey(comment)) {
            return;
        }

        for (Comment each : thread(comment)) {
            writer.writeStartElement("w", "commentRangeStart", WML);
            writeId(writer, context.commentWordIds.get(each));
            writer.writeEndElement();
        }

        if (context.commentEnded.contains(comment.id())) {
            context.openComments.put(comment.id(), comment);
        } else {
            writeClose(writer, comment, context);
        }
    }

    /** Writes the end of a commented range. */
    static void writeEnd(XmlWriter writer, CommentEnd end, DocxWriteContext context) {
        Comment comment = context.openComments.remove(end.id());
        if (comment == null) {
            context.handler.report("DOCX: the end of the comment " + end.id() + " has no start; it is omitted.");
            return;
        }
        writeClose(writer, comment, context);
    }

    private static List<Comment> thread(Comment comment) {
        List<Comment> result = new ArrayList<>();
        result.add(comment);
        result.addAll(comment.replies());
        return result;
    }

    private static void writeClose(XmlWriter writer, Comment comment, DocxWriteContext context) {
        for (Comment each : thread(comment)) {
            int id = context.commentWordIds.get(each);
            writer.writeStartElement("w", "commentRangeEnd", WML);
            writeId(writer, id);
            writer.writeEndElement();
            writer.writeStartElement("w", "r", WML);
            writer.writeStartElement("w", "commentReference", WML);
            writeId(writer, id);
            writer.writeEndElement();
            writer.writeEndElement();
        }
    }

    private static void writeId(XmlWriter writer, int id) {
        writer.writeAttributeString("w", "id", WML, Integer.toString(id));
    }

    private static String paraId(int index) {
        return String.format(Locale.ROOT, "%08X", 0x10000000 + (index * 0x101));
    }

    /** Writes {@code word/comments.xml}. */
    static void writeCommentsPart(XmlWriter writer, DocxWriteContext context, List<Comment> comments) {
        writer.writeStartElement("w", "comments", WML);
        DocxConstants.writeCompatibilityNamespaces(writer);

        for (Comment parent : comments) {
            for (Comment comment : thread(parent)) {
                int id = context.commentWordIds.get(comment);
                writer.writeStartElement("w", "comment", WML);
                writeId(writer, id);
                writer.writeAttributeString("w", "author", WML, XmlText.clean(comment.author(), context.xmlBehavior));
                if (comment.date() != null) {
                    writer.writeAttributeString("w", "date", WML, DocxDates.utc(comment.date()));
                }

                if (comment.initials() != null && !comment.initials().isEmpty()) {
                    writer.writeAttributeString("w", "initials", WML, XmlText.clean(comment.initials(), context.xmlBehavior));
                }

                List<String> paragraphs = comment.paragraphs();
                for (int index = 0; index < paragraphs.size(); index++) {
                    writer.writeStartElement("w", "p", WML);
                    if (index == paragraphs.size() - 1) {
                        // commentsExtended.xml points at the last paragraph of a comment.
                        writer.writeAttributeString("w14", "paraId", DocxConstants.WORD2010_NAMESPACE, paraId(id));
                    }

                    if (index == 0) {
                        writer.writeStartElement("w", "r", WML);
                        writer.writeStartElement("w", "annotationRef", WML);
                        writer.writeEndElement();
                        writer.writeEndElement();
                    }

                    writeText(writer, XmlText.clean(paragraphs.get(index), context.xmlBehavior));
                    writer.writeEndElement();
                }
                writer.writeEndElement();
            }
        }

        writer.writeEndElement();
    }

    private static void writeText(XmlWriter writer, String text) {
        int start = 0;
        for (int index = 0; index <= text.length(); index++) {
            if (index < text.length() && text.charAt(index) != '\n' && text.charAt(index) != '\t') {
                continue;
            }

            if (index > start) {
                writer.writeStartElement("w", "r", WML);
                writer.writeStartElement("w", "t", WML);
                writer.writeAttributeString("xml", "space", null, "preserve");
                writer.writeString(text.substring(start, index));
                writer.writeEndElement();
                writer.writeEndElement();
            }

            if (index < text.length()) {
                writer.writeStartElement("w", "r", WML);
                writer.writeStartElement("w", text.charAt(index) == '\n' ? "br" : "tab", WML);
                writer.writeEndElement();
                writer.writeEndElement();
            }

            start = index + 1;
        }
    }

    /** Whether replies or "done" flags need {@code word/commentsExtended.xml}. */
    static boolean needsExtended(List<Comment> comments) {
        for (Comment comment : comments) {
            if (comment.resolved() || !comment.replies().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** Writes {@code word/commentsExtended.xml}. */
    static void writeExtendedPart(XmlWriter writer, DocxWriteContext context, List<Comment> comments) {
        writer.writeStartElement("w15", "commentsEx", WORD2012_NAMESPACE);

        for (Comment parent : comments) {
            for (Comment comment : thread(parent)) {
                writer.writeStartElement("w15", "commentEx", WORD2012_NAMESPACE);
                writer.writeAttributeString("w15", "paraId", WORD2012_NAMESPACE, paraId(context.commentWordIds.get(comment)));
                if (comment != parent) {
                    writer.writeAttributeString("w15", "paraIdParent", WORD2012_NAMESPACE, paraId(context.commentWordIds.get(parent)));
                }
                writer.writeAttributeString("w15", "done", WORD2012_NAMESPACE, comment.resolved() ? "1" : "0");
                writer.writeEndElement();
            }
        }

        writer.writeEndElement();
    }

    private record Raw(String key, int id, XElement element, String parentParaId, boolean done) {}

    private static String lastParaId(XElement element) {
        List<XElement> paragraphs = element.elements(W.name("p"));
        return paragraphs.isEmpty() ? null : paragraphs.get(paragraphs.size() - 1).attributeValue(W14.name("paraId"));
    }

    /**
     * Reads {@code word/comments.xml} (and the replies and "done" flags of {@code word/commentsExtended.xml}).
     *
     * @return the comments by their id in the file
     */
    static Map<String, Entry> read(XElement comments, XElement extended, Consumer<String> warn) {
        Map<String, Entry> result = new LinkedHashMap<>();
        if (comments == null) {
            return result;
        }

        Map<String, XElement> links = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (extended != null) {
            for (XElement element : extended.elements(W15.name("commentEx"))) {
                String paraId = element.attributeValue(W15.name("paraId"));
                if (paraId != null) {
                    links.putIfAbsent(paraId, element);
                }
            }
        }

        List<Raw> raw = new ArrayList<>();
        for (XElement element : comments.elements(W.name("comment"))) {
            String key = element.attributeValue(W.name("id"));
            Integer id = key != null ? NetFormat.tryParseInt(key) : null;
            if (id == null || id < 0) {
                continue;
            }

            String lastPara = lastParaId(element);
            XElement link = lastPara != null ? links.get(lastPara) : null;
            String doneValue = link != null ? link.attributeValue(W15.name("done")) : null;
            boolean done = "1".equals(doneValue) || "true".equals(doneValue);
            raw.add(new Raw(key, id, element, link != null ? link.attributeValue(W15.name("paraIdParent")) : null, done));
        }

        // A parent is addressed by the paraId of its last paragraph; a reply points at it.
        Map<String, String> parents = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Raw item : raw) {
            String paraId = item.parentParaId() == null ? lastParaId(item.element()) : null;
            if (paraId != null) {
                parents.putIfAbsent(paraId, item.key());
            }
        }

        Map<String, List<Comment>> repliesByParent = new HashMap<>();
        Set<String> replyKeys = new HashSet<>();
        for (Raw item : raw) {
            if (item.parentParaId() == null) {
                continue;
            }
            String parentKey = parents.get(item.parentParaId());
            if (parentKey == null || parentKey.equals(item.key())) {
                continue;
            }

            Comment reply = build(item, null, warn);
            repliesByParent.computeIfAbsent(parentKey, k -> new ArrayList<>()).add(reply);
            result.put(item.key(), new Entry(reply, true));
            replyKeys.add(item.key());
        }

        for (Raw item : raw) {
            if (!replyKeys.contains(item.key())) {
                result.put(item.key(), new Entry(build(item, repliesByParent.get(item.key()), warn), false));
            }
        }
        return result;
    }

    private static Comment build(Raw item, List<Comment> replies, Consumer<String> warn) {
        XElement element = item.element();
        String author = element.attributeValue(W.name("author"));
        List<String> paragraphs = new ArrayList<>();
        for (XElement paragraph : element.elements(W.name("p"))) {
            paragraphs.add(readText(paragraph));
        }
        if (paragraphs.isEmpty()) {
            paragraphs.add("");
        }

        boolean rich = false;
        boolean formatted = false;
        for (XElement descendant : element.descendants()) {
            XName name = descendant.name();
            rich |= name.equals(W.name("drawing")) || name.equals(W.name("tbl")) || name.equals(W.name("pict"));
            formatted |= name.equals(W.name("b")) || name.equals(W.name("i")) || name.equals(W.name("u"));
        }
        if (rich) {
            warn.accept("DOCX: a picture or table in the comment by '" + author + "' is not mapped.");
        } else if (formatted) {
            warn.accept("DOCX: the character formatting in the comment by '" + author + "' is not mapped.");
        }

        String initials = element.attributeValue(W.name("initials"));
        OffsetDateTime date = DocxDates.tryParse(element.attributeValue(W.name("date")));
        Comment comment = new Comment(item.id(), NetChar.isNullOrWhiteSpace(author) ? "Unknown" : author, paragraphs)
                .withInitials(initials != null && !initials.isEmpty() ? initials : null)
                .withDate(date)
                .withResolved(item.done());
        return replies != null && !replies.isEmpty() ? comment.withReplies(replies) : comment;
    }

    private static String readText(XElement paragraph) {
        StringBuilder text = new StringBuilder();
        for (XElement item : paragraph.descendants()) {
            if (item.name().equals(W.name("t"))) {
                text.append(item.value());
            } else if (item.name().equals(W.name("tab"))) {
                text.append('\t');
            } else if (item.name().equals(W.name("br")) || item.name().equals(W.name("cr"))) {
                text.append('\n');
            }
        }
        return text.toString();
    }
}
