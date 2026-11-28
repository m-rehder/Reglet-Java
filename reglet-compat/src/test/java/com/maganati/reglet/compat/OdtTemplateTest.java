package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.CharacterStyle;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XText;
import com.maganati.reglet.odt.OdtDocumentWriter;
import com.maganati.reglet.odt.OdtWriteOptions;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Port of OdtTemplateChecks (phase S, S03): inline and block placeholders, the body placeholder, kept styles and bands,
 * lists, images, repeated regions and rows, conditions and the renaming of colliding automatic styles.
 */
class OdtTemplateTest {
    private static final XNamespace OFFICE = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:office:1.0");
    private static final XNamespace TEXT = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:text:1.0");
    private static final XNamespace STYLE = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:style:1.0");
    private static final XNamespace TABLE = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:table:1.0");
    private static final XNamespace DRAW = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:drawing:1.0");
    private static final XNamespace SVG = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0");
    private static final XNamespace XLINK = XNamespace.get("http://www.w3.org/1999/xlink");
    private static final XNamespace DC = XNamespace.get("http://purl.org/dc/elements/1.1/");

    private record Written(WriteResult result, byte[] pkg) {}

    private static Written write(PortableDocument document, OdtWriteOptions options) {
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            WriteResult result = new OdtDocumentWriter().write(document, buffer, options);
            return new Written(result, buffer.toByteArray());
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static Written write(PortableDocument document, DocumentTemplate template) {
        return write(document, new OdtWriteOptions().withTemplate(template));
    }

    private static byte[] template(PortableDocument document) {
        return Packages.write(document, DocumentFormat.ODT);
    }

    private static PortableDocument empty() {
        return new PortableDocument(new DocumentMetadata(), List.of(new Section(List.of())));
    }

    private static PortableDocument document(Block... blocks) {
        return new PortableDocument(new DocumentMetadata(), List.of(new Section(List.of(blocks))));
    }

    private static Paragraph t(String text) {
        return new Paragraph(new TextRun(text));
    }

    private static XDocument content(byte[] pkg) {
        return XDocument.parse(Packages.readText(pkg, "content.xml"));
    }

    private static String text(byte[] pkg, String part) {
        return Packages.readText(pkg, part);
    }

    private static List<XText> texts(XElement root) {
        return root.descendantNodes().stream().filter(XText.class::isInstance).map(XText.class::cast).toList();
    }

    private static boolean containsText(XDocument document, String text) {
        return texts(document.root()).stream().anyMatch(node -> node.value().contains(text));
    }

    private static String allText(XElement element) {
        return texts(element).stream().map(XText::value).collect(Collectors.joining());
    }

    private static String messages(WriteResult result) {
        return result.warnings().stream().map(WriteWarning::message).collect(Collectors.joining("; "));
    }

    private static boolean warned(WriteResult result, Predicate<String> message) {
        return result.warnings().stream().map(WriteWarning::message).anyMatch(message);
    }

    private static void valid(byte[] pkg) {
        List<String> errors = PackageValidators.odt(pkg);
        assertTrue(errors.isEmpty(), "Package is valid: " + String.join("; ", errors));
    }

    private static XElement firstParagraphWith(XDocument xml, String value) {
        return xml.root().descendants(TEXT.name("p")).stream().filter(item -> item.value().contains(value)).findFirst().orElseThrow();
    }

    private static List<Map<String, String>> rows(String key, String... values) {
        return java.util.Arrays.stream(values).map(value -> Map.of(key, value)).toList();
    }

    private static PortableDocument region() {
        return document(t("{{Repeat:Rows}}"), t("{{Name}}"), t("{{EndRepeat}}"));
    }

    @Test
    void bindsInlinePlaceholder() {
        byte[] source = template(PortableDocument.create().paragraph(p -> p.text("Date: ").bold("{{Date}}")).build());
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bindText("Date", "1. October 2026"));
        assertFalse(written.result().hasWarnings(), messages(written.result()));
        XDocument document = content(written.pkg());
        assertFalse(containsText(document, "{{Date}}"));
        assertTrue(containsText(document, "October"));
        XText node = texts(document.root()).stream().filter(text -> text.value().contains("October")).findFirst().orElseThrow();
        assertEquals(TEXT.name("span"), node.parent().name(), "The inserted text stands in the template's text span.");
        assertNotNull(node.parent().attribute(TEXT.name("style-name")), "The span carries the template's style.");
        valid(written.pkg());
    }

    @Test
    void bindsPlaceholderSplitAcrossRuns() {
        // Word/LibreOffice often split placeholders arbitrarily across several spans.
        byte[] source = template(PortableDocument.create().paragraph(p -> p.text("Date: ").text("{{Da").bold("te}}")).build());
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bindText("Date", "1. October"));
        XDocument document = content(written.pkg());
        assertFalse(containsText(document, "{{"), "A placeholder split across spans is replaced.");
        assertTrue(containsText(document, "October"));
        valid(written.pkg());
    }

    @Test
    void bindsBlockPlaceholderWithStyle() {
        byte[] source = template(PortableDocument.create().heading("{{Title}}", 1).build());
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bind("Title", t("New title")));
        XDocument document = content(written.pkg());
        assertFalse(containsText(document, "{{Title}}"));
        XElement paragraph = firstParagraphWith(document, "New");
        assertEquals("Heading1", paragraph.attributeValue(TEXT.name("style-name")), "The paragraph inherits the template's style.");
        valid(written.pkg());
    }

    @Test
    void bindsBodyPlaceholder() {
        byte[] source = template(PortableDocument.create().paragraph("Headertext").paragraph("{{Content}}").paragraph("Footertext").build());
        Written written = write(PortableDocument.create().paragraph("First").paragraph("Second").build(), DocumentTemplate.fromBytes(source).body("Content"));
        String content = text(written.pkg(), "content.xml");
        assertFalse(content.contains("{{Content}}"));
        assertTrue(content.contains("First") && content.contains("Second"));
        assertTrue(content.indexOf("Headertext") < content.indexOf("First") && content.indexOf("First") < content.indexOf("Footertext"),
                "The content stands between header and footer text.");
        valid(written.pkg());
    }

    /** A run with a character style keeps its formatting in a template (ADR-0010). */
    @Test
    void keepsCharacterStylesInTemplate() {
        for (boolean defineStrong : new boolean[] {false, true}) {
            byte[] source = template(new PortableDocument(new DocumentMetadata(), List.of(new Section(t("{{Content}}"))))
                    .withCharacterStyles(defineStrong ? List.of(new CharacterStyle("Strong").withItalic(true)) : List.of()));
            PortableDocument styled = new PortableDocument(new DocumentMetadata(), List.of(new Section(new Paragraph(new TextRun("STARK").withCharacterStyleName("Strong")))))
                    .withCharacterStyles(List.of(new CharacterStyle("Strong").withBold(true)));
            Written written = write(styled, DocumentTemplate.fromBytes(source).body("Content"));
            XDocument content = content(written.pkg());
            List<XElement> spans = content.root().descendants(TEXT.name("span")).stream().filter(element -> element.value().equals("STARK")).toList();
            assertEquals(1, spans.size(), "ODT template: the character-styled run keeps its span.");
            String spanStyleName = spans.get(0).attributeValue(TEXT.name("style-name"));
            XElement spanStyle = content.root().descendants(STYLE.name("style")).stream().filter(element -> spanStyleName.equals(element.attributeValue(STYLE.name("name"))))
                    .findFirst().orElseThrow();
            assertEquals("Strong", spanStyle.attributeValue(STYLE.name("parent-style-name")), "ODT template: the span style is based on the character style.");
            assertTrue(spanStyle.toString().contains("fo:font-weight=\"bold\""), "ODT template: the run shows the formatting of its character style.");
            List<XElement> strong = XDocument.parse(text(written.pkg(), "styles.xml")).root().descendants(STYLE.name("style")).stream()
                    .filter(element -> "Strong".equals(element.attributeValue(STYLE.name("name")))).toList();
            assertEquals(1, strong.size(), "ODT template: the character style is defined exactly once.");
            assertTrue(strong.get(0).toString().contains(defineStrong ? "italic" : "bold"), "ODT template: a style the template defines stays the template's.");
            valid(written.pkg());
        }
    }

    @Test
    void reportsRoundedTablesInTemplate() {
        byte[] source = template(PortableDocument.create().paragraph("{{Table}}").build());
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell("x")))).withCornerRadius(Length.fromPoints(6));
        for (boolean bind : new boolean[] {false, true}) {
            PortableDocument document = bind ? empty() : document(table);
            DocumentTemplate template = DocumentTemplate.fromBytes(source);
            if (bind) {
                template = template.bind("Table", table);
            }
            assertTrue(warned(write(document, template).result(), message -> message.contains("rounded table corners")),
                    "ODT template: unsupported rounded table corners must be reported.");
        }
    }

    @Test
    void bindsBodyPlaceholderPerSection() {
        byte[] source = template(new PortableDocument(new DocumentMetadata(), List.of(new Section(t("{{Content}}")), new Section(t("{{Content}}")))));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), List.of(new Section(t("FirstSection")), new Section(t("SecondSection"))));
        Written written = write(document, DocumentTemplate.fromBytes(source).body("Content"));
        List<XElement> sections = content(written.pkg()).root().element(OFFICE.name("body")).element(OFFICE.name("text")).elements(TEXT.name("section"));
        assertEquals(2, sections.size(), "The template keeps two sections.");
        String first = allText(sections.get(0));
        String second = allText(sections.get(1));
        assertTrue(first.contains("FirstSection") && !first.contains("SecondSection"), "The first model section is bound into the first template section.");
        assertTrue(second.contains("SecondSection") && !second.contains("FirstSection"), "The second model section is bound into the second template section.");
        assertFalse(warned(written.result(), message -> message.contains("merged into one area")), "One body placeholder per section is not reported as merged.");
        valid(written.pkg());
    }

    @Test
    void writesAutoHyphenation() {
        byte[] source = template(PortableDocument.create().paragraph("Template").build());
        Written written = write(PortableDocument.create().paragraph("Text").build(),
                new OdtWriteOptions().withTemplate(DocumentTemplate.fromBytes(source)).withAutoHyphenation(true));
        assertTrue(text(written.pkg(), "styles.xml").contains("fo:hyphenate=\"true\""), "The template's default style enables hyphenation.");
    }

    @Test
    void appendsWithoutBodyPlaceholder() {
        byte[] source = template(PortableDocument.create().paragraph("Template").build());
        Written written = write(PortableDocument.create().paragraph("Appended").build(), DocumentTemplate.fromBytes(source));
        String content = text(written.pkg(), "content.xml");
        assertTrue(content.contains("Template") && content.contains("Appended") && content.indexOf("Template") < content.indexOf("Appended"), "The content is appended.");
        valid(written.pkg());
    }

    @Test
    void preservesTemplateParts() {
        byte[] source = template(new PortableDocument(new DocumentMetadata(), List.of(new Section(t("{{Content}}")).withHeader(new HeaderFooter(t("Letterhead"))))));
        Written written = write(PortableDocument.create().paragraph("Text").build(), DocumentTemplate.fromBytes(source).body("Content"));
        assertTrue(text(written.pkg(), "styles.xml").contains("Letterhead"), "The template's header is preserved.");
        assertTrue(text(written.pkg(), "content.xml").contains("Text"));
        valid(written.pkg());
    }

    @Test
    void bindsHeadersAndFooters() {
        Section section = new Section(t("Body")).withHeader(new HeaderFooter(new Paragraph(List.<Inline>of(new TextRun("{{Na"), new TextRun("me}}")))))
                .withFooter(new HeaderFooter(t("{{Image}}")));
        byte[] source = template(new PortableDocument(new DocumentMetadata(), List.of(section)));
        DocumentTemplate template = DocumentTemplate.fromBytes(source).bind("Name", new TextRun("Ada").withBold(true))
                .bind("Image", new ImageBlock(TestImages.headerOnlyPng(24, 12), ImageMediaType.PNG));
        Written written = write(empty(), template);
        String styles = text(written.pkg(), "styles.xml");
        assertTrue(styles.contains("Ada"), "A split header placeholder is bound.");
        assertTrue(styles.contains("Pictures/image"), "A footer block image is inserted.");
        assertTrue(styles.contains("PDT"), "Formatted header text has an automatic style in styles.xml.");
        assertFalse(written.result().hasWarnings(), messages(written.result()));
        valid(written.pkg());
    }

    @Test
    void bindsFirstAndEvenBands() {
        Section section = new Section(t("Body")).withHeader(new HeaderFooter(t("{{Default}}"))).withFirstHeader(new HeaderFooter(t("{{First}}")))
                .withEvenHeader(new HeaderFooter(t("{{Even}}"))).withFooter(new HeaderFooter(t("{{DefaultFooter}}")))
                .withFirstFooter(new HeaderFooter(t("{{FirstFooter}}"))).withEvenFooter(new HeaderFooter(t("{{EvenFooter}}")));
        byte[] source = template(new PortableDocument(new DocumentMetadata(), List.of(section)));
        DocumentTemplate template = DocumentTemplate.fromBytes(source).bindText("Default", "Alpha").bindText("First", "Beta").bindText("Even", "Gamma")
                .bindText("DefaultFooter", "Delta").bindText("FirstFooter", "Epsilon").bindText("EvenFooter", "Zeta");
        Written written = write(empty(), template);
        assertFalse(written.result().hasWarnings(), messages(written.result()));
        String styles = text(written.pkg(), "styles.xml");
        for (String bound : List.of("Alpha", "Beta", "Gamma", "Delta", "Epsilon", "Zeta")) {
            assertTrue(styles.contains(bound), "The bound text '" + bound + "' is present in a band.");
        }
        assertFalse(styles.contains("{{"), "No band placeholder remains.");
        valid(written.pkg());
    }

    @Test
    void bindsTableAndRepeatedRegionInBands() {
        HeaderFooter header = new HeaderFooter(List.<Block>of(new TableBlock(List.of(new TableRow(new TableCell("{{Cell}}")))), t("{{Repeat:Rows}}"), t("{{Name}}"), t("{{EndRepeat}}")));
        byte[] source = template(new PortableDocument(new DocumentMetadata(), List.of(new Section(t("Body")).withHeader(header))));
        DocumentTemplate template = DocumentTemplate.fromBytes(source).bindText("Cell", "CellValue").repeatRegion("Rows", rows("Name", "Alice", "Bob"));
        Written written = write(empty(), template);
        assertFalse(written.result().hasWarnings(), messages(written.result()));
        String styles = text(written.pkg(), "styles.xml");
        assertTrue(styles.contains("CellValue"), "A table cell placeholder in a band is bound.");
        assertTrue(styles.contains("Alice") && styles.contains("Bob"), "A repeated region in a band is expanded.");
        assertFalse(styles.contains("{{"), "No band placeholder remains.");
        valid(written.pkg());
    }

    @Test
    void clonesComplexDrawingInRegion() {
        byte[] source = template(region());
        XDocument xml = content(source);
        XElement paragraph = firstParagraphWith(xml, "{{Name}}");
        paragraph.add(new XElement(DRAW.name("frame"), new XAttribute(DRAW.name("name"), "ShapeFrame"), new XAttribute(XNamespace.XML.name("id"), "shape1"),
                new XAttribute(TEXT.name("anchor-type"), "page"), new XAttribute(SVG.name("x"), "1cm"), new XAttribute(SVG.name("y"), "2cm"),
                new XAttribute(SVG.name("width"), "2cm"), new XAttribute(SVG.name("height"), "1cm"),
                new XElement(DRAW.name("rect"), new XAttribute(DRAW.name("name"), "ShapeRect"), new XAttribute(XNamespace.XML.name("id"), "shape2"),
                        new XAttribute(SVG.name("x"), "0cm"), new XAttribute(SVG.name("y"), "0cm"), new XAttribute(SVG.name("width"), "2cm"), new XAttribute(SVG.name("height"), "1cm"))));
        paragraph.add(new XElement(DRAW.name("frame"), new XAttribute(DRAW.name("copy-of"), "shape1"), new XAttribute(TEXT.name("anchor-type"), "as-char"),
                new XAttribute(SVG.name("width"), "2cm"), new XAttribute(SVG.name("height"), "1cm")));
        source = Packages.replacePart(source, "content.xml", xml.toString());

        Written written = write(empty(), DocumentTemplate.fromBytes(source).repeatRegion("Rows", rows("Name", "one", "two")));
        assertFalse(written.result().hasWarnings(), messages(written.result()));
        XDocument rewritten = content(written.pkg());
        assertEquals(4, rewritten.root().descendants(DRAW.name("frame")).size(), "Both ODT frames are cloned for both rows.");
        assertEquals(2, rewritten.root().descendants(DRAW.name("rect")).size(), "The inner shape is cloned for both rows.");
        List<String> ids = rewritten.root().descendantsAndSelf().stream().flatMap(element -> element.attributes().stream())
                .filter(attribute -> attribute.name().equals(XNamespace.XML.name("id")) || attribute.name().equals(DRAW.name("id"))).map(XAttribute::value).toList();
        assertEquals(ids.size(), ids.stream().distinct().count(), "Cloned drawings do not duplicate an id: " + ids);
        List<String> copies = rewritten.root().descendants().stream().map(element -> element.attributeValue(DRAW.name("copy-of"))).filter(value -> value != null).toList();
        assertTrue(copies.size() == 2 && copies.stream().distinct().count() == 2, "A draw:copy-of is remapped per clone: " + copies);
        assertTrue(ids.containsAll(copies), "Each remapped copy-of points at a local drawing id.");
        String content = text(written.pkg(), "content.xml");
        assertTrue(content.contains("one") && content.contains("two"));
        valid(written.pkg());
    }

    @Test
    void clonesTrackedChangesInRegion() {
        byte[] source = template(region());
        XDocument xml = content(source);
        XElement paragraph = firstParagraphWith(xml, "{{Name}}");
        paragraph.addFirst(new XElement(TEXT.name("change-start"), new XAttribute(TEXT.name("change-id"), "ct1")));
        paragraph.add(new XElement(TEXT.name("change-end"), new XAttribute(TEXT.name("change-id"), "ct1")));
        xml.root().descendants(OFFICE.name("text")).get(0).add(new XElement(TEXT.name("tracked-changes"), new XElement(TEXT.name("changed-region"),
                new XAttribute(TEXT.name("id"), "ct1"), new XElement(TEXT.name("insertion"), new XElement(OFFICE.name("change-info"),
                        new XElement(DC.name("creator"), "A"), new XElement(DC.name("date"), "2020-01-01T00:00:00"))))));
        source = Packages.replacePart(source, "content.xml", xml.toString());

        Written written = write(empty(), DocumentTemplate.fromBytes(source).repeatRegion("Rows", rows("Name", "one", "two")));
        assertFalse(written.result().hasWarnings(), messages(written.result()));
        XDocument rewritten = content(written.pkg());
        List<String> regions = rewritten.root().descendants(TEXT.name("changed-region")).stream().map(region -> region.attributeValue(TEXT.name("id"))).toList();
        assertTrue(regions.size() == 2 && regions.stream().distinct().count() == 2, "The changed region is duplicated with a fresh id: " + regions);
        List<String> ids = rewritten.root().descendants().stream().filter(element -> element.name().equals(TEXT.name("change-start")) || element.name().equals(TEXT.name("change-end")))
                .map(element -> element.attributeValue(TEXT.name("change-id"))).toList();
        assertTrue(ids.size() == 4 && ids.stream().distinct().count() == 2 && regions.containsAll(ids), "Both clones point at their own changed region: " + ids);
        String content = text(written.pkg(), "content.xml");
        assertTrue(content.contains("one") && content.contains("two"));
        valid(written.pkg());
    }

    @Test
    void reportsSectionInRepeatedRegion() {
        byte[] source = template(region());
        XDocument xml = content(source);
        XElement paragraph = firstParagraphWith(xml, "{{Name}}");
        XElement inner = new XElement(TEXT.name("section"), new XAttribute(TEXT.name("name"), "Inner"));
        paragraph.replaceWith(inner);
        inner.add(paragraph);
        source = Packages.replacePart(source, "content.xml", xml.toString());

        Written written = write(empty(), DocumentTemplate.fromBytes(source).repeatRegion("Rows", rows("Name", "one", "two")));
        assertTrue(warned(written.result(), message -> message.contains("cannot safely be duplicated")), "A section in a repeated region is reported: " + messages(written.result()));
        XDocument rewritten = content(written.pkg());
        assertEquals(1, rewritten.root().descendants(TEXT.name("section")).stream().filter(item -> "Inner".equals(item.attributeValue(TEXT.name("name")))).count(),
                "The section is not duplicated.");
        assertTrue(text(written.pkg(), "content.xml").contains("{{Name}}"), "The region is left unexpanded.");
        valid(written.pkg());
    }

    @Test
    void bindsListInBlockContent() {
        byte[] source = template(PortableDocument.create().paragraph("{{List}}").build());
        ListBlock list = Lists.list(ListKind.BULLET, List.of(new ListItem(t("one")), new ListItem(t("two"))));
        Written written = write(Lists.withList(empty(), list), DocumentTemplate.fromBytes(source).bind("List", list));
        String content = text(written.pkg(), "content.xml");
        assertTrue(content.contains("<text:list"), "The list is inserted.");
        assertTrue(content.contains("text:style-name=\"" + list.numberingName() + "\""), "The list uses its numbering definition.");
        assertTrue(content.contains("list-level-style-bullet"), "The list style is defined.");
        valid(written.pkg());
    }

    @Test
    void bindsImageInBlockContent() {
        byte[] source = template(PortableDocument.create().paragraph("{{Image}}").build());
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bind("Image",
                new ImageBlock(TestImages.headerOnlyPng(24, 12), ImageMediaType.PNG).withAltText("Alt")));
        assertTrue(Packages.hasPart(written.pkg(), "Pictures/image1.png"), "The image is added as a media part.");
        assertTrue(text(written.pkg(), "META-INF/manifest.xml").contains("Pictures/image1.png"), "The manifest lists the image.");
        XDocument document = content(written.pkg());
        assertFalse(document.root().descendants(DRAW.name("frame")).isEmpty(), "The frame is inserted.");
        assertTrue(document.root().descendants(DRAW.name("image")).stream().anyMatch(image -> image.attribute(XLINK.name("href")) != null), "The image references the media part.");
        valid(written.pkg());
    }

    @Test
    void repeatsTableRows() {
        byte[] source = template(PortableDocument.create().table(table -> table.row("Name", "Qty").row("{{Rows}}{{Name}}", "{{Qty}}")).build());
        List<Map<String, String>> rows = List.of(Map.of("Name", "Apple", "Qty", "3"), Map.of("Name", "Pear", "Qty", "5"));
        Written written = write(empty(), DocumentTemplate.fromBytes(source).repeatRows("Rows", rows));
        assertFalse(written.result().hasWarnings(), messages(written.result()));
        XDocument document = content(written.pkg());
        assertEquals(3, document.root().descendants(TABLE.name("table-row")).size(), "The row is repeated (header + two rows).");
        for (String value : List.of("Apple", "Pear", "3", "5")) {
            assertTrue(containsText(document, value), value);
        }
        assertFalse(containsText(document, "{{"), "No placeholder remains.");
        valid(written.pkg());
    }

    /**
     * The template already contains a list that uses the numbering definition "Shared"; the inserted list uses a
     * definition of the same name, so one of the two list styles has to be renamed (OF-B01).
     */
    @Test
    void renamesCollidingStyles() {
        Written written = write(sharedListDocument(), DocumentTemplate.fromBytes(template(sharedListDocument())));
        String content = text(written.pkg(), "content.xml");
        assertTrue(content.contains("text:list-style style:name=\"Shared\""), "The template list style is kept.");
        assertTrue(content.contains("text:list-style style:name=\"Shared_PD\""), "The colliding list style is renamed.");
        valid(written.pkg());
    }

    private static PortableDocument sharedListDocument() {
        return document(new ListBlock("Shared", List.of(new ListItem(t("item"))))).withNumbering(List.of(new NumberingDefinition("Shared",
                List.of(new NumberingLevel().withKind(ListKind.BULLET)))));
    }

    @Test
    void reportsUnboundPlaceholder() {
        byte[] source = template(PortableDocument.create().paragraph("{{Missing}}").build());
        Written written = write(empty(), DocumentTemplate.fromBytes(source));
        assertTrue(warned(written.result(), message -> message.contains("Missing")), "An unbound placeholder is reported.");
        assertTrue(text(written.pkg(), "content.xml").contains("{{Missing}}"), "The unbound placeholder remains.");
    }

    @Test
    void reportsBoundPlaceholderMissingFromTemplate() {
        byte[] source = template(PortableDocument.create().paragraph("No placeholder").build());
        Written written = write(empty(), DocumentTemplate.fromBytes(source).bindText("NotThere", "silently dropped"));
        assertTrue(warned(written.result(), message -> message.contains("{{NotThere}}") && message.contains("not present in the template")),
                "A bound placeholder that the template does not contain is reported.");
        assertFalse(text(written.pkg(), "content.xml").contains("silently dropped"), "The bound content is not written.");
    }

    @Test
    void reportsMissingBodyPlaceholder() {
        byte[] source = template(PortableDocument.create().paragraph("No placeholder").build());
        Written written = write(PortableDocument.create().paragraph("Contenttext").build(), DocumentTemplate.fromBytes(source).body("Content"));
        assertTrue(warned(written.result(), message -> message.contains("Content")), "The missing body placeholder is reported.");
        assertTrue(text(written.pkg(), "content.xml").contains("Contenttext"), "The content is appended instead of discarded.");
    }

    @Test
    void bindsBlockConditions() {
        PortableDocument document = Lists.fix(document(t("A"), t("{{If:Show}}"), t("B"), t("{{EndIf}}"), t("C"),
                new TableBlock(List.of(new TableRow(new TableCell("R1")), new TableRow(new TableCell("{{If:Show}}")), new TableRow(new TableCell("R2")),
                        new TableRow(new TableCell("{{EndIf}}")), new TableRow(new TableCell("R3")))),
                Lists.list(ListKind.BULLET, List.of(new ListItem(t("L1")), new ListItem(t("{{If:Show}}")), new ListItem(t("L2")), new ListItem(t("{{EndIf}}")),
                        new ListItem(t("L3"))))));
        byte[] source = template(document);
        assertBlockCondition(source, false, List.of("A", "C", "R1", "R3", "L1", "L3"), List.of("B", "R2", "L2"));
        assertBlockCondition(source, true, List.of("A", "B", "C", "R1", "R2", "R3", "L1", "L2", "L3"), List.of());
    }

    private static void assertBlockCondition(byte[] source, boolean value, List<String> present, List<String> absent) {
        Written written = write(empty(), DocumentTemplate.fromBytes(source).condition("Show", value));
        String text = allText(content(written.pkg()).root());
        for (String part : present) {
            assertTrue(text.contains(part), "Block condition keeps '" + part + "'.");
        }
        for (String part : absent) {
            assertFalse(text.contains(part), "Block condition removes '" + part + "'.");
        }
        assertFalse(text.contains("{{"), "No condition marker remains.");
        valid(written.pkg());
    }

    @Test
    void rejectsTemplateWithoutContentPart() {
        byte[] zip = Packages.zip("foo.txt", "\u0001");
        assertThrows(DocumentValidationException.class, () -> write(empty(), DocumentTemplate.fromBytes(zip)));
    }

    @Test
    void rejectsInvalidTemplateBytes() {
        assertThrows(DocumentValidationException.class, () -> write(empty(), DocumentTemplate.fromBytes(new byte[] {1, 2, 3, 4})));
    }
}
