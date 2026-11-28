package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.DateField;
import com.maganati.reglet.DocPropertyField;
import com.maganati.reglet.DocVariableField;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Field;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageCountField;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.PageRefField;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TabStop;
import com.maganati.reglet.TabStopAlignment;
import com.maganati.reglet.TabStopLeader;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.pdf.PdfAttachment;
import com.maganati.reglet.pdf.PdfDocumentReader;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfPageOperations;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Port of DocumentStructureChecks (the outline checks that need PdfFile are reglet-pdf PdfOutlineTest). */
class DocumentStructureTest {
    private static PortableDocument fieldDocument() {
        Map<String, String> custom = new LinkedHashMap<>();
        custom.put("Project", "Reglet");
        custom.put("Revision", "42");
        return new PortableDocument(new DocumentMetadata().withTitle("Fields").withCustomProperties(custom), new Section(new Paragraph(List.of(new TextRun("Page "),
                new PageNumberField(), new TextRun(" of "), new PageCountField(), new TextRun(", Date: "), new DateField(OffsetDateTime.of(2026, 9, 25, 0, 0, 0, 0, ZoneOffset.UTC))))));
    }

    private static PortableDocument referenceFields() {
        return new PortableDocument(new DocumentMetadata().withTitle("Fields"), new Section(new Paragraph(List.of(new DocPropertyField("Title"), new TextRun(" "),
                new DocVariableField("Project"), new TextRun(" "), new PageRefField("Target")))));
    }

    private static List<Inline> inlines(PortableDocument document, DocumentFormat format) {
        return Packages.read(Packages.write(document, format), format).sections().stream().flatMap(section -> section.blocks().stream()).filter(Paragraph.class::isInstance)
                .flatMap(block -> ((Paragraph) block).inlines().stream()).toList();
    }

    private static String latin(byte[] pdf) {
        return new String(pdf, StandardCharsets.ISO_8859_1);
    }

    private static int count(String text, String value) {
        return text.split(java.util.regex.Pattern.quote(value), -1).length - 1;
    }

    @Test
    void supportsPaperSizes() {
        assertTrue(PageSize.A5.width().points() < PageSize.A4.width().points() && PageSize.A3.height().points() > PageSize.A4.height().points());
        assertTrue(PageSize.LEGAL.height().points() > PageSize.LETTER.height().points());
        assertTrue(new PageSize(Length.fromMillimeters(200), Length.fromMillimeters(300)).width().points() > 0);
    }

    @Test
    void writesFieldsAndProperties() {
        byte[] docx = Packages.write(fieldDocument(), DocumentFormat.DOCX);
        String body = Packages.readText(docx, "word/document.xml");
        assertTrue(body.contains("PAGE") && body.contains("NUMPAGES") && body.contains("DATE") && body.contains("2026-09-25"));
        String custom = Packages.readText(docx, "docProps/custom.xml");
        assertTrue(custom.contains("name=\"Project\"") && custom.contains("Reglet") && custom.contains("name=\"Revision\""));
        assertTrue(Packages.readText(docx, "[Content_Types].xml").contains("custom-properties") && Packages.readText(docx, "_rels/.rels").contains("custom-properties"));
        byte[] odt = Packages.write(fieldDocument(), DocumentFormat.ODT);
        String content = Packages.readText(odt, "content.xml");
        assertTrue(content.contains("<text:page-number") && content.contains("<text:page-count") && content.contains("<text:date") && content.contains("2026-09-25"));
        String meta = Packages.readText(odt, "meta.xml");
        assertTrue(meta.contains("meta:user-defined") && meta.contains("meta:name=\"Project\"") && meta.contains("Reglet"));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            List<Inline> read = inlines(fieldDocument(), format);
            assertTrue(read.stream().anyMatch(PageNumberField.class::isInstance) && read.stream().anyMatch(PageCountField.class::isInstance)
                    && read.stream().anyMatch(DateField.class::isInstance), format.toString());
        }
    }

    @Test
    void writesAndReadsReferenceFields() throws IOException {
        String body = Packages.readText(Packages.write(referenceFields(), DocumentFormat.DOCX), "word/document.xml");
        assertTrue(body.contains("DOCPROPERTY Title") && body.contains("DOCVARIABLE Project") && body.contains("PAGEREF Target") && body.contains("<w:t>Fields</w:t>"));
        String content = Packages.readText(Packages.write(referenceFields(), DocumentFormat.ODT), "content.xml");
        assertTrue(content.contains("<text:title>Fields</text:title>") && content.contains("<text:user-field-get text:name=\"Project\"")
                && content.contains("<text:bookmark-ref text:ref-name=\"Target\""));
        assertTrue(Packages.readText(Packages.write(referenceFields().withMetadata(new DocumentMetadata().withAuthor("Reviewer")), DocumentFormat.ODT), "meta.xml")
                .contains(">Reviewer</meta:initial-creator>"));
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().write(referenceFields(), pdf);
        assertTrue(PdfStreams.decompress(pdf.toByteArray()).contains("(Fields) Tj"));
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("document variable 'Project'"))
                && result.warnings().stream().anyMatch(warning -> warning.message().contains("bookmark 'Target'")));
        List<Inline> docx = inlines(referenceFields(), DocumentFormat.DOCX);
        assertTrue(docx.stream().anyMatch(inline -> inline instanceof DocPropertyField field && field.name().equals("Title"))
                && docx.stream().anyMatch(inline -> inline instanceof DocVariableField field && field.name().equals("Project"))
                && docx.stream().anyMatch(inline -> inline instanceof PageRefField field && field.bookmarkName().equals("Target")));
        List<Inline> odt = inlines(referenceFields(), DocumentFormat.ODT);
        assertTrue(odt.stream().anyMatch(inline -> inline instanceof Field field && field.instruction().equals("TITLE") && "Fields".equals(field.result()))
                && odt.stream().anyMatch(inline -> inline instanceof DocVariableField field && field.name().equals("Project"))
                && odt.stream().anyMatch(inline -> inline instanceof PageRefField field && field.bookmarkName().equals("Target")));
    }

    @Test
    void roundTripsDocumentVariables() {
        Map<String, String> variables = new LinkedHashMap<>();
        variables.put("Project", "Reglet");
        variables.put("Empty", "");
        PortableDocument document = new PortableDocument(new DocumentMetadata().withVariables(variables), new Section(new Paragraph(new DocVariableField("Project"))));
        byte[] docx = Packages.write(document, DocumentFormat.DOCX);
        String settings = Packages.readText(docx, "word/settings.xml");
        assertTrue(settings.contains("<w:docVar w:name=\"Project\" w:val=\"Reglet\"") && Packages.readText(docx, "word/document.xml").contains("<w:t>Reglet</w:t>"));
        assertTrue(settings.indexOf("<w:compat>") < settings.indexOf("<w:docVars>"), "w:docVars follows w:compat");
        PortableDocument fromDocx = Packages.read(docx, DocumentFormat.DOCX);
        assertTrue("Reglet".equals(fromDocx.metadata().variables().get("Project")) && "".equals(fromDocx.metadata().variables().get("Empty")));
        PortableDocument changed = fromDocx.withMetadata(fromDocx.metadata().withVariables(Map.of("Project", "New")));
        String rewritten = Packages.readText(Packages.write(changed, DocumentFormat.DOCX), "word/settings.xml");
        assertTrue(rewritten.contains("w:val=\"New\"") && !rewritten.contains("Reglet"), "the model's variables replace the source's");
        byte[] odt = Packages.write(document, DocumentFormat.ODT);
        String content = Packages.readText(odt, "content.xml");
        assertTrue(content.contains("<text:user-field-decl office:value-type=\"string\" office:string-value=\"Reglet\" text:name=\"Project\"")
                && content.contains("<text:user-field-get text:name=\"Project\">Reglet</text:user-field-get>"));
        assertEquals("Reglet", Packages.read(odt, DocumentFormat.ODT).metadata().variables().get("Project"));
    }

    @Test
    void writesNamedStyleDefinition() {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("Quote")).withStyle(new ParagraphStyle().withStyleName("Quote"))))
                .withStyles(List.of(new ParagraphStyle().withStyleName("Quote").withLeftIndent(Length.fromPoints(18))));
        byte[] docx = Packages.write(document, DocumentFormat.DOCX);
        String styles = Packages.readText(docx, "word/styles.xml");
        assertTrue(styles.contains("w:styleId=\"Quote\"") && styles.contains("w:ind w:left=\"360\"") && Packages.readText(docx, "word/document.xml").contains("w:pStyle w:val=\"Quote\""));
        String odtStyles = Packages.readText(Packages.write(document, DocumentFormat.ODT), "styles.xml");
        assertTrue(odtStyles.contains("style:name=\"Quote\"") && odtStyles.contains("fo:margin-left=\"18pt\""));
    }

    @Test
    void rendersPdfLayout() throws IOException {
        Paragraph tabbed = new Paragraph(new TextRun("Name\t1")).withStyle(ParagraphStyle.DEFAULT.withTabStops(List.of(new TabStop(Length.fromPoints(100), TabStopAlignment.RIGHT,
                TabStopLeader.DOT))));
        String tabs = PdfStreams.decompress(Packages.write(new PortableDocument(new DocumentMetadata(), new Section(tabbed)), DocumentFormat.PDF));
        assertTrue(tabs.contains("(Name)") && tabs.contains("(1)") && !tabs.contains("(Name    1)"));
        List<Block> lines = IntStream.range(0, 60).mapToObj(index -> (Block) new Paragraph(new TextRun("Column line " + index + " with some extra text to wrap."))).toList();
        ByteArrayOutputStream columns = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(new PortableDocument(new DocumentMetadata(), new Section(lines).withTextColumns(2)), columns, DocumentFormat.PDF);
        assertTrue(result.warnings().stream().noneMatch(warning -> warning.message().contains("multi-column")) && PdfStreams.decompress(columns.toByteArray()).contains("Column"));
        String words = IntStream.range(0, 80).mapToObj(index -> "word" + index).collect(Collectors.joining(" "));
        String notes = PdfStreams.decompress(Packages.write(new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.of(new TextRun("Text"),
                new Footnote(new Paragraph(new TextRun(words))))))), DocumentFormat.PDF));
        assertTrue(notes.contains("word0") && notes.contains("word79"));
        String two = PdfStreams.decompress(Packages.write(new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.of(new TextRun("Text"),
                new Footnote(List.<Block>of(new Paragraph(new TextRun("Firstpara")), new Paragraph(new TextRun("Secondpara")))))))), DocumentFormat.PDF));
        assertTrue(two.contains("(1. Firstpara)") && two.contains("(Secondpara)"));
        ByteArrayOutputStream dated = new ByteArrayOutputStream();
        WriteResult datedResult = new PdfDocumentWriter().write(fieldDocument(), dated);
        String date = PdfStreams.decompress(dated.toByteArray());
        assertTrue(date.contains("2026-09-25") && date.contains("(1)") && datedResult.warnings().stream().noneMatch(warning -> warning.message().contains("NUMPAGES")));
    }

    @Test
    void extractsAndMergesPdfPages() throws IOException {
        PortableDocument threePages = new PortableDocument(new DocumentMetadata().withTitle("ThreePages"), new Section(List.<Block>of(new Heading(HeadingLevel.LEVEL1, new TextRun("Pageone")),
                new PageBreak(), new Heading(HeadingLevel.LEVEL1, List.<Inline>of(new Bookmark("pagetwo-mark"), new TextRun("Pagetwo"))), new PageBreak(),
                new Heading(HeadingLevel.LEVEL1, new TextRun("Pagethree")))));
        byte[] source = Packages.write(threePages, DocumentFormat.PDF);
        assertTrue(latin(source).contains("/Outlines"));
        ByteArrayOutputStream extracted = new ByteArrayOutputStream();
        PdfPageOperations.extract(new ByteArrayInputStream(source), 2, 3, extracted);
        List<String> pages = DocumentReader.readPdfPages(new ByteArrayInputStream(extracted.toByteArray()));
        assertTrue(pages.size() == 2 && pages.get(0).contains("Pagetwo") && pages.get(1).contains("Pagethree"));
        assertEquals("ThreePages", new PdfDocumentReader().read(new ByteArrayInputStream(extracted.toByteArray())).document().metadata().title());
        String text = latin(extracted.toByteArray());
        assertTrue(text.contains("/Outlines") && count(text, "/Dest [") == 2 && text.contains("/Names") && text.contains("pagetwo-mark"));
        byte[] single = Packages.write(new PortableDocument(new DocumentMetadata().withTitle("SingleTitle"), new Section(new Paragraph(new TextRun("Single")))), DocumentFormat.PDF);
        ByteArrayOutputStream merged = new ByteArrayOutputStream();
        PdfPageOperations.merge(List.<InputStream>of(new ByteArrayInputStream(single), new ByteArrayInputStream(source)), merged);
        List<String> mergedPages = DocumentReader.readPdfPages(new ByteArrayInputStream(merged.toByteArray()));
        assertTrue(mergedPages.size() == 4 && mergedPages.get(0).contains("Single"));
        assertEquals("SingleTitle", new PdfDocumentReader().read(new ByteArrayInputStream(merged.toByteArray())).document().metadata().title());
        String mergedText = latin(merged.toByteArray());
        assertTrue(mergedText.contains("/Outlines") && count(mergedText, "/Dest [") == 3);
        ByteArrayOutputStream attached = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(PortableDocument.create().metadata("Attached", null).paragraph("Body").build(), attached,
                PdfWriteOptions.DEFAULT.withAttachments(List.of(new PdfAttachment("note.txt", new byte[] {1, 2, 3}).withMimeType("text/plain"))));
        ByteArrayOutputStream withAttachment = new ByteArrayOutputStream();
        PdfPageOperations.extract(new ByteArrayInputStream(attached.toByteArray()), 1, 1, withAttachment);
        String latin = latin(withAttachment.toByteArray());
        assertTrue(latin.contains("/EmbeddedFiles") && latin.contains("note.txt"));
        assertFalse(new ArrayList<>(pages).isEmpty());
    }
}
