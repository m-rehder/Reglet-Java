package com.maganati.reglet.facade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.BookmarkEnd;
import com.maganati.reglet.DateField;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentSearch;
import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Field;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Inline;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TemplateContent;
import com.maganati.reglet.TemplatePlaceholderType;
import com.maganati.reglet.TemplateRegionRow;
import com.maganati.reglet.TextQuery;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteOptions;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.internal.TemplateRegionExpander;
import com.maganati.reglet.internal.TemplateTextBudget;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XText;
import com.maganati.reglet.odt.OdtWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

/** Port of the template cases of MailMergeChecks (the MailMerge.merge cases are in MailMergeTest). */
class MailMergeTemplatesTest {
    private static final List<DocumentFormat> FORMATS = List.of(DocumentFormat.DOCX, DocumentFormat.ODT);
    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String W14 = "http://schemas.microsoft.com/office/word/2010/wordml";
    private static final String WP = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing";
    private static final String DRAW = "urn:oasis:names:tc:opendocument:xmlns:drawing:1.0";
    private static final String TEXT = "urn:oasis:names:tc:opendocument:xmlns:text:1.0";
    private static final String XLINK = "http://www.w3.org/1999/xlink";
    private static final PortableDocument EMPTY = new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of()));

    @Test
    void bindsDataRow() throws IOException {
        Map<String, String> values = new HashMap<>();
        values.put("Name", "Ada");
        values.put("City", "London");
        values.put("Missing", null);
        DocumentTemplate template = DocumentTemplate.fromBytes(textTemplate("Hello {{Name}} from {{City}}.", DocumentFormat.DOCX)).bind(values);
        assertTrue(template.placeholders().containsKey("Name") && template.placeholders().containsKey("City"));
        assertFalse(template.placeholders().containsKey("Missing"), "a null value is skipped");
    }

    @Test
    void handlesConditionals() throws IOException {
        for (DocumentFormat format : FORMATS) {
            byte[] bytes = textTemplate("A {{If:Show}}{{Name}}{{EndIf}} B", format);
            assertFalse(write(DocumentTemplate.fromBytes(bytes).condition("Show", false).bindText("Name", "Hidden"), format).xml().contains("Hidden"));
            assertTrue(write(DocumentTemplate.fromBytes(bytes).condition("Show", true).bindText("Name", "Shown"), format).xml().contains("Shown"));
            assertFalse(write(DocumentTemplate.fromBytes(textTemplate("{{Optional}}", format)).bindEmpty("Optional"), format).xml().contains("Optional"));
        }
    }

    @Test
    void resolvesNestedAndUnclosedConditions() throws IOException {
        for (DocumentFormat format : FORMATS) {
            byte[] bytes = template(format, lines("{{If:yes}}", "A", "{{If:no}}", "B", "{{EndIf}}", "C", "{{EndIf}}", "{{EndIf}}", "{{If:open}}", "D"));
            assertEquals("A|C|D", readBack(writeStream(DocumentTemplate.fromBytes(bytes).condition("yes", true).condition("no", false), format), format), format.toString());
        }
    }

    @Test
    void largeTemplatesStayFast() throws IOException {
        List<Map<String, String>> row = List.of(Map.of("F", "v"));
        for (DocumentFormat format : FORMATS) {
            List<Paragraph> manyRuns = new ArrayList<>();
            List<Inline> runs = new ArrayList<>();
            for (int index = 0; index < 50_000; index++) {
                runs.add(new TextRun("{{a").withBold(true));
                runs.add(new TextRun("}}"));
            }
            manyRuns.add(new Paragraph(runs));
            Map<String, DocumentTemplate> cases = new LinkedHashMap<>();
            cases.put("plain", DocumentTemplate.fromBytes(template(format, lines(Collections.nCopies(50_000, "Text").toArray(String[]::new)))));
            cases.put("unclosed", DocumentTemplate.fromBytes(template(format, lines(Collections.nCopies(20_000, "{{If:a}}").toArray(String[]::new)))));
            cases.put("regions", DocumentTemplate.fromBytes(template(format, lines(IntStream.range(0, 30_000)
                    .mapToObj(index -> new String[] {"{{Repeat:R}}", "x", "{{EndRepeat}}"}[index % 3]).toArray(String[]::new)))).repeatRegion("R", row));
            cases.put("one text", DocumentTemplate.fromBytes(template(format, lines("{{If:a}}".repeat(200_000) + "{{x}}".repeat(200_000)))).condition("a", true));
            cases.put("many runs", DocumentTemplate.fromBytes(template(format, manyRuns.toArray(Paragraph[]::new))).bindText("a", "v"));
            for (Map.Entry<String, DocumentTemplate> entry : cases.entrySet()) {
                long start = System.nanoTime();
                writeStream(entry.getValue(), format);
                long millis = (System.nanoTime() - start) / 1_000_000;
                assertTrue(millis < 15_000, format + ": template '" + entry.getKey() + "' took " + millis + " ms");
            }
        }
    }

    @Test
    void limitsBoundTemplateSize() throws IOException {
        ResourceLimits limits = ResourceLimits.DEFAULT.withMaxTemplateCharacters(10_000);
        String large = "V".repeat(20_000);
        for (DocumentFormat format : FORMATS) {
            DocumentTemplate bound = DocumentTemplate.fromBytes(template(format, lines("{{a}}"))).bindText("a", large);
            assertThrows(DocumentValidationException.class, () -> writeStream(bound, format, limits, null));
            assertEquals(large, readBack(writeStream(bound, format), format));
            DocumentTemplate region = DocumentTemplate.fromBytes(template(format, lines("{{Repeat:R}}", "{{F}}", "{{EndRepeat}}"))).repeatRegion("R", List.of(Map.of("F", large)));
            assertThrows(DocumentValidationException.class, () -> writeStream(region, format, limits, null));
            DocumentTemplate clones = DocumentTemplate.fromBytes(template(format, lines("{{Repeat:R}}", "some text", "{{EndRepeat}}")))
                    .repeatRegion("R", Collections.nCopies(5_000, Map.<String, String>of()));
            assertThrows(DocumentValidationException.class, () -> writeStream(clones, format, limits, null));
        }
    }

    @Test
    void cleansRepeatedValues() throws IOException {
        for (DocumentFormat format : FORMATS) {
            for (String value : List.of("a\u0001b", "a\uD800b")) {
                DocumentTemplate template = DocumentTemplate.fromBytes(template(format, lines("{{Repeat:R}}", "{{F}}", "{{EndRepeat}}"))).repeatRegion("R", List.of(Map.of("F", value)));
                assertEquals("a�b", readBack(writeStream(template, format), format));
                assertThrows(DocumentValidationException.class, () -> writeStream(template, format, null, InvalidXmlCharacterBehavior.FAIL));
            }
        }
    }

    @Test
    void comparesRepeatedFieldNamesOrdinally() throws IOException {
        Map<String, String> row = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        row.put("Name", "Ada");
        for (DocumentFormat format : FORMATS) {
            DocumentTemplate template = DocumentTemplate.fromBytes(template(format, lines("{{Repeat:R}}", "{{name}}", "{{Name}}", "{{EndRepeat}}"))).repeatRegion("R", List.of(row));
            assertEquals("{{name}}|Ada", readBack(writeStream(template, format), format), format + ": field names are case-sensitive");
        }
    }

    @Test
    void bindsImageAndField() throws IOException {
        DocumentTemplate template = DocumentTemplate.fromBytes(textTemplate("Hello {{Name}} from {{City}}.", DocumentFormat.DOCX))
                .bind("Name", new ImageBlock(rgbPng(4, 2, 0, 0, 255), ImageMediaType.PNG))
                .bind("City", new DateField(OffsetDateTime.of(2026, 1, 2, 0, 0, 0, 0, ZoneOffset.UTC)));
        assertTrue(template.placeholders().containsKey("Name") && template.placeholders().containsKey("City"));
    }

    @Test
    void validatesTypedPlaceholders() throws IOException {
        for (DocumentFormat format : FORMATS) {
            DocumentTemplate template = DocumentTemplate.fromBytes(textTemplate("{{Name}} {{Date}} {{Amount}}", format))
                    .declare("Name", TemplatePlaceholderType.TEXT).declare("Date", TemplatePlaceholderType.DATE).declare("Amount", TemplatePlaceholderType.NUMBER);
            String output = write(template.bind(Map.of("Name", "Ada", "Date", "2026-11-04", "Amount", "1234.50")), format).xml();
            assertTrue(output.contains("Ada") && output.contains("1234.50"));
            assertTrue(template.placeholderTypes().size() == 3 && template.placeholders().isEmpty(), "declarations and bindings are immutable");
            assertThrows(IllegalArgumentException.class, () -> template.bindText("Date", "2026-02-30"));
            assertThrows(IllegalArgumentException.class, () -> template.bindText("Amount", "not a number"));
            assertThrows(IllegalArgumentException.class, () -> template.bind("Name", new PageNumberField()));
            assertThrows(IllegalArgumentException.class, () -> template.bindText("Amount", "1,25"));
            assertThrows(IllegalArgumentException.class, () -> template.bindText("Date", "not a date").declare("Date", TemplatePlaceholderType.DATE));
            DocumentTemplate untyped = DocumentTemplate.fromBytes(textTemplate("{{Date}}", format)).bindText("Date", "invalid");
            assertThrows(IllegalArgumentException.class, () -> untyped.declare("Date", TemplatePlaceholderType.DATE));
            assertThrows(IllegalArgumentException.class, () -> template.body("Name"));
            assertThrows(IllegalArgumentException.class, () -> DocumentTemplate.fromBytes(textTemplate("{{Body}}", format)).body("Body").declare("Body", TemplatePlaceholderType.TEXT));

            Map<String, String> row = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            row.put("amount", "12");
            DocumentTemplate repeat = template.repeatRows("Rows", List.of(row));
            row.put("amount", "bad");
            // .NET keeps the caller's dictionary and catches the change when writing; Java copies the rows, so it cannot change.
            write(repeat, format);
            assertThrows(IllegalArgumentException.class, () -> template.repeatRows("Rows", List.of(row)));
            assertThrows(IllegalArgumentException.class, () -> DocumentTemplate.fromBytes(textTemplate("{{Rows}}", format)).repeatRows("Rows", List.of(row))
                    .declare("Amount", TemplatePlaceholderType.NUMBER));
        }
        DocumentTemplate basic = DocumentTemplate.fromBytes(textTemplate("Hello {{Name}} from {{City}}.", DocumentFormat.DOCX));
        ImageBlock image = new ImageBlock(rgbPng(4, 2, 0, 0, 255), ImageMediaType.PNG);
        basic.declare("Image", TemplatePlaceholderType.IMAGE).bind("Image", image);
        basic.declare("Field", TemplatePlaceholderType.FIELD).bind("Field", new PageNumberField());
        basic.declare("Date", TemplatePlaceholderType.DATE).bind("Date", new DateField(OffsetDateTime.of(1970, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC)));
        assertThrows(IllegalArgumentException.class, () -> basic.declare("Image", TemplatePlaceholderType.IMAGE).bindText("Image", "bad"));
        assertThrows(IllegalArgumentException.class, () -> basic.declare("Field", TemplatePlaceholderType.FIELD).bindText("Field", "bad"));
        assertThrows(IllegalArgumentException.class, () -> basic.declare("Date", TemplatePlaceholderType.DATE).bind("Date", new DateField()));
        assertThrows(NullPointerException.class, () -> basic.declare("Name", null)); // .NET: an undefined enum value
        for (DocumentFormat format : FORMATS) {
            byte[] source = write(PortableDocument.create().paragraph("{{Image}}").paragraph("{{Field}}").build(), format);
            DocumentTemplate template = DocumentTemplate.fromBytes(source).declare("Image", TemplatePlaceholderType.IMAGE).bind("Image", image)
                    .declare("Field", TemplatePlaceholderType.FIELD).bind("Field", new PageNumberField());
            String output = write(template, format).xml();
            assertTrue(output.contains(format == DocumentFormat.DOCX ? "drawing" : "draw:frame"), format + ": a typed image is written");
            assertTrue(output.contains(format == DocumentFormat.DOCX ? "PAGE" : "page-number"), format + ": a typed field is written");
        }
    }

    @Test
    void repeatRowValuesStayLiteral() throws IOException {
        PortableDocument source = PortableDocument.create().table(table -> table.row("{{Rows}}{{Name}}", "{{Qty}}")).build();
        for (DocumentFormat format : FORMATS) {
            byte[] bytes = write(source, format);
            String result = write(DocumentTemplate.fromBytes(bytes).bindText("Qty", "wrong").repeatRows("Rows", List.of(Map.of("Name", "{{Qty}}", "Qty", "3"))), format).xml();
            assertTrue(result.contains("{{Qty}}") && !result.contains("wrong"), format + ": marker-like row data stays literal");
            String conditional = write(DocumentTemplate.fromBytes(bytes).condition("Hidden", false)
                    .repeatRows("Rows", List.of(Map.of("Name", "{{If:Hidden}}literal{{EndIf}}", "Qty", "<&"))), format).xml();
            assertTrue(conditional.contains("{{If:Hidden}}literal{{EndIf}}") && conditional.contains("&lt;&amp;"));
            XDocument.parse(conditional);
        }
    }

    @Test
    void repeatsOnlyTheContainingRow() throws IOException {
        TableBlock inner = new TableBlock(List.of(new TableRow(new TableCell("{{Rows}}{{Name}}"))));
        TableBlock outer = new TableBlock(List.of(new TableRow(new TableCell(List.of(new Paragraph(new TextRun("Outer")), inner, new Paragraph(new TextRun("After")))))));
        for (DocumentFormat format : FORMATS) {
            DocumentTemplate template = DocumentTemplate.fromBytes(write(document(outer), format)).repeatRows("Rows", List.of(Map.of("Name", "Apple"), Map.of("Name", "Pear")));
            XElement root = XDocument.parse(write(template, format).xml()).root();
            assertEquals(3, count(root, rowName(format)), format + ": only the nested row repeats");
            assertEquals(2, root.value().split("Outer", -1).length, format + ": the outer row is not duplicated");
            assertTrue(root.value().contains("Apple") && root.value().contains("Pear"));
        }
    }

    @Test
    void repeatsNestedRowsAtBothLevels() throws IOException {
        TableBlock inner = new TableBlock(List.of(new TableRow(new TableCell("{{Inner}}{{Name}}"))));
        TableBlock outer = new TableBlock(List.of(new TableRow(new TableCell(List.of(new Paragraph(new TextRun("{{Outer}}{{Group}}")), inner)))));
        List<Map<String, String>> outside = List.of(Map.of("Group", "A"), Map.of("Group", "B"));
        List<Map<String, String>> inside = List.of(Map.of("Name", "Apple"), Map.of("Name", "Pear"));
        for (DocumentFormat format : FORMATS) {
            byte[] bytes = write(document(outer), format);
            for (boolean innerFirst : new boolean[] {false, true}) {
                DocumentTemplate template = DocumentTemplate.fromBytes(bytes);
                template = innerFirst ? template.repeatRows("Inner", inside).repeatRows("Outer", outside) : template.repeatRows("Outer", outside).repeatRows("Inner", inside);
                XElement root = XDocument.parse(write(template, format).xml()).root();
                assertEquals(6, count(root, rowName(format)), format + ": two outer and four inner rows");
                assertTrue(root.value().split("Apple", -1).length == 3 && root.value().split("Pear", -1).length == 3);
                if (format == DocumentFormat.ODT) {
                    List<String> names = named(root, "table").stream().map(table -> attribute(table, "name")).toList();
                    assertEquals(names.size(), names.stream().distinct().count(), "ODT: repeated nested tables have unique names");
                }
            }
        }
    }

    @Test
    void repeatsBlockRegions() throws IOException {
        PortableDocument source = PortableDocument.create().paragraph("{{Repeat:Groups}}").paragraph("Group {{Group}}").paragraph("{{Repeat:Items}}")
                .paragraph("Item {{Item}} in {{Group}}").paragraph("{{EndRepeat}}").paragraph("{{EndRepeat}}").paragraph("Tail").build();
        for (DocumentFormat format : FORMATS) {
            byte[] bytes = write(source, format);
            DocumentTemplate template = DocumentTemplate.fromBytes(bytes).repeatRegion("Groups", List.of(Map.of("Group", "A"), Map.of("Group", "B")))
                    .repeatRegion("Items", List.of(Map.of("Item", "Apple"), Map.of("Item", "{{Group}}")));
            Written written = write(template, format);
            String text = XDocument.parse(written.xml()).root().value();
            assertFalse(written.result().hasWarnings(), written.result().warnings().toString());
            String compact = text.replace(" ", "");
            assertTrue(compact.contains("GroupA") && compact.contains("GroupB"));
            assertTrue(text.split("Apple", -1).length == 3 && text.split("\\{\\{Group}}", -1).length == 3, text);
            assertTrue(!text.contains("{{Repeat:") && !text.contains("{{EndRepeat}}"));
            String emptyText = XDocument.parse(write(DocumentTemplate.fromBytes(bytes).repeatRegion("Groups", List.of()).repeatRegion("Items", List.of()), format).xml()).root().value();
            assertTrue(!emptyText.contains("Group") && emptyText.contains("Tail"));
        }
    }

    @Test
    void repeatsRowRegions() throws IOException {
        PortableDocument source = PortableDocument.create().table(table -> table.row("Header").row("{{Repeat:Rows}}").row("{{Name}}").row("second {{Name}}").row("{{EndRepeat}}")).build();
        for (DocumentFormat format : FORMATS) {
            Written written = write(DocumentTemplate.fromBytes(write(source, format)).repeatRegion("Rows", List.of(Map.of("Name", "Apple"), Map.of("Name", "Pear"))), format);
            assertFalse(written.result().hasWarnings());
            assertEquals(5, count(XDocument.parse(written.xml()).root(), rowName(format)), format + ": four rows and a header");
        }
    }

    @Test
    void reportsUnsafeRepeatRegions() throws IOException {
        // ODT cannot rename a cross-paragraph bookmark range per clone, so it reports the region; DOCX clones it.
        PortableDocument source = document(new Paragraph(new TextRun("{{Repeat:Rows}}")), new Paragraph(new TextRun("{{Name}}")),
                new Paragraph(List.of(new Bookmark("Cross"), new TextRun("Target"))), new Paragraph(List.of(new TextRun("More"), new BookmarkEnd("Cross"))),
                new Paragraph(new TextRun("{{EndRepeat}}")));
        for (DocumentFormat format : FORMATS) {
            Written written = write(DocumentTemplate.fromBytes(write(source, format)).bindText("Name", "changed").repeatRegion("Rows", List.of(Map.of(), Map.of())), format);
            if (format == DocumentFormat.DOCX) {
                assertFalse(written.result().hasWarnings());
                assertTrue(written.xml().contains("changed"));
                assertTrue(occurrences(written.xml(), "bookmarkStart") == 2 && occurrences(written.xml(), "bookmarkEnd") == 2);
            } else {
                assertTrue(written.result().warnings().stream().anyMatch(warning -> warning.message().contains("cannot safely be duplicated")));
                assertTrue(written.xml().contains("{{Name}}") && !written.xml().contains("changed"));
            }
        }
    }

    /** Self-contained content repeats: a complete field (DOCX) and a table (ODT). */
    @Test
    void repeatsSelfContainedRegions() throws IOException {
        PortableDocument source = document(new Paragraph(new TextRun("{{Repeat:Rows}}")), new Paragraph(List.of(new TextRun("Page "), new Field("PAGE"))),
                new TableBlock(List.of(new TableRow(new TableCell("{{Name}}")))), new Paragraph(new TextRun("{{EndRepeat}}")));
        List<Map<String, String>> rows = List.of(Map.of("Name", "Apple"), Map.of("Name", "Pear"));
        Written docx = write(DocumentTemplate.fromBytes(write(source, DocumentFormat.DOCX)).repeatRegion("Rows", rows), DocumentFormat.DOCX);
        assertFalse(docx.result().hasWarnings(), docx.result().warnings().toString());
        long fields = named(XDocument.parse(docx.xml()).root(), "fldChar").stream().filter(element -> "begin".equals(element.attributeValue(XName.of(W, "fldCharType")))).count();
        assertEquals(2, fields, "DOCX: both clones carry a complete field");
        Written odt = write(DocumentTemplate.fromBytes(write(source, DocumentFormat.ODT)).repeatRegion("Rows", rows), DocumentFormat.ODT);
        assertFalse(odt.result().hasWarnings(), odt.result().warnings().toString());
        XElement root = XDocument.parse(odt.xml()).root();
        List<String> names = named(root, "table").stream().map(table -> attribute(table, "name")).toList();
        assertEquals(2, names.size());
        assertEquals(2, names.stream().distinct().count(), "ODT: copied tables have unique names");
        assertTrue(root.value().contains("Apple") && root.value().contains("Pear"));
    }

    /** A note carries its body, so a region with a note repeats in both formats. */
    @Test
    void repeatsNoteRegions() throws IOException {
        PortableDocument source = document(new Paragraph(new TextRun("{{Repeat:Rows}}")),
                new Paragraph(List.of(new TextRun("{{Name}}"), new Footnote(new Paragraph(new TextRun("Note"))))), new Paragraph(new TextRun("{{EndRepeat}}")));
        List<Map<String, String>> rows = List.of(Map.of("Name", "Apple"), Map.of("Name", "Pear"));
        Written odt = write(DocumentTemplate.fromBytes(write(source, DocumentFormat.ODT)).repeatRegion("Rows", rows), DocumentFormat.ODT);
        assertFalse(odt.result().hasWarnings(), odt.result().warnings().toString());
        XElement root = XDocument.parse(odt.xml()).root();
        List<String> ids = named(root, "note").stream().map(note -> attribute(note, "id")).toList();
        assertEquals(2, ids.size());
        assertEquals(2, ids.stream().distinct().count(), "ODT: copied notes have unique ids " + ids);
        assertEquals(2, root.value().split("Note", -1).length - 1, "ODT: both note bodies are copied");
        Written docx = write(DocumentTemplate.fromBytes(write(source, DocumentFormat.DOCX)).repeatRegion("Rows", rows), DocumentFormat.DOCX);
        assertFalse(docx.result().hasWarnings(), docx.result().warnings().toString());
        List<String> references = named(XDocument.parse(docx.xml()).root(), "footnoteReference").stream().map(reference -> attribute(reference, "id")).toList();
        assertEquals(2, references.size());
        assertEquals(2, references.stream().distinct().count(), "DOCX: copied note references have unique ids " + references);
        assertTrue(docx.xml().split("Apple", -1).length == 2 && docx.xml().split("Pear", -1).length == 2);
    }

    @Test
    void repeatsImageRegions() throws IOException {
        ImageBlock image = new ImageBlock(rgbPng(4, 2, 0, 0, 255), ImageMediaType.PNG).withAltText("A picture");
        PortableDocument source = document(new Paragraph(new TextRun("{{Repeat:Rows}}")), image, new Paragraph(new TextRun("{{EndRepeat}}")));
        for (DocumentFormat format : FORMATS) {
            Written written = write(DocumentTemplate.fromBytes(write(source, format)).repeatRegion("Rows", List.of(Map.of(), Map.of())), format);
            assertFalse(written.result().hasWarnings());
            checkPictures(XDocument.parse(written.xml()).root(), format);
            PortableDocument read = DocumentReader.read(new ByteArrayInputStream(written.packageBytes()), format).document();
            assertEquals(2, read.sections().stream().flatMap(section -> section.blocks().stream()).filter(ImageBlock.class::isInstance).count());
        }
    }

    @Test
    void repeatsImageRowsSafely() throws IOException {
        ImageBlock image = new ImageBlock(rgbPng(4, 2, 0, 0, 255), ImageMediaType.PNG);
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell(List.of(new Paragraph(new TextRun("{{Rows}}")), image)))));
        for (DocumentFormat format : FORMATS) {
            Written written = write(DocumentTemplate.fromBytes(write(document(table), format)).repeatRows("Rows", List.of(Map.of(), Map.of())), format);
            assertFalse(written.result().hasWarnings());
            checkPictures(XDocument.parse(written.xml()).root(), format);
            // Content that is not self-contained stays reported in ODT (a bookmark range across paragraphs); a DOCX note is cloned.
            TableCell unsafeCell = format == DocumentFormat.DOCX
                    ? new TableCell(new Paragraph(List.of(new TextRun("{{Rows}}{{Name}}"), new Footnote(new Paragraph(new TextRun("Note"))))))
                    : new TableCell(List.of(new Paragraph(List.of(new TextRun("{{Rows}}{{Name}}"), new Bookmark("Cross"))),
                            new Paragraph(List.of(new TextRun("more"), new BookmarkEnd("Cross")))));
            Written unsafe = write(DocumentTemplate.fromBytes(write(document(new TableBlock(List.of(new TableRow(unsafeCell)))), format))
                    .bindText("Name", "changed").repeatRows("Rows", List.of(Map.of(), Map.of())), format);
            if (format == DocumentFormat.DOCX) {
                assertFalse(unsafe.result().hasWarnings(), unsafe.result().warnings().toString());
                assertEquals(2, named(XDocument.parse(unsafe.xml()).root(), "footnoteReference").size());
                assertTrue(unsafe.xml().contains("changed"));
            } else {
                assertTrue(unsafe.result().warnings().stream().anyMatch(warning -> warning.message().contains("cannot safely be duplicated"))
                        && unsafe.xml().contains("{{Name}}") && !unsafe.xml().contains("changed"));
            }
        }
    }

    @Test
    void repeatsBookmarkRegions() throws IOException {
        PortableDocument source = document(new Paragraph(new TextRun("{{Repeat:Rows}}")), new Paragraph(List.of(new Bookmark("Target"), new TextRun("destination"))),
                new Paragraph(new Hyperlink("#Target", "jump")), new Paragraph(new TextRun("{{EndRepeat}}")));
        for (DocumentFormat format : FORMATS) {
            byte[] input = write(source, format);
            Written written = write(DocumentTemplate.fromBytes(input).repeatRegion("Rows", List.of(Map.of(), Map.of())), format);
            assertFalse(written.result().hasWarnings(), format + ": local bookmarks can be repeated");
            XElement root = XDocument.parse(written.xml()).root();
            List<String> names = bookmarkNames(root, format);
            assertTrue(names.size() == 2 && !names.get(0).equals(names.get(1)) && names.equals(linkTargets(root, format)), format + ": " + names + " " + linkTargets(root, format));
            if (format == DocumentFormat.DOCX) {
                List<String> starts = root.descendants(XName.of(W, "bookmarkStart")).stream().map(node -> node.attributeValue(XName.of(W, "id"))).toList();
                List<String> ends = root.descendants(XName.of(W, "bookmarkEnd")).stream().map(node -> node.attributeValue(XName.of(W, "id"))).toList();
                assertTrue(starts.stream().distinct().count() == 2 && starts.equals(ends), "DOCX: bookmark IDs are unique and paired");
            }

            PortableDocument markerSource = document(new Paragraph(List.of(new Bookmark("Marker"), new TextRun("{{Repeat:Rows}}"))),
                    new Paragraph(new TextRun("{{Name}}")), new Paragraph(new TextRun("{{EndRepeat}}")));
            Written marker = write(DocumentTemplate.fromBytes(write(markerSource, format)).bindText("Name", "changed").repeatRegion("Rows", List.of(Map.of(), Map.of())), format);
            assertTrue(marker.result().hasWarnings() && marker.xml().contains("{{Name}}") && marker.xml().contains("Marker"), format + ": bookmark-bearing markers are preserved");

            PortableDocument rowSource = document(new TableBlock(List.of(new TableRow(new TableCell(new Paragraph(List.of(
                    new TextRun("{{Rows}}"), new Bookmark("RowTarget"), new Hyperlink("#RowTarget", "jump"))))))));
            Written row = write(DocumentTemplate.fromBytes(write(rowSource, format)).repeatRows("Rows", List.of(Map.of(), Map.of())), format);
            XElement rowRoot = XDocument.parse(row.xml()).root();
            List<String> rowNames = bookmarkNames(rowRoot, format);
            assertTrue(!row.result().hasWarnings() && rowNames.size() == 2 && !rowNames.get(0).equals(rowNames.get(1)) && rowNames.equals(linkTargets(rowRoot, format)),
                    format + ": repeated rows preserve their own bookmark links");

            if (format == DocumentFormat.DOCX) {
                XDocument content = XDocument.parse(DocumentWriterTest.entry(input, "word/document.xml"), true);
                XElement start = content.root().descendants(XName.of(W, "bookmarkStart")).get(0);
                XElement end = content.root().descendants(XName.of(W, "bookmarkEnd")).get(0);
                XElement paragraph = start.ancestors().stream().filter(element -> element.name().equals(XName.of(W, "p"))).findFirst().orElseThrow();
                XElement next = paragraph.elementsAfterSelf().stream().filter(element -> element.name().equals(XName.of(W, "p"))).findFirst().orElseThrow();
                end.remove();
                next.add(end);
                byte[] crossPackage = replacePart(input, "word/document.xml", content.toString().getBytes(StandardCharsets.UTF_8));
                Written cross = write(DocumentTemplate.fromBytes(crossPackage).repeatRegion("Rows", List.of(Map.of(), Map.of())), format);
                assertTrue(!cross.result().hasWarnings() && !cross.xml().contains("{{Repeat:Rows}}"), "DOCX: a cross-paragraph bookmark range is cloned " + cross.result().warnings());
                XElement crossRoot = XDocument.parse(cross.xml()).root();
                List<String> crossNames = bookmarkNames(crossRoot, format);
                assertTrue(crossNames.size() == 2 && !crossNames.get(0).equals(crossNames.get(1)) && crossRoot.descendants(XName.of(W, "bookmarkEnd")).size() == 2);
            }
        }
    }

    @Test
    void enforcesRepeatRegionLimits() throws IOException {
        PortableDocument source = PortableDocument.create().paragraph("{{Repeat:Rows}}").paragraph("{{Name}}").paragraph("{{EndRepeat}}").build();
        for (DocumentFormat format : FORMATS) {
            DocumentTemplate template = DocumentTemplate.fromBytes(write(source, format)).repeatRegion("Rows", List.of(Map.of("Name", "12345"), Map.of("Name", "ok")));
            for (ResourceLimits limits : List.of(ResourceLimits.DEFAULT.withMaxBlocks(1), ResourceLimits.DEFAULT.withMaxTextLength(4))) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                assertThrows(DocumentValidationException.class, () -> DocumentWriter.write(EMPTY, output, format, options(template, format, limits, null)));
                assertEquals(0, output.size(), format + ": a limit fails before output is written");
            }
        }
    }

    @Test
    void keepsRepeatBindingsIndependent() throws IOException {
        PortableDocument source = PortableDocument.create().paragraph("{{Repeat:Rows}}").paragraph("Block {{Name}}").paragraph("{{EndRepeat}}")
                .table(table -> table.row("{{Rows}}{{Name}}")).paragraph("{{Repeat:Label}}").build();
        for (DocumentFormat format : FORMATS) {
            DocumentTemplate template = DocumentTemplate.fromBytes(write(source, format)).repeatRegion("Rows", List.of(Map.of("Name", "region")))
                    .repeatRows("Rows", List.of(Map.of("Name", "row"))).bindText("Repeat:Label", "ordinary placeholder");
            Written written = write(template, format);
            String text = XDocument.parse(written.xml()).root().value().replace(" ", "");
            assertTrue(!written.result().hasWarnings() && text.contains("region") && text.contains("row") && text.contains("ordinaryplaceholder"), format + ": " + text);
        }
    }

    @Test
    void removesDuplicateWordParagraphIds() throws IOException {
        byte[] bytes = write(PortableDocument.create().paragraph("{{Repeat:Rows}}").paragraph("{{Name}}").paragraph("{{EndRepeat}}").build(), DocumentFormat.DOCX);
        XDocument xml = XDocument.parse(DocumentWriterTest.entry(bytes, "word/document.xml"), true);
        List<XElement> paragraphs = xml.root().descendants(XName.of(W, "p"));
        for (int index = 0; index < paragraphs.size(); index++) {
            paragraphs.get(index).setAttributeValue(XName.of(W14, "paraId"), String.format("%08X", index + 1));
            paragraphs.get(index).setAttributeValue(XName.of(W14, "textId"), "00000001");
        }
        byte[] changed = replacePart(bytes, "word/document.xml", xml.toString().getBytes(StandardCharsets.UTF_8));
        Written written = write(DocumentTemplate.fromBytes(changed).repeatRegion("Rows", List.of(Map.of("Name", "one"), Map.of("Name", "two"))), DocumentFormat.DOCX);
        List<XElement> output = XDocument.parse(written.xml()).root().descendants(XName.of(W, "p"));
        List<String> ids = output.stream().map(p -> p.attributeValue(XName.of(W14, "paraId"))).filter(id -> id != null).toList();
        assertTrue(!written.result().hasWarnings() && ids.size() == 1, "DOCX: repeated paragraphs do not duplicate Word paragraph IDs " + ids);
        assertTrue(output.stream().allMatch(p -> p.attribute(XName.of(W14, "textId")) == null || p.attribute(XName.of(W14, "paraId")) != null));
    }

    @Test
    void repeatsPerParentData() throws IOException {
        List<TemplateRegionRow> groups = List.of(group("A", List.of(item("Apple"), item("{{Group}}"))), group("B", List.of(item("Pear"))), group("C", List.of()), group("D", null));
        PortableDocument source = PortableDocument.create().paragraph("{{Repeat:Groups}}").paragraph("Group={{Group}}").paragraph("{{Repeat:Items}}")
                .paragraph("Item={{Item}};Group={{Group}}").paragraph("{{EndRepeat}}").paragraph("{{EndRepeat}}").build();
        for (DocumentFormat format : FORMATS) {
            DocumentTemplate template = DocumentTemplate.fromBytes(write(source, format)).repeatRegion("Items", List.of(Map.of("Item", "Fallback")))
                    .repeatNestedRegion("Groups", groups);
            Written written = write(template, format);
            String text = XDocument.parse(written.xml()).root().value();
            assertFalse(written.result().hasWarnings());
            assertTrue(text.contains("Item=Apple;Group=A") && text.contains("Item={{Group}};Group=A") && text.contains("Item=Pear;Group=B"), text);
            assertTrue(!text.contains("Item=Pear;Group=A") && !text.contains("Item=Apple;Group=B") && !text.contains("Item=Fallback;Group=C")
                    && text.contains("Item=Fallback;Group=D"), text);
            PortableDocument read = DocumentReader.read(new ByteArrayInputStream(written.packageBytes()), format).document();
            assertTrue(DocumentSearch.find(read, new TextQuery("Apple")).size() == 1 && DocumentSearch.find(read, new TextQuery("Pear")).size() == 1
                    && DocumentSearch.find(read, new TextQuery("Fallback")).size() == 1);
        }
    }

    @Test
    void validatesNestedRegionData() throws IOException {
        Map<String, String> childValues = new HashMap<>(Map.of("Qty", "3"));
        TemplateRegionRow parent = new TemplateRegionRow(Map.of(), Map.of("Items", List.of(new TemplateRegionRow(childValues))));
        for (DocumentFormat format : FORMATS) {
            byte[] bytes = textTemplate("{{Repeat:Groups}}", format);
            DocumentTemplate template = DocumentTemplate.fromBytes(bytes).declare("Qty", TemplatePlaceholderType.NUMBER).repeatNestedRegion("Groups", List.of(parent));
            childValues.put("Qty", "invalid");
            // .NET keeps the caller's dictionary and catches the change when writing; Java copies the values, so it cannot change.
            write(template, format);
            TemplateRegionRow invalid = new TemplateRegionRow(Map.of(), Map.of("Items", List.of(new TemplateRegionRow(childValues))));
            assertThrows(IllegalArgumentException.class, () -> DocumentTemplate.fromBytes(bytes).repeatNestedRegion("Groups", List.of(invalid)).declare("Qty", TemplatePlaceholderType.NUMBER));
            childValues.put("Qty", "3");
        }
    }

    @Test
    void repeatsPerParentTableRows() throws IOException {
        PortableDocument source = PortableDocument.create().table(table -> table.row("{{Repeat:Groups}}").row("Group={{Group}}").row("{{Repeat:Items}}")
                .row("Item={{Item}};Group={{Group}}").row("{{EndRepeat}}").row("{{EndRepeat}}")).build();
        for (DocumentFormat format : FORMATS) {
            DocumentTemplate template = DocumentTemplate.fromBytes(write(source, format)).repeatNestedRegion("Groups",
                    List.of(group("A", List.of(item("Apple"), item("Plum"))), group("B", List.of(item("Pear")))));
            Written written = write(template, format);
            List<String> rows = named(XDocument.parse(written.xml()).root(), rowName(format)).stream().map(XElement::value).toList();
            assertTrue(!written.result().hasWarnings() && rows.size() == 5, format + ": " + rows);
            assertTrue(rows.get(1).contains("Item=Apple;Group=A") && rows.get(2).contains("Item=Plum;Group=A") && rows.get(4).contains("Item=Pear;Group=B"), rows.toString());
        }
    }

    @Test
    void repeatsThreeDataLevels() throws IOException {
        List<TemplateRegionRow> data = List.of(
                row("Group", "A", "Items", row("Item", "X", "Options", row("Option", "red", null), row("Option", "blue", null))),
                row("Group", "B", "Items", row("Item", "Y", "Options", row("Option", "small", null))));
        PortableDocument source = PortableDocument.create().paragraph("{{Repeat:Groups}}").paragraph("{{Repeat:Items}}").paragraph("{{Repeat:Options}}")
                .paragraph("{{Group}}/{{Item}}/{{Option}}").paragraph("{{EndRepeat}}").paragraph("{{EndRepeat}}").paragraph("{{EndRepeat}}").build();
        for (DocumentFormat format : FORMATS) {
            Written written = write(DocumentTemplate.fromBytes(write(source, format)).repeatNestedRegion("Groups", data), format);
            String text = XDocument.parse(written.xml()).root().value();
            assertTrue(!written.result().hasWarnings() && text.contains("A/X/red") && text.contains("A/X/blue") && text.contains("B/Y/small") && !text.contains("B/X/"), text);
        }
    }

    @Test
    void scansPlainRegionSiblingsLinearly() {
        XElement root = new XElement(XName.of("root"));
        for (int index = 0; index < 3000; index++) {
            root.add(new XElement(XName.of("p"), "plain"));
        }
        int[] calls = {0};
        Predicate<XElement> candidate = element -> {
            calls[0]++;
            return element.name().localName().equals("p");
        };
        java.util.function.Function<XElement, List<XText>> texts = element -> element.descendantNodes().stream().filter(XText.class::isInstance).map(XText.class::cast).toList();
        TemplateRegionExpander expander = new TemplateRegionExpander(Map.of("Unused", List.of()), new HashMap<String, TemplateContent>(), candidate, element -> false,
                texts, texts, (element, flag) -> false, element -> { }, value -> value, String::length,
                message -> {
                    throw new IllegalStateException(message);
                }, ResourceLimits.DEFAULT, elements -> false, new TemplateTextBudget(Long.MAX_VALUE));
        expander.expand(root);
        assertTrue(calls[0] <= 12000, "repeat region scanning visits plain siblings linearly; got " + calls[0] + " checks");
    }

    // --- helpers -------------------------------------------------------------------------------------------------

    private record Written(String xml, WriteResult result, byte[] packageBytes) {}

    private static Paragraph[] lines(String... texts) {
        return java.util.Arrays.stream(texts).map(text -> new Paragraph(new TextRun(text))).toArray(Paragraph[]::new);
    }

    private static PortableDocument document(Block... blocks) {
        return new PortableDocument(new DocumentMetadata(), new Section(List.of(blocks)));
    }

    private static byte[] template(DocumentFormat format, Paragraph... paragraphs) throws IOException {
        return write(document(paragraphs), format);
    }

    private static byte[] textTemplate(String text, DocumentFormat format) throws IOException {
        return write(PortableDocument.create().paragraph(text).build(), format);
    }

    private static byte[] write(PortableDocument document, DocumentFormat format) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        DocumentWriter.write(document, buffer, format);
        return buffer.toByteArray();
    }

    private static WriteOptions<?> options(DocumentTemplate template, DocumentFormat format, ResourceLimits limits, InvalidXmlCharacterBehavior xml) {
        ResourceLimits effectiveLimits = limits != null ? limits : ResourceLimits.DEFAULT;
        InvalidXmlCharacterBehavior effectiveXml = xml != null ? xml : InvalidXmlCharacterBehavior.REPLACE;
        return format == DocumentFormat.DOCX
                ? DocxWriteOptions.DEFAULT.withTemplate(template).withLimits(effectiveLimits).withInvalidXmlCharacters(effectiveXml)
                : OdtWriteOptions.DEFAULT.withTemplate(template).withLimits(effectiveLimits).withInvalidXmlCharacters(effectiveXml);
    }

    private static byte[] writeStream(DocumentTemplate template, DocumentFormat format) throws IOException {
        return writeStream(template, format, null, null);
    }

    private static byte[] writeStream(DocumentTemplate template, DocumentFormat format, ResourceLimits limits, InvalidXmlCharacterBehavior xml) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        DocumentWriter.write(EMPTY, output, format, options(template, format, limits, xml));
        return output.toByteArray();
    }

    private static Written write(DocumentTemplate template, DocumentFormat format) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(EMPTY, output, format, options(template, format, null, null));
        byte[] bytes = output.toByteArray();
        return new Written(DocumentWriterTest.entry(bytes, format == DocumentFormat.DOCX ? "word/document.xml" : "content.xml"), result, bytes);
    }

    private static String readBack(byte[] bytes, DocumentFormat format) throws IOException {
        return DocumentReader.read(new ByteArrayInputStream(bytes), format).document().sections().get(0).blocks().stream().filter(Paragraph.class::isInstance)
                .map(block -> ((Paragraph) block).inlines().stream().filter(TextRun.class::isInstance).map(run -> ((TextRun) run).text()).collect(Collectors.joining()))
                .collect(Collectors.joining("|"));
    }

    private static TemplateRegionRow item(String value) {
        return new TemplateRegionRow(Map.of("Item", value));
    }

    private static TemplateRegionRow group(String name, List<TemplateRegionRow> items) {
        return items == null ? new TemplateRegionRow(Map.of("Group", name)) : new TemplateRegionRow(Map.of("Group", name), Map.of("Items", items));
    }

    private static TemplateRegionRow row(String field, String value, String childName, TemplateRegionRow... children) {
        return childName == null ? new TemplateRegionRow(Map.of(field, value)) : new TemplateRegionRow(Map.of(field, value), Map.of(childName, List.of(children)));
    }

    private static String rowName(DocumentFormat format) {
        return format == DocumentFormat.DOCX ? "tr" : "table-row";
    }

    private static List<XElement> named(XElement root, String localName) {
        return root.descendants().stream().filter(element -> element.name().localName().equals(localName)).toList();
    }

    private static int count(XElement root, String localName) {
        return named(root, localName).size();
    }

    private static String attribute(XElement element, String localName) {
        return element.attributes().stream().filter(attribute -> attribute.name().localName().equals(localName)).findFirst().orElseThrow().value();
    }

    private static int occurrences(String text, String value) {
        int count = 0;
        for (int index = text.indexOf(value); index >= 0; index = text.indexOf(value, index + value.length())) {
            count++;
        }
        return count;
    }

    private static void checkPictures(XElement root, DocumentFormat format) {
        if (format == DocumentFormat.DOCX) {
            List<String> ids = root.descendants(XName.of(WP, "docPr")).stream().map(element -> element.attributeValue(XName.of("id"))).toList();
            assertTrue(ids.size() == 2 && ids.stream().distinct().count() == 2, "DOCX: repeated pictures have distinct drawing IDs " + ids);
        } else {
            List<XElement> frames = root.descendants(XName.of(DRAW, "frame"));
            assertTrue(frames.size() == 2 && frames.stream().filter(frame -> frame.attribute(XName.of(DRAW, "name")) != null).count() == 1,
                    "ODT: repeated images do not duplicate frame names");
        }
    }

    private static List<String> bookmarkNames(XElement root, DocumentFormat format) {
        return format == DocumentFormat.DOCX
                ? root.descendants(XName.of(W, "bookmarkStart")).stream().map(node -> node.attributeValue(XName.of(W, "name"))).toList()
                : root.descendants(XName.of(TEXT, "bookmark")).stream().map(node -> node.attributeValue(XName.of(TEXT, "name"))).toList();
    }

    private static List<String> linkTargets(XElement root, DocumentFormat format) {
        return format == DocumentFormat.DOCX
                ? root.descendants(XName.of(W, "hyperlink")).stream().map(node -> node.attributeValue(XName.of(W, "anchor"))).toList()
                : root.descendants(XName.of(TEXT, "a")).stream().map(node -> node.attributeValue(XName.of(XLINK, "href")).substring(1)).toList();
    }

    private static byte[] replacePart(byte[] zip, String name, byte[] content) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(zip)); ZipOutputStream output = new ZipOutputStream(buffer)) {
            for (ZipEntry entry = input.getNextEntry(); entry != null; entry = input.getNextEntry()) {
                output.putNextEntry(new ZipEntry(entry.getName()));
                output.write(entry.getName().equals(name) ? content : input.readAllBytes());
                output.closeEntry();
            }
        }
        return buffer.toByteArray();
    }

    /** A width × height PNG filled with one RGB colour (TestImages.RgbPng). */
    static byte[] rgbPng(int width, int height, int red, int green, int blue) {
        try {
            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            for (int y = 0; y < height; y++) {
                raw.write(0);
                for (int x = 0; x < width; x++) {
                    raw.write(red);
                    raw.write(green);
                    raw.write(blue);
                }
            }
            ByteArrayOutputStream compressed = new ByteArrayOutputStream();
            try (DeflaterOutputStream zlib = new DeflaterOutputStream(compressed)) {
                zlib.write(raw.toByteArray());
            }
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            png.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
            chunk(png, "IHDR", ByteBuffer.allocate(13).putInt(width).putInt(height).put((byte) 8).put((byte) 2).put((byte) 0).put((byte) 0).put((byte) 0).array());
            chunk(png, "IDAT", compressed.toByteArray());
            chunk(png, "IEND", new byte[0]);
            return png.toByteArray();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static void chunk(ByteArrayOutputStream png, String type, byte[] data) throws IOException {
        byte[] name = type.getBytes(StandardCharsets.US_ASCII);
        png.write(ByteBuffer.allocate(4).putInt(data.length).array());
        png.write(name);
        png.write(data);
        CRC32 crc = new CRC32();
        crc.update(name);
        crc.update(data);
        png.write(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }
}
