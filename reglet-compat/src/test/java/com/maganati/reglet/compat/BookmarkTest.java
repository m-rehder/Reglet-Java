package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.BookmarkEnd;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Field;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageRefField;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableOfContents;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.internal.BookmarkScan;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Port of BookmarkChecks: bookmarks and ranges, REF and PAGEREF, and the PDF outline and destinations. */
class BookmarkTest {
    private record Written(byte[] bytes, WriteResult result) {
        List<String> messages() {
            return result.warnings().stream().map(warning -> warning.message()).toList();
        }

        String latin() {
            return new String(bytes, StandardCharsets.ISO_8859_1);
        }

        List<String> pages() throws IOException {
            return DocumentReader.readPdfPages(new ByteArrayInputStream(bytes));
        }
    }

    private static Written write(PortableDocument document, DocumentFormat format) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(document, buffer, format);
        return new Written(buffer.toByteArray(), result);
    }

    private static Written pdf(Block... blocks) throws IOException {
        return write(new PortableDocument(new DocumentMetadata(), new Section(List.of(blocks))), DocumentFormat.PDF);
    }

    private static Written smallPdf(double height, Block... blocks) throws IOException {
        return write(new PortableDocument(new DocumentMetadata(), new Section(List.of(blocks)).withPageSize(new PageSize(Length.fromPoints(200), Length.fromPoints(height)))
                .withMargins(new PageMargins(Length.fromPoints(10)))), DocumentFormat.PDF);
    }

    private static int count(String text, String needle) {
        return text.split(Pattern.quote(needle), -1).length - 1;
    }

    private static boolean any(List<String> messages, String text) {
        return messages.stream().anyMatch(message -> message.contains(text));
    }

    private static PortableDocument bookmarkDocument() {
        return new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(new Heading(HeadingLevel.LEVEL1, new TextRun("First")),
                new Paragraph(List.of(new TextRun("See "), new Bookmark("MyTarget"), new TextRun("here."))), new Heading(HeadingLevel.LEVEL2, new TextRun("Second")))));
    }

    private static PortableDocument rangeDocument() {
        return new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.of(new Bookmark("Range"), new TextRun("range text"), new BookmarkEnd("Range"),
                new TextRun(" after "), new Bookmark("Point"), new TextRun(" point")))));
    }

    private static List<TableRow> rows(int count) {
        return new ArrayList<>(IntStream.range(0, count).mapToObj(index -> new TableRow(new TableCell("row"))).toList());
    }

    @Test
    void writesBookmarksAndOutline() throws IOException {
        String body = Packages.readText(write(bookmarkDocument(), DocumentFormat.DOCX).bytes(), "word/document.xml");
        assertTrue(body.contains("<w:bookmarkStart") && body.contains("w:name=\"MyTarget\"") && body.contains("<w:bookmarkEnd"));
        String content = Packages.readText(write(bookmarkDocument(), DocumentFormat.ODT).bytes(), "content.xml");
        assertTrue(content.contains("<text:bookmark") && content.contains("text:name=\"MyTarget\""));
        Written pdf = write(bookmarkDocument(), DocumentFormat.PDF);
        String text = pdf.latin();
        assertTrue(text.contains("/Type /Outlines") && text.contains("/Title (First)") && text.contains("/Title (Second)") && text.contains("/Dests") && text.contains("(MyTarget)"));
        assertTrue(text.indexOf("/Title (Second)") > text.indexOf("/Title (First)"));
        assertFalse(Packages.read(pdf.bytes(), DocumentFormat.PDF).sections().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new Bookmark(" "));
    }

    @Test
    void writesAndReadsBookmarkRange() throws IOException {
        String body = Packages.readText(write(rangeDocument(), DocumentFormat.DOCX).bytes(), "word/document.xml");
        assertTrue(count(body, "<w:bookmarkStart") == 2 && count(body, "<w:bookmarkEnd") == 2);
        Matcher range = Pattern.compile("<w:bookmarkStart w:id=\"([0-9]+)\" w:name=\"Range\" />(?<inside>.*?)<w:bookmarkEnd w:id=\"\\1\" />").matcher(body);
        assertTrue(range.find() && range.group("inside").contains("range text"), body);
        assertTrue(Pattern.compile("<w:bookmarkStart w:id=\"[0-9]+\" w:name=\"Point\" /><w:bookmarkEnd w:id=\"[0-9]+\" />").matcher(body).find(), "a point closes right after its start");
        String content = Packages.readText(write(rangeDocument(), DocumentFormat.ODT).bytes(), "content.xml");
        assertTrue(content.contains("<text:bookmark-start text:name=\"Range\"") && content.contains("<text:bookmark-end text:name=\"Range\"")
                && content.contains("<text:bookmark text:name=\"Point\"") && !content.contains("bookmark-start text:name=\"Point\""));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            PortableDocument read = Packages.read(write(rangeDocument(), format).bytes(), format);
            List<Inline> inlines = ((Paragraph) read.sections().get(0).blocks().get(0)).inlines();
            assertEquals(1, inlines.stream().filter(inline -> inline instanceof Bookmark bookmark && bookmark.name().equals("Range")).count());
            assertEquals(1, inlines.stream().filter(inline -> inline instanceof BookmarkEnd end && end.name().equals("Range")).count());
            BookmarkScan.BookmarkInfo info = BookmarkScan.collect(read);
            assertTrue(info.rangeNames().contains("Range") && "range text".equals(info.texts().get("Range")), format.toString());
            assertTrue(!info.rangeNames().contains("Point") && (info.texts().get("Point") == null || info.texts().get("Point").isEmpty()));
            byte[] again = write(read, format).bytes();
            if (format == DocumentFormat.DOCX) {
                String rewritten = Packages.readText(again, "word/document.xml");
                assertTrue(count(rewritten, "<w:bookmarkStart") == 2 && count(rewritten, "w:name=\"Range\"") == 1);
            } else {
                assertTrue(Packages.readText(again, "content.xml").contains("<text:bookmark-end text:name=\"Range\""));
            }
        }
    }

    @Test
    void resolvesRefField() throws IOException {
        Section section = new Section(List.<Block>of(new Paragraph(List.of(new Bookmark("Range"), new TextRun("range text"), new BookmarkEnd("Range"))),
                new Paragraph(new Field("REF Range")), new Paragraph(new Field("REF Missing")), new Paragraph(new Field("REF \"Two Words\"")), new Paragraph(new Field("REF InBand"))))
                .withFooter(new HeaderFooter(List.<Block>of(new Paragraph(List.of(new Bookmark("InBand"), new TextRun("band"))))));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), section);
        Written docx = write(document, DocumentFormat.DOCX);
        String body = Packages.readText(docx.bytes(), "word/document.xml");
        int instruction = body.indexOf("REF Range");
        assertTrue(instruction >= 0 && body.indexOf("<w:t>range text</w:t></w:r><w:r><w:fldChar w:fldCharType=\"end\"") > instruction, "the REF result is the bookmark text");
        List<String> messages = docx.messages();
        assertTrue(any(messages, "the REF field to the bookmark 'Missing' has no target") && any(messages, "the REF field to the bookmark 'Two Words' has no target"), messages.toString());
        assertTrue(!any(messages, "'Range'") && !any(messages, "'InBand'"));
        Written odt = write(document, DocumentFormat.ODT);
        assertTrue(any(odt.messages(), "the REF field to the bookmark 'Missing' has no target") && !any(odt.messages(), "the field 'REF Range' is written as text"));
        String odtContent = Packages.readText(odt.bytes(), "content.xml");
        assertTrue(odtContent.contains("<text:bookmark-ref") && odtContent.contains("text:ref-name=\"Range\""));
        PortableDocument cached = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new Field("REF Range", "range text"))));
        assertTrue(Packages.readText(write(cached, DocumentFormat.ODT).bytes(), "content.xml").contains(">range text</text:bookmark-ref>"));
        Written pdf = write(document, DocumentFormat.PDF);
        assertTrue(PdfStreams.decompress(pdf.bytes()).contains("(range text) Tj") || pdf.pages().stream().anyMatch(page -> page.contains("range text")));
        assertTrue(any(pdf.messages(), "the REF field to the bookmark 'Missing' has no target"));
        assertEquals(1, pdf.messages().stream().filter(message -> message.contains("'Missing'")).count(), pdf.messages().toString());
        assertFalse(any(pdf.messages(), "'Range'"));
    }

    @Test
    void resolvesPageReferences() throws IOException {
        Written nested = pdf(new Paragraph(new PageRefField("Nested")), new PageBreak(),
                new Paragraph(List.<Inline>of(new Hyperlink("https://example.com", List.of(new Bookmark("Nested"), new TextRun("target"))))));
        assertTrue(nested.latin().contains("(Nested)") && PdfStreams.decompress(nested.bytes()).contains("(2) Tj") && !any(nested.messages(), "Nested"));
        List<TableRow> rows = rows(100);
        rows.add(new TableRow(new TableCell(List.<Block>of(new Paragraph(List.<Inline>of(new Hyperlink("https://example.com", List.of(new Bookmark("CellTarget"), new TextRun("target")))))))));
        Written table = pdf(new Paragraph(new PageRefField("CellTarget")), new TableBlock(rows));
        List<String> pages = table.pages();
        assertTrue(pages.size() > 1 && pages.get(pages.size() - 1).contains("target") && pages.get(0).contains(String.valueOf(pages.size())));
        assertTrue(table.latin().contains("(CellTarget)") && !any(table.messages(), "CellTarget"));
        TableBlock header = new TableBlock(List.of(new TableRow(new TableCell(List.<Block>of(new Paragraph(List.of(new Bookmark("HeaderTarget"), new TextRun("header"))))))));
        List<TableRow> headerRows = new ArrayList<>(List.of(new TableRow(new TableCell(List.<Block>of(header))).withHeader(true)));
        headerRows.addAll(rows(100));
        List<String> headerPages = pdf(new Paragraph(new PageRefField("HeaderTarget")), new TableBlock(headerRows)).pages();
        assertTrue(headerPages.size() > 1 && headerPages.get(headerPages.size() - 1).contains("header") && headerPages.get(0).contains("1"));
        Written forward = pdf(new TableBlock(List.of(new TableRow(new TableCell(List.<Block>of(new Paragraph(new PageRefField("Later"))))))), new PageBreak(),
                new Paragraph(List.of(new Bookmark("Later"), new TextRun("target"))));
        assertTrue(forward.pages().get(0).contains("2") && !any(forward.messages(), "Later"));
    }

    @Test
    void findsBookmarkOnItsActualLine() throws IOException {
        for (boolean inTable : new boolean[] {false, true}) {
            Paragraph longParagraph = new Paragraph(List.of(new TextRun("filler ".repeat(150)),
                    new Hyperlink("https://example.com", List.of(new Bookmark("LaterLine"), new TextRun("TARGETWORD")))));
            Block content = inTable ? new TableBlock(List.of(new TableRow(new TableCell(List.<Block>of(longParagraph))))) : longParagraph;
            Written written = smallPdf(100, new Paragraph(List.of(new TextRun("REF"), new PageRefField("LaterLine"))), content);
            List<String> pages = written.pages();
            int target = IntStream.range(1, pages.size()).filter(index -> pages.get(index).contains("TARGETWORD")).findFirst().orElse(0);
            assertTrue(target > 0 && pages.get(0).contains(String.valueOf(target + 1)), "table: " + inTable);
            assertFalse(any(written.messages(), "LaterLine"));
        }
    }

    @Test
    void ordersOutlineByDocumentInSplitRow() throws IOException {
        TableCell first = new TableCell(List.of(new Paragraph(new TextRun("filler ".repeat(150))), new Heading(HeadingLevel.LEVEL1, new TextRun("FirstCell"))));
        TableCell second = new TableCell(List.<Block>of(new Heading(HeadingLevel.LEVEL1, new TextRun("SecondCell"))));
        TableBlock table = new TableBlock(List.of(new TableRow(first, second)));
        for (boolean withContents : new boolean[] {false, true}) {
            String pdf = (withContents ? smallPdf(100, new TableOfContents(), table) : smallPdf(100, table)).latin();
            int a = pdf.indexOf("/Title (FirstCell)");
            assertTrue(a >= 0 && pdf.indexOf("/Title (SecondCell)") > a, "contents: " + withContents);
        }
    }

    @Test
    void bookmarkDoesNotChangeJustification() throws IOException {
        java.util.function.Function<String, TextRun> run = text -> new TextRun(text).withFontFamily("Courier New").withFontSize(Length.fromPoints(10));
        Paragraph paragraph = new Paragraph(List.of(run.apply("aaaa bbbb "), new Bookmark("Here"), run.apply("cccc dddd eeee ffff gggg hhhh")))
                .withStyle(ParagraphStyle.DEFAULT.withAlignment(TextAlignment.JUSTIFY));
        Matcher match = Pattern.compile("([0-9.]+) [0-9.]+ Td\n\\(ffff\\) Tj").matcher(PdfStreams.decompress(smallPdf(200, paragraph).bytes()));
        assertTrue(match.find() && Math.abs(Double.parseDouble(match.group(1)) - 166) < 0.01, "a zero-width bookmark is no justification gap");
    }

    @Test
    void reportsReferencesWithoutATarget() throws IOException {
        Section section = new Section(List.<Block>of(new Paragraph(List.of(new Hyperlink("#Reachable", "the target"), new TextRun(" comes later."))),
                new Paragraph(new Hyperlink("#Absent", "a link without a target")),
                new Paragraph(List.of(new PageRefField("Absent"), new TextRun(" and "), new Hyperlink("#Absent", "the same name again"))),
                new Paragraph(List.of(new Hyperlink("#BandTarget", "a link into the footer"), new TextRun(" and "), new PageRefField("BandTarget"))),
                new Paragraph(List.<Inline>of(new Hyperlink("https://example.com", List.of(new Bookmark("Reachable"), new TextRun("the target itself"))))),
                new Paragraph(List.of(new TextRun("A note "), new Footnote(new Paragraph(List.of(new Bookmark("NoteTarget"), new Hyperlink("#AbsentNote", "a link inside the note")))))),
                new Paragraph(new Hyperlink("#NoteTarget", "a link into the note"))))
                .withFooter(new HeaderFooter(List.<Block>of(new Paragraph(List.of(new Bookmark("BandTarget"), new TextRun("the footer "), new Hyperlink("#Reachable", "jumps up"))))));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), section);
        Written docx = write(document, DocumentFormat.DOCX);
        List<String> messages = docx.messages();
        assertTrue(any(messages, "DOCX: the link to the bookmark 'Absent' has no target") && any(messages, "the link to the bookmark 'BandTarget' points into a header or footer")
                && any(messages, "the page reference to the bookmark 'Absent' has no target") && any(messages, "the page reference to the bookmark 'BandTarget' points into a header or footer")
                && any(messages, "the link to the bookmark 'AbsentNote'"), messages.toString());
        assertEquals(2, messages.stream().filter(message -> message.contains("'Absent'")).count(), "once per kind of reference");
        assertTrue(!any(messages, "'Reachable'") && !any(messages, "'NoteTarget'"));
        assertTrue(Packages.readText(docx.bytes(), "word/footnotes.xml").contains("w:name=\"NoteTarget\""));
        String docxBody = Packages.readText(docx.bytes(), "word/document.xml");
        assertTrue(docxBody.contains("w:anchor=\"Absent\"") && docxBody.contains("PAGEREF Absent"));
        Written odt = write(document, DocumentFormat.ODT);
        List<String> odtMessages = odt.messages();
        assertTrue(any(odtMessages, "ODT: the link to the bookmark 'Absent' has no target") && any(odtMessages, "ODT: the page reference to the bookmark 'BandTarget' points into a header or footer")
                && any(odtMessages, "the link to the bookmark 'AbsentNote'") && !any(odtMessages, "'Reachable'") && !any(odtMessages, "'NoteTarget'"), odtMessages.toString());
        String odtContent = Packages.readText(odt.bytes(), "content.xml");
        assertTrue(odtContent.contains("text:name=\"NoteTarget\"") && odtContent.contains("xlink:href=\"#Absent\"") && odtContent.contains("text:ref-name=\"Absent\""));
        Written pdf = write(document, DocumentFormat.PDF);
        List<String> pdfMessages = pdf.messages();
        assertTrue(any(pdfMessages, "PDF: the link to the bookmark 'Absent' has no target") && !any(pdfMessages, "'BandTarget'") && any(pdfMessages, "the link to the bookmark 'AbsentNote'")
                && any(pdfMessages, "the page reference to the bookmark 'Absent' is not resolved (bookmark not found)"), pdfMessages.toString());
        assertTrue(PdfStreams.decompress(pdf.bytes()).contains("(1) Tj") && !any(pdfMessages, "'NoteTarget'") && !any(pdfMessages, "'Reachable'") && pdf.latin().contains("/Dest (Absent)"));
    }
}
