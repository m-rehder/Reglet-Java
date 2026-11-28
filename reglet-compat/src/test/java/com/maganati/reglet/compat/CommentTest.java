package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Comment;
import com.maganati.reglet.CommentEnd;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.Inline;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.pdf.PdfAConformance;
import com.maganati.reglet.pdf.PdfAnnotation;
import com.maganati.reglet.pdf.PdfAnnotationKind;
import com.maganati.reglet.pdf.PdfCommentMode;
import com.maganati.reglet.pdf.PdfDocumentReader;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Port of CommentChecks: comments with replies in the model, DOCX, ODT and as PDF notes. */
class CommentTest {
    private static final OffsetDateTime STAMP = OffsetDateTime.of(2026, 11, 18, 9, 30, 0, 0, ZoneOffset.UTC);

    static PortableDocument sample() {
        Comment thread = new Comment(0, "Ann", List.of("First & <more>", "Second\tline")).withInitials("A").withDate(STAMP).withResolved(true)
                .withReplies(List.of(new Comment(1, "Bob", "Agreed").withDate(STAMP.plusHours(1))));
        return new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(
                new Paragraph(List.of(new TextRun("a "), thread, new TextRun("marked"), new CommentEnd(0), new TextRun(" b"))),
                new Paragraph(List.of(new Comment(2, "Cy", "Spans").withDate(STAMP), new TextRun("one"))),
                new Paragraph(List.of(new TextRun("two"), new CommentEnd(2))),
                new Paragraph(List.of(new TextRun("c"), new Comment(3, "Di", "Point"), new TextRun("d"))))));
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

    private static int count(String text, String needle) {
        return text.split(Pattern.quote(needle), -1).length - 1;
    }

    private static List<Inline> inlines(PortableDocument document) {
        return document.sections().get(0).blocks().stream().filter(Paragraph.class::isInstance).flatMap(block -> ((Paragraph) block).inlines().stream()).toList();
    }

    private static <T> List<T> of(List<Inline> inlines, Class<T> type) {
        return inlines.stream().filter(type::isInstance).map(type::cast).toList();
    }

    private static List<String> texts(List<Inline> inlines) {
        return of(inlines, TextRun.class).stream().map(TextRun::text).toList();
    }

    private static String anchors(List<Inline> inlines) {
        return inlines.stream().filter(inline -> inline instanceof Comment || inline instanceof CommentEnd)
                .map(inline -> inline instanceof Comment comment ? "S" + comment.id() : "E" + ((CommentEnd) inline).id()).collect(Collectors.joining(","));
    }

    private static PortableDocument withoutComments(PortableDocument document) {
        List<Block> blocks = document.sections().get(0).blocks().stream().filter(Paragraph.class::isInstance)
                .map(block -> (Block) new Paragraph(((Paragraph) block).inlines().stream().filter(inline -> !(inline instanceof Comment || inline instanceof CommentEnd)).toList())).toList();
        return document.withSections(List.of(new Section(blocks)));
    }

    private static PortableDocument inFooter() {
        return new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.of(new TextRun("t"), new CommentEnd(7))))
                .withFooter(new HeaderFooter(List.<Block>of(new Paragraph(List.of(new Comment(0, "Ann", "x"), new TextRun("f")))))));
    }

    @Test
    void validatesAndKeepsValues() {
        List<Supplier<Object>> invalid = List.of(() -> new Comment(-1, "Ann", "text"), () -> new Comment(0, "", "text"), () -> new Comment(0, "Ann", (String) null),
                () -> new Comment(0, "Ann", List.of()), () -> new Comment(0, "Ann", Arrays.asList("a", null)), () -> new CommentEnd(-1));
        for (Supplier<Object> create : invalid) {
            assertThrows(RuntimeException.class, create::get); // ArgumentException (or its ArgumentNullException) in C#
        }
        Comment nested = new Comment(2, "Bob", "r").withReplies(List.of(new Comment(3, "Cy", "rr")));
        assertThrows(IllegalArgumentException.class, () -> new Comment(1, "Ann", "t").withReplies(List.of(nested)));
        assertThrows(IllegalArgumentException.class, () -> new Comment(1, "Ann", "t").withReplies(List.of(new Comment(1, "Bob", "r"))));
        assertThrows(IllegalArgumentException.class, () -> new Comment(1, "Ann", "t").withReplies(List.of(new Comment(2, "Bob", "r"), new Comment(2, "Cy", "r"))));
        Comment reply = new Comment(2, "Bob", "Agreed");
        Comment comment = new Comment(1, "Ann", List.of("First", "Second")).withInitials("A").withDate(STAMP).withResolved(true).withReplies(List.of(reply));
        assertTrue(comment.id() == 1 && comment.author().equals("Ann") && comment.initials().equals("A") && comment.date().equals(STAMP));
        assertTrue(comment.paragraphs().equals(List.of("First", "Second")) && comment.resolved());
        assertTrue(comment.replies().equals(List.of(reply)) && reply.replies().isEmpty() && !reply.resolved());
        assertEquals(1, new CommentEnd(1).id());
        assertEquals(3, new Paragraph(List.of(comment, new TextRun("x"), new CommentEnd(1))).inlines().size());
    }

    @Test
    void writesDocx() throws IOException {
        Written written = write(sample(), DocumentFormat.DOCX);
        assertFalse(written.result().hasWarnings(), written.result().warnings().toString());
        byte[] bytes = written.bytes();
        String comments = Packages.readText(bytes, "word/comments.xml");
        Xml.parse(comments);
        assertEquals(4, count(comments, "<w:comment "));
        assertTrue(comments.contains("w:author=\"Ann\"") && comments.contains("w:initials=\"A\"") && comments.contains("w:date=\"2026-11-18T09:30:00Z\""));
        assertTrue(comments.contains("First &amp; &lt;more&gt;") && comments.contains("<w:tab") && count(comments, "<w:annotationRef") == 4);
        String extended = Packages.readText(bytes, "word/commentsExtended.xml");
        Xml.parse(extended);
        assertTrue(count(extended, "<w15:commentEx ") == 4 && extended.contains("paraIdParent") && extended.contains("w15:done=\"1\""));
        String body = Packages.readText(bytes, "word/document.xml");
        assertTrue(count(body, "<w:commentRangeStart") == 4 && count(body, "<w:commentRangeEnd") == 4 && count(body, "<w:commentReference") == 4);
        assertTrue(Packages.readText(bytes, "[Content_Types].xml").contains("comments+xml") && Packages.readText(bytes, "word/_rels/document.xml.rels").contains("relationships/comments\""));
        byte[] plain = write(new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.of(new Comment(0, "Ann", "x"), new TextRun("y"))))), DocumentFormat.DOCX).bytes();
        assertTrue(Packages.hasPart(plain, "word/comments.xml") && !Packages.hasPart(plain, "word/commentsExtended.xml"), "no extended part for plain comments");
        assertFalse(Packages.hasPart(write(PortableDocument.create().paragraph("t").build(), DocumentFormat.DOCX).bytes(), "word/comments.xml"));
    }

    @Test
    void writesCommentInHyperlink() throws IOException {
        Hyperlink link = new Hyperlink("https://example.com", List.of(new Comment(0, "Ann", "x"), new TextRun("link"), new CommentEnd(0)));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.<Inline>of(link))));
        Written docx = write(document, DocumentFormat.DOCX);
        assertTrue(!docx.result().hasWarnings() && count(Packages.readText(docx.bytes(), "word/comments.xml"), "<w:comment ") == 1);
        List<Inline> read = inlines(read(docx.bytes(), DocumentFormat.DOCX).document());
        long found = of(read, Comment.class).size() + of(read, Hyperlink.class).stream().flatMap(h -> h.inlines().stream()).filter(Comment.class::isInstance).count();
        assertEquals(1, found, "the comment in a hyperlink is read back");
        Written odt = write(document, DocumentFormat.ODT);
        assertTrue(!odt.result().hasWarnings() && count(Packages.readText(odt.bytes(), "content.xml"), "<office:annotation ") == 1);
    }

    private static void requireSame(Comment found, Comment expected, String label) {
        assertTrue(found.id() == expected.id() && found.author().equals(expected.author()) && java.util.Objects.equals(found.initials(), expected.initials())
                && java.util.Objects.equals(found.date(), expected.date()) && found.resolved() == expected.resolved() && found.paragraphs().equals(expected.paragraphs())
                && found.replies().size() == expected.replies().size(), label);
        for (int index = 0; index < expected.replies().size(); index++) {
            requireSame(found.replies().get(index), expected.replies().get(index), label + " reply");
        }
    }

    @Test
    void readsDocx() throws IOException {
        List<Inline> expected = inlines(sample());
        ReadResult read = read(write(sample(), DocumentFormat.DOCX).bytes(), DocumentFormat.DOCX);
        assertTrue(read.warnings().isEmpty(), read.warnings().toString());
        List<Inline> found = inlines(read.document());
        List<Comment> starts = of(found, Comment.class);
        List<Comment> originals = of(expected, Comment.class);
        assertEquals(3, starts.size(), "the reply has no anchor");
        for (int index = 0; index < originals.size(); index++) {
            requireSame(starts.get(index), originals.get(index), "DOCX");
        }
        assertEquals(List.of(0, 2), of(found, CommentEnd.class).stream().map(CommentEnd::id).toList());
        assertEquals("S0,E0,S2,E2,S3", anchors(found));
        assertEquals(texts(expected), texts(found));
    }

    @Test
    void keepsDocxCommentsWhenChanged() throws IOException {
        PortableDocument first = read(write(sample(), DocumentFormat.DOCX).bytes(), DocumentFormat.DOCX).document();
        Written again = write(first, DocumentFormat.DOCX);
        ReadResult reread = read(again.bytes(), DocumentFormat.DOCX);
        assertTrue(!again.result().hasWarnings() && reread.warnings().isEmpty());
        assertEquals(3, of(inlines(reread.document()), Comment.class).size());
        byte[] stripped = write(withoutComments(first), DocumentFormat.DOCX).bytes();
        assertFalse(Packages.hasPart(stripped, "word/comments.xml"));
        assertFalse(Packages.readText(stripped, "word/document.xml").contains("commentRange"), "no stale anchors");
        String messages = write(inFooter(), DocumentFormat.DOCX).result().warnings().toString();
        assertTrue(messages.contains("comment in a header, footer or note") && messages.contains("end of the comment 7 has no start"), messages);
    }

    @Test
    void readsAReferenceWithoutRange() throws IOException {
        byte[] bytes = write(new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.of(new TextRun("a"), new Comment(0, "Ann", "x"), new TextRun("b"))))),
                DocumentFormat.DOCX).bytes();
        String body = Packages.readText(bytes, "word/document.xml").replaceAll("<w:commentRange(Start|End) [^>]*/>", "");
        assertTrue(!body.contains("commentRange") && body.contains("<w:commentReference"));
        ReadResult read = read(Packages.replacePart(bytes, "word/document.xml", body), DocumentFormat.DOCX);
        List<Inline> inlines = inlines(read.document());
        assertTrue(read.warnings().isEmpty() && of(inlines, Comment.class).size() == 1 && of(inlines, CommentEnd.class).isEmpty(), "a bare reference is a point comment");
        assertEquals(List.of("a", "b"), texts(inlines));
    }

    @Test
    void writesAndReadsOdt() throws IOException {
        Written written = write(sample(), DocumentFormat.ODT);
        assertFalse(written.result().hasWarnings(), written.result().warnings().toString());
        String content = Packages.readText(written.bytes(), "content.xml");
        Xml.parse(content);
        assertTrue(count(content, "<office:annotation ") == 4 && count(content, "<office:annotation-end ") == 3);
        assertTrue(content.contains(">Ann</dc:creator>") && content.contains(">2026-11-18T09:30:00</dc:date>") && content.contains(">A</meta:creator-initials>"));
        assertTrue(content.contains("&amp;<text:s />&lt;more&gt;") && content.contains("Second<text:tab />line"));
        assertTrue(content.contains("loext:parent-name=\"__Annotation__pd0\"") && content.contains("loext:resolved=\"true\""));
        assertTrue(content.indexOf("Agreed") < content.indexOf(">Ann</dc:creator>"), "the reply comes first, as LibreOffice writes it");
        List<Inline> expected = inlines(sample());
        ReadResult read = read(written.bytes(), DocumentFormat.ODT);
        assertTrue(read.warnings().isEmpty(), read.warnings().toString());
        List<Inline> found = inlines(read.document());
        List<Comment> starts = of(found, Comment.class);
        List<Comment> originals = of(expected, Comment.class);
        assertEquals(3, starts.size());
        for (int index = 0; index < originals.size(); index++) { // ODT ids are positions, so only the values are compared
            Comment a = starts.get(index);
            Comment b = originals.get(index);
            assertTrue(a.author().equals(b.author()) && java.util.Objects.equals(a.initials(), b.initials()) && java.util.Objects.equals(a.date(), b.date())
                    && a.resolved() == b.resolved() && a.paragraphs().equals(b.paragraphs()) && a.replies().size() == b.replies().size(), b.author());
        }
        assertTrue(starts.get(0).replies().get(0).author().equals("Bob") && starts.get(0).replies().get(0).date().equals(STAMP.plusHours(1)));
        String[] kinds = anchors(found).split(",");
        assertTrue(kinds.length == 5 && kinds[0].startsWith("S") && kinds[1].equals("E" + kinds[0].substring(1)) && kinds[2].startsWith("S")
                && kinds[3].equals("E" + kinds[2].substring(1)) && kinds[4].startsWith("S"), anchors(found));
        assertEquals(texts(expected), texts(found));
    }

    @Test
    void keepsOdtCommentsWhenChanged() throws IOException {
        PortableDocument first = read(write(sample(), DocumentFormat.ODT).bytes(), DocumentFormat.ODT).document();
        Written again = write(first, DocumentFormat.ODT);
        ReadResult reread = read(again.bytes(), DocumentFormat.ODT);
        assertTrue(!again.result().hasWarnings() && reread.warnings().isEmpty(), again.result().warnings().toString());
        assertTrue(of(inlines(reread.document()), Comment.class).size() == 3 && of(inlines(reread.document()), CommentEnd.class).size() == 2);
        assertFalse(Packages.readText(write(withoutComments(first), DocumentFormat.ODT).bytes(), "content.xml").contains("office:annotation"));
        assertTrue(write(inFooter(), DocumentFormat.ODT).result().warnings().toString().contains("comment in a header, footer or note"));
    }

    @Test
    void readsLibreOfficeOrder() throws IOException {
        byte[] odt = write(PortableDocument.create().paragraph("x").build(), DocumentFormat.ODT).bytes();
        String content = Packages.readText(odt, "content.xml");
        String loext = "xmlns:loext=\"urn:org:documentfoundation:names:experimental:office:xmlns:loext:1.0\"";
        String dc = "xmlns:dc=\"http://purl.org/dc/elements/1.1/\"";
        String annotations = "<office:annotation office:name=\"R\" loext:parent-name=\"P\" loext:resolved=\"false\" " + loext + "><dc:creator " + dc + ">Bob</dc:creator><dc:date " + dc
                + ">0000-00-00T00:00:00</dc:date><text:p>reply</text:p></office:annotation>"
                + "<office:annotation office:name=\"P\" loext:resolved=\"true\" " + loext + "><dc:creator " + dc + ">Ann</dc:creator><dc:date " + dc
                + ">2026-11-18T09:30:00</dc:date><text:p>parent</text:p></office:annotation><office:annotation-end office:name=\"P\"/><office:annotation-end office:name=\"R\"/>";
        int at = content.indexOf('>', content.indexOf("<text:p")) + 1;
        ReadResult read = read(Packages.replacePart(odt, "content.xml", content.substring(0, at) + annotations + content.substring(at)), DocumentFormat.ODT);
        List<Inline> inlines = inlines(read.document());
        List<Comment> comments = of(inlines, Comment.class);
        assertEquals(1, comments.size());
        Comment comment = comments.get(0);
        assertTrue(comment.author().equals("Ann") && comment.resolved() && comment.replies().size() == 1 && comment.replies().get(0).author().equals("Bob"));
        assertNull(comment.replies().get(0).date(), "an unknown date stays null");
        assertTrue(of(inlines, CommentEnd.class).isEmpty(), "an end right after its start leaves a point comment");
    }

    private static Written pdf(PortableDocument document, PdfCommentMode mode, PdfAConformance pdfA) throws IOException {
        PdfWriteOptions options = PdfWriteOptions.DEFAULT.withComments(mode).withPdfA(pdfA);
        if (pdfA != PdfAConformance.NONE) {
            options = options.withFonts(Map.of("", SyntheticFont.pdfA()));
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().write(document, buffer, options);
        return new Written(buffer.toByteArray(), result);
    }

    private static List<PdfAnnotation> notes(byte[] pdf) throws IOException {
        return new PdfDocumentReader().readAnnotations(new ByteArrayInputStream(pdf));
    }

    @Test
    void writesPdfNotes() throws IOException {
        Written none = pdf(sample(), PdfCommentMode.NONE, PdfAConformance.NONE);
        assertTrue(!none.result().hasWarnings() && notes(none.bytes()).isEmpty(), "no comments by default");
        Written written = pdf(sample(), PdfCommentMode.ANNOTATIONS, PdfAConformance.NONE);
        assertFalse(written.result().hasWarnings(), written.result().warnings().toString());
        List<PdfAnnotation> notes = notes(written.bytes());
        assertTrue(notes.size() == 3 && notes.stream().allMatch(note -> note.kind() == PdfAnnotationKind.TEXT && note.page() == 1));
        assertEquals(List.of("Ann", "Cy", "Di"), notes.stream().map(PdfAnnotation::author).toList());
        assertEquals("First & <more>\nSecond\tline\nBob: Agreed", notes.get(0).content());
        assertTrue(notes.stream().allMatch(note -> note.y() > 0 && note.y() < 842));
        assertTrue(notes.get(1).y() < notes.get(0).y() && notes.get(2).y() < notes.get(1).y(), "the notes follow the text down the page");
        PortableDocument banded = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("t")))
                .withFooter(new HeaderFooter(List.<Block>of(new Paragraph(List.of(new Comment(0, "Ann", "x"), new TextRun("f")))))));
        Written reported = pdf(banded, PdfCommentMode.ANNOTATIONS, PdfAConformance.NONE);
        assertTrue(reported.result().warnings().stream().anyMatch(warning -> warning.message().contains("comment in a header, footer or note")) && notes(reported.bytes()).isEmpty());
    }

    @Test
    void pdfNotesFollowPagesAndPdfA() throws IOException {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(new Paragraph(new TextRun("first page")), new PageBreak(),
                new Paragraph(List.of(new Comment(0, "Ann", "second page"), new TextRun("text"))))));
        List<PdfAnnotation> notes = notes(pdf(document, PdfCommentMode.ANNOTATIONS, PdfAConformance.NONE).bytes());
        assertTrue(notes.size() == 1 && notes.get(0).page() == 2);
        // The test font has only the glyphs of "Hello".
        PortableDocument small = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.of(new Comment(0, "Ann", "note"), new TextRun("Hello")))));
        Written pdfA = pdf(small, PdfCommentMode.ANNOTATIONS, PdfAConformance.PDF_A2B);
        assertTrue(notes(pdfA.bytes()).size() == 1 && new String(pdfA.bytes(), StandardCharsets.ISO_8859_1).contains("/AP "), pdfA.result().warnings().toString());
    }
}
