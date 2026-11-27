package com.maganati.reglet.docx;

import com.maganati.reglet.TrackedChange;
import com.maganati.reglet.TrackedChangeEnd;
import com.maganati.reglet.TrackedChangeKind;
import com.maganati.reglet.internal.MarkScan;
import com.maganati.reglet.internal.XmlText;
import com.maganati.reglet.internal.xml.XmlWriter;

/**
 * Tracked changes in DOCX (ADR-0027): {@code w:ins} and {@code w:del} around the runs. Word has no element across
 * paragraphs or across a hyperlink, so the writer closes the open changes at such a border and opens them again (with
 * a fresh {@code w:id}) on the other side.
 */
final class DocxRevisions {
    private static final String W = DocxConstants.WORDPROCESSING_ML;

    private DocxRevisions() {}

    /** Remembers which changes of the body have an end. */
    static void prepare(DocxWriteContext context, MarkScan.MarkInfo<TrackedChange> info) {
        context.revisionBody.addAll(info.body());
        context.revisionEnded = info.endedIds();
    }

    /** Writes the start of a tracked change. */
    static void writeStart(XmlWriter writer, TrackedChange change, DocxWriteContext context) {
        if (!context.revisionBody.contains(change)) {
            return;
        }

        if (!context.revisionEnded.contains(change.id())) {
            context.handler.report("DOCX: the tracked change " + change.id() + " has no end; it is omitted.");
            return;
        }

        context.openChanges.add(change);
        if (context.revisionElementsOpen) {
            writeOpen(writer, change, context);
        }
    }

    /** Writes the end of a tracked change. */
    static void writeEnd(XmlWriter writer, TrackedChangeEnd end, DocxWriteContext context) {
        int index = -1;
        for (int i = 0; i < context.openChanges.size(); i++) {
            if (context.openChanges.get(i).id() == end.id()) {
                index = i;
                break;
            }
        }
        if (index < 0) {
            context.handler.report("DOCX: the end of the tracked change " + end.id() + " has no start; it is omitted.");
            return;
        }

        if (!context.revisionElementsOpen) {
            context.openChanges.remove(index);
            return;
        }

        // The elements above the one that ends are closed and opened again around the rest.
        for (int count = context.openChanges.size() - index; count > 0; count--) {
            writer.writeEndElement();
        }

        context.openChanges.remove(index);
        for (int i = index; i < context.openChanges.size(); i++) {
            writeOpen(writer, context.openChanges.get(i), context);
        }
    }

    /** Closes the open elements at a border (paragraph end, hyperlink); the changes stay open. */
    static void suspend(XmlWriter writer, DocxWriteContext context) {
        if (!context.revisionElementsOpen) {
            return;
        }

        for (int i = 0; i < context.openChanges.size(); i++) {
            writer.writeEndElement();
        }
        context.revisionElementsOpen = false;
    }

    /** Opens the elements of the changes that are still open, after a border. */
    static void resume(XmlWriter writer, DocxWriteContext context) {
        if (context.revisionElementsOpen) {
            return;
        }

        for (TrackedChange change : context.openChanges) {
            writeOpen(writer, change, context);
        }
        context.revisionElementsOpen = true;
    }

    /** Whether the text being written is deleted (it uses {@code w:delText}). */
    static boolean inDeletion(DocxWriteContext context) {
        for (TrackedChange change : context.openChanges) {
            if (change.kind() == TrackedChangeKind.DELETION) {
                return true;
            }
        }
        return false;
    }

    private static void writeOpen(XmlWriter writer, TrackedChange change, DocxWriteContext context) {
        writer.writeStartElement("w", change.kind() == TrackedChangeKind.INSERTION ? "ins" : "del", W);
        writer.writeAttributeString("w", "id", W, Integer.toString(context.nextRevisionId()));
        writer.writeAttributeString("w", "author", W, XmlText.clean(change.author(), context.xmlBehavior));
        if (change.date() != null) {
            writer.writeAttributeString("w", "date", W, DocxDates.utc(change.date()));
        }
    }
}
