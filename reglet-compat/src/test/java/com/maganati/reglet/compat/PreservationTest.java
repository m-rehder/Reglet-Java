package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentDefaults;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentSearch;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListBlock;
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
import com.maganati.reglet.TextQuery;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.UnsupportedContentBehavior;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.docx.DocxDocumentWriter;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Port of PreservationChecks (AF-A to AF-C, OF-A01, OF-B08): the canonical model comparer, the package preservation
 * diff and the preserving round trip of DOCX and ODT (unknown parts, unmodelled blocks, source styles and settings).
 */
class PreservationTest {
    private static final XNamespace W = XNamespace.get("http://schemas.openxmlformats.org/wordprocessingml/2006/main");
    private static final XNamespace WP = XNamespace.get("http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing");
    private static final XNamespace OFFICE = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:office:1.0");
    private static final XNamespace TEXT = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:text:1.0");
    private static final XNamespace STYLE = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:style:1.0");
    private static final XNamespace DRAW = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:drawing:1.0");
    private static final XNamespace SVG = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0");
    private static final XNamespace DC = XNamespace.get("http://purl.org/dc/elements/1.1/");

    // --- helpers ------------------------------------------------------------------------------------------------

    private static byte[] write(PortableDocument document, DocumentFormat format) {
        return Packages.write(document, format);
    }

    private static PortableDocument read(byte[] pkg, DocumentFormat format) {
        return Packages.read(pkg, format);
    }

    private static String text(byte[] pkg, String part) {
        return Packages.readText(pkg, part);
    }

    private static Paragraph t(String text) {
        return new Paragraph(new TextRun(text));
    }

    private static DocumentMetadata english() {
        return new DocumentMetadata().withLanguage("en-US");
    }

    private static PortableDocument document(Block... blocks) {
        return new PortableDocument(english(), List.of(new Section(List.of(blocks))));
    }

    /** Edits the blocks of the first section. */
    private static PortableDocument editBlocks(PortableDocument document, UnaryOperator<List<Block>> edit) {
        List<Section> sections = new ArrayList<>(document.sections());
        sections.set(0, sections.get(0).withBlocks(edit.apply(new ArrayList<>(sections.get(0).blocks()))));
        return document.withSections(sections);
    }

    /** Replaces one block of the first section; a negative index counts from the end. */
    private static PortableDocument replaceBlock(PortableDocument document, int index, Block block) {
        return editBlocks(document, blocks -> {
            blocks.set(index < 0 ? blocks.size() + index : index, block);
            return blocks;
        });
    }

    /** Returns a copy with one block appended (a body change, so the body is regenerated). */
    private static PortableDocument withAddedBlock(PortableDocument document) {
        return editBlocks(document, blocks -> {
            blocks.add(t("added"));
            return blocks;
        });
    }

    private static void validDocx(byte[] pkg, String context) {
        List<String> errors = PackageValidators.docx(pkg);
        assertTrue(errors.isEmpty(), context + ": invalid DOCX package: " + String.join("; ", errors));
    }

    private static void validOdt(byte[] pkg, String context) {
        List<String> errors = PackageValidators.odt(pkg);
        assertTrue(errors.isEmpty(), context + ": the ODT package is valid: " + String.join("; ", errors));
    }

    private static XDocument xml(byte[] pkg, String part) {
        return XDocument.parse(text(pkg, part));
    }

    private static byte[] replaceXml(byte[] pkg, String part, XDocument xml) {
        return Packages.replacePart(pkg, part, xml.toString());
    }

    /** The office:text element, or its first section. */
    private static XElement odtContainer(XDocument xml) {
        XElement body = xml.root().element(OFFICE.name("body")).element(OFFICE.name("text"));
        List<XElement> sections = body.elements(TEXT.name("section"));
        return sections.isEmpty() ? body : sections.get(0);
    }

    private static void commentRange(XElement paragraph) {
        paragraph.addFirst(new XElement(W.name("commentRangeStart"), new XAttribute(W.name("id"), "1")));
        paragraph.add(new XElement(W.name("commentRangeEnd"), new XAttribute(W.name("id"), "1")));
    }

    private static byte[] injectCommentRange(byte[] pkg) {
        XDocument xml = xml(pkg, "word/document.xml");
        commentRange(xml.root().element(W.name("body")).elements(W.name("p")).get(0));
        return replaceXml(pkg, "word/document.xml", xml);
    }

    /** OF-B08: marks one paragraph of a header or footer part with unmodelled XML. */
    private static byte[] injectBandCommentRange(byte[] pkg, String part, int paragraphIndex) {
        XDocument xml = xml(pkg, part);
        commentRange(xml.root().elements(W.name("p")).get(paragraphIndex));
        return replaceXml(pkg, part, xml);
    }

    private static byte[] injectEmbeddedObject(byte[] pkg) {
        XDocument xml = xml(pkg, "word/document.xml");
        xml.root().element(W.name("body")).elements(W.name("p")).get(0).add(new XElement(W.name("r"), new XElement(W.name("object"))));
        return replaceXml(pkg, "word/document.xml", xml);
    }

    private static byte[] injectDrawingShape(byte[] pkg, int id) {
        XDocument xml = xml(pkg, "word/document.xml");
        xml.root().element(W.name("body")).elements(W.name("p")).get(0).add(new XElement(W.name("r"), new XElement(W.name("drawing"),
                new XElement(WP.name("inline"), new XElement(WP.name("docPr"), new XAttribute(XName.of("id"), String.valueOf(id)), new XAttribute(XName.of("name"), "shape"))))));
        return replaceXml(pkg, "word/document.xml", xml);
    }

    private static byte[] injectOdtAnnotation(byte[] pkg, String localName) {
        XDocument xml = xml(pkg, "content.xml");
        odtContainer(xml).descendants(TEXT.name(localName)).get(0).add(new XElement(OFFICE.name("annotation"), new XElement(DC.name("creator"), "me"),
                new XElement(DC.name("date"), "2020-01-01T00:00:00"), new XElement(TEXT.name("p"), "note")));
        return replaceXml(pkg, "content.xml", xml);
    }

    private static byte[] injectOdtAnnotation(byte[] pkg) {
        return injectOdtAnnotation(pkg, "p");
    }

    /** Adds a drawing frame with an unmodelled shape to a paragraph. */
    private static byte[] injectOdtDrawing(byte[] pkg) {
        XDocument xml = xml(pkg, "content.xml");
        odtContainer(xml).descendants(TEXT.name("p")).get(0).add(new XElement(DRAW.name("frame"), new XAttribute(DRAW.name("name"), "CustomFrame"),
                new XAttribute(TEXT.name("anchor-type"), "as-char"), new XAttribute(SVG.name("width"), "2cm"), new XAttribute(SVG.name("height"), "1cm"),
                new XElement(DRAW.name("rect"), new XAttribute(DRAW.name("name"), "CustomRect"), new XAttribute(SVG.name("x"), "0cm"), new XAttribute(SVG.name("y"), "0cm"),
                        new XAttribute(SVG.name("width"), "2cm"), new XAttribute(SVG.name("height"), "1cm"))));
        return replaceXml(pkg, "content.xml", xml);
    }

    /** Adds an office:name attribute to the first external link. */
    private static byte[] injectOdtLinkAttribute(byte[] pkg) {
        XDocument xml = xml(pkg, "content.xml");
        xml.root().descendants(TEXT.name("a")).get(0).setAttributeValue(OFFICE.name("name"), "KeptLink");
        return replaceXml(pkg, "content.xml", xml);
    }

    /** Moves the image frame of its own paragraph into the preceding text paragraph. */
    private static byte[] moveOdtImageIntoParagraph(byte[] pkg) {
        XDocument xml = xml(pkg, "content.xml");
        List<XElement> elements = odtContainer(xml).elements();
        int imageIndex = 0;
        while (elements.get(imageIndex).descendants(DRAW.name("frame")).isEmpty()) {
            imageIndex++;
        }
        XElement target = null;
        for (XElement element : elements.subList(0, imageIndex)) {
            if (element.name().equals(TEXT.name("p"))) {
                target = element;
            }
        }
        for (XElement frame : List.copyOf(elements.get(imageIndex).elements(DRAW.name("frame")))) {
            frame.remove();
            target.add(frame);
        }
        elements.get(imageIndex).remove();
        return replaceXml(pkg, "content.xml", xml);
    }

    /** Counts the elements of the drawing namespace with the given local name. */
    private static int drawings(String content, String localName) {
        return XDocument.parse(content).root().descendants(DRAW.name(localName)).size();
    }

    private static List<String> noteIds(byte[] pkg) {
        return xml(pkg, "word/document.xml").root().descendants(W.name("footnoteReference")).stream().map(reference -> reference.attributeValue(W.name("id"))).toList();
    }

    private static WriteResult writeDocx(PortableDocument document, DocxWriteOptions options) {
        try {
            return new DocxDocumentWriter().write(document, new ByteArrayOutputStream(), options);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static WriteResult write(PortableDocument document, DocumentFormat format, ByteArrayOutputStream buffer) {
        try {
            return DocumentWriter.write(document, buffer, format);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static boolean warned(WriteResult result, String part) {
        return result.warnings().stream().anyMatch(warning -> warning.message().contains(part));
    }

    private static String bandText(HeaderFooter band) {
        return band == null ? "" : band.blocks().stream().filter(Paragraph.class::isInstance).map(Paragraph.class::cast)
                .map(paragraph -> paragraph.inlines().stream().filter(TextRun.class::isInstance).map(TextRun.class::cast).map(TextRun::text).collect(Collectors.joining()))
                .collect(Collectors.joining("\n"));
    }

    private static PortableDocument bandSampleDocument() {
        return new PortableDocument(english(), List.of(new Section(t("body text")).withHeader(new HeaderFooter(List.<Block>of(t("first header line"), t("second header line"))))
                .withFooter(new HeaderFooter(t("footer text")))));
    }

    /** The part of the first page footer in a rewritten package (part names may shift). */
    private static String firstFooterPart(byte[] pkg) {
        return Packages.entries(pkg).stream().filter(entry -> entry.name().startsWith("word/footer") && entry.name().endsWith(".xml"))
                .filter(entry -> new String(entry.data(), java.nio.charset.StandardCharsets.UTF_8).contains("first page footer")).map(Packages.Entry::name).findFirst()
                .orElseThrow(() -> new AssertionError("OF-B08: the first page footer part is missing."));
    }

    // --- AF01/AF02: comparers -------------------------------------------------------------------------------------

    /** AF01: differences are detected per path, including properties the old dump ignored. */
    @Test
    void comparesModelsDeeply() {
        PortableDocument baseline = new PortableDocument(new DocumentMetadata(), List.of(new Section(t("text"))));
        PortableDocument changed = new PortableDocument(new DocumentMetadata(), List.of(new Section(new Paragraph(new TextRun("text").withKerning(Length.fromPoints(12))))));
        List<DocumentComparer.Difference> differences = DocumentComparer.compare(baseline, changed);
        assertEquals(1, differences.size(), "Exactly one difference: " + differences);
        assertTrue(differences.get(0).path().endsWith(".Kerning"), "The path names the changed property: " + differences.get(0).path());
    }

    /** AF01: a model equals itself (empty diff). */
    @Test
    void comparesIdenticalModels() {
        PortableDocument document = Packages.sampleDocument();
        assertTrue(DocumentComparer.compare(document, document).isEmpty());
    }

    /** AF02: an identical package is classified unchanged. */
    @Test
    void comparesPackages() {
        byte[] pkg = write(Packages.sampleDocument(), DocumentFormat.DOCX);
        List<PreservationDiff.Part> differences = PreservationDiff.compare(pkg, pkg);
        assertFalse(differences.isEmpty(), "The package has parts.");
        assertTrue(differences.stream().allMatch(part -> part.status() == PreservationDiff.Status.UNCHANGED), "An identical package is unchanged throughout.");
    }

    /** AF02: a part that disappears is reported as a loss; a new part as added. */
    @Test
    void detectsPackageLosses() {
        byte[] pkg = write(Packages.sampleDocument(), DocumentFormat.DOCX);
        byte[] extended = Packages.addPart(pkg, "custom/extra.xml", "<extra/>");
        List<PreservationDiff.Part> losses = PreservationDiff.losses(PreservationDiff.compare(extended, pkg));
        assertEquals(List.of(new PreservationDiff.Part("custom/extra.xml", PreservationDiff.Status.REMOVED)), losses);
        assertEquals(PreservationDiff.Status.ADDED, PreservationDiff.status(pkg, extended, "custom/extra.xml"), "A new part is classified as added.");
    }

    // --- DOCX -----------------------------------------------------------------------------------------------------

    /** AF05: an unmodelled DOCX package part survives a read and write byte-identically. */
    @Test
    void preservesUnknownPartsByteIdentical() {
        byte[] pkg = Packages.addPart(write(Packages.sampleDocument(), DocumentFormat.DOCX), "custom/extra.xml", "<extra value=\"42\"/>");
        byte[] rewritten = write(read(pkg, DocumentFormat.DOCX), DocumentFormat.DOCX);
        validDocx(rewritten, "AF05 unknown part");
        assertEquals(PreservationDiff.Status.UNCHANGED, PreservationDiff.status(pkg, rewritten, "custom/extra.xml"), "The unknown DOCX part is preserved byte-identically.");
    }

    /** AF07: an unmodified DOCX is written back byte-identically; a rebuilt one is regenerated. */
    @Test
    void writesUnmodifiedDocumentVerbatim() {
        byte[] source = Packages.addPart(write(Packages.sampleDocument(), DocumentFormat.DOCX), "custom/extra.xml", "<extra/>");
        PortableDocument document = read(source, DocumentFormat.DOCX);
        assertArrayEquals(source, write(document, DocumentFormat.DOCX), "An unmodified DOCX is written back byte-identically (open+save).");
        // The body is unchanged, so the original package is adopted and only the metadata is patched (AF07 body-unchanged).
        byte[] regenerated = write(document.withMetadata(document.metadata().withTitle("Changed")), DocumentFormat.DOCX);
        validDocx(regenerated, "AF07 modified");
        assertFalse(java.util.Arrays.equals(source, regenerated), "A modified DOCX is rewritten.");
        assertEquals(PreservationDiff.Status.UNCHANGED, PreservationDiff.status(source, regenerated, "custom/extra.xml"), "AF05 still preserves the unknown part after a change.");
    }

    /** AF08: source settings.xml content (rsids) survives a modified rewrite; the managed elements are merged in. */
    @Test
    void preservesSourceSettings() {
        String settings = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:settings xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                + "<w:rsids><w:rsidRoot w:val=\"00AB12CD\"/></w:rsids></w:settings>";
        byte[] pkg = Packages.replacePart(write(Packages.sampleDocument(), DocumentFormat.DOCX), "word/settings.xml", settings);
        byte[] rewritten = write(withAddedBlock(read(pkg, DocumentFormat.DOCX)), DocumentFormat.DOCX);
        validDocx(rewritten, "AF08 settings");
        String rewrittenSettings = text(rewritten, "word/settings.xml");
        assertTrue(rewrittenSettings.contains("rsidRoot"), "The source settings survive a rewrite (AF08).");
        assertTrue(rewrittenSettings.contains("compat"), "The managed compatibility setting is present (AF08).");
    }

    /** AF08: source styles survive a modified rewrite, missing generated styles are merged in; changed defaults regenerate. */
    @Test
    void preservesSourceStyles() {
        String styles = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                + "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Georgia\"/></w:rPr></w:rPrDefault></w:docDefaults>"
                + "<w:style w:type=\"paragraph\" w:styleId=\"CustomX\"><w:name w:val=\"Custom X\"/></w:style></w:styles>";
        byte[] pkg = Packages.replacePart(write(Packages.sampleDocument(), DocumentFormat.DOCX), "word/styles.xml", styles);
        PortableDocument document = read(pkg, DocumentFormat.DOCX);
        byte[] rewritten = write(withAddedBlock(document), DocumentFormat.DOCX);
        validDocx(rewritten, "AF08 styles");
        String rewrittenStyles = text(rewritten, "word/styles.xml");
        assertTrue(rewrittenStyles.contains("CustomX"), "The source style survives (AF08).");
        assertTrue(rewrittenStyles.contains("Georgia"), "The source docDefaults survive (AF08).");
        assertTrue(rewrittenStyles.contains("Heading1"), "A missing generated style is merged in (AF08).");
        // Changing the document defaults must not silently keep the source styles.
        String regenerated = text(write(document.withDefaults(DocumentDefaults.DEFAULT.withFontFamily("Arial")), DocumentFormat.DOCX), "word/styles.xml");
        assertFalse(regenerated.contains("Georgia"), "Changed defaults regenerate the styles (AF08).");
        assertTrue(regenerated.contains("Arial"), "The changed default wins (AF08).");
    }

    /** AF08: a source numbering.xml is kept and the generated definitions are appended with ids above the source maxima. */
    @Test
    void preservesSourceNumbering() {
        byte[] pkg = write(Packages.sampleDocument(), DocumentFormat.DOCX);
        // Add custom definitions (abstractNumId 5, numId 7) so the document's own list references stay resolvable.
        XDocument numbering = xml(pkg, "word/numbering.xml");
        XElement root = numbering.root();
        root.elements(W.name("num")).get(0).addBeforeSelf(new XElement(W.name("abstractNum"), new XAttribute(W.name("abstractNumId"), "5"),
                new XElement(W.name("lvl"), new XAttribute(W.name("ilvl"), "0"), new XElement(W.name("start"), new XAttribute(W.name("val"), "1")),
                        new XElement(W.name("numFmt"), new XAttribute(W.name("val"), "decimal")), new XElement(W.name("lvlText"), new XAttribute(W.name("val"), "%1.")))));
        root.add(new XElement(W.name("num"), new XAttribute(W.name("numId"), "7"), new XElement(W.name("abstractNumId"), new XAttribute(W.name("val"), "5"))));
        pkg = replaceXml(pkg, "word/numbering.xml", numbering);

        ListBlock added = Lists.list(ListKind.BULLET, List.of(new ListItem(t("added"))));
        PortableDocument document = editBlocks(read(pkg, DocumentFormat.DOCX), blocks -> {
            blocks.add(added);
            return blocks;
        });
        byte[] rewritten = write(Lists.withList(document, added), DocumentFormat.DOCX);
        validDocx(rewritten, "AF08 numbering");
        String rewrittenNumbering = text(rewritten, "word/numbering.xml");
        assertTrue(rewrittenNumbering.contains("w:abstractNumId=\"5\""), "AF08: the source abstractNum survives.");
        assertTrue(rewrittenNumbering.contains("w:numId=\"7\""), "AF08: the source num survives.");
        assertTrue(rewrittenNumbering.contains("w:numId=\"8\""), "AF08: the generated numId is offset above the source maximum.");
        assertTrue(text(rewritten, "word/document.xml").contains("w:numId w:val=\"8\""), "AF08: the regenerated list references the offset numId.");
        // ECMA-376: all abstractNum before all num.
        List<String> names = XDocument.parse(rewrittenNumbering).root().elements().stream().map(element -> element.name().localName()).toList();
        assertTrue(names.lastIndexOf("abstractNum") < names.indexOf("num"), "AF08: numbering.xml keeps the schema order (abstractNum before num).");
    }

    /** AF07 (body unchanged): a metadata-only edit adopts the original package, so only docProps/core.xml changes. */
    @Test
    void preservesBodyWhenOnlyMetadataChanges() {
        byte[] pkg = injectCommentRange(write(Packages.sampleDocument(), DocumentFormat.DOCX));
        PortableDocument document = read(pkg, DocumentFormat.DOCX);
        byte[] rewritten = write(document.withMetadata(document.metadata().withTitle("Renamed")), DocumentFormat.DOCX);
        validDocx(rewritten, "AF07 body unchanged");
        assertTrue(text(rewritten, "word/document.xml").contains("commentRangeStart"), "Unmodelled body XML survives a metadata-only edit (AF07).");
        assertTrue(text(rewritten, "docProps/core.xml").contains("Renamed"), "The metadata is updated in the adopted package (AF07).");
        assertArrayEquals(Packages.readPart(pkg, "word/document.xml"), Packages.readPart(rewritten, "word/document.xml"), "document.xml is byte-identical for an untouched body (AF07).");
    }

    /** AF06: when one block of a single-section body changes, another self-contained block is re-emitted verbatim. */
    @Test
    void preservesUnmodelledBlockWhenAnotherBlockChanges() {
        byte[] pkg = injectCommentRange(write(PortableDocument.create().paragraph("first").paragraph("second").paragraph("third").build(), DocumentFormat.DOCX));
        byte[] rewritten = write(replaceBlock(read(pkg, DocumentFormat.DOCX), 1, t("changed")), DocumentFormat.DOCX);
        validDocx(rewritten, "AF06 per-block");
        String documentXml = text(rewritten, "word/document.xml");
        assertTrue(documentXml.contains("commentRangeStart"), "AF06: the unmodelled block is kept.");
        assertTrue(documentXml.contains("changed"), "AF06: the changed block is regenerated.");
        assertFalse(java.util.Arrays.equals(Packages.readPart(pkg, "word/document.xml"), Packages.readPart(rewritten, "word/document.xml")), "AF06: the changed body differs.");
    }

    private static void requireKeptDocx(PortableDocument document, int changedIndex, String context) {
        byte[] pkg = injectCommentRange(write(document, DocumentFormat.DOCX));
        byte[] rewritten = write(replaceBlock(read(pkg, DocumentFormat.DOCX), changedIndex, t("changed")), DocumentFormat.DOCX);
        validDocx(rewritten, context);
        String documentXml = text(rewritten, "word/document.xml");
        assertTrue(documentXml.contains("commentRangeStart"), context + ": the unmodelled block is kept.");
        assertTrue(documentXml.contains("changed"), context + ": the changed block is regenerated.");
    }

    /** AF06/AF08: a styled block (heading with w:pStyle) is also re-emitted verbatim when the source styles are adopted. */
    @Test
    void preservesUnmodelledStyledBlockWhenAnotherBlockChanges() {
        requireKeptDocx(document(new Heading(HeadingLevel.LEVEL1, new TextRun("title")), t("body"), t("tail")), 1, "AF06 styled block");
    }

    /** AF06: a block with an unmodelled hyperlink (r:id) is kept; the source relationship is preserved with a fresh id. */
    @Test
    void preservesHyperlinkBlockWhenAnotherBlockChanges() {
        byte[] pkg = injectCommentRange(write(document(new Paragraph(new Hyperlink("https://example.com/", "link")), t("body")), DocumentFormat.DOCX));
        byte[] rewritten = write(replaceBlock(read(pkg, DocumentFormat.DOCX), 1, t("changed")), DocumentFormat.DOCX);
        validDocx(rewritten, "AF06 hyperlink block");
        String documentXml = text(rewritten, "word/document.xml");
        assertTrue(documentXml.contains("commentRangeStart") && documentXml.contains("w:hyperlink"), "AF06: the hyperlink block and its link are kept.");
        assertTrue(text(rewritten, "word/_rels/document.xml.rels").contains("https://example.com/"), "AF06: the hyperlink relationship is preserved.");
    }

    /** AF06: a drawing block is kept and generated drawing ids start above the source maximum. */
    @Test
    void preservesDrawingBlockAndManagesIds() {
        byte[] image = TestImages.rgbPng(2, 2, 200, 10, 10);
        byte[] pkg = injectDrawingShape(write(document(t("first"), new ImageBlock(image, ImageMediaType.PNG), t("tail")), DocumentFormat.DOCX), 7);
        byte[] rewritten = write(replaceBlock(read(pkg, DocumentFormat.DOCX), 1, new ImageBlock(image, ImageMediaType.PNG)), DocumentFormat.DOCX);
        validDocx(rewritten, "AF06 drawing block");
        String documentXml = text(rewritten, "word/document.xml");
        assertTrue(documentXml.contains("id=\"7\""), "AF06: the preserved drawing keeps its docPr id.");
        assertTrue(documentXml.contains("id=\"8\""), "AF06: the regenerated drawing is offset above the source maximum.");
    }

    /** AF06: per-block patching also works across several sections (blocks flattened). */
    @Test
    void preservesUnmodelledBlockAcrossSections() {
        PortableDocument document = new PortableDocument(english(), List.of(new Section(List.<Block>of(t("first"), t("second"))), new Section(t("third"))));
        requireKeptDocx(document, 1, "AF06 multi-section");
    }

    /** AF06: a changed block list still preserves the unchanged source blocks. */
    @Test
    void preservesUnmodelledBlockAfterInsertion() {
        byte[] pkg = injectCommentRange(write(document(t("first"), t("second"), t("third")), DocumentFormat.DOCX));
        byte[] rewritten = write(editBlocks(read(pkg, DocumentFormat.DOCX), blocks -> {
            blocks.add(1, t("inserted"));
            return blocks;
        }), DocumentFormat.DOCX);
        validDocx(rewritten, "AF06 inserted block");
        String documentXml = text(rewritten, "word/document.xml");
        assertTrue(documentXml.contains("commentRangeStart") && documentXml.contains("inserted"), "AF06: the unchanged block survives an insertion.");
    }

    @Test
    void preservesUnmodelledBlockWithNoteReference() {
        byte[] pkg = injectCommentRange(write(document(new Paragraph(new Footnote(t("note"))), t("second")), DocumentFormat.DOCX));
        byte[] rewritten = write(replaceBlock(read(pkg, DocumentFormat.DOCX), 1, t("changed")), DocumentFormat.DOCX);
        validDocx(rewritten, "AF06 note reference");
        String documentXml = text(rewritten, "word/document.xml");
        assertTrue(documentXml.contains("commentRangeStart"), "AF06: the unmodelled block with the note reference is kept.");
        assertTrue(documentXml.contains("footnoteReference") && documentXml.contains("changed"));
        assertEquals(noteIds(pkg), noteIds(rewritten), "AF06: a preserved note reference keeps its source id.");
    }

    @Test
    void keepsNoteIdsWhenANoteIsInsertedBefore() {
        byte[] pkg = injectCommentRange(write(document(new Paragraph(new Footnote(t("source note"))), t("second")), DocumentFormat.DOCX));
        byte[] rewritten = write(editBlocks(read(pkg, DocumentFormat.DOCX), blocks -> {
            blocks.add(0, new Paragraph(new Footnote(t("new note"))));
            return blocks;
        }), DocumentFormat.DOCX);
        validDocx(rewritten, "AF06 inserted note");
        assertTrue(text(rewritten, "word/document.xml").contains("commentRangeStart"), "AF06: the unchanged source note block is kept.");
        assertEquals(List.of("2", "1"), noteIds(rewritten), "AF06: a new note gets the next id and the source note keeps its id.");
        String footnotes = text(rewritten, "word/footnotes.xml");
        assertTrue(footnotes.contains("new note") && footnotes.contains("source note"), "AF06: both note bodies are written.");
    }

    /** OF-B08: replacing text in one header paragraph keeps the source XML of the other paragraphs of that header. */
    @Test
    void preservesUnmodelledBandBlockWhenBandTextIsReplaced() {
        byte[] pkg = injectBandCommentRange(write(bandSampleDocument(), DocumentFormat.DOCX), "word/header1.xml", 1);
        PortableDocument read = read(pkg, DocumentFormat.DOCX);
        assertEquals(1, DocumentSearch.find(read, new TextQuery("first header line")).size(), "OF-B08: the header of a read document is searched.");
        byte[] rewritten = write(DocumentSearch.replace(read, new TextQuery("first"), "changed"), DocumentFormat.DOCX);
        validDocx(rewritten, "OF-B08 band blocks");
        String headerXml = text(rewritten, "word/header1.xml");
        assertTrue(headerXml.contains("commentRangeStart"), "OF-B08: the band paragraph that was not replaced keeps its unmodelled XML.");
        assertTrue(headerXml.contains("second header line"), "OF-B08: the other band text is kept.");
        assertEquals("changed header line\nsecond header line", bandText(read(rewritten, DocumentFormat.DOCX).sections().get(0).header()), "OF-B08: the replaced band text is read back.");
        assertTrue(text(rewritten, "word/footer1.xml").contains("footer text"), "OF-B08: the untouched footer is kept.");
    }

    /** OF-B08: a band that the model did not change keeps its unmodelled XML although the body is regenerated. */
    @Test
    void preservesUnmodelledBandBlockWhenTheBodyChanges() {
        byte[] pkg = injectBandCommentRange(write(bandSampleDocument(), DocumentFormat.DOCX), "word/header1.xml", 0);
        byte[] rewritten = write(editBlocks(read(pkg, DocumentFormat.DOCX), blocks -> new ArrayList<>(List.of(t("changed body")))), DocumentFormat.DOCX);
        validDocx(rewritten, "OF-B08 unchanged band");
        String headerXml = text(rewritten, "word/header1.xml");
        assertTrue(headerXml.contains("commentRangeStart") && headerXml.contains("first header line"), "OF-B08: the header keeps its unmodelled XML and text.");
        assertEquals("first header line\nsecond header line", bandText(read(rewritten, DocumentFormat.DOCX).sections().get(0).header()), "OF-B08: the untouched band reads back unchanged.");
    }

    /** OF-B08: the source band parts are matched to their band variants; the unused variant keeps its unmodelled XML. */
    @Test
    void preservesUnmodelledBandBlockOfTheUnusedBandVariant() {
        PortableDocument document = new PortableDocument(english(), List.of(new Section(t("body")).withFooter(new HeaderFooter(t("default footer")))
                .withFirstFooter(new HeaderFooter(t("first page footer")))));
        byte[] pkg = injectBandCommentRange(write(document, DocumentFormat.DOCX), "word/footer2.xml", 0);
        PortableDocument replaced = DocumentSearch.replace(read(pkg, DocumentFormat.DOCX), new TextQuery("default"), "changed");
        assertEquals("changed footer", bandText(replaced.sections().get(0).footer()), "OF-B08: only the default footer text is replaced.");
        assertEquals("first page footer", bandText(replaced.sections().get(0).firstFooter()), "OF-B08: the first page footer keeps its text.");
        byte[] rewritten = write(replaced, DocumentFormat.DOCX);
        validDocx(rewritten, "OF-B08 band variants");
        assertTrue(text(rewritten, firstFooterPart(rewritten)).contains("commentRangeStart"), "OF-B08: the band variant that was not replaced keeps its unmodelled XML.");
        PortableDocument readBack = read(rewritten, DocumentFormat.DOCX);
        assertEquals("changed footer", bandText(readBack.sections().get(0).footer()));
        assertEquals("first page footer", bandText(readBack.sections().get(0).firstFooter()));
    }

    /** OF-B08: a preserved band block keeps its relationships, so the image of the band is not left dangling. */
    @Test
    void preservesImageRelationshipOfAPreservedBandBlock() {
        ImageBlock image = new ImageBlock(TestImages.rgbPng(4, 2, 0, 128, 255), ImageMediaType.PNG).withAltText("Logo");
        PortableDocument document = new PortableDocument(english(), List.of(new Section(t("body text")).withHeader(new HeaderFooter(List.<Block>of(t("first header line"), image)))));
        byte[] pkg = injectBandCommentRange(write(document, DocumentFormat.DOCX), "word/header1.xml", 1);
        byte[] rewritten = write(DocumentSearch.replace(read(pkg, DocumentFormat.DOCX), new TextQuery("first"), "changed"), DocumentFormat.DOCX);
        validDocx(rewritten, "OF-B08 band image");
        String headerXml = text(rewritten, "word/header1.xml");
        assertTrue(headerXml.contains("commentRangeStart") && headerXml.contains("drawing"), "OF-B08: the band paragraph with the image keeps its XML and the image.");
        HeaderFooter header = read(rewritten, DocumentFormat.DOCX).sections().get(0).header();
        assertEquals(1, header.blocks().stream().filter(ImageBlock.class::isInstance).count(), "OF-B08: the image of the preserved band block is read back.");
        assertEquals("changed header line", bandText(header), "OF-B08: the band text is still replaced.");
    }

    /** AF09: regenerating a changed document whose source had unmodelled content warns; Fail turns it into an error. */
    @Test
    void warnsWhenUnmodelledContentIsLost() {
        PortableDocument document = read(injectEmbeddedObject(write(PortableDocument.create().paragraph("source").build(), DocumentFormat.DOCX)), DocumentFormat.DOCX);
        assertTrue(document.sourceHasUnmodelledContent(), "The reader recorded the unmodelled embedded object.");
        assertFalse(warned(writeDocx(document, DocxWriteOptions.DEFAULT), "not preserved"), "Open+save does not warn (verbatim).");
        PortableDocument modified = withAddedBlock(document);
        WriteResult result = writeDocx(modified, DocxWriteOptions.DEFAULT);
        assertTrue(warned(result, "not preserved"), "AF09: a change warns that unmodelled content is lost.");
        assertTrue(warned(result, "embedded object"), "AF09: the warning names the reader finding.");
        assertThrows(UnsupportedFeatureException.class, () -> writeDocx(modified, new DocxWriteOptions().withUnsupportedContent(UnsupportedContentBehavior.FAIL)),
                "AF09: Fail turns the loss into an error.");
    }

    @Test
    void warnsWhenUnmodelledContentIsWrittenAsOdtAndPdf() {
        PortableDocument document = read(injectEmbeddedObject(write(PortableDocument.create().paragraph("source").build(), DocumentFormat.DOCX)), DocumentFormat.DOCX);
        assertTrue(warned(write(document, DocumentFormat.ODT, new ByteArrayOutputStream()), "does not model"), "ODT warns when a source with unmodelled content is rebuilt.");
        assertTrue(warned(write(document, DocumentFormat.PDF, new ByteArrayOutputStream()), "not represented"), "PDF warns when a source with unmodelled content is rebuilt.");
    }

    // --- ODT ------------------------------------------------------------------------------------------------------

    /** AF11: an unmodified ODT is written back byte-identically (open+save), including unknown parts. */
    @Test
    void preservesUnknownOdtParts() {
        byte[] pkg = Packages.addPart(write(Packages.sampleDocument(), DocumentFormat.ODT), "custom/extra.xml", "<extra/>");
        // The fixture must be a valid ODT, or office applications reject the byte-identical copy as damaged.
        validOdt(pkg, "AF11: the ODT fixture with an unknown part");
        assertArrayEquals(pkg, write(read(pkg, DocumentFormat.ODT), DocumentFormat.ODT), "An unmodified ODT is written back byte-identically (AF11).");
    }

    /** AF11: an unknown ODT part also survives a changed-body rewrite and stays listed in the manifest. */
    @Test
    void preservesUnknownOdtPartsOnChange() {
        byte[] pkg = Packages.addPart(write(Packages.sampleDocument(), DocumentFormat.ODT), "custom/extra.xml", "<extra/>");
        byte[] rewritten = write(withAddedBlock(read(pkg, DocumentFormat.ODT)), DocumentFormat.ODT);
        assertEquals(PreservationDiff.Status.UNCHANGED, PreservationDiff.status(pkg, rewritten, "custom/extra.xml"), "AF11: the unknown ODT part survives a body change.");
        validOdt(rewritten, "AF11");
    }

    /** AF12: an ODT metadata-only edit adopts the package, so content.xml survives byte-identically. */
    @Test
    void preservesOdtBodyWhenOnlyMetadataChanges() {
        byte[] pkg = write(Packages.sampleDocument(), DocumentFormat.ODT);
        PortableDocument document = read(pkg, DocumentFormat.ODT);
        byte[] rewritten = write(document.withMetadata(document.metadata().withTitle("Renamed")), DocumentFormat.ODT);
        validOdt(rewritten, "AF12");
        assertArrayEquals(Packages.readPart(pkg, "content.xml"), Packages.readPart(rewritten, "content.xml"), "AF12: content.xml is byte-identical for an untouched body.");
        assertTrue(text(rewritten, "meta.xml").contains("Renamed"), "AF12: the metadata is updated in the adopted package.");
    }

    /** AF13: a source ODT styles.xml is adopted when the section layout is unchanged. */
    @Test
    void preservesSourceOdtStyles() {
        byte[] pkg = write(PortableDocument.create().paragraph("first").paragraph("second").build(), DocumentFormat.ODT);
        XDocument styles = xml(pkg, "styles.xml");
        styles.root().element(OFFICE.name("styles")).add(new XElement(STYLE.name("style"), new XAttribute(STYLE.name("name"), "CustomNamed"),
                new XAttribute(STYLE.name("family"), "paragraph")));
        pkg = replaceXml(pkg, "styles.xml", styles);
        byte[] rewritten = write(replaceBlock(read(pkg, DocumentFormat.ODT), 1, t("changed")), DocumentFormat.ODT);
        validOdt(rewritten, "AF13");
        assertTrue(text(rewritten, "styles.xml").contains("CustomNamed"), "AF13: the source styles survive a changed-body rewrite.");
    }

    /** AF13: a source ODT settings.xml survives a changed-body rewrite verbatim. */
    @Test
    void preservesSourceOdtSettings() {
        String settings = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><office:document-settings xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" "
                + "xmlns:config=\"urn:oasis:names:tc:opendocument:xmlns:config:1.0\" office:version=\"1.3\"><office:settings><config:config-item-set config:name=\"custom\">"
                + "<config:config-item config:name=\"Marker\" config:type=\"string\">CUSTOM_SETTING</config:config-item></config:config-item-set></office:settings></office:document-settings>";
        byte[] pkg = Packages.replacePart(write(Packages.sampleDocument(), DocumentFormat.ODT), "settings.xml", settings);
        byte[] rewritten = write(withAddedBlock(read(pkg, DocumentFormat.ODT)), DocumentFormat.ODT);
        validOdt(rewritten, "AF13");
        assertTrue(text(rewritten, "settings.xml").contains("CUSTOM_SETTING"), "AF13: the source settings survive a changed-body rewrite.");
    }

    private static void requireKeptOdt(byte[] pkg, int changedIndex, String context) {
        byte[] rewritten = write(replaceBlock(read(pkg, DocumentFormat.ODT), changedIndex, t("changed")), DocumentFormat.ODT);
        validOdt(rewritten, context);
        String content = text(rewritten, "content.xml");
        assertTrue(content.contains("office:annotation"), context + ": the unmodelled block is kept.");
        assertTrue(content.contains("changed"), context + ": the changed block is regenerated.");
    }

    private static PortableDocument twoSections(DocumentMetadata metadata) {
        return new PortableDocument(metadata, List.of(new Section(List.<Block>of(t("first"), t("second"))), new Section(List.<Block>of(t("third"), t("fourth")))));
    }

    /** AF12: per-block patching works across several ODT sections. */
    @Test
    void preservesUnmodelledOdtBlockAcrossSections() {
        requireKeptOdt(injectOdtAnnotation(write(twoSections(english()), DocumentFormat.ODT)), 1, "AF12 multi-section");
    }

    @Test
    void preservesUnmodelledOdtBlockAcrossSectionsWithVariables() {
        requireKeptOdt(injectOdtAnnotation(write(twoSections(english().withVariables(Map.of("Name", "Ada"))), DocumentFormat.ODT)), 1, "AF12 variables");
    }

    /** AF12: when one block of a single-section ODT body changes, another style-free block is re-emitted verbatim. */
    @Test
    void preservesUnmodelledOdtBlockWhenAnotherBlockChanges() {
        requireKeptOdt(injectOdtAnnotation(write(PortableDocument.create().paragraph("first").paragraph("second").paragraph("third").build(), DocumentFormat.ODT)), 1, "AF12");
    }

    /** AF13: a plain heading (text:h with a Heading-N style) is kept verbatim. */
    @Test
    void preservesUnmodelledOdtHeadingWhenAnotherBlockChanges() {
        requireKeptOdt(injectOdtAnnotation(write(document(new Heading(HeadingLevel.LEVEL1, new TextRun("title")), t("body")), DocumentFormat.ODT), "h"), 1, "AF13 heading");
    }

    /** AF13: a formatted ODT paragraph (automatic paragraph and text styles) is kept verbatim. */
    @Test
    void preservesUnmodelledFormattedOdtParagraph() {
        Paragraph formatted = new Paragraph(new TextRun("bold").withBold(true)).withStyle(ParagraphStyle.DEFAULT.withAlignment(TextAlignment.JUSTIFY));
        requireKeptOdt(injectOdtAnnotation(write(document(formatted, t("second"), t("third")), DocumentFormat.ODT)), 2, "AF13 formatted");
    }

    /** AF13: a list block (fixed list styles and automatic paragraph styles) is kept verbatim. */
    @Test
    void preservesUnmodelledOdtListBlock() {
        PortableDocument document = Lists.document(english(), new Section(List.<Block>of(Lists.list(ListKind.BULLET, List.of(new ListItem(t("a")), new ListItem(t("b")))),
                t("second"), t("third"))));
        requireKeptOdt(injectOdtAnnotation(write(document, DocumentFormat.ODT)), 2, "AF13 list");
    }

    /** OF-A01: an unchanged ODT paragraph with unmodelled drawing content is re-emitted verbatim. */
    @Test
    void preservesUnmodelledOdtDrawingWhenAnotherBlockChanges() {
        byte[] pkg = injectOdtDrawing(write(PortableDocument.create().paragraph("first").paragraph("second").paragraph("third").build(), DocumentFormat.ODT));
        PortableDocument read = read(pkg, DocumentFormat.ODT);
        assertArrayEquals(pkg, write(read, DocumentFormat.ODT), "OF-A01: an unmodified ODT with a drawing is written back byte-identically.");
        byte[] rewritten = write(replaceBlock(read, 1, t("changed")), DocumentFormat.ODT);
        validOdt(rewritten, "OF-A01");
        String content = text(rewritten, "content.xml");
        assertEquals(1, drawings(content, "rect"), "OF-A01: the unmodelled drawing survives.");
        assertTrue(content.contains("CustomRect") && content.contains("changed"), "OF-A01: the drawing name survives and the changed block is regenerated.");
    }

    /** OF-A01: an unchanged ODT paragraph with an external link is re-emitted verbatim, with its unmodelled attributes. */
    @Test
    void preservesUnmodelledOdtExternalLinkWhenAnotherBlockChanges() {
        byte[] pkg = injectOdtLinkAttribute(write(document(t("first"), new Paragraph(new Hyperlink("https://example.com/", "example")), t("third")), DocumentFormat.ODT));
        byte[] rewritten = write(replaceBlock(read(pkg, DocumentFormat.ODT), 0, t("changed")), DocumentFormat.ODT);
        validOdt(rewritten, "OF-A01");
        String content = text(rewritten, "content.xml");
        assertTrue(content.contains("KeptLink") && content.contains("https://example.com/") && content.contains("changed"),
                "OF-A01: the unmodelled link attribute and the external link survive.");
    }

    /** OF-A01: a paragraph with an inline image is read as a paragraph plus an image block; both are kept once. */
    @Test
    void preservesOdtParagraphWithInlineImage() {
        ImageBlock image = new ImageBlock(TestImages.rgbPng(4, 2, 0, 128, 255), ImageMediaType.PNG);
        byte[] pkg = moveOdtImageIntoParagraph(write(document(t("before"), image, t("after")), DocumentFormat.ODT));
        PortableDocument read = read(pkg, DocumentFormat.ODT);
        assertEquals(3, read.sections().get(0).blocks().size(), "OF-A01: the inline frame is read as a paragraph plus an image block.");
        byte[] rewritten = write(withAddedBlock(read), DocumentFormat.ODT);
        validOdt(rewritten, "OF-A01");
        String content = text(rewritten, "content.xml");
        assertEquals(1, drawings(content, "image"), "OF-A01: the inline image is written once, not twice.");
        assertTrue(content.contains("Pictures/image1.png") && content.contains("added"), "OF-A01: the source picture reference is kept and the inserted block written.");
        assertTrue(Packages.readPart(rewritten, "Pictures/image1.png").length > 0, "OF-A01: the picture part survives.");
    }

    /** OF-A01: a generated picture never reuses a source picture name. */
    @Test
    void keepsSourcePictureNamesForPreservedDrawings() {
        byte[] second = TestImages.rgbPng(2, 2, 0, 0, 255);
        PortableDocument read = read(write(document(new ImageBlock(TestImages.rgbPng(2, 2, 255, 0, 0), ImageMediaType.PNG), t("text")), DocumentFormat.ODT), DocumentFormat.ODT);
        byte[] rewritten = write(replaceBlock(read, 0, new ImageBlock(second, ImageMediaType.PNG)), DocumentFormat.ODT);
        validOdt(rewritten, "OF-A01");
        String content = text(rewritten, "content.xml");
        assertFalse(content.contains("Pictures/image1.png"), "OF-A01: the generated image skips the source name.");
        assertTrue(content.contains("Pictures/image2.png"), "OF-A01: the generated image gets a free name.");
        assertFalse(Packages.names(rewritten).contains("Pictures/image1.png"), "OF-A01: the replaced source picture is not carried along (ADR-0036).");
        assertArrayEquals(second, Packages.readPart(rewritten, "Pictures/image2.png"), "OF-A01: the generated picture part is written.");
    }

    private static TableBlock grid() {
        return new TableBlock(List.of(new TableRow(new TableCell("A"), new TableCell("B")), new TableRow(new TableCell("1"), new TableCell("2"))));
    }

    /** AF13: a plain table block (fixed cell and column styles) is kept verbatim. */
    @Test
    void preservesUnmodelledOdtTableBlock() {
        requireKeptOdt(injectOdtAnnotation(write(document(grid(), t("second"), t("third")), DocumentFormat.ODT)), 2, "AF13 table");
    }

    /** AF13: a table with a directly formatted cell (automatic TC style) is kept verbatim. */
    @Test
    void preservesUnmodelledFormattedOdtTableCell() {
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell("A").withBackground(Color.fromHex("#FF0000")), new TableCell("B")),
                new TableRow(new TableCell("1"), new TableCell("2"))));
        requireKeptOdt(injectOdtAnnotation(write(document(table, t("second"), t("third")), DocumentFormat.ODT)), 2, "AF13 formatted cell");
    }

    /** AF13: a table with table-level formatting (automatic TT style) is kept verbatim. */
    @Test
    void preservesUnmodelledTableLevelFormattedOdtTable() {
        requireKeptOdt(injectOdtAnnotation(write(document(grid().withBorder(new ParagraphBorder()), t("second"), t("third")), DocumentFormat.ODT)), 2, "AF13 table-level");
    }

    /** AF13: a table with a page break (break-parent table style) is kept verbatim. */
    @Test
    void preservesUnmodelledBrokenOdtTable() {
        requireKeptOdt(injectOdtAnnotation(write(document(new PageBreak(), grid().withBorder(new ParagraphBorder()), t("second"), t("third")), DocumentFormat.ODT)), -1,
                "AF13 broken table");
    }

    // --- round trip -------------------------------------------------------------------------------------------------

    @Test
    void roundTripPreservesAllParts() {
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            byte[] pkg = write(Packages.sampleDocument(), format);
            byte[] rewritten = write(read(pkg, format), format);
            if (format == DocumentFormat.DOCX) {
                validDocx(rewritten, "AF08 round trip");
            }
            List<PreservationDiff.Part> losses = PreservationDiff.losses(PreservationDiff.compare(pkg, rewritten));
            assertTrue(losses.isEmpty(), format + ": the round trip lost parts: " + losses);
        }
    }
}
