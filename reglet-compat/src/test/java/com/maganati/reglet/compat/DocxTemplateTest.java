package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.BookmarkEnd;
import com.maganati.reglet.CharacterStyle;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Field;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Inline;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TableStyle;
import com.maganati.reglet.TableStyleArea;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.UnsupportedContentBehavior;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.docx.DocxDocumentWriter;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.internal.TemplatePlaceholders;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XText;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Port of DocxTemplateChecks (phase S, S02): inline and block placeholders, the body placeholder, kept styles and bands,
 * Word merge fields and regions, cloned notes, comments, drawings and tracked changes, lists, images, rows and conditions.
 */
class DocxTemplateTest {
    private static final XNamespace W = XNamespace.get("http://schemas.openxmlformats.org/wordprocessingml/2006/main");
    private static final XNamespace R = XNamespace.get("http://schemas.openxmlformats.org/officeDocument/2006/relationships");
    private static final XNamespace A = XNamespace.get("http://schemas.openxmlformats.org/drawingml/2006/main");
    private static final XNamespace NONE = XNamespace.NONE;

    // ---- Inline and block placeholders ----------------------------------------------------------------------------

    @Test
    void bindsInlinePlaceholder() {
        byte[] source = template(PortableDocument.create().paragraph(p -> p.text("Date: ").bold("{{Date}}")).build());
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bindText("Date", "1. October 2026"));
        assertFalse(written.result.hasWarnings(), "Inline binding produces no warning.");
        XDocument xml = document(written.pkg);
        assertFalse(containsText(xml, "{{Date}}"), "The placeholder is replaced.");
        assertTrue(bold(findRun(xml, "1. October 2026")), "The inserted run inherits the bold run style.");
        valid(written.pkg);
    }

    @Test
    void bindsMultipleInlineRuns() {
        byte[] source = template(PortableDocument.create().paragraph(p -> p.text("Date: ").text("{{Date}}")).build());
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bindInlines("Date", List.of(new TextRun("1. "), new TextRun("October").withBold(true))));
        XDocument xml = document(written.pkg);
        assertFalse(containsText(xml, "{{Date}}"), "The placeholder is replaced.");
        assertTrue(containsText(xml, "1.") && containsText(xml, "October"), "Both runs are present.");
        assertTrue(bold(findRun(xml, "October")), "The second run is bold.");
        valid(written.pkg);
    }

    @Test
    void bindsPlaceholderSplitAcrossRuns() {
        // Word/LibreOffice often split placeholders arbitrarily across several runs.
        byte[] source = template(PortableDocument.create().paragraph(p -> p.text("Date: ").text("{{Da").bold("te}}")).build());
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bindText("Date", "1. October"));
        XDocument xml = document(written.pkg);
        assertFalse(containsText(xml, "{{"), "A placeholder split across runs is replaced.");
        assertTrue(containsText(xml, "October"), "The inserted text is present.");
        valid(written.pkg);
    }

    @Test
    void bindsBlockPlaceholderWithStyle() {
        byte[] source = template(PortableDocument.create().heading("{{Title}}", 1).build());
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bind("Title", new Paragraph(new TextRun("New title"))));
        XDocument xml = document(written.pkg);
        assertFalse(containsText(xml, "{{Title}}"), "The placeholder is replaced.");
        XElement paragraph = xml.root().descendants(W.name("p")).stream().filter(p -> p.value().contains("New title")).findFirst().orElseThrow();
        XElement style = child(child(paragraph, "pPr"), "pStyle");
        assertEquals("Heading1", style == null ? null : style.attributeValue(W.name("val")), "The inserted paragraph inherits the template's heading style.");
        valid(written.pkg);
    }

    @Test
    void bindsBodyPlaceholder() {
        byte[] source = template(PortableDocument.create().paragraph("header text").paragraph("{{Content}}").paragraph("Footer text").build());
        Written written = write(PortableDocument.create().paragraph("First").paragraph("Second").build(), DocumentTemplate.fromBytes(source).body("Content"));
        String body = Packages.readText(written.pkg, "word/document.xml");
        assertFalse(body.contains("{{Content}}"), "The body placeholder is replaced.");
        assertTrue(body.contains("First") && body.contains("Second"), "Both paragraphs are inserted.");
        assertTrue(body.indexOf("header text") < body.indexOf("First") && body.indexOf("First") < body.indexOf("Footer text"),
                "The content stands between header and footer text.");
        valid(written.pkg);
    }

    @Test
    void bindsBodyPlaceholderPerSection() {
        byte[] source = template(new PortableDocument(new DocumentMetadata(), List.of(new Section(t("{{Content}}")), new Section(t("{{Content}}")))));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), List.of(new Section(t("FirstSection")), new Section(t("SecondSection"))));
        Written written = write(document, DocumentTemplate.fromBytes(source).body("Content"));
        List<XElement> children = document(written.pkg).root().element(W.name("body")).elements();
        int breakIndex = -1;
        for (int index = 0; index < children.size(); index++) {
            XElement child = children.get(index);
            if (child.name().equals(W.name("p")) && child(child(child, "pPr"), "sectPr") != null) {
                breakIndex = index;
                break;
            }
        }
        assertTrue(breakIndex >= 0, "The template keeps its section break.");
        String first = children.subList(0, breakIndex + 1).stream().map(DocxTemplateTest::text).collect(Collectors.joining());
        String second = children.subList(breakIndex + 1, children.size()).stream().map(DocxTemplateTest::text).collect(Collectors.joining());
        assertTrue(first.contains("FirstSection") && !first.contains("SecondSection"), "The first model section is bound into the first template section.");
        assertTrue(second.contains("SecondSection") && !second.contains("FirstSection"), "The second model section is bound into the second template section.");
        assertFalse(warned(written.result, message -> message.contains("merged into one area")), "One body placeholder per section is not reported as merged.");
        valid(written.pkg);
    }

    @Test
    void mergesBodyWhenSectionsDoNotMatch() {
        byte[] source = template(new PortableDocument(new DocumentMetadata(), List.of(new Section(t("{{Content}}")), new Section(t("Static second section")))));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), List.of(new Section(t("FirstSection")), new Section(t("SecondSection"))));
        Written written = write(document, DocumentTemplate.fromBytes(source).body("Content"));
        String body = Packages.readText(written.pkg, "word/document.xml");
        assertTrue(body.contains("FirstSection") && body.contains("SecondSection"), "Both model sections go into the single body placeholder.");
        assertTrue(warned(written.result, message -> message.contains("merged into one area")), "The merged content is reported.");
        valid(written.pkg);
    }

    @Test
    void appendsWithoutBodyPlaceholder() {
        byte[] source = template(PortableDocument.create().paragraph("Template").build());
        Written written = write(PortableDocument.create().paragraph("Appended").build(), DocumentTemplate.fromBytes(source));
        String body = Packages.readText(written.pkg, "word/document.xml");
        assertTrue(body.contains("Template") && body.contains("Appended") && body.indexOf("Template") < body.indexOf("Appended"),
                "The document content is appended after the template text.");
        valid(written.pkg);
    }

    @Test
    void preservesTemplateParts() {
        byte[] source = template(new PortableDocument(new DocumentMetadata(), new Section(t("{{Content}}")).withHeader(new HeaderFooter(t("Letterhead")))));
        Written written = write(PortableDocument.create().paragraph("Text").build(), DocumentTemplate.fromBytes(source).body("Content"));
        assertTrue(Packages.hasPart(written.pkg, "word/header1.xml"), "The template's header is preserved.");
        assertTrue(Packages.readText(written.pkg, "word/header1.xml").contains("Letterhead"), "The header text is preserved.");
        assertTrue(Packages.readText(written.pkg, "word/styles.xml").contains("Heading1"), "The template's styles are preserved.");
        valid(written.pkg);
    }

    // ---- Bands ----------------------------------------------------------------------------------------------------

    @Test
    void bindsHeadersAndFooters() {
        Section section = new Section(t("Body")).withHeader(new HeaderFooter(new Paragraph(List.<Inline>of(new TextRun("{{Na"), new TextRun("me}}")))))
                .withFooter(new HeaderFooter(t("{{Image}}")));
        byte[] source = template(new PortableDocument(new DocumentMetadata(), section));
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bindText("Name", "Ada").bind("Image", new ImageBlock(TestImages.headerOnlyPng(24, 12), ImageMediaType.PNG)));
        assertTrue(Packages.readText(written.pkg, "word/header1.xml").contains("Ada"), "A split header placeholder is bound.");
        assertTrue(Packages.readText(written.pkg, "word/footer1.xml").contains("drawing"), "A footer block image is inserted.");
        assertTrue(Packages.readText(written.pkg, "word/_rels/footer1.xml.rels").contains("media/image"), "Footer images have their own relationship.");
        assertFalse(written.result.hasWarnings(), messages(written.result));
        valid(written.pkg);
    }

    @Test
    void bindsFirstAndEvenBands() {
        Section section = new Section(t("Body")).withHeader(new HeaderFooter(t("{{Default}}"))).withFirstHeader(new HeaderFooter(t("{{First}}")))
                .withEvenHeader(new HeaderFooter(t("{{Even}}"))).withFooter(new HeaderFooter(t("{{DefaultFooter}}")))
                .withFirstFooter(new HeaderFooter(t("{{FirstFooter}}"))).withEvenFooter(new HeaderFooter(t("{{EvenFooter}}")));
        byte[] source = template(new PortableDocument(new DocumentMetadata(), section));
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bindText("Default", "Alpha").bindText("First", "Beta").bindText("Even", "Gamma")
                .bindText("DefaultFooter", "Delta").bindText("FirstFooter", "Epsilon").bindText("EvenFooter", "Zeta"));
        assertFalse(written.result.hasWarnings(), messages(written.result));
        String bands = bands(written.pkg);
        for (String text : List.of("Alpha", "Beta", "Gamma", "Delta", "Epsilon", "Zeta")) {
            assertTrue(bands.contains(text), "The bound text '" + text + "' is present in a band.");
        }
        assertFalse(bands.contains("{{"), "No band placeholder remains.");
        valid(written.pkg);
    }

    @Test
    void bindsTableAndRepeatedRegionInBands() {
        HeaderFooter header = new HeaderFooter(List.of(new TableBlock(List.of(new TableRow(new TableCell("{{Cell}}")))), t("{{Repeat:Rows}}"), t("{{Name}}"), t("{{EndRepeat}}")));
        byte[] source = template(new PortableDocument(new DocumentMetadata(), new Section(t("Body")).withHeader(header)));
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bindText("Cell", "CellValue").repeatRegion("Rows", rows("Name", "Alice", "Bob")));
        assertFalse(written.result.hasWarnings(), messages(written.result));
        String bands = bands(written.pkg);
        assertTrue(bands.contains("CellValue"), "A table cell placeholder in a band is bound.");
        assertTrue(bands.contains("Alice") && bands.contains("Bob"), "A repeated region in a band is expanded.");
        assertFalse(bands.contains("{{"), "No band placeholder remains.");
        valid(written.pkg);
    }

    @Test
    void bindsHyperlinksInBodyAndBands() {
        Section section = new Section(new Paragraph(List.<Inline>of(new TextRun("{{BodyLink}} "), new TextRun("{{Internal}}"))))
                .withHeader(new HeaderFooter(t("{{HeaderLink}}")));
        byte[] source = template(new PortableDocument(new DocumentMetadata(), section));
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bind("BodyLink", new Hyperlink("https://body.example/", "body"))
                .bind("Internal", new Hyperlink("#Target", "jump")).bind("HeaderLink", new Hyperlink("https://header.example/", "header")));
        assertFalse(written.result.hasWarnings(), messages(written.result));
        String body = Packages.readText(written.pkg, "word/document.xml");
        String header = Packages.readText(written.pkg, "word/header1.xml");
        String bodyRels = Packages.readText(written.pkg, "word/_rels/document.xml.rels");
        String headerRels = Packages.readText(written.pkg, "word/_rels/header1.xml.rels");
        assertTrue(body.contains("w:hyperlink") && bodyRels.contains("https://body.example/"), "A body hyperlink has its relationship.");
        assertTrue(body.contains("w:anchor=\"Target\""), "An internal body link uses w:anchor.");
        assertFalse(bodyRels.contains("#Target"), "An internal link needs no relationship.");
        assertTrue(header.contains("w:hyperlink") && headerRels.contains("https://header.example/"), "A header hyperlink has its own relationship.");
        valid(written.pkg);
    }

    // ---- Word merge fields and native regions ---------------------------------------------------------------------

    @Test
    void bindsWordMergeFields() {
        Section section = new Section(new Paragraph(List.<Inline>of(new TextRun("Hello "), new Field(" MERGEFIELD Name ", "«Name»"), new TextRun("; "),
                new Field(" MERGEFIELD Unknown ", "«Unknown»"), new TextRun("; "), new Field(" MERGEFIELD Name \\* Roman ", "«Name»"), new TextRun("; "),
                new Field(" MERGEFIELD EmptyResult "), new TextRun("; {{NewField}}"))))
                .withHeader(new HeaderFooter(new Paragraph(new Field(" MERGEFIELD Name ", "«Name»")))).withFooter(new HeaderFooter(t("simple")));
        byte[] source = template(new PortableDocument(new DocumentMetadata(), section));
        source = modify(source, "word/document.xml", xml -> {
            XElement instruction = xml.root().descendants(W.name("instrText")).get(0);
            instruction.setValue(" MERGE");
            instruction.parent().addAfterSelf(new XElement(W.name("r"), new XElement(W.name("instrText"), "FIELD Name ")));
        });
        source = modify(source, "word/footer1.xml", xml -> xml.root().descendants(W.name("r")).get(0).replaceWith(new XElement(W.name("fldSimple"),
                new XAttribute(W.name("instr"), " MERGEFIELD \"Full Name\" \\* MERGEFORMAT "),
                new XElement(W.name("r"), new XElement(W.name("rPr"), new XElement(W.name("b"))), new XElement(W.name("t"), "«Full Name»")))));
        DocumentTemplate template = DocumentTemplate.fromBytes(source).bindText("name", "{{literal}}").bindText("Full Name", "Ada").bindText("EmptyResult", "set")
                .bind("NewField", new Field(" MERGEFIELD Name ", "inserted"));
        Written written = write(empty(), template);
        XDocument body = document(written.pkg);
        String text = text(body.root());
        assertTrue(text.contains("Hello {{literal}}") && text.contains("set"), "DOCX: complex fields are replaced without interpreting values as placeholders.");
        assertTrue(body.root().descendants(W.name("instrText")).size() == 3 && text.contains("inserted"), "DOCX: missing, unsupported and newly inserted fields remain intact.");
        assertTrue(written.result.warnings().size() >= 2, "DOCX: unbound and unsupported merge fields are reported.");
        assertTrue(Packages.readText(written.pkg, "word/header1.xml").contains("{{literal}}"), "DOCX: complex merge fields in headers are bound.");
        XDocument footer = XDocument.parse(Packages.readText(written.pkg, "word/footer1.xml"));
        assertTrue(bold(findRun(footer, "Ada")), "DOCX: simple merge fields preserve their run style.");
        assertTrue(footer.root().descendants(W.name("fldSimple")).isEmpty(), "DOCX: bound simple fields are replaced.");
        valid(written.pkg);
        assertThrows(UnsupportedFeatureException.class, () -> write(empty(), DocxWriteOptions.DEFAULT.withTemplate(template).withUnsupportedContent(UnsupportedContentBehavior.FAIL)),
                "DOCX: unsupported merge fields fail in strict mode.");
    }

    @Test
    void bindsNativeWordRegions() {
        byte[] source = template(document(t("Title"), new Paragraph(new Field(" MERGEFIELD TableStart:Rows \\* MERGEFORMAT ", "")), t("{{Name}}"),
                new Paragraph(new Field(" MERGEFIELD TableEnd:Rows ", "")), t("Footer")));
        Written written = write(empty(), DocumentTemplate.fromBytes(source).repeatRegion("Rows", rows("Name", "Alice", "Bob")));
        assertFalse(written.result.hasWarnings(), messages(written.result));
        String text = text(document(written.pkg).root());
        assertTrue(text.contains("Title") && text.contains("Footer"), "The surrounding paragraphs survive.");
        assertTrue(text.contains("Alice") && text.contains("Bob"), "The native paragraph region is expanded.");
        assertTrue(!text.contains("TableStart") && !text.contains("TableEnd") && !text.contains("{{"), "The native region markers are removed.");
        valid(written.pkg);
    }

    @Test
    void bindsNativeWordRegionInTable() {
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell("Name"), new TableCell("Qty")).withHeader(true),
                new TableRow(new TableCell(new Paragraph(new Field(" MERGEFIELD TableStart:Rows \\* MERGEFORMAT ", ""))), new TableCell("{{Name}}"), new TableCell("{{Qty}}"),
                        new TableCell(new Paragraph(new Field(" MERGEFIELD TableEnd:Rows ", ""))))));
        byte[] source = template(document(table, t("After")));
        Written written = write(empty(), DocumentTemplate.fromBytes(source).repeatRegion("Rows", List.of(Map.of("Name", "Alice", "Qty", "3"), Map.of("Name", "Bob", "Qty", "5"))));
        assertFalse(written.result.hasWarnings(), messages(written.result));
        XDocument xml = document(written.pkg);
        assertEquals(3, xml.root().descendants(W.name("tr")).size(), "The table region repeats the row once per data row.");
        String text = text(xml.root());
        assertTrue(text.contains("Alice") && text.contains("Bob") && text.contains("3") && text.contains("5"), "The table values are bound.");
        assertTrue(!text.contains("TableStart") && !text.contains("TableEnd") && !text.contains("{{"), "The native region markers are removed.");
        valid(written.pkg);
    }

    @Test
    void bindsContentControlInRepeatedRegion() {
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell("Name")).withHeader(true), new TableRow(new TableCell("{{Repeat:Rows}}")),
                new TableRow(new TableCell("{{Name}}")), new TableRow(new TableCell("{{EndRepeat}}"))));
        // Word writes a content control around the repeated field; the binder must clone it with a fresh w:id.
        byte[] source = modify(template(document(table)), "word/document.xml", xml -> {
            XElement paragraph = paragraphWith(xml, "{{Name}}");
            List<XElement> runs = paragraph.elements(W.name("r"));
            assertEquals(1, runs.size());
            XElement run = runs.get(0);
            run.remove();
            paragraph.add(new XElement(W.name("sdt"), new XElement(W.name("sdtPr"), new XElement(W.name("id"), new XAttribute(W.name("val"), "42"))),
                    new XElement(W.name("sdtContent"), run)));
        });
        Written written = write(empty(), DocumentTemplate.fromBytes(source).repeatRegion("Rows", rows("Name", "Alice", "Bob")));
        assertFalse(written.result.hasWarnings(), messages(written.result));
        XDocument xml = document(written.pkg);
        List<XElement> controls = xml.root().descendants(W.name("sdt"));
        assertEquals(2, controls.size(), "The content control is cloned for both data rows.");
        assertEquals(2, controls.stream().map(control -> child(child(control, "sdtPr"), "id").attributeValue(W.name("val"))).distinct().count(),
                "Each cloned content control has a fresh ID.");
        String text = text(xml.root());
        assertTrue(text.contains("Alice") && text.contains("Bob"), "The repeated values are bound.");
        valid(written.pkg);
    }

    // ---- Cloned content in repeated regions -----------------------------------------------------------------------

    @Test
    void clonesBookmarkRangeAcrossParagraphs() {
        byte[] source = template(document(t("{{Repeat:Rows}}"), new Paragraph(List.<Inline>of(new Bookmark("Range"), new TextRun("first"))),
                new Paragraph(List.<Inline>of(new TextRun("second"), new BookmarkEnd("Range"))), t("{{EndRepeat}}")));
        Written written = write(empty(), DocumentTemplate.fromBytes(source).repeatRegion("Rows", rows("Name", "one", "two")));
        assertFalse(written.result.hasWarnings(), messages(written.result));
        XDocument xml = document(written.pkg);
        List<String> starts = values(xml.root().descendants(W.name("bookmarkStart")), W.name("name"));
        assertTrue(starts.size() == 2 && xml.root().descendants(W.name("bookmarkEnd")).size() == 2, "The bookmark range is cloned for both rows.");
        assertEquals(2, new HashSet<>(starts).size(), "Each clone has a distinct bookmark name.");
        assertTrue(containsText(xml, "first") && containsText(xml, "second"), "Both paragraphs of the region are cloned.");
        valid(written.pkg);
    }

    @Test
    void clonesComplexDrawingInRegion() {
        XNamespace wp = XNamespace.get("http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing");
        XNamespace wps = XNamespace.get("http://schemas.microsoft.com/office/word/2010/wordprocessingShape");
        byte[] source = modify(template(region()), "word/document.xml", xml -> {
            XElement text = new XElement(W.name("txbxContent"), new XElement(W.name("p"), new XElement(W.name("r"), new XElement(W.name("t"), "Box"))));
            XElement shape = new XElement(wps.name("wsp"), new XElement(wps.name("cNvPr"), new XAttribute(NONE.name("id"), "8"), new XAttribute(NONE.name("name"), "textbox")),
                    new XElement(wps.name("txbx"), text));
            XElement graphic = new XElement(A.name("graphic"), new XElement(A.name("graphicData"), new XAttribute(NONE.name("uri"), "http://schemas.microsoft.com/office/word/2010/wordprocessingShape"), shape));
            XElement drawing = new XElement(W.name("drawing"), new XElement(wp.name("inline"),
                    new XElement(wp.name("docPr"), new XAttribute(NONE.name("id"), "7"), new XAttribute(NONE.name("name"), "shape")), graphic));
            paragraphWith(xml, "{{Name}}").add(new XElement(W.name("r"), drawing));
        });
        Written written = write(empty(), DocumentTemplate.fromBytes(source).repeatRegion("Rows", rows("Name", "one", "two")));
        assertFalse(written.result.hasWarnings(), messages(written.result));
        XDocument xml = document(written.pkg);
        assertEquals(2, xml.root().descendants(W.name("drawing")).size(), "The complex drawing is cloned for both rows.");
        List<String> ids = values(xml.root().descendants().stream()
                .filter(element -> element.name().equals(wp.name("docPr")) || element.name().localName().equals("cNvPr")).toList(), NONE.name("id"));
        assertTrue(ids.size() == 4 && new HashSet<>(ids).size() == 4, "Every docPr and cNvPr of the clones has its own id: " + ids);
        assertTrue(containsText(xml, "Box") && containsText(xml, "one") && containsText(xml, "two"), "The drawing and the row values are both present.");
        valid(written.pkg);
    }

    @Test
    void clonesTrackedChangesInRegion() {
        byte[] source = modify(template(region()), "word/document.xml", xml -> paragraphWith(xml, "{{Name}}").add(
                new XElement(W.name("ins"), new XAttribute(W.name("id"), "5"), new XAttribute(W.name("author"), "Author"), new XAttribute(W.name("date"), "2020-01-01T00:00:00Z"),
                        new XElement(W.name("r"), new XElement(W.name("t"), "inserted"))),
                new XElement(W.name("del"), new XAttribute(W.name("id"), "6"), new XAttribute(W.name("author"), "Author"), new XAttribute(W.name("date"), "2020-01-01T00:00:00Z"),
                        new XElement(W.name("r"), new XElement(W.name("delText"), "deleted")))));
        Written written = write(empty(), DocumentTemplate.fromBytes(source).repeatRegion("Rows", rows("Name", "one", "two")));
        assertFalse(written.result.hasWarnings(), messages(written.result));
        XDocument xml = document(written.pkg);
        assertTrue(xml.root().descendants(W.name("ins")).size() == 2 && xml.root().descendants(W.name("del")).size() == 2, "The tracked changes are cloned for both rows.");
        List<String> ids = values(xml.root().descendants().stream().filter(element -> element.name().equals(W.name("ins")) || element.name().equals(W.name("del"))).toList(), W.name("id"));
        assertTrue(ids.size() == 4 && new HashSet<>(ids).size() == 4, "Each cloned tracked change has its own revision id.");
        assertTrue(containsText(xml, "inserted") && containsText(xml, "one") && containsText(xml, "two"), "The inserted text and both row values are present.");
        valid(written.pkg);
    }

    @Test
    void clonesFootnoteInRegion() {
        byte[] source = template(document(t("{{Repeat:Rows}}"), new Paragraph(List.<Inline>of(new TextRun("{{Name}}"),
                new Footnote(new Paragraph(List.<Inline>of(new Bookmark("NoteTarget"), new TextRun("Note text")))))), t("{{EndRepeat}}")));
        Written written = write(empty(), DocumentTemplate.fromBytes(source).repeatRegion("Rows", rows("Name", "one", "two")));
        assertFalse(written.result.hasWarnings(), messages(written.result));
        XDocument xml = document(written.pkg);
        List<String> references = values(xml.root().descendants(W.name("footnoteReference")), W.name("id"));
        assertTrue(references.size() == 2 && new HashSet<>(references).size() == 2, "Both rows have their own footnote reference.");
        XDocument notes = XDocument.parse(Packages.readText(written.pkg, "word/footnotes.xml"));
        List<String> noteIds = values(notes.root().descendants(W.name("footnote")), W.name("id"));
        assertTrue(noteIds.contains("1") && noteIds.contains("2"), "The template's note and the cloned note are both present.");
        assertEquals(2, countText(notes, "Note text"), "The note body is duplicated once per row.");
        List<String> names = values(notes.root().descendants(W.name("bookmarkStart")), W.name("name"));
        assertTrue(names.size() == 2 && new HashSet<>(names).size() == 2, "A bookmark inside the note gets a unique name in the clone.");
        List<String> bookmarkIds = values(Stream.concat(notes.root().descendants(W.name("bookmarkStart")).stream(), notes.root().descendants(W.name("bookmarkEnd")).stream()).toList(), W.name("id"));
        assertTrue(bookmarkIds.size() == 4 && new HashSet<>(bookmarkIds).size() == 2, "The copied note bookmark has its own start/end id pair.");
        assertTrue(containsText(xml, "one") && containsText(xml, "two"), "The row values are bound.");
        valid(written.pkg);
    }

    @Test
    void clonesNestedNoteInRegion() {
        Footnote outer = new Footnote(new Paragraph(List.<Inline>of(new TextRun("outer "), new Footnote(t("inner")))));
        byte[] source = template(document(t("{{Repeat:Rows}}"), new Paragraph(List.<Inline>of(new TextRun("{{Name}}"), outer)), t("{{EndRepeat}}")));
        Written written = write(empty(), DocumentTemplate.fromBytes(source).repeatRegion("Rows", rows("Name", "one", "two")));
        assertFalse(written.result.hasWarnings(), messages(written.result));
        XDocument notes = XDocument.parse(Packages.readText(written.pkg, "word/footnotes.xml"));
        assertTrue(countText(notes, "outer ") == 2 && countText(notes, "inner") == 2, "The outer and the nested note body are duplicated for both rows.");
        List<String> nested = values(notes.root().descendants(W.name("footnoteReference")), W.name("id"));
        assertTrue(nested.size() == 2 && new HashSet<>(nested).size() == 2, "The nested note references also get their own ids.");
        List<String> noteIds = values(notes.root().descendants(W.name("footnote")), W.name("id"));
        assertEquals(noteIds.size(), new HashSet<>(noteIds).size(), "The notes part has no duplicate note ids.");
        assertEquals(2, new HashSet<>(values(document(written.pkg).root().descendants(W.name("footnoteReference")), W.name("id"))).size(),
                "Both rows reference their own outer note.");
        valid(written.pkg);
    }

    @Test
    void clonesNoteCommentInRegion() {
        byte[] source = template(document(t("{{Repeat:Rows}}"), new Paragraph(List.<Inline>of(new TextRun("{{Name}}"), new Footnote(t("Note text")))), t("{{EndRepeat}}")));
        source = modify(addCommentsPart(source), "word/footnotes.xml", notes -> {
            XElement note = notes.root().descendants(W.name("footnote")).stream().filter(item -> "1".equals(item.attributeValue(W.name("id")))).findFirst().orElseThrow();
            List<XElement> paragraphs = note.elements(W.name("p"));
            paragraphs.get(paragraphs.size() - 1).add(commentReference());
        });
        Written written = write(empty(), DocumentTemplate.fromBytes(source).repeatRegion("Rows", rows("Name", "one", "two")));
        assertFalse(written.result.hasWarnings(), messages(written.result));
        XDocument comments = XDocument.parse(Packages.readText(written.pkg, "word/comments.xml"));
        List<String> commentIds = values(comments.root().descendants(W.name("comment")), W.name("id"));
        assertTrue(commentIds.size() == 2 && new HashSet<>(commentIds).size() == 2, "The note comment is duplicated with a fresh id.");
        assertEquals(2, countText(comments, "A comment"), "The comment body is duplicated once per note.");
        List<String> noteComments = values(XDocument.parse(Packages.readText(written.pkg, "word/footnotes.xml")).root().descendants(W.name("commentReference")), W.name("id"));
        assertTrue(noteComments.size() == 2 && new HashSet<>(noteComments).size() == 2, "Both notes point at their own comment.");
        assertEquals(2, new HashSet<>(values(document(written.pkg).root().descendants(W.name("footnoteReference")), W.name("id"))).size(), "Both rows reference their own note.");
        valid(written.pkg);
    }

    @Test
    void clonesCommentInRepeatedRegion() {
        byte[] source = modify(addCommentsPart(template(region())), "word/document.xml", xml -> paragraphWith(xml, "{{Name}}").add(commentReference()));
        Written written = write(empty(), DocumentTemplate.fromBytes(source).repeatRegion("Rows", rows("Name", "one", "two")));
        assertFalse(written.result.hasWarnings(), messages(written.result));
        XDocument comments = XDocument.parse(Packages.readText(written.pkg, "word/comments.xml"));
        List<String> commentIds = values(comments.root().descendants(W.name("comment")), W.name("id"));
        assertTrue(commentIds.size() == 2 && new HashSet<>(commentIds).size() == 2, "The comment is duplicated with a fresh id.");
        assertEquals(2, countText(comments, "A comment"), "The comment body is present twice.");
        XDocument xml = document(written.pkg);
        List<String> references = values(xml.root().descendants(W.name("commentReference")), W.name("id"));
        assertTrue(references.size() == 2 && new HashSet<>(references).size() == 2, "Both clones point at their own comment.");
        assertTrue(containsText(xml, "one") && containsText(xml, "two"), "The row values are bound.");
        valid(written.pkg);
    }

    @Test
    void reportsSectionInRepeatedRegion() {
        byte[] source = modify(template(region()), "word/document.xml", xml -> {
            XElement paragraph = paragraphWith(xml, "{{Name}}");
            XElement properties = child(paragraph, "pPr");
            if (properties == null) {
                properties = new XElement(W.name("pPr"));
                paragraph.addFirst(properties);
            }
            properties.add(new XElement(W.name("sectPr"), new XElement(W.name("pgSz"), new XAttribute(W.name("w"), "11906"), new XAttribute(W.name("h"), "16838"))));
        });
        Written written = write(empty(), DocumentTemplate.fromBytes(source).repeatRegion("Rows", rows("Name", "one", "two")));
        assertTrue(warned(written.result, message -> message.contains("cannot safely be duplicated")), "A section break in a repeated region is reported: " + messages(written.result));
        XDocument xml = document(written.pkg);
        assertEquals(1, xml.root().descendants(W.name("p")).stream().filter(p -> p.value().contains("{{Name}}")).count(), "The section-bearing paragraph is not duplicated.");
        assertTrue(!containsText(xml, "one") && !containsText(xml, "two"), "The region is left unexpanded.");
        valid(written.pkg);
    }

    // ---- Merge field switches -------------------------------------------------------------------------------------

    @Test
    void formatsWordMergeFields() {
        byte[] source = template(document(new Paragraph(List.<Inline>of(new Field(" MERGEFIELD Name \\* Upper \\* MERGEFORMAT ", "old"), new TextRun("/"),
                new Field(" MERGEFIELD Name \\* Lower ", "old"), new TextRun("/"), new Field(" MERGEFIELD Mixed \\* Upper ", "keep"), new TextRun("/"),
                new Field(" MERGEFIELD Name \\* Upper \\* Lower ", "conflict")))));
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bindInlines("Name", List.of(new TextRun("Ada ").withBold(true), new TextRun("Lovelace").withItalic(true)))
                .bindInlines("Mixed", List.of(new TextRun("text"), new PageNumberField())));
        XDocument xml = document(written.pkg);
        assertTrue(bold(findRun(xml, "ADA ")), "DOCX: upper case preserves the formatting of each input run.");
        assertNotNull(child(child(findRun(xml, "LOVELACE"), "rPr"), "i"), "DOCX: upper case preserves italic formatting.");
        assertTrue(containsText(xml, "ada ") && containsText(xml, "lovelace"), "DOCX: lower case applies to each input run.");
        assertTrue(xml.root().descendants(W.name("instrText")).size() == 2 && containsText(xml, "keep") && containsText(xml, "conflict"),
                "DOCX: non-text and conflicting formatting switches remain unchanged.");
        assertTrue(warned(written.result, message -> message.contains("unsupported formatting")), "DOCX: unsupported formatting is reported.");
    }

    @Test
    void formatsAdditionalWordMergeSwitches() {
        byte[] source = template(document(new Paragraph(List.<Inline>of(new Field(" MERGEFIELD Name \\* Caps ", "old"), new TextRun("|"),
                new Field(" MERGEFIELD Name \\* FirstCap ", "old"), new TextRun("|"), new Field(" MERGEFIELD Name \\* CHARFORMAT \\v \\h ", "old")))));
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bindText("Name", "ada lovelace"));
        assertFalse(written.result.hasWarnings(), messages(written.result));
        XDocument xml = document(written.pkg);
        assertTrue(containsText(xml, "Ada Lovelace"), "DOCX: \\* Caps capitalizes each word.");
        assertTrue(containsText(xml, "Ada lovelace"), "DOCX: \\* FirstCap uppercases only the first letter.");
        assertTrue(containsText(xml, "ada lovelace"), "DOCX: CHARFORMAT and \\v/\\h are accepted without changing the text.");
        assertFalse(containsText(xml, "MERGEFIELD"), "DOCX: all three fields are bound.");
    }

    @Test
    void formatsNumericWordMergeFields() {
        byte[] source = template(document(new Paragraph(List.<Inline>of(new Field(" MERGEFIELD Amount \\# \"#,##0.00\" ", "old"), new TextRun("|"),
                new Field(" MERGEFIELD Ratio \\# \"0.0%\" ", "old"), new TextRun("|"), new Field(" MERGEFIELD Count \\# \"000\" ", "old"), new TextRun("|"),
                new Field(" MERGEFIELD Count \\# \"$#,##0.00\" ", "old"), new TextRun("|"), new Field(" MERGEFIELD Invalid \\# \"0.00\" ", "old")))));
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bindText("Amount", "1234.5").bindText("Ratio", "0.125").bindText("Count", "7").bindText("Invalid", "abc"));
        XDocument xml = document(written.pkg);
        assertTrue(containsText(xml, "1,234.50"), "DOCX: \\# applies grouping and decimals.");
        assertTrue(containsText(xml, "0.1%"), "DOCX: \\# prints a percent sign without scaling, as Word does.");
        assertTrue(containsText(xml, "007"), "DOCX: \\# pads with zeros.");
        assertTrue(containsText(xml, "$7.00"), "DOCX: \\# keeps a literal prefix.");
        assertTrue(warned(written.result, message -> message.contains("numeric picture")), "DOCX: a numeric picture on non-numeric text is reported.");
        assertTrue(xml.root().descendants(W.name("instrText")).size() == 1 && containsText(xml, "old"), "DOCX: the unsupported numeric field remains unchanged.");
    }

    @Test
    void addsConditionalWordMergeText() {
        byte[] source = template(document(new Paragraph(List.<Inline>of(new Field(" MERGEFIELD City \\b \"City: \" \\f \", \" ", "old"), new TextRun("|"),
                new Field(" MERGEFIELD Empty \\b \"before\" \\f \"after\" ", "old"), new TextRun("|"),
                new Field(" MERGEFIELD City \\b \"before\" \\b \"again\" ", "duplicate"), new TextRun("|"), new Field(" MERGEFIELD City \\f \"!\" \\* Upper ", "combined")))));
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bindInlines("City", List.of(new TextRun("Ber").withBold(true), new TextRun("lin").withItalic(true)))
                .bindText("Empty", ""));
        XDocument xml = document(written.pkg);
        assertEquals("City: Berlin, ||duplicate|combined", text(xml.root()), "DOCX: before and after text is conditional on a nonempty value.");
        assertTrue(bold(findRun(xml, "Ber")) && child(child(findRun(xml, "lin"), "rPr"), "i") != null, "DOCX: the merged value keeps its formatting.");
        assertTrue(xml.root().descendants(W.name("instrText")).size() == 2 && written.result.hasWarnings(), "DOCX: duplicate and combined unsupported switches are preserved and reported.");
    }

    @Test
    void bindsNestedSimpleWordField() {
        byte[] source = modify(template(PortableDocument.create().paragraph("placeholder").build()), "word/document.xml", xml -> {
            XElement paragraph = xml.root().descendants(W.name("p")).get(0);
            paragraph.removeNodes();
            paragraph.add(fldChar("begin"), instr(" IF "),
                    new XElement(W.name("fldSimple"), new XAttribute(W.name("instr"), "MERGEFIELD Name"), new XElement(W.name("r"), new XElement(W.name("t"), "original"))), fldChar("end"));
        });
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bindText("Name", "changed"));
        XDocument xml = document(written.pkg);
        assertTrue(xml.root().descendants(W.name("fldSimple")).isEmpty() && containsText(xml, "changed"), "DOCX: a MERGEFIELD nested in an outer field is bound.");
        assertFalse(warned(written.result, message -> message.contains("nested") || message.contains("unsupported")), "DOCX: binding a nested simple MERGEFIELD produces no warning.");
        valid(written.pkg);
    }

    @Test
    void bindsNestedComplexWordField() {
        byte[] source = modify(template(PortableDocument.create().paragraph("placeholder").build()), "word/document.xml", xml -> {
            XElement paragraph = xml.root().descendants(W.name("p")).get(0);
            paragraph.removeNodes();
            paragraph.add(fldChar("begin"), instr(" IF "), fldChar("begin"), instr(" MERGEFIELD Name "), fldChar("separate"), run("old"), fldChar("end"),
                    instr(" = \"M\" \"Mr\" \"Ms\" "), fldChar("separate"), run("Ms"), fldChar("end"));
        });
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bindText("Name", "M"));
        XDocument xml = document(written.pkg);
        assertTrue(xml.root().descendants(W.name("fldChar")).size() == 3
                        && xml.root().descendants(W.name("instrText")).stream().noneMatch(text -> text.value().contains("MERGEFIELD")),
                "DOCX: a nested complex MERGEFIELD is bound while the outer IF field remains.");
        assertTrue(containsText(xml, "M") && containsText(xml, "Ms"), "DOCX: the bound value and the outer result are present.");
        assertFalse(warned(written.result, message -> message.contains("MERGEFIELD")), "DOCX: binding a nested complex MERGEFIELD produces no warning.");
        valid(written.pkg);
    }

    // ---- Lists, images, rows --------------------------------------------------------------------------------------

    @Test
    void bindsListInBlockContent() {
        byte[] source = template(PortableDocument.create().paragraph("{{List}}").build());
        ListBlock list = Lists.list(ListKind.BULLET, List.of(new ListItem(t("one")), new ListItem(t("two"))));
        Written written = write(Lists.withList(empty(), list), DocumentTemplate.fromBytes(source).bind("List", list));
        String body = Packages.readText(written.pkg, "word/document.xml");
        assertTrue(body.contains("w:numPr"), "The list uses numbering.");
        assertTrue(body.contains("w:numId w:val=\"1\""), "The list uses the first numId (1).");
        String numbering = Packages.readText(written.pkg, "word/numbering.xml");
        assertTrue(numbering.contains("w:abstractNumId=\"0\"") && numbering.contains("w:numId=\"1\""), "A new bullet definition is appended.");
        valid(written.pkg);
    }

    @Test
    void bindsImageInBlockContent() {
        byte[] source = template(PortableDocument.create().paragraph("{{Image}}").build());
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bind("Image", new ImageBlock(TestImages.headerOnlyPng(24, 12), ImageMediaType.PNG).withAltText("Alt")));
        assertTrue(Packages.hasPart(written.pkg, "word/media/image1.png"), "The image is added as a media part.");
        assertTrue(Packages.readText(written.pkg, "word/_rels/document.xml.rels").contains("media/image1.png"), "The image relationship is added.");
        XDocument xml = document(written.pkg);
        assertFalse(xml.root().descendants(W.name("drawing")).isEmpty(), "The drawing is inserted.");
        assertTrue(xml.root().descendants(A.name("blip")).stream().anyMatch(blip -> blip.attribute(R.name("embed")) != null), "The drawing references a relationship.");
        valid(written.pkg);
    }

    @Test
    void repeatsTableRows() {
        byte[] source = template(PortableDocument.create().table(table -> table.row("Name", "Qty").row("{{Rows}}{{Name}}", "{{Qty}}")).build());
        Written written = write(empty(), DocumentTemplate.fromBytes(source).repeatRows("Rows", List.of(Map.of("Name", "Apple", "Qty", "3"), Map.of("Name", "Pear", "Qty", "5"))));
        assertFalse(written.result.hasWarnings(), "Row repetition produces no warning.");
        XDocument xml = document(written.pkg);
        assertEquals(3, xml.root().descendants(W.name("tr")).size(), "The row is repeated (header + two rows).");
        assertTrue(containsText(xml, "Apple") && containsText(xml, "Pear") && containsText(xml, "3") && containsText(xml, "5"), "The data values are bound.");
        assertFalse(containsText(xml, "{{"), "No placeholder remains.");
        valid(written.pkg);
    }

    @Test
    void keepsPlaceholdersInsideRowValues() {
        // Shared by the DOCX and ODT binders: a value is inserted once and never scanned again.
        Map<String, String> data = new HashMap<>(Map.of("Name", "{{Qty}}", "Qty", "3"));
        data.put("Note", null);
        assertEquals("{{Qty}}/3/{{Note}}/{{Other}}", TemplatePlaceholders.replaceFields("{{Rows}}{{Name}}/{{Qty}}/{{Note}}/{{Other}}", "{{Rows}}", data, UnaryOperator.identity()),
                "A row value is not replaced a second time.");
    }

    // ---- Reports and conditions -----------------------------------------------------------------------------------

    @Test
    void reportsUnboundPlaceholder() {
        byte[] source = template(PortableDocument.create().paragraph("{{Missing}}").build());
        Written written = write(empty(), DocumentTemplate.fromBytes(source));
        assertTrue(warned(written.result, message -> message.contains("Missing")), "An unbound placeholder is reported.");
        assertTrue(Packages.readText(written.pkg, "word/document.xml").contains("{{Missing}}"), "The unbound placeholder remains.");
    }

    @Test
    void reportsBoundPlaceholderMissingFromTemplate() {
        byte[] source = template(PortableDocument.create().paragraph("No placeholder").build());
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bindText("NotThere", "silently dropped"));
        assertTrue(warned(written.result, message -> message.contains("{{NotThere}}") && message.contains("not present in the template")),
                "A bound placeholder that the template does not contain is reported.");
        assertFalse(warned(written.result, message -> message.contains("NotThere") && message.contains("unbound")), "Not confused with an unbound placeholder.");
        assertFalse(Packages.readText(written.pkg, "word/document.xml").contains("silently dropped"), "The bound content is not written.");
    }

    @Test
    void reportsMissingBodyPlaceholder() {
        byte[] source = template(PortableDocument.create().paragraph("No placeholder").build());
        Written written = write(PortableDocument.create().paragraph("Content text").build(), DocumentTemplate.fromBytes(source).body("Content"));
        assertTrue(warned(written.result, message -> message.contains("Content")), "The missing body placeholder is reported.");
        assertTrue(Packages.readText(written.pkg, "word/document.xml").contains("Content text"), "The content is appended instead of discarded.");
    }

    @Test
    void reportsUnsetCondition() {
        byte[] source = template(PortableDocument.create().paragraph("A{{If:Missing}}B{{EndIf}}C").build());
        assertTrue(warned(write(empty(), DocumentTemplate.fromBytes(source)).result, message -> message.contains("condition '{{If:Missing}}'")), "An unset condition is reported.");
    }

    @Test
    void bindsBlockConditions() {
        byte[] source = template(PortableDocument.create().paragraph("A").paragraph("{{If:Show}}").paragraph("B").paragraph("{{EndIf}}").paragraph("C")
                .table(table -> table.row("R1").row("{{If:Show}}").row("R2").row("{{EndIf}}").row("R3")).build());
        assertBlockCondition(source, false, List.of("A", "C", "R1", "R3"), List.of("B", "R2"));
        assertBlockCondition(source, true, List.of("A", "B", "C", "R1", "R2", "R3"), List.of());
    }

    private static void assertBlockCondition(byte[] source, boolean value, List<String> present, List<String> absent) {
        Written written = write(empty(), DocumentTemplate.fromBytes(source).condition("Show", value));
        String text = allText(document(written.pkg).root());
        present.forEach(part -> assertTrue(text.contains(part), "Block condition keeps '" + part + "'."));
        absent.forEach(part -> assertFalse(text.contains(part), "Block condition removes '" + part + "'."));
        assertFalse(text.contains("{{"), "No condition marker remains.");
        valid(written.pkg);
    }

    @Test
    void bindsPlaceholderStartingWithIf() {
        byte[] source = template(PortableDocument.create().paragraph("{{Interface}}").build());
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bindText("Interface", "kept"));
        assertTrue(containsText(document(written.pkg), "kept"), "A placeholder starting with 'If' is not a condition.");
        assertFalse(warned(written.result, message -> message.contains("condition")), "No condition warning for an ordinary placeholder.");
    }

    @Test
    void nestsConditions() {
        byte[] source = template(PortableDocument.create().paragraph(p -> p.text("A{{If:Outer}}B{{If:Inner}}C{{EndIf}}D{{EndIf}}E")).build());
        Written written = write(empty(), DocumentTemplate.fromBytes(source).condition("Outer", true).condition("Inner", false));
        String text = allText(document(written.pkg).root());
        assertTrue(text.contains("ABDE"), "Nested If: the outer branch is kept, the inner is dropped.");
        assertFalse(text.contains("{{"), "No placeholder remains.");
        valid(written.pkg);
    }

    @Test
    void keepsTemplateBookmarkIdsDistinct() {
        byte[] source = modify(template(PortableDocument.create().paragraph("{{B}}").build()), "word/document.xml", xml -> {
            XElement paragraph = xml.root().element(W.name("body")).elements(W.name("p")).get(0);
            paragraph.addFirst(new XElement(W.name("bookmarkStart"), new XAttribute(W.name("id"), 1), new XAttribute(W.name("name"), "Existing")));
            paragraph.add(new XElement(W.name("bookmarkEnd"), new XAttribute(W.name("id"), 1)));
        });
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bind("B", new Bookmark("Inserted")));
        List<String> ids = values(document(written.pkg).root().descendants(W.name("bookmarkStart")), W.name("id"));
        assertTrue(ids.size() == 2 && new HashSet<>(ids).size() == 2, "The inserted bookmark gets a free ID.");
        valid(written.pkg);
    }

    @Test
    void rejectsTemplateWithoutDocumentPart() {
        DocumentTemplate template = DocumentTemplate.fromBytes(Packages.zip(List.of(new Packages.Entry("foo.txt", new byte[] {1}))));
        assertThrows(DocumentValidationException.class, () -> write(empty(), template), "A template without word/document.xml must be rejected.");
    }

    @Test
    void rejectsInvalidTemplateBytes() {
        DocumentTemplate template = DocumentTemplate.fromBytes(new byte[] {1, 2, 3, 4});
        assertThrows(DocumentValidationException.class, () -> write(empty(), template), "Damaged template bytes must be rejected.");
    }

    // ---- Styles ---------------------------------------------------------------------------------------------------

    @Test
    void keepsCharacterStylesInTemplate() {
        for (boolean defineStrong : List.of(false, true)) {
            byte[] source = template(new PortableDocument(new DocumentMetadata(), new Section(t("{{Content}}")))
                    .withCharacterStyles(defineStrong ? List.of(new CharacterStyle("Strong").withItalic(true)) : List.of()));
            PortableDocument content = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("STARK").withCharacterStyleName("Strong"))))
                    .withCharacterStyles(List.of(new CharacterStyle("Strong").withBold(true)));
            Written written = write(content, DocumentTemplate.fromBytes(source).body("Content"));
            XElement run = findRun(document(written.pkg), "STARK");
            XElement style = child(child(run, "rPr"), "rStyle");
            assertEquals("Strong", style == null ? null : style.attributeValue(W.name("val")), "DOCX template: the run references its character style.");
            assertTrue(bold(run), "DOCX template: the run shows the formatting of its character style.");
            List<XElement> strong = XDocument.parse(Packages.readText(written.pkg, "word/styles.xml")).root().descendants(W.name("style")).stream()
                    .filter(element -> "Strong".equals(element.attributeValue(W.name("styleId")))).toList();
            assertEquals(1, strong.size(), "DOCX template: the character style is defined exactly once.");
            assertFalse(strong.get(0).descendants(W.name(defineStrong ? "i" : "b")).isEmpty(), "DOCX template: a style the template defines stays the template's.");
            valid(written.pkg);
        }
    }

    @Test
    void keepsTableStylesInTemplate() {
        for (boolean bind : List.of(false, true)) {
            byte[] source = template(PortableDocument.create().paragraph("{{Table}}").build());
            TableBlock table = new TableBlock(List.of(new TableRow(new TableCell("Head")).withHeader(true)))
                    .withStyle(new TableStyle("Raster").withHeaderRow(new TableStyleArea().withBold(true)));
            PortableDocument document = bind ? empty() : new PortableDocument(new DocumentMetadata(), new Section(table));
            DocumentTemplate template = DocumentTemplate.fromBytes(source);
            if (bind) {
                template = template.bind("Table", table);
            }
            Written written = write(document, template);
            List<XElement> styles = XDocument.parse(Packages.readText(written.pkg, "word/styles.xml")).root().descendants(W.name("style")).stream()
                    .filter(element -> "Raster".equals(element.attributeValue(W.name("styleId")))).toList();
            assertEquals(1, styles.size());
            assertFalse(styles.get(0).descendants(W.name("b")).isEmpty(), "DOCX template: conditional table style is retained.");
            valid(written.pkg);
        }
    }

    // ---- Helpers --------------------------------------------------------------------------------------------------

    private record Written(WriteResult result, byte[] pkg) {}

    private static Written write(PortableDocument document, DocxWriteOptions options) {
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            WriteResult result = new DocxDocumentWriter().write(document, buffer, options);
            return new Written(result, buffer.toByteArray());
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static Written write(PortableDocument document, DocumentTemplate template) {
        return write(document, DocxWriteOptions.DEFAULT.withTemplate(template));
    }

    private static byte[] template(PortableDocument document) {
        return Packages.write(document, DocumentFormat.DOCX);
    }

    private static PortableDocument empty() {
        return new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of()));
    }

    private static PortableDocument document(Block... blocks) {
        return new PortableDocument(new DocumentMetadata(), new Section(List.of(blocks)));
    }

    private static PortableDocument region() {
        return document(t("{{Repeat:Rows}}"), t("{{Name}}"), t("{{EndRepeat}}"));
    }

    private static Paragraph t(String text) {
        return new Paragraph(new TextRun(text));
    }

    private static List<Map<String, String>> rows(String key, String... values) {
        return java.util.Arrays.stream(values).map(value -> Map.of(key, value)).toList();
    }

    private static XDocument document(byte[] pkg) {
        return XDocument.parse(Packages.readText(pkg, "word/document.xml"));
    }

    /** Parses a part, lets the edit change it and puts it back. */
    private static byte[] modify(byte[] pkg, String part, Consumer<XDocument> edit) {
        XDocument xml = XDocument.parse(Packages.readText(pkg, part));
        edit.accept(xml);
        return Packages.replacePart(pkg, part, xml.toString());
    }

    /** All header and footer parts as one text. */
    private static String bands(byte[] pkg) {
        return Packages.names(pkg).stream().filter(name -> name.startsWith("word/header") || name.startsWith("word/footer"))
                .map(name -> Packages.readText(pkg, name)).collect(Collectors.joining());
    }

    private static XElement child(XElement element, String localName) {
        return element == null ? null : element.element(W.name(localName));
    }

    private static boolean bold(XElement run) {
        return child(child(run, "rPr"), "b") != null;
    }

    private static boolean containsText(XDocument xml, String text) {
        return xml.root().descendants(W.name("t")).stream().anyMatch(node -> node.value().contains(text));
    }

    private static long countText(XDocument xml, String text) {
        return xml.root().descendants(W.name("t")).stream().filter(node -> node.value().equals(text)).count();
    }

    private static XElement findRun(XDocument xml, String text) {
        return xml.root().descendants(W.name("r")).stream().filter(run -> run.elements(W.name("t")).stream().anyMatch(t -> t.value().contains(text))).findFirst().orElse(null);
    }

    private static XElement paragraphWith(XDocument xml, String text) {
        return xml.root().descendants(W.name("p")).stream().filter(item -> item.value().contains(text)).findFirst().orElseThrow();
    }

    /** The w:t texts of an element, joined. */
    private static String text(XElement element) {
        return element.descendants(W.name("t")).stream().map(XElement::value).collect(Collectors.joining());
    }

    /** Every text node of an element, joined. */
    private static String allText(XElement element) {
        return element.descendantNodes().stream().filter(XText.class::isInstance).map(node -> ((XText) node).value()).collect(Collectors.joining());
    }

    private static List<String> values(List<XElement> elements, XName attribute) {
        return elements.stream().map(element -> element.attributeValue(attribute)).filter(Objects::nonNull).toList();
    }

    private static XElement fldChar(String type) {
        return new XElement(W.name("r"), new XElement(W.name("fldChar"), new XAttribute(W.name("fldCharType"), type)));
    }

    private static XElement instr(String text) {
        return new XElement(W.name("r"), new XElement(W.name("instrText"), text));
    }

    private static XElement run(String text) {
        return new XElement(W.name("r"), new XElement(W.name("t"), text));
    }

    private static XElement commentReference() {
        return new XElement(W.name("r"), new XElement(W.name("commentReference"), new XAttribute(W.name("id"), "1")));
    }

    /** Adds word/comments.xml with comment 1 ("A comment"), its content type and its relationship. */
    private static byte[] addCommentsPart(byte[] pkg) {
        byte[] withComments = Packages.addPart(pkg, "word/comments.xml", "<w:comments xmlns:w='" + W.uri() + "'><w:comment w:id='1' w:author='A' w:initials='A'>"
                + "<w:p><w:r><w:t>A comment</w:t></w:r></w:p></w:comment></w:comments>");
        XNamespace contentTypes = XNamespace.get("http://schemas.openxmlformats.org/package/2006/content-types");
        withComments = modify(withComments, "[Content_Types].xml", types -> types.root().add(new XElement(contentTypes.name("Override"),
                new XAttribute(NONE.name("PartName"), "/word/comments.xml"),
                new XAttribute(NONE.name("ContentType"), "application/vnd.openxmlformats-officedocument.wordprocessingml.comments+xml"))));
        XNamespace relationships = XNamespace.get("http://schemas.openxmlformats.org/package/2006/relationships");
        return modify(withComments, "word/_rels/document.xml.rels", rels -> {
            int next = rels.root().elements(relationships.name("Relationship")).stream().map(relationship -> relationship.attributeValue(NONE.name("Id")))
                    .filter(id -> id != null && id.startsWith("rId")).mapToInt(id -> Integer.parseInt(id.substring(3))).max().orElse(0) + 1;
            rels.root().add(new XElement(relationships.name("Relationship"), new XAttribute(NONE.name("Id"), "rId" + next),
                    new XAttribute(NONE.name("Type"), "http://schemas.openxmlformats.org/officeDocument/2006/relationships/comments"), new XAttribute(NONE.name("Target"), "comments.xml")));
        });
    }

    private static String messages(WriteResult result) {
        return result.warnings().stream().map(WriteWarning::message).collect(Collectors.joining("; "));
    }

    private static boolean warned(WriteResult result, Predicate<String> message) {
        return result.warnings().stream().map(WriteWarning::message).anyMatch(message);
    }

    private static void valid(byte[] pkg) {
        List<String> errors = PackageValidators.docx(pkg);
        assertTrue(errors.isEmpty(), "Package is valid: " + String.join("; ", errors));
    }
}
