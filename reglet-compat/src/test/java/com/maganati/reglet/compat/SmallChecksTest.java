package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.BookmarkEnd;
import com.maganati.reglet.Color;
import com.maganati.reglet.CustomXmlPart;
import com.maganati.reglet.DocumentBookmarks;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Heading;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ImageScaleMode;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.ListSuffix;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.PortableDocumentBuilder;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextEffects;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.pdf.PdfPageLayout;
import java.io.ByteArrayInputStream;
import com.maganati.reglet.pdf.PdfPageMode;
import com.maganati.reglet.pdf.PdfViewerPreferences;
import com.maganati.reglet.pdf.PdfWriteOptions;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Ports of the short check files: ReadmeExample, CustomXml, ListSuffix, DocumentBookmarks, PdfViewer and Builder, and the facade conversion of HtmlChecks. */
class SmallChecksTest {
    // --- ReadmeExampleChecks -------------------------------------------------------------------------------------

    @Test
    void readmeExampleWritesEveryFormat() {
        PortableDocument document = PortableDocument.create().metadata("Monthly report", "Example Ltd").heading("March 2026")
                .paragraph(p -> p.text("Status: ").bold("on track")).bulletList("Layout finished", "Proofs sent", "Printing next week")
                .table(t -> t.header("Metric", "Value").row("Pages", "40").row("Pictures", "12")).build();
        assertTrue(document.sections().size() == 1 && document.sections().get(0).blocks().size() == 4);
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT, DocumentFormat.PDF)) {
            assertTrue(Packages.write(document, format).length > 0, format.toString());
        }
    }

    // --- CustomXmlChecks -----------------------------------------------------------------------------------------

    @Test
    void customXmlRejectsInvalidParts() {
        assertThrows(IllegalArgumentException.class, () -> new CustomXmlPart("<a>"));
        assertThrows(IllegalArgumentException.class, () -> new CustomXmlPart(" "));
        assertThrows(IllegalArgumentException.class, () -> new CustomXmlPart("<a/>").withItemId("not a guid"));
    }

    @Test
    void customXmlRoundTripsDocx() {
        List<CustomXmlPart> parts = List.of(new CustomXmlPart("<data xmlns=\"urn:t\"><name>Ä &amp; Ö</name></data>").withItemId("{11111111-2222-3333-4444-555555555555}"),
                new CustomXmlPart("<other/>"));
        PortableDocument document = new PortableDocument(new DocumentMetadata().withTitle("T").withCustomXmlParts(parts), new Section(new Paragraph(new TextRun("Body"))));
        byte[] bytes = Packages.write(document, DocumentFormat.DOCX);
        assertEquals(List.of(), PackageValidators.docx(bytes));
        assertArrayEquals(bytes, Packages.write(document, DocumentFormat.DOCX), "deterministic output");
        List<CustomXmlPart> read = Packages.read(bytes, DocumentFormat.DOCX).metadata().customXmlParts();
        assertEquals(2, read.size());
        assertTrue(read.get(0).xml().equals(parts.get(0).xml()) && read.get(0).itemId().equals("{11111111-2222-3333-4444-555555555555}"));
        assertEquals("<other/>", read.get(1).xml());
        UUID.fromString(read.get(1).itemId().replace("{", "").replace("}", ""));
        assertTrue(Packages.write(document, DocumentFormat.ODT).length > 0, "ODT ignores the parts");
    }

    // --- ListSuffixChecks ----------------------------------------------------------------------------------------

    private static PortableDocument suffixDocument(ListSuffix suffix) {
        NumberingDefinition definition = new NumberingDefinition("Suffix", List.of(new NumberingLevel().withKind(ListKind.NUMBER).withSuffix(suffix)));
        ListBlock list = new ListBlock("Suffix", List.of(new ListItem(new Paragraph(new TextRun("One"))))).withNestingLevel(1);
        return new PortableDocument(new DocumentMetadata(), new Section(list)).withNumbering(List.of(definition));
    }

    @Test
    void listSuffixRoundTrips() {
        for (ListSuffix suffix : ListSuffix.values()) {
            byte[] docx = Packages.write(suffixDocument(suffix), DocumentFormat.DOCX);
            assertEquals(suffix != ListSuffix.TAB, Packages.readText(docx, "word/numbering.xml").contains("w:suff"), suffix + ": w:suff only when it is not a tab");
            for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
                PortableDocument read = Packages.read(Packages.write(suffixDocument(suffix), format), format);
                assertEquals(suffix, Lists.level(read, (ListBlock) read.sections().get(0).blocks().get(0)).suffix(), format + " " + suffix);
            }
        }
    }

    @Test
    void textEffectsRoundTrip() {
        for (TextEffects effects : List.of(TextEffects.OUTLINE, TextEffects.SHADOW.or(TextEffects.EMBOSS), TextEffects.ENGRAVE, TextEffects.NONE)) {
            PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("Fancy").withEffects(effects))));
            for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
                Paragraph paragraph = (Paragraph) Packages.read(Packages.write(document, format), format).sections().get(0).blocks().get(0);
                assertEquals(effects, ((TextRun) paragraph.inlines().get(0)).effects(), format.toString());
            }
        }
    }

    // --- DocumentBookmarksChecks ---------------------------------------------------------------------------------

    private static PortableDocument doc(Block... blocks) {
        return new PortableDocument(new DocumentMetadata(), new Section(List.of(blocks)));
    }

    private static String textOf(PortableDocument document) {
        return document.sections().stream().flatMap(section -> section.blocks().stream()).filter(Paragraph.class::isInstance)
                .flatMap(block -> ((Paragraph) block).inlines().stream()).filter(TextRun.class::isInstance).map(run -> ((TextRun) run).text()).collect(Collectors.joining());
    }

    @Test
    void editsAtBookmarks() {
        PortableDocument document = doc(new Paragraph(List.of(new TextRun("A "), new Bookmark("x"), new TextRun("old"), new BookmarkEnd("x"), new TextRun(" B"))));
        assertEquals("A new B", textOf(DocumentBookmarks.replaceContent(document, "x", List.of(new TextRun("new")))));
        assertEquals("A old B", textOf(document), "the original stays");
        PortableDocument zero = doc(new Paragraph(List.of(new TextRun("A"), new Bookmark("x"), new TextRun("B"))));
        assertEquals("A-B", textOf(DocumentBookmarks.replaceContent(zero, "x", List.of(new TextRun("-")))), "a zero-width bookmark gets the content after it");
        TableCell cell = new TableCell(new Paragraph(List.of(new Bookmark("c"), new BookmarkEnd("c"))));
        PortableDocument table = DocumentBookmarks.replaceContent(doc(new TableBlock(List.of(new TableRow(cell)))), "c", List.of(new TextRun("in cell")));
        Paragraph inCell = (Paragraph) ((TableBlock) table.sections().get(0).blocks().get(0)).rows().get(0).cells().get(0).blocks().get(0);
        assertEquals(List.of("in cell"), inCell.inlines().stream().filter(TextRun.class::isInstance).map(run -> ((TextRun) run).text()).toList());
        PortableDocument blocks = doc(new Paragraph(List.of(new Bookmark("p"), new TextRun("first"))), new Paragraph(new TextRun("last")));
        assertEquals("firstbetweenlast", textOf(DocumentBookmarks.insertBlocksAfter(blocks, "p", List.of(new Paragraph(new TextRun("between"))))));
        PortableDocument across = doc(new Paragraph(List.of(new Bookmark("r"), new TextRun("a"))), new Paragraph(List.of(new TextRun("b"), new BookmarkEnd("r"))));
        assertThrows(IllegalArgumentException.class, () -> DocumentBookmarks.replaceContent(across, "missing", List.of(new TextRun("x"))));
        assertThrows(IllegalStateException.class, () -> DocumentBookmarks.replaceContent(across, "r", List.of(new TextRun("x"))));
    }

    // --- PdfViewerChecks -----------------------------------------------------------------------------------------

    private static String pdf(PdfWriteOptions options) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(PortableDocument.create().paragraph("Hello").build(), buffer, options);
        return buffer.toString(StandardCharsets.ISO_8859_1);
    }

    @Test
    void writesViewerSettings() throws IOException {
        String flags = pdf(PdfWriteOptions.DEFAULT.withViewerPreferences(PdfViewerPreferences.HIDE_TOOLBAR.or(PdfViewerPreferences.FIT_WINDOW)));
        assertTrue(flags.contains("/ViewerPreferences") && flags.contains("/HideToolbar true") && flags.contains("/FitWindow true"));
        assertTrue(!flags.contains("/HideMenubar") && !flags.contains("/CenterWindow") && !flags.contains("/FullScreen"), "flags that are not set are absent");
        assertTrue(pdf(PdfWriteOptions.DEFAULT.withPageLayout(PdfPageLayout.TWO_COLUMN_LEFT)).contains("/PageLayout /TwoColumnLeft"));
        assertTrue(pdf(PdfWriteOptions.DEFAULT.withPageLayout(PdfPageLayout.SINGLE_PAGE)).contains("/PageLayout /SinglePage"));
        assertTrue(pdf(PdfWriteOptions.DEFAULT.withPageMode(PdfPageMode.USE_OUTLINES)).contains("/PageMode /UseOutlines"));
        assertTrue(pdf(PdfWriteOptions.DEFAULT.withPageMode(PdfPageMode.USE_THUMBNAILS)).contains("/PageMode /UseThumbs"));
        String plain = pdf(PdfWriteOptions.DEFAULT);
        assertTrue(plain.contains("/ViewerPreferences") && plain.contains("/DisplayDocTitle true"));
        assertTrue(!plain.contains("/PageLayout") && !plain.contains("/PageMode") && !plain.contains("/HideToolbar"));
    }

    // --- BuilderChecks -------------------------------------------------------------------------------------------

    @Test
    void builderSnapshotsAndIsReusable() {
        PortableDocumentBuilder builder = PortableDocument.create().metadata("Title", "Author").heading("Heading", 1).paragraph("Paragraph");
        PortableDocument document = builder.build();
        builder.paragraph("later");
        assertTrue(document.sections().size() == 1 && document.sections().get(0).blocks().size() == 2, "the built document is an immutable snapshot");
        assertEquals("Title", document.metadata().title());
        assertInstanceOf(Heading.class, document.sections().get(0).blocks().get(0));
        PortableDocumentBuilder reused = PortableDocument.create().paragraph("A");
        PortableDocument first = reused.build();
        reused.paragraph("B");
        assertTrue(first.sections().get(0).blocks().size() == 1 && reused.build().sections().get(0).blocks().size() == 2);
    }

    @Test
    void builderReportsErrorsEarly() {
        assertThrows(IllegalArgumentException.class, () -> PortableDocument.create().heading("Title", 0));
        assertThrows(IllegalArgumentException.class, () -> PortableDocument.create().heading("Title", 7));
        assertThrows(NullPointerException.class, () -> PortableDocument.create().heading(null));
        assertThrows(NullPointerException.class, () -> PortableDocument.create().paragraph((String) null));
        assertThrows(NullPointerException.class, () -> PortableDocument.create().page(null));
        assertThrows(NullPointerException.class, () -> PortableDocument.create().page(PageSize.A4, PageMargins.NORMAL, null)); // C#: an undefined enum value
        assertThrows(IllegalArgumentException.class, () -> PortableDocument.create().page(new PageSize(Length.fromPoints(100), Length.fromPoints(100)), new PageMargins(Length.fromPoints(60))));
        assertThrows(IllegalArgumentException.class, () -> PortableDocument.create().image(new byte[0], ImageMediaType.PNG));
        assertThrows(IllegalArgumentException.class, () -> PortableDocument.create().image(new byte[] {1}, ImageMediaType.PNG, null, Length.ZERO, null, ImageScaleMode.ORIGINAL));
        assertThrows(ImageException.class, () -> PortableDocument.create().image(new byte[] {1, 2, 3}, ImageMediaType.PNG));
        assertThrows(ImageException.class, () -> PortableDocument.create().image(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xD9}, ImageMediaType.JPEG));
        assertThrows(RuntimeException.class, () -> PortableDocument.create().metadata(null, null, null, Arrays.asList("ok", null), null, null));
        assertThrows(NullPointerException.class, () -> PortableDocument.create().table(t -> t.row("x", null)));
        assertThrows(IllegalArgumentException.class, () -> Color.fromHex("no-hex"));
    }

    // --- HtmlChecks (the rest is in reglet-html HtmlTest) ---------------------------------------------------------

    @Test
    void htmlConvertsToOtherFormats() {
        byte[] html = "<h1>Hello</h1><p>World <b>bold</b></p><ul><li>one</li></ul>".getBytes(StandardCharsets.UTF_8);
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT, DocumentFormat.PDF)) {
            assertTrue(Packages.write(Packages.read(html, DocumentFormat.HTML), format).length > 200, "convert " + format);
        }
        assertEquals(3, Packages.read(html, DocumentFormat.HTML).sections().get(0).blocks().size());
    }

    @Test
    void htmlFormFieldsInPdfAndOdt() throws java.io.IOException {
        // ADR-0051: the fields of an HTML form become AcroForm fields without reports.
        PortableDocument form = Packages.read(("<p>Name: <input name=\"name\" value=\"Ada\"></p><p><input type=\"checkbox\" name=\"news\" checked></p>"
                + "<select name=\"country\"><option>DE</option><option selected>CH</option></select><textarea name=\"note\">a\nb</textarea>").getBytes(StandardCharsets.UTF_8), DocumentFormat.HTML);
        java.io.ByteArrayOutputStream pdf = new java.io.ByteArrayOutputStream();
        WriteResult pdfReports = DocumentWriter.write(form, pdf, DocumentFormat.PDF);
        assertTrue(pdfReports.warnings().isEmpty() && pdf.toString(StandardCharsets.ISO_8859_1).contains("/AcroForm"),
                "fields in the PDF: " + pdfReports.warnings().stream().map(WriteWarning::message).toList());

        // A box of a positioned area that holds only a field is the field's frame: the widget sits at the box.
        PortableDocument area = Packages.read(("<div style=\"position:relative;width:100mm;height:20mm\"><p style=\"position:absolute;left:0mm;top:0mm;width:20mm;height:6mm\">City:</p>"
                + "<div style=\"position:absolute;left:22mm;top:2mm;width:50mm;height:6mm\"><input name=\"city\" value=\"Hamburg\"></div></div>").getBytes(StandardCharsets.UTF_8), DocumentFormat.HTML);
        java.util.regex.Matcher match = java.util.regex.Pattern.compile("/Rect\\s*\\[([^\\]]*)\\]").matcher(new String(Packages.write(area, DocumentFormat.PDF), StandardCharsets.ISO_8859_1));
        assertTrue(match.find(), "a widget");
        double[] rect = java.util.Arrays.stream(match.group(1).trim().split(" +")).mapToDouble(Double::parseDouble).toArray();
        double areaTop = com.maganati.reglet.PageSize.A4.height().points() - 72;
        assertTrue(rect.length == 4 && Math.abs(rect[0] - (72 + 22 * 72 / 25.4)) < 0.1 && Math.abs(rect[3] - (areaTop - 2 * 72 / 25.4)) < 0.1
                && Math.abs(rect[2] - rect[0] - 50 * 72 / 25.4) < 0.1, "the widget at the box: " + java.util.Arrays.toString(rect));
        // ODT writes it as a control of the group (LibreOffice drops a control in a text box of a group) and reads it back.
        List<com.maganati.reglet.FormField> odtBack = new java.util.ArrayList<>();
        for (Block block : Packages.read(Packages.write(area, DocumentFormat.ODT), DocumentFormat.ODT).sections().get(0).blocks()) {
            List<Block> inner = block instanceof com.maganati.reglet.PositionedArea placed
                    ? placed.items().stream().flatMap(item -> item.content() != null ? item.content().stream() : java.util.stream.Stream.<Block>empty()).toList()
                    : List.of(block);
            inner.stream().filter(com.maganati.reglet.FormField.class::isInstance).map(com.maganati.reglet.FormField.class::cast).forEach(odtBack::add);
        }
        assertTrue(odtBack.size() == 1 && odtBack.get(0).name().equals("city") && "Hamburg".equals(odtBack.get(0).value()), "ODT round trip of a field in an area: " + odtBack.size());
    }

    @Test
    void htmlTableAndPageFieldsInPdf() throws java.io.IOException {
        // A column sized to its longest word keeps the word whole (it was split by rounding: "Pos" | ".").
        PortableDocument table = Packages.read("<table><tr><th>Pos.<th>B</table>".getBytes(StandardCharsets.UTF_8), DocumentFormat.HTML);
        String text = DocumentReader.readPdfPages(new ByteArrayInputStream(Packages.write(table, DocumentFormat.PDF))).get(0);
        assertTrue(text.startsWith("Pos. B"), "an AutoFit column keeps its longest word: " + text);

        // Cells over two columns size them too (all text of this table is in such cells; the columns were as narrow as
        // their padding and broke every word into letters); the empty width:0% columns stay narrow, as in a browser.
        PortableDocument spans = Packages.read(("<table><tr><th colspan=2>Kind<th style=\"width: 0%\"><th colspan=2>Reference<th style=\"width: 0%\">"
                + "<tr><td colspan=2>X1<td><td colspan=2>REFERENCE_VALUE_1<td></table>").getBytes(StandardCharsets.UTF_8), DocumentFormat.HTML);
        String spanText = DocumentReader.readPdfPages(new ByteArrayInputStream(Packages.write(spans, DocumentFormat.PDF))).get(0);
        assertTrue(spanText.contains("Reference") && spanText.contains("REFERENCE_VALUE_1"), "cells over several columns size them: " + spanText);
        // A long unbroken value over several columns breaks inside; the label beside it keeps its word whole.
        PortableDocument longValue = Packages.read(("<table><tr><td>Description<td colspan=3>" + "A".repeat(600) + "<tr><td>a<td>b<td>c<td>d</table>")
                .getBytes(StandardCharsets.UTF_8), DocumentFormat.HTML);
        String longText = DocumentReader.readPdfPages(new ByteArrayInputStream(Packages.write(longValue, DocumentFormat.PDF))).get(0);
        assertTrue(longText.startsWith("Description"), "a long value over several columns does not squeeze the label: " + longText.substring(0, Math.min(80, longText.length())));

        String html = "<p><span style=\"font-size:8pt\">Seite <span data-field=\"page\">9</span> von <span data-field=\"pages\">9</span></span></p>";
        Block footer = Packages.read(html.getBytes(StandardCharsets.UTF_8), DocumentFormat.HTML).sections().get(0).blocks().get(0);
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.of(
                new Paragraph(new TextRun("a")), new com.maganati.reglet.PageBreak(), new Paragraph(new TextRun("b"))))
                .withFooter(new com.maganati.reglet.HeaderFooter(footer)));
        List<String> pages = DocumentReader.readPdfPages(new ByteArrayInputStream(Packages.write(document, DocumentFormat.PDF)));
        assertTrue(pages.size() == 2 && pages.get(1).contains("Seite 2 von 2"), "footer fields in the PDF: " + pages);
    }
}
