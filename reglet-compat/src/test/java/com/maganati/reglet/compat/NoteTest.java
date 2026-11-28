package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.NoteKind;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.SectionStartType;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableOfContents;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Port of NoteChecks: footnotes and endnotes in DOCX, ODT and the PDF page layout. */
class NoteTest {
    private static PortableDocument noteDocument() {
        return new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.of(new TextRun("Text"), new Footnote(new Paragraph(new TextRun("Footnote text"))),
                new TextRun(" more"), new Footnote(new Paragraph(new TextRun("Endnote text"))).withKind(NoteKind.ENDNOTE)))));
    }

    private record Written(byte[] bytes, WriteResult result) {}

    private static Written write(PortableDocument document, DocumentFormat format) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(document, buffer, format);
        return new Written(buffer.toByteArray(), result);
    }

    private static List<String> pages(PortableDocument document) throws IOException {
        return DocumentReader.readPdfPages(new ByteArrayInputStream(write(document, DocumentFormat.PDF).bytes()));
    }

    private static PortableDocument small(Block... blocks) {
        return new PortableDocument(new DocumentMetadata(), smallSection(200, 100, blocks));
    }

    private static Section smallSection(double width, double height, Block... blocks) {
        return new Section(List.of(blocks)).withPageSize(new PageSize(Length.fromPoints(width), Length.fromPoints(height))).withMargins(new PageMargins(Length.fromPoints(10)));
    }

    private static Paragraph marked(String marker, String note) {
        return new Paragraph(List.of(new TextRun(marker), new Footnote(new Paragraph(new TextRun(note)))));
    }

    private static boolean together(List<String> pages, String a, String b) {
        return pages.stream().anyMatch(page -> page.contains(a) && page.contains(b));
    }

    private static int first(List<String> pages, String text) {
        return IntStream.range(0, pages.size()).filter(index -> pages.get(index).contains(text)).findFirst().orElse(-1);
    }

    private static long pagesWith(List<String> pages, String text) {
        return pages.stream().filter(page -> page.contains(text)).count();
    }

    private static List<Footnote> notes(PortableDocument document) {
        return document.sections().stream().flatMap(section -> section.blocks().stream()).filter(Paragraph.class::isInstance)
                .flatMap(block -> ((Paragraph) block).inlines().stream()).filter(Footnote.class::isInstance).map(Footnote.class::cast).toList();
    }

    private static boolean hasText(Footnote note, String text) {
        return note.blocks().stream().filter(Paragraph.class::isInstance).flatMap(block -> ((Paragraph) block).inlines().stream())
                .anyMatch(inline -> inline instanceof TextRun run && run.text().equals(text));
    }

    private static List<TableRow> filler(int count) {
        return new ArrayList<>(IntStream.range(0, count).mapToObj(index -> new TableRow(new TableCell("Filler"))).toList());
    }

    @Test
    void writesAndReadsDocx() throws IOException {
        byte[] bytes = write(noteDocument(), DocumentFormat.DOCX).bytes();
        String body = Packages.readText(bytes, "word/document.xml");
        assertTrue(body.contains("<w:footnoteReference w:id=\"1\"") && body.contains("<w:endnoteReference w:id=\"1\""));
        String footnotes = Packages.readText(bytes, "word/footnotes.xml");
        assertTrue(footnotes.contains("<w:footnote w:id=\"1\"") && footnotes.contains("<w:footnoteRef"));
        assertTrue(Packages.readText(bytes, "word/endnotes.xml").contains("<w:endnote w:id=\"1\""));
        String types = Packages.readText(bytes, "[Content_Types].xml");
        assertTrue(types.contains("footnotes+xml") && types.contains("endnotes+xml"));
        String rels = Packages.readText(bytes, "word/_rels/document.xml.rels");
        assertTrue(rels.contains("relationships/footnotes") && rels.contains("relationships/endnotes"));
        assertTrue(Packages.readText(bytes, "word/styles.xml").contains("w:styleId=\"FootnoteReference\""));
        List<Footnote> notes = notes(Packages.read(bytes, DocumentFormat.DOCX));
        assertTrue(notes.size() == 2 && notes.get(0).kind() == NoteKind.FOOTNOTE && notes.get(1).kind() == NoteKind.ENDNOTE && hasText(notes.get(0), "Footnote text"));
    }

    @Test
    void writesAndReadsOdt() throws IOException {
        Written written = write(noteDocument(), DocumentFormat.ODT);
        assertTrue(written.result().warnings().stream().noneMatch(warning -> warning.message().contains("footnote")));
        String content = Packages.readText(written.bytes(), "content.xml");
        assertTrue(content.contains("text:note-class=\"footnote\"") && content.contains("text:note-class=\"endnote\"") && content.contains("<text:note-body>")
                && content.contains("<text:note-citation>"));
        List<Footnote> notes = notes(Packages.read(written.bytes(), DocumentFormat.ODT));
        assertTrue(notes.size() == 2 && notes.get(0).kind() == NoteKind.FOOTNOTE && notes.get(1).kind() == NoteKind.ENDNOTE && hasText(notes.get(0), "Footnote text"));
        assertThrows(NullPointerException.class, () -> new Footnote((Block) null));
    }

    @Test
    void drawsPdfNotes() throws IOException {
        Written written = write(noteDocument(), DocumentFormat.PDF);
        assertTrue(written.result().warnings().stream().noneMatch(warning -> warning.message().contains("endnotes are not rendered")));
        String content = PdfStreams.decompress(written.bytes());
        assertTrue(content.contains("(1. Footnote text)") && content.contains("(Endnotes)") && content.contains("(Endnote)"));
        assertFalse(Packages.read(written.bytes(), DocumentFormat.PDF).sections().isEmpty());
        String word = "W".repeat(250);
        String wrapped = PdfStreams.decompress(write(new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.of(new TextRun("Reference"),
                new Footnote(new Paragraph(new TextRun(word))))))), DocumentFormat.PDF).bytes());
        List<String> pieces = Pattern.compile("\\((?:1\\. )?(W+)\\) Tj").matcher(wrapped).results().map(match -> match.group(1)).toList();
        assertTrue(pieces.size() > 1 && String.join("", pieces).equals(word), "a long footnote word wraps without losing text");
        assertTrue(pieces.stream().allMatch(piece -> piece.length() < 80));
    }

    @Test
    void placesFootnoteWithReference() throws IOException {
        for (int count = 2; count <= 8; count++) {
            List<Block> blocks = new ArrayList<>();
            for (int index = 0; index < count; index++) {
                blocks.add(new Paragraph(new TextRun("Filler")));
            }
            blocks.add(marked("MARKERWORD", "NOTEWORD"));
            assertTrue(together(pages(small(blocks.toArray(Block[]::new))), "MARKERWORD", "NOTEWORD"), "after " + count + " paragraphs");
        }
        List<String> split = pages(small(marked("filler ".repeat(120) + "MARKERWORD", "NOTEWORD")));
        assertTrue(split.size() > 1 && together(split, "MARKERWORD", "NOTEWORD"), "in a split paragraph");
    }

    @Test
    void placesTableFootnoteWithReference() throws IOException {
        List<TableRow> rows = filler(20);
        rows.add(new TableRow(new TableCell(List.<Block>of(marked("MARKERWORD", "NOTEWORD")))));
        List<String> pages = pages(small(new TableBlock(rows)));
        assertTrue(pages.size() > 1 && together(pages, "MARKERWORD", "NOTEWORD"));
        TableCell splitCell = new TableCell(List.<Block>of(marked("filler ".repeat(100) + "MARKERWORD", "NOTEWORD")));
        List<String> split = pages(small(new TableBlock(List.of(new TableRow(splitCell)))));
        assertTrue(split.size() > 1 && together(split, "MARKERWORD", "NOTEWORD"), "in a split table row");
        List<TableRow> headerRows = new ArrayList<>(List.of(new TableRow(new TableCell(List.<Block>of(marked("HEADERWORD", "HEADERNOTE")))).withHeader(true)));
        headerRows.addAll(filler(20));
        List<String> header = pages(small(new TableBlock(headerRows)));
        assertTrue(header.size() > 1 && header.get(header.size() - 1).contains("HEADERWORD"), "the table header repeats");
        assertTrue(pagesWith(header, "HEADERNOTE") == 1 && header.get(0).contains("HEADERNOTE"), "repeated headers do not repeat footnotes");
    }

    @Test
    void splitsFootnotesAcrossPages() throws IOException {
        String noteText = "STARTNOTE " + IntStream.range(0, 180).mapToObj(index -> "word" + index).collect(Collectors.joining(" ")) + " ENDNOTE";
        Footnote note = new Footnote(new Paragraph(new TextRun(noteText)));
        for (boolean inTable : new boolean[] {false, true}) {
            Paragraph paragraph = new Paragraph(List.of(new TextRun("REFERENCE"), note));
            Block content = inTable ? new TableBlock(List.of(new TableRow(new TableCell(List.<Block>of(paragraph))))) : paragraph;
            Section section = smallSection(220, 120, content);
            List<String> pages = pages(new PortableDocument(new DocumentMetadata(), section));
            assertTrue(pages.size() > 2 && pages.get(0).contains("REFERENCE") && pages.get(0).contains("STARTNOTE") && pages.get(pages.size() - 1).contains("ENDNOTE"), "table: " + inTable);
            String all = String.join(" ", pages);
            for (int index = 0; index < 180; index++) {
                assertEquals(1, Pattern.compile("\\bword" + index + "\\b").matcher(all).results().count(), "word" + index + " exactly once");
            }
            List<String> following = pages(new PortableDocument(new DocumentMetadata(), section.withBlocks(List.of(content, marked("NEXTREFERENCE", "NEXTNOTE")))));
            assertTrue(together(following, "NEXTREFERENCE", "NEXTNOTE"), "a later footnote stays on its reference page");
            assertTrue(first(following, "ENDNOTE") <= first(following, "NEXTNOTE"), "long footnotes finish before later notes");
            Section next = smallSection(250, 150, new Paragraph(new TextRun("NEXTSECTION")));
            List<String> sections = pages(new PortableDocument(new DocumentMetadata(), List.of(section, next)));
            assertTrue(first(sections, "ENDNOTE") < first(sections, "NEXTSECTION"), "the footnotes finish before the next section");
        }
        Paragraph two = new Paragraph(List.of(new TextRun("BOTHREFERENCES"), new Footnote(new Paragraph(new TextRun("FIRSTSTART " + noteText + " FIRSTEND"))),
                new Footnote(new Paragraph(new TextRun("SECONDSTART " + noteText + " SECONDEND")))));
        List<String> pages = pages(new PortableDocument(new DocumentMetadata(), smallSection(220, 120, two)));
        assertTrue(pages.get(0).contains("BOTHREFERENCES") && pages.get(0).contains("FIRSTSTART") && pages.get(0).contains("SECONDSTART") && pages.get(pages.size() - 1).contains("SECONDEND"));
    }

    @Test
    void keepsFootnotesAcrossContinuousSections() throws IOException {
        Section section = smallSection(220, 120, marked("REFERENCE", "FOOTERNOTE"));
        Section next = section.withStartType(SectionStartType.CONTINUOUS).withBlocks(List.of(new Paragraph(new TextRun("BODYAFTER"))));
        String content = PdfStreams.decompress(write(new PortableDocument(new DocumentMetadata(), List.of(section, next)), DocumentFormat.PDF).bytes());
        Matcher match = Pattern.compile("[0-9.]+ ([0-9.]+) Td\n\\(1\\. FOOTERNOTE\\) Tj").matcher(content);
        assertTrue(match.find() && Double.parseDouble(match.group(1)) >= 10, "the reserved footnote area stays above the bottom margin");
    }

    @Test
    void placesNestedTableFootnoteWithReference() throws IOException {
        TableBlock nested = new TableBlock(List.of(new TableRow(new TableCell(List.<Block>of(marked("MARKERWORD", "NOTEWORD"))))));
        List<TableRow> rows = filler(20);
        rows.add(new TableRow(new TableCell(List.<Block>of(nested))));
        List<String> pages = pages(small(new TableBlock(rows)));
        assertTrue(pages.size() > 1 && together(pages, "MARKERWORD", "NOTEWORD"));
        List<TableRow> headerRows = new ArrayList<>(List.of(new TableRow(new TableCell(List.<Block>of(nested))).withHeader(true)));
        headerRows.addAll(filler(20));
        List<String> header = pages(small(new TableBlock(headerRows)));
        assertTrue(header.size() > 1 && header.get(header.size() - 1).contains("MARKERWORD"));
        assertTrue(pagesWith(header, "NOTEWORD") == 1 && header.get(0).contains("NOTEWORD"), "a repeated nested header does not repeat its footnote");
    }

    @Test
    void keepsReferencesWhenNestedTableIsFlattened() throws IOException {
        List<TableRow> rows = filler(20);
        rows.add(new TableRow(new TableCell(List.of(new Heading(HeadingLevel.LEVEL2, new TextRun("NestedHeading")),
                new Paragraph(List.of(new TextRun("MARKERWORD"), new Footnote(new Paragraph(new TextRun("NOTEWORD"))),
                        new Footnote(new Paragraph(new TextRun("ENDNOTEWORD"))).withKind(NoteKind.ENDNOTE)))))));
        PortableDocument document = small(new TableOfContents(), new TableBlock(List.of(new TableRow(new TableCell(List.<Block>of(new TableBlock(rows)))))),
                new Heading(HeadingLevel.LEVEL1, new TextRun("Following")));
        Written written = write(document, DocumentFormat.PDF);
        String pdf = new String(written.bytes(), StandardCharsets.ISO_8859_1);
        List<String> pages = DocumentReader.readPdfPages(new ByteArrayInputStream(written.bytes()));
        assertTrue(written.result().warnings().stream().anyMatch(warning -> warning.message().contains("nested table")));
        assertTrue(pages.get(0).contains("NestedHeading") && pdf.contains("/Title (NestedHeading)"));
        assertTrue(pdf.contains("(_Toc0)") && pdf.contains("(_Toc1)"));
        assertTrue(together(pages, "MARKERWORD", "NOTEWORD"));
        assertTrue(PdfStreams.decompress(written.bytes()).contains("(1. NOTEWORD)"), "the discarded layout does not consume a footnote number");
        assertEquals(1, pages.stream().mapToInt(page -> page.split("ENDNOTEWORD", -1).length - 1).sum(), "the discarded layout does not duplicate an endnote");
    }

    @Test
    void writesBandNotesAsText() throws IOException {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("Body")))
                .withHeader(new HeaderFooter(List.<Block>of(new Paragraph(List.of(new TextRun("Head "), new Footnote(new Paragraph(new TextRun("Band note")))))))));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT, DocumentFormat.PDF)) {
            Written written = write(document, format);
            assertEquals(1, written.result().warnings().stream().filter(warning -> warning.message().contains("note in a header or footer")).count(), format + ": reported once");
            if (format == DocumentFormat.DOCX) {
                String header = Packages.readText(written.bytes(), "word/header1.xml");
                assertTrue(header.contains("Band note") && !header.contains("footnoteReference") && !Packages.hasPart(written.bytes(), "word/footnotes.xml"));
            } else if (format == DocumentFormat.ODT) {
                String styles = Packages.readText(written.bytes(), "styles.xml");
                assertTrue(styles.contains("Band<text:s />note") && !styles.contains("text:note"));
            } else {
                String content = PdfStreams.decompress(written.bytes());
                assertTrue(content.contains("(Head) Tj") && content.contains("(Band) Tj") && content.contains("(note) Tj") && !content.contains("(1. Band note)"));
            }
        }
        PortableDocument mixed = document.withSections(List.of(document.sections().get(0).withBlocks(List.<Block>of(
                new Paragraph(List.<Inline>of(new TextRun("Body"), new Footnote(new Paragraph(new TextRun("Body note")))))))));
        Written body = write(mixed, DocumentFormat.DOCX);
        assertEquals(1, body.result().warnings().stream().filter(warning -> warning.message().contains("note in a header or footer")).count());
        assertTrue(Packages.readText(body.bytes(), "word/document.xml").contains("<w:footnoteReference w:id=\"1\""), "a body note keeps the first id");
        assertEquals(1, Packages.readText(body.bytes(), "word/footnotes.xml").split("<w:footnote w:id=", -1).length - 1);
    }

    @Test
    void keepsSourceBandNotesWhenTheBandIsPreserved() throws IOException {
        PortableDocument source = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("Body")))
                .withHeader(new HeaderFooter(List.<Block>of(new Paragraph(new TextRun("Head"))))));
        byte[] bytes = Packages.write(source, DocumentFormat.ODT);
        String styles = Packages.readText(bytes, "styles.xml");
        assertTrue(styles.contains(">Head<"));
        String note = "<text:note text:id=\"ftn1\" text:note-class=\"footnote\"><text:note-citation>1</text:note-citation><text:note-body><text:p>band note</text:p></text:note-body></text:note>";
        PortableDocument read = Packages.read(Packages.replacePart(bytes, "styles.xml", styles.replace(">Head<", ">Head" + note + "<")), DocumentFormat.ODT);
        long bandNotes = read.sections().get(0).header().blocks().stream().filter(Paragraph.class::isInstance).flatMap(block -> ((Paragraph) block).inlines().stream())
                .filter(Footnote.class::isInstance).count();
        assertEquals(1, bandNotes, "a note in a band is read as a note");
        PortableDocument changed = read.withSections(List.of(read.sections().get(0).withBlocks(List.<Block>of(new Paragraph(new TextRun("Changed"))))));
        Written written = write(changed, DocumentFormat.ODT);
        assertTrue(Packages.readText(written.bytes(), "styles.xml").contains("text:note"), "an adopted band keeps its note");
        assertTrue(written.result().warnings().stream().noneMatch(warning -> warning.message().contains("note in a header or footer")));
        assertTrue(Packages.readText(written.bytes(), "content.xml").contains("Changed"));
    }
}
