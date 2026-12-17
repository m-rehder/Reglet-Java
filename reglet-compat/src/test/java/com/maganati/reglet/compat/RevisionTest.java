package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Comment;
import com.maganati.reglet.CommentEnd;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentRevisions;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.ReadWarning;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.TrackedChange;
import com.maganati.reglet.TrackedChangeEnd;
import com.maganati.reglet.TrackedChangeKind;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.pdf.PdfDocumentReader;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfRevisionMode;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Port of RevisionChecks: tracked changes (ADR-0027), accept and reject, DOCX, ODT and PDF. */
class RevisionTest {
    static final OffsetDateTime STAMP = OffsetDateTime.of(2026, 11, 18, 9, 30, 0, 0, ZoneOffset.UTC);

    static TrackedChange change(int id, TrackedChangeKind kind, String author) {
        return new TrackedChange(id, kind, author);
    }

    static PortableDocument sample() {
        return new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(
                // an insertion and a deletion in one paragraph
                new Paragraph(List.of(new TextRun("a "), change(0, TrackedChangeKind.INSERTION, "Ann").withDate(STAMP), new TextRun("new"), new TrackedChangeEnd(0),
                        new TextRun(" b "), change(1, TrackedChangeKind.DELETION, "Bob").withDate(STAMP), new TextRun("old"), new TrackedChangeEnd(1), new TextRun(" c"))),
                // a deletion across two paragraphs
                new Paragraph(List.of(new TextRun("x "), change(2, TrackedChangeKind.DELETION, "Ann").withDate(STAMP), new TextRun("gone"))),
                new Paragraph(List.of(new TextRun("too"), new TrackedChangeEnd(2), new TextRun(" y"))))));
    }

    private static List<Paragraph> paragraphs(PortableDocument document) {
        return document.sections().get(0).blocks().stream().filter(Paragraph.class::isInstance).map(Paragraph.class::cast).toList();
    }

    private static List<Inline> inlines(PortableDocument document) {
        return paragraphs(document).stream().flatMap(paragraph -> paragraph.inlines().stream()).toList();
    }

    private static String text(PortableDocument document) {
        return paragraphs(document).stream().map(paragraph -> paragraph.inlines().stream().filter(TextRun.class::isInstance).map(run -> ((TextRun) run).text())
                .collect(Collectors.joining())).collect(Collectors.joining("|"));
    }

    private static boolean hasMarkers(PortableDocument document) {
        return inlines(document).stream().anyMatch(inline -> inline instanceof TrackedChange || inline instanceof TrackedChangeEnd);
    }

    private static List<TrackedChange> changes(PortableDocument document) {
        return inlines(document).stream().filter(TrackedChange.class::isInstance).map(TrackedChange.class::cast).toList();
    }

    private static String marker(Inline inline) {
        if (inline instanceof TextRun run) {
            return run.text();
        }
        if (inline instanceof TrackedChange change) {
            return "<" + (change.kind() == TrackedChangeKind.INSERTION ? "ins" : "del") + ":" + change.author() + ">";
        }
        if (inline instanceof TrackedChangeEnd) {
            return "</>";
        }
        return "?";
    }

    /** The text of every paragraph with the changes as <ins:Ann>…</> or <del:Ann>…</>. */
    static String shape(PortableDocument document) {
        return paragraphs(document).stream().map(paragraph -> paragraph.inlines().stream().map(inline -> inline instanceof Hyperlink link
                ? "{" + link.inlines().stream().map(RevisionTest::marker).collect(Collectors.joining()) + "}" : marker(inline)).collect(Collectors.joining()))
                .collect(Collectors.joining("|"));
    }

    private record Written(byte[] bytes, WriteResult result) {}

    private static Written write(PortableDocument document, DocumentFormat format) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(document, buffer, format);
        return new Written(buffer.toByteArray(), result);
    }

    private static ReadResult read(byte[] bytes, DocumentFormat format) throws IOException {
        return DocumentReader.read(new ByteArrayInputStream(bytes), format);
    }

    private static String writeMessages(WriteResult result) {
        return result.warnings().stream().map(WriteWarning::message).collect(Collectors.joining("|"));
    }

    private static String readMessages(ReadResult result) {
        return result.warnings().stream().map(ReadWarning::message).collect(Collectors.joining("|"));
    }

    @Test
    void rejectsInvalidChanges() {
        assertThrows(IllegalArgumentException.class, () -> new TrackedChange(-1, TrackedChangeKind.INSERTION, "Ann"));
        assertThrows(IllegalArgumentException.class, () -> new TrackedChange(0, TrackedChangeKind.INSERTION, ""));
        assertThrows(NullPointerException.class, () -> new TrackedChange(0, null, "Ann")); // C#: an undefined enum value
        assertThrows(IllegalArgumentException.class, () -> new TrackedChangeEnd(-1));
        TrackedChange change = new TrackedChange(3, TrackedChangeKind.DELETION, "Ann").withDate(STAMP);
        assertTrue(change.id() == 3 && change.kind() == TrackedChangeKind.DELETION && change.author().equals("Ann") && change.date().equals(STAMP));
    }

    @Test
    void acceptsAndRejects() {
        PortableDocument accepted = DocumentRevisions.acceptAll(sample());
        assertEquals("a new b  c|x | y", text(accepted));
        assertFalse(hasMarkers(accepted));
        PortableDocument rejected = DocumentRevisions.rejectAll(sample());
        assertEquals("a  b old c|x gone|too y", text(rejected));
        assertFalse(hasMarkers(rejected));
        PortableDocument one = DocumentRevisions.accept(sample(), 1);
        assertEquals("a new b  c|x gone|too y", text(one));
        assertEquals(List.of(0, 2), changes(one).stream().map(TrackedChange::id).toList(), "accept(1) leaves the other changes");
        assertTrue(text(DocumentRevisions.reject(sample(), 0)).startsWith("a  b old c"));
    }

    @Test
    void worksAcrossParagraphs() {
        assertTrue(text(DocumentRevisions.reject(sample(), 2)).endsWith("|x gone|too y"));
        // A comment and a nested change inside accepted-deleted text vanish with it, with their ends.
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(
                new Paragraph(List.of(change(0, TrackedChangeKind.DELETION, "Ann"), new TextRun("a"), new Comment(5, "Cy", "note"), new TextRun("b"),
                        change(1, TrackedChangeKind.INSERTION, "Bob"), new TextRun("c"))),
                new Paragraph(List.of(new TextRun("d"), new CommentEnd(5), new TrackedChangeEnd(1), new TrackedChangeEnd(0), new TextRun("e"))))));
        List<Inline> inlines = inlines(DocumentRevisions.acceptAll(document));
        assertTrue(inlines.size() == 1 && inlines.get(0) instanceof TextRun run && run.text().equals("e"), inlines.toString());
    }

    @Test
    void returnsTheSameDocumentWithoutChanges() {
        PortableDocument plain = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("t"))));
        assertSame(plain, DocumentRevisions.acceptAll(plain));
        PortableDocument sample = sample();
        assertSame(sample, DocumentRevisions.accept(sample, 99), "an unknown id changes nothing");
    }

    @Test
    void writesDocx() throws IOException {
        Written written = write(sample(), DocumentFormat.DOCX);
        assertFalse(written.result().hasWarnings(), writeMessages(written.result()));
        String body = Packages.readText(written.bytes(), "word/document.xml");
        Xml.parse(body);
        assertTrue(Xml.count(body, "<w:ins ") == 1 && Xml.count(body, "<w:del ") == 3, "one insertion and three deletion pieces");
        assertTrue(body.contains("w:author=\"Ann\"") && body.contains("w:date=\"2026-11-18T09:30:00Z\""));
        assertEquals(3, Xml.count(body, "<w:delText"));
        assertTrue(!body.contains("<w:t>old") && !body.contains(">old</w:t>"));
        Matcher matcher = Pattern.compile("<w:(?:ins|del) w:id=\"(\\d+)\"").matcher(body);
        List<String> ids = new ArrayList<>();
        while (matcher.find()) {
            ids.add(matcher.group(1));
        }
        assertTrue(ids.size() == 4 && ids.stream().distinct().count() == 4, ids.toString());
    }

    @Test
    void readsDocx() throws IOException {
        ReadResult read = read(write(sample(), DocumentFormat.DOCX).bytes(), DocumentFormat.DOCX);
        assertTrue(read.warnings().isEmpty(), readMessages(read));
        assertEquals("a <ins:Ann>new</> b <del:Bob>old</> c|x <del:Ann>gone</>|<del:Ann>too</> y", shape(read.document()));
        List<TrackedChange> starts = changes(read.document());
        assertTrue(starts.stream().map(TrackedChange::id).distinct().count() == 4 && starts.stream().allMatch(change -> STAMP.isEqual(change.date())));
        Written second = write(read.document(), DocumentFormat.DOCX);
        assertTrue(!second.result().hasWarnings() && shape(read(second.bytes(), DocumentFormat.DOCX).document()).equals(shape(read.document())));
        assertEquals("a new b  c|x | y", text(DocumentRevisions.acceptAll(read.document())));
        String accepted = Packages.readText(write(DocumentRevisions.acceptAll(read.document()), DocumentFormat.DOCX).bytes(), "word/document.xml");
        assertTrue(!accepted.contains("<w:ins") && !accepted.contains("<w:del"));
    }

    /** A change in a note has an id of its own: with the body's, its end closed the change around the note (RTF lost the mark). */
    @Test
    void countsOnInNotes() {
        byte[] bytes = Packages.write(new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.of(change(0, TrackedChangeKind.DELETION, "Ann"), new TextRun("a"),
                new Footnote(new Paragraph(new TextRun("note"))), new TextRun("after"), new TrackedChangeEnd(0))))), DocumentFormat.DOCX);
        String notes = Packages.readText(bytes, "word/footnotes.xml");
        int text = notes.indexOf(">note<");
        int start = notes.lastIndexOf("<w:r>", text);
        int end = notes.indexOf("</w:r>", text) + "</w:r>".length();
        String changed = notes.substring(0, start) + "<w:ins w:author=\"Bob\">" + notes.substring(start, end) + "</w:ins>" + notes.substring(end);
        PortableDocument read = Packages.read(Packages.replacePart(bytes, "word/footnotes.xml", changed), DocumentFormat.DOCX);
        List<Inline> inlines = ((Paragraph) read.sections().get(0).blocks().get(0)).inlines();
        Footnote note = (Footnote) inlines.stream().filter(Footnote.class::isInstance).findFirst().orElseThrow();
        TrackedChange inNote = (TrackedChange) ((Paragraph) note.blocks().get(0)).inlines().stream().filter(TrackedChange.class::isInstance).findFirst().orElseThrow();
        assertTrue(inlines.stream().noneMatch(inline -> inline instanceof TrackedChange change && change.id() == inNote.id()));
        assertTrue(Pattern.compile("\\\\deleted[^ ]* after\\}").matcher(Imports.writeRtf(read)).find(), "the text after the note is still deleted");
    }

    @Test
    void docxAcrossHyperlinkAndOverlap() throws IOException {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.of(change(0, TrackedChangeKind.INSERTION, "Ann"),
                new TextRun("a"), new Hyperlink("https://example.com", List.of(new TextRun("link"), change(1, TrackedChangeKind.DELETION, "Bob"), new TextRun("gone"))),
                new TrackedChangeEnd(0), new TextRun("b"), new TrackedChangeEnd(1)))));
        Written written = write(document, DocumentFormat.DOCX);
        Xml.parse(Packages.readText(written.bytes(), "word/document.xml"));
        assertFalse(written.result().hasWarnings(), writeMessages(written.result()));
        String shape = shape(read(written.bytes(), DocumentFormat.DOCX).document());
        assertTrue(Xml.count(shape, "<ins:Ann>") >= 2 && Xml.count(shape, "<del:Bob>") >= 2, "both changes are cut at the hyperlink border: " + shape);
        assertEquals("a{linkgone}b", shape.replace("<ins:Ann>", "").replace("<del:Bob>", "").replace("</>", ""));
    }

    private static PortableDocument withFooterChange(List<Block> body) {
        HeaderFooter footer = new HeaderFooter(new Paragraph(List.of(change(0, TrackedChangeKind.INSERTION, "Ann"), new TextRun("f"), new TrackedChangeEnd(0))));
        return new PortableDocument(new DocumentMetadata(), new Section(body).withFooter(footer));
    }

    @Test
    void reportsWhatItCannotWrite() throws IOException {
        PortableDocument document = withFooterChange(List.of(new Paragraph(List.of(new TextRun("t"), new TrackedChangeEnd(7), change(1, TrackedChangeKind.DELETION, "Bob"), new TextRun("x")))));
        String messages = writeMessages(write(document, DocumentFormat.DOCX).result());
        assertTrue(messages.contains("tracked change in a header, footer or note") && messages.contains("end of the tracked change 7 has no start")
                && messages.contains("tracked change 1 has no end"), messages);
    }

    @Test
    void writesOdt() throws IOException {
        Written written = write(sample(), DocumentFormat.ODT);
        assertFalse(written.result().hasWarnings(), writeMessages(written.result()));
        String content = Packages.readText(written.bytes(), "content.xml");
        Xml.parse(content);
        assertEquals(4, Xml.count(content, "<text:changed-region "));
        assertTrue(Xml.count(content, "<text:insertion>") == 1 && Xml.count(content, "<text:deletion>") == 3);
        assertTrue(Xml.count(content, "<text:change-start ") == 1 && Xml.count(content, "<text:change-end ") == 1 && Xml.count(content, "<text:change ") == 3);
        assertTrue(content.contains(">Ann</dc:creator>") && content.contains(">2026-11-18T09:30:00</dc:date>"));
        int regionsEnd = content.indexOf("</text:tracked-changes>");
        assertTrue(regionsEnd > 0 && content.indexOf("<text:p") > content.indexOf("<office:text") && content.indexOf(">new<") > regionsEnd);
        String body = content.substring(regionsEnd);
        assertTrue(!body.contains("old") && !body.contains("gone") && !body.contains("too"), "deleted text is not in the body");
        String regions = content.substring(0, regionsEnd);
        assertTrue(regions.contains("old") && regions.contains("gone") && regions.contains("too"), "deleted text is in the regions");
    }

    @Test
    void readsOdt() throws IOException {
        ReadResult read = read(write(sample(), DocumentFormat.ODT).bytes(), DocumentFormat.ODT);
        assertTrue(read.warnings().isEmpty(), readMessages(read));
        assertEquals("a <ins:Ann>new</> b <del:Bob>old</> c|x <del:Ann>gone</>|<del:Ann>too</> y", shape(read.document()));
        List<TrackedChange> starts = changes(read.document());
        assertTrue(starts.size() == 4 && starts.stream().map(TrackedChange::id).distinct().count() == 4 && starts.stream().allMatch(change -> STAMP.isEqual(change.date())),
                starts.stream().map(TrackedChange::date).toList().toString());
        Written second = write(read.document(), DocumentFormat.ODT);
        assertTrue(!second.result().hasWarnings() && shape(read(second.bytes(), DocumentFormat.ODT).document()).equals(shape(read.document())));
        String accepted = Packages.readText(write(DocumentRevisions.acceptAll(read.document()), DocumentFormat.ODT).bytes(), "content.xml");
        assertTrue(!accepted.contains("changed-region") && !accepted.contains("text:change"));
        // An insertion across two paragraphs keeps its range.
        PortableDocument across = new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(
                new Paragraph(List.of(new TextRun("a"), change(0, TrackedChangeKind.INSERTION, "Ann"), new TextRun("b"))),
                new Paragraph(List.of(new TextRun("c"), new TrackedChangeEnd(0), new TextRun("d"))))));
        byte[] bytes = write(across, DocumentFormat.ODT).bytes();
        assertEquals(1, Xml.count(Packages.readText(bytes, "content.xml"), "<text:changed-region "));
        assertEquals("a<ins:Ann>b|c</>d", shape(read(bytes, DocumentFormat.ODT).document()));
    }

    /** LibreOffice writes a deletion as a point with the text in the region, an unknown date as zeros, and format changes. */
    @Test
    void readsLibreOfficeRegions() throws IOException {
        byte[] odt = write(new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("x")))), DocumentFormat.ODT).bytes();
        String content = Packages.readText(odt, "content.xml");
        String regions = "<text:tracked-changes text:track-changes=\"true\" xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\" xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                + "<text:changed-region text:id=\"ct1\"><text:deletion><office:change-info><dc:creator>Bob</dc:creator><dc:date>0000-00-00T00:00:00</dc:date></office:change-info><text:p>one</text:p><text:p>two</text:p></text:deletion></text:changed-region>"
                + "<text:changed-region text:id=\"ct2\"><text:format-change><office:change-info><dc:creator>Cy</dc:creator><dc:date>2026-11-18T09:30:00</dc:date></office:change-info></text:format-change></text:changed-region>"
                + "</text:tracked-changes>";
        int at = content.indexOf('>', content.indexOf("<text:p")) + 1;
        String patched = content.substring(0, at) + "<text:change xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\" text:change-id=\"ct1\"/><text:change-start text:change-id=\"ct2\"/>y<text:change-end text:change-id=\"ct2\"/>"
                + content.substring(at);
        int bodyStart = patched.indexOf('>', patched.indexOf("<office:text")) + 1;
        patched = patched.substring(0, bodyStart) + regions + patched.substring(bodyStart);
        ReadResult read = read(Packages.replacePart(odt, "content.xml", patched), DocumentFormat.ODT);
        assertEquals("<del:Bob>one\ntwo</>yx", shape(read.document()));
        List<TrackedChange> changes = changes(read.document());
        assertTrue(changes.size() == 1 && changes.get(0).date() == null, "an unknown date stays null");
        String messages = readMessages(read);
        assertTrue(messages.contains("across paragraphs") && messages.contains("formatting"), messages);
    }

    @Test
    void reportsOdtLimits() throws IOException {
        PortableDocument document = withFooterChange(List.of(
                new Paragraph(List.of(new TextRun("t"), new TrackedChangeEnd(7), change(1, TrackedChangeKind.DELETION, "Bob"), new TextRun("x"))),
                new Paragraph(List.of(change(2, TrackedChangeKind.DELETION, "Ann"), new TextRun("a"), change(3, TrackedChangeKind.INSERTION, "Bob"),
                        new Hyperlink("https://example.com", List.of(new TextRun("l"))), new TrackedChangeEnd(3), new TrackedChangeEnd(2))),
                new Paragraph(List.of(new Hyperlink("https://example.com", List.of(new TextRun("l"), change(4, TrackedChangeKind.INSERTION, "Cy"), new TextRun("m"))),
                        new TrackedChangeEnd(4)))));
        String messages = writeMessages(write(document, DocumentFormat.ODT).result());
        assertTrue(messages.contains("tracked change in a header, footer or note") && messages.contains("end of the tracked change 7 has no start")
                && messages.contains("tracked change 1 has no end") && messages.contains("inside a deleted text") && messages.contains("hyperlink inside or across"), messages);
    }

    private record Pdf(String text, byte[] bytes) {}

    private static Pdf pdf(PortableDocument document, PdfRevisionMode mode) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().write(document, buffer, PdfWriteOptions.DEFAULT.withRevisions(mode));
        assertFalse(result.hasWarnings(), writeMessages(result));
        return new Pdf(String.join("\n", new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(buffer.toByteArray()))), buffer.toByteArray());
    }

    @Test
    void showsRevisionsInPdf() throws IOException {
        Pdf finalPdf = pdf(sample(), PdfRevisionMode.FINAL);
        assertTrue(finalPdf.text().contains("new") && !finalPdf.text().contains("old") && !finalPdf.text().contains("gone") && !finalPdf.text().contains("too"), finalPdf.text());
        ByteArrayOutputStream defaults = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(sample(), defaults);
        assertArrayEquals(finalPdf.bytes(), defaults.toByteArray(), "Final is the default and deterministic");
        Pdf original = pdf(sample(), PdfRevisionMode.ORIGINAL);
        assertTrue(!original.text().contains("new") && original.text().contains("old") && original.text().contains("gone") && original.text().contains("too"), original.text());
        Pdf markup = pdf(sample(), PdfRevisionMode.MARKUP);
        assertTrue(markup.text().contains("new") && markup.text().contains("old") && markup.text().contains("gone") && markup.text().contains("too"), markup.text());
        assertFalse(java.util.Arrays.equals(markup.bytes(), finalPdf.bytes()), "Markup differs from Final");
        PortableDocument plain = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("t"))));
        Pdf plainMarkup = pdf(plain, PdfRevisionMode.MARKUP);
        Pdf plainFinal = pdf(plain, PdfRevisionMode.FINAL);
        assertTrue(plainMarkup.text().equals(plainFinal.text()) && java.util.Arrays.equals(plainMarkup.bytes(), plainFinal.bytes()), "no changes, no difference");
    }
}
