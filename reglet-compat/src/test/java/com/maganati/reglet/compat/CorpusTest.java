package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.pdf.PdfDocumentReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * Port of CorpusChecks (AF04) with RoundTripCorpus (AF03) and PreservationDiff (AF02): every case of the manifest
 * {@code fixtures/roundtrip/corpus.txt} is generated in code and checked for package losses, verbatim write-back,
 * unchanged text or preserved unmodelled content.
 */
class CorpusTest {
    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String OFFICE = "urn:oasis:names:tc:opendocument:xmlns:office:1.0";
    private static final String TEXT = "urn:oasis:names:tc:opendocument:xmlns:text:1.0";
    private static final String DC = "http://purl.org/dc/elements/1.1/";
    private static final Set<String> GENERATORS = Set.of("docx-generated", "odt-generated", "docx-unknown-part", "odt-unknown-part", "docx-unmodelled-body",
            "docx-edit-unmodelled", "docx-edit-unmodelled-styled", "docx-edit-unmodelled-insert", "odt-edit-unmodelled", "odt-edit-unmodelled-heading",
            "odt-edit-unmodelled-insert", "odt-edit-unmodelled-multisection", "odt-edit-unmodelled-formatted", "odt-edit-unmodelled-list", "odt-edit-unmodelled-table",
            "odt-edit-unmodelled-formatted-table", "odt-edit-unmodelled-table-level-formatted", "odt-edit-unmodelled-broken-table", "pdf-generated");

    private record Case(String id, DocumentFormat format, Set<String> allowedLosses, String check) {}

    private static List<Case> manifest() {
        List<Case> cases = new ArrayList<>();
        for (String raw : new String(Internals.resource("roundtrip/corpus.txt"), StandardCharsets.UTF_8).split("\n")) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] fields = line.split("\\|", -1);
            assertEquals(4, fields.length, "manifest line: " + raw);
            String id = fields[0].strip();
            assertTrue(cases.stream().noneMatch(entry -> entry.id().equals(id)), "duplicate case " + id);
            Set<String> allowed = new LinkedHashSet<>();
            if (!fields[2].strip().equals("-")) {
                for (String name : fields[2].split(",")) {
                    if (!name.isBlank()) {
                        allowed.add(name.strip());
                    }
                }
            }
            DocumentFormat format = switch (fields[1].strip()) {
                case "docx" -> DocumentFormat.DOCX;
                case "odt" -> DocumentFormat.ODT;
                case "pdf" -> DocumentFormat.PDF;
                default -> throw new IllegalStateException("unknown format " + fields[1]);
            };
            cases.add(new Case(id, format, allowed, fields[3].strip()));
        }
        Set<String> ids = new TreeSet<>();
        cases.forEach(entry -> ids.add(entry.id()));
        assertEquals(new TreeSet<>(GENERATORS), ids, "manifest and generators stay in sync");
        return cases;
    }

    @TestFactory
    List<DynamicTest> corpus() {
        return manifest().stream().map(item -> DynamicTest.dynamicTest(item.id(), () -> run(item))).toList();
    }

    private static void run(Case item) throws IOException {
        byte[] original = generate(item.id());
        switch (item.check()) {
            case "parts" -> {
                byte[] rewritten = Packages.write(Packages.read(original, item.format()), item.format());
                validate(item, rewritten);
                Set<String> losses = losses(original, rewritten);
                Set<String> unexpected = new TreeSet<>(losses);
                unexpected.removeAll(item.allowedLosses());
                assertTrue(unexpected.isEmpty(), "unexpected package loss: " + unexpected);
                Set<String> stale = new TreeSet<>(item.allowedLosses());
                stale.removeAll(losses);
                assertTrue(stale.isEmpty(), "the allowlist lists parts that are no longer lost: " + stale);
            }
            case "text" -> {
                PdfDocumentReader reader = new PdfDocumentReader();
                List<String> before = reader.readPageTexts(new ByteArrayInputStream(original));
                List<String> after = reader.readPageTexts(new ByteArrayInputStream(Packages.write(Packages.read(original, item.format()), item.format())));
                assertEquals(before, after, "extracted text changed");
            }
            case "verbatim" -> {
                byte[] rewritten = Packages.write(Packages.read(original, item.format()), item.format());
                validate(item, rewritten);
                assertArrayEquals(original, rewritten, "an unchanged document is written back byte-identically");
            }
            case "preserve-block", "preserve-insert" -> {
                PortableDocument document = Packages.read(original, item.format());
                List<Block> blocks = new ArrayList<>(document.sections().get(0).blocks());
                if (item.check().equals("preserve-block")) {
                    blocks.set(blocks.size() - 1, new Paragraph(new TextRun("changed")));
                } else {
                    blocks.add(Math.min(1, blocks.size()), new Paragraph(new TextRun("inserted")));
                }
                List<Section> sections = new ArrayList<>(document.sections());
                sections.set(0, sections.get(0).withBlocks(blocks));
                byte[] rewritten = Packages.write(document.withSections(sections), item.format());
                validate(item, rewritten);
                String xml = Packages.readText(rewritten, item.format() == DocumentFormat.DOCX ? "word/document.xml" : "content.xml");
                String marker = item.format() == DocumentFormat.DOCX ? "commentRangeStart" : "office:annotation";
                assertTrue(xml.contains(marker), "the unmodelled block content was lost (" + marker + ")");
                if (item.check().equals("preserve-insert")) {
                    assertTrue(xml.contains("inserted"), "the inserted block was written");
                }
            }
            default -> throw new IllegalStateException("unknown check " + item.check());
        }
    }

    /** Only DOCX is validated: the injected ODT part is not in the manifest, which the ODT validator rightly rejects. */
    private static void validate(Case item, byte[] bytes) {
        if (item.format() == DocumentFormat.DOCX) {
            assertEquals(List.of(), PackageValidators.docx(bytes));
        }
    }

    /** PreservationDiff.Losses: the parts present in the original and absent after the rewrite. */
    private static Set<String> losses(byte[] original, byte[] rewritten) {
        Map<String, String> before = hashes(original);
        Map<String, String> after = hashes(rewritten);
        Set<String> lost = new TreeSet<>(before.keySet());
        lost.removeAll(after.keySet());
        return lost;
    }

    private static Map<String, String> hashes(byte[] zip) {
        Map<String, String> parts = new TreeMap<>();
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            for (Packages.Entry entry : Packages.entries(zip)) {
                parts.put(entry.name(), HexFormat.of().formatHex(sha.digest(entry.data())));
            }
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
        return parts;
    }

    // --- RoundTripCorpus generators ------------------------------------------------------------------------------

    private static byte[] generate(String id) {
        return switch (id) {
            case "docx-generated" -> Packages.write(Packages.sampleDocument(), DocumentFormat.DOCX);
            case "odt-generated" -> Packages.write(Packages.sampleDocument(), DocumentFormat.ODT);
            case "docx-unknown-part" -> Packages.addPart(Packages.write(Packages.sampleDocument(), DocumentFormat.DOCX), "custom/extra.xml", "<extra/>");
            case "odt-unknown-part" -> Packages.addPart(Packages.write(Packages.sampleDocument(), DocumentFormat.ODT), "custom/extra.xml", "<extra/>");
            case "docx-unmodelled-body" -> docxComment(Packages.write(Packages.sampleDocument(), DocumentFormat.DOCX));
            case "docx-edit-unmodelled", "docx-edit-unmodelled-insert" -> docxComment(plain(DocumentFormat.DOCX));
            case "docx-edit-unmodelled-styled" -> docxComment(headingAndParagraphs(DocumentFormat.DOCX));
            case "odt-edit-unmodelled", "odt-edit-unmodelled-insert" -> odtAnnotation(plain(DocumentFormat.ODT));
            case "odt-edit-unmodelled-heading" -> odtAnnotation(headingAndParagraphs(DocumentFormat.ODT));
            case "odt-edit-unmodelled-multisection" -> odtAnnotation(Packages.write(new PortableDocument(english(), List.of(
                    new Section(List.<Block>of(new Paragraph(new TextRun("first")), new Paragraph(new TextRun("second")))),
                    new Section(List.<Block>of(new Paragraph(new TextRun("third")), new Paragraph(new TextRun("fourth")))))), DocumentFormat.ODT));
            case "odt-edit-unmodelled-formatted" -> odtAnnotation(odt(new Paragraph(new TextRun("bold").withBold(true)).withStyle(new ParagraphStyle().withAlignment(TextAlignment.JUSTIFY))));
            case "odt-edit-unmodelled-list" -> odtAnnotation(Packages.write(Lists.document(english(), new Section(List.<Block>of(Lists.list(ListKind.BULLET,
                    List.of(new ListItem(new Paragraph(new TextRun("a"))), new ListItem(new Paragraph(new TextRun("b"))))), new Paragraph(new TextRun("second")),
                    new Paragraph(new TextRun("third"))))), DocumentFormat.ODT));
            case "odt-edit-unmodelled-table" -> odtAnnotation(odt(table()));
            case "odt-edit-unmodelled-formatted-table" -> odtAnnotation(odt(new TableBlock(List.of(new TableRow(new TableCell("A").withBackground(Color.fromHex("#FF0000")),
                    new TableCell("B")), new TableRow(new TableCell("1"), new TableCell("2"))))));
            case "odt-edit-unmodelled-table-level-formatted" -> odtAnnotation(odt(table().withBorder(new ParagraphBorder())));
            case "odt-edit-unmodelled-broken-table" -> odtAnnotation(Packages.write(new PortableDocument(english(), new Section(List.<Block>of(new PageBreak(),
                    table().withBorder(new ParagraphBorder()), new Paragraph(new TextRun("second")), new Paragraph(new TextRun("third"))))), DocumentFormat.ODT));
            case "pdf-generated" -> Packages.write(PortableDocument.create().paragraph("RoundTripCorpusText").build(), DocumentFormat.PDF);
            default -> throw new IllegalStateException("No generator for corpus case '" + id + "'.");
        };
    }

    private static DocumentMetadata english() {
        return new DocumentMetadata().withLanguage("en-US");
    }

    private static TableBlock table() {
        return new TableBlock(List.of(new TableRow(new TableCell("A"), new TableCell("B")), new TableRow(new TableCell("1"), new TableCell("2"))));
    }

    /** The block first, then "second" and "third". */
    private static byte[] odt(Block first) {
        return Packages.write(new PortableDocument(english(), new Section(List.of(first, new Paragraph(new TextRun("second")), new Paragraph(new TextRun("third"))))), DocumentFormat.ODT);
    }

    private static byte[] plain(DocumentFormat format) {
        return Packages.write(PortableDocument.create().paragraph("first").paragraph("second").paragraph("third").build(), format);
    }

    private static byte[] headingAndParagraphs(DocumentFormat format) {
        return Packages.write(new PortableDocument(english(), new Section(List.<Block>of(new Heading(HeadingLevel.LEVEL1, new TextRun("title")), new Paragraph(new TextRun("body")),
                new Paragraph(new TextRun("tail"))))), format);
    }

    /** Adds an unmodelled comment range to the first DOCX paragraph. */
    private static byte[] docxComment(byte[] bytes) {
        XDocument xml = XDocument.parse(Packages.readText(bytes, "word/document.xml"));
        XElement paragraph = xml.root().element(XName.of(W, "body")).elements(XName.of(W, "p")).get(0);
        paragraph.addFirst(new XElement(XName.of(W, "commentRangeStart"), new XAttribute(XName.of(W, "id"), "1")));
        paragraph.add(new XElement(XName.of(W, "commentRangeEnd"), new XAttribute(XName.of(W, "id"), "1")));
        return Packages.replacePart(bytes, "word/document.xml", xml.toString());
    }

    /** Adds an unmodelled annotation to the first ODT paragraph. */
    private static byte[] odtAnnotation(byte[] bytes) {
        XDocument xml = XDocument.parse(Packages.readText(bytes, "content.xml"));
        XElement body = xml.root().element(XName.of(OFFICE, "body")).element(XName.of(OFFICE, "text"));
        List<XElement> sections = body.elements(XName.of(TEXT, "section"));
        XElement container = sections.isEmpty() ? body : sections.get(0);
        XElement first = container.descendants().stream().filter(element -> element.name().equals(XName.of(TEXT, "p")) || element.name().equals(XName.of(TEXT, "h")))
                .findFirst().orElseThrow();
        first.add(new XElement(XName.of(OFFICE, "annotation"), new XElement(XName.of(DC, "creator"), "me"), new XElement(XName.of(DC, "date"), "2020-01-01T00:00:00"),
                new XElement(XName.of(TEXT, "p"), "note")));
        return Packages.replacePart(bytes, "content.xml", xml.toString());
    }

}
