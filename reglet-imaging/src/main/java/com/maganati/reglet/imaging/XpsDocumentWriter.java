package com.maganati.reglet.imaging;

import com.maganati.reglet.DocumentFormatWriter;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.internal.Affine;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.OpcPackageWriter;
import com.maganati.reglet.internal.OpcRelationship;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.xml.XmlWriter;
import com.maganati.reglet.pdf.PdfAConformance;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfWriteOptions;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfOutlines;
import com.maganati.reglet.pdf.internal.PdfPages;
import com.maganati.reglet.pdf.internal.PdfReference;
import com.maganati.reglet.pdf.internal.PdfString;
import com.maganati.reglet.pdf.internal.PdfTextString;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Writes a document as XPS (ECMA-388), laid out as {@link PdfDocumentWriter} lays it out: the document is written as PDF
 * into memory and each page translated into an XPS fixed page. Paths, strokes, clips, images, text in TrueType fonts
 * (embedded, or the installed font standing in for a standard one), links and the metadata are carried over as XPS; text in
 * other fonts as its outlines; shadings, patterns, blend modes and soft masks as images.
 */
public final class XpsDocumentWriter implements DocumentFormatWriter {
    /**
     * The painter's device units a point: images that stand in for what XPS cannot draw have 192 pixels an inch, fewer on a
     * page too large for that within {@link ResourceLimits#maxImagePixels()}.
     */
    private static final double DEVICE_SCALE = 192 / 72.0;

    private static final String FIXED_REPRESENTATION = "http://schemas.microsoft.com/xps/2005/06/fixedrepresentation";
    private static final String REQUIRED_RESOURCE = "http://schemas.microsoft.com/xps/2005/06/required-resource";
    private static final String STRUCTURE = "http://schemas.microsoft.com/xps/2005/06/documentstructure";
    private static final String XPS_NAMESPACE = "http://schemas.microsoft.com/xps/2005/06";
    private static final String CORE = "http://schemas.openxmlformats.org/package/2006/metadata/core-properties";
    private static final String DC = "http://purl.org/dc/elements/1.1/";
    private static final String DOCUMENT = "Documents/1/FixedDocument.fdoc";
    private static final Pattern LANGUAGE_TAG = Pattern.compile("[A-Za-z]{1,8}(-[A-Za-z0-9]{1,8})*+");
    private static final Pattern HOST = Pattern.compile("(?i)(?:https?|ftp)://(?:[^/?#@]*+@)?(?:\\[[0-9a-f:.%]++]|[^/?#:\\s\\[\\]]++)(?::(\\d{0,5}))?(?:[/?#].*)?", Pattern.DOTALL);

    /** A named element of a page, which links and the outline lead to. */
    private record Target(int page, double y, String name) {}

    private record Heading(int level, String title, String target) {}

    private record Size(double width, double height) {}

    /** Creates the writer. */
    public XpsDocumentWriter() {}

    @Override
    public WriteResult write(PortableDocument document, OutputStream output) throws IOException {
        return write(document, output, null);
    }

    /** Writes the document as XPS with the given layout options (null for the defaults); encryption, a signature and PDF/A are ignored. */
    public WriteResult write(PortableDocument document, OutputStream output, PdfWriteOptions options) throws IOException {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(output, "output");

        // The pages are translated from the written PDF, which needs no password, signature or PDF/A for that.
        var layout = (options != null ? options : PdfWriteOptions.DEFAULT).withEncryption(null).withSignature(null).withPdfA(PdfAConformance.NONE);
        var pdf = new ByteArrayOutputStream();
        var result = new PdfDocumentWriter().write(document, pdf, layout);
        if (pdf.size() > ReaderGuard.MAX_INPUT_BYTES) {
            throw new DocumentValidationException("The document laid out as PDF is larger than 512 MB, more than the XPS writer reads.");
        }

        var warnings = new ArrayList<>(result.warnings());
        var content = new ByteArrayOutputStream();
        translate(PdfFile.load(pdf.toByteArray(), null), document.metadata(), content, SystemFonts.or(layout.fontCollection()), message -> {
            var warning = new WriteWarning(message);
            if (!warnings.contains(warning)) {
                warnings.add(warning);
            }
        });
        content.writeTo(output);
        output.flush();
        return new WriteResult(warnings);
    }

    /** Translates every page of a PDF into an XPS package; damage that can only come from the file is reported as such. */
    static void translate(PdfFile file, DocumentMetadata metadata, OutputStream output, FontCollection fonts, Consumer<String> warn) throws IOException {
        ReaderGuard.run("PDF", () -> {
            translatePages(file, metadata, output, fonts, warn);
            return true;
        });
    }

    private static Target target(List<Target> targets, int page, double y) {
        var target = new Target(page, y, "Target" + (targets.size() + 1));
        targets.add(target);
        return target;
    }

    private static void walk(List<PdfOutlines.OutlineNode> nodes, int level, Map<Integer, Integer> pageNumbers, List<Target> targets, List<Heading> outline) {
        for (var node : nodes) {
            // An entry without a page of this document is left out; its children move up to its place.
            var page = pageNumbers.get(node.pageObject());
            if (page != null) {
                outline.add(new Heading(level, node.title(), target(targets, page, node.y()).name));
            }

            walk(node.children(), page != null ? level + 1 : level, pageNumbers, targets, outline);
        }
    }

    private static void translatePages(PdfFile file, DocumentMetadata metadata, OutputStream output, FontCollection fonts, Consumer<String> warn) {
        var pages = PdfPages.collectPages(file);
        if (pages.isEmpty()) {
            throw new DocumentValidationException("PDF: the file has no pages.");
        }

        var pageNumbers = new HashMap<Integer, Integer>();
        for (var page : pages) {
            pageNumbers.put(page.page(), pageNumbers.size() + 1);
        }

        // Bookmarks (named destinations) and the outline's entries become named elements of their page, which links and the
        // document structure's outline point to.
        var targets = new ArrayList<Target>();
        var named = new HashMap<String, Target>();
        for (var destination : PdfOutlines.collectNamedDestinations(file)) {
            var number = pageNumbers.get(destination.pageObject());
            if (number != null && !named.containsKey(destination.name())) {
                named.put(destination.name(), target(targets, number, destination.y()));
            }
        }

        var outline = new ArrayList<Heading>();
        walk(PdfOutlines.readOutlineTree(file), 1, pageNumbers, targets, outline);

        try (var writer = new OpcPackageWriter(output, InvalidXmlCharacterBehavior.REPLACE, "XPS")) {
            writer.addDefault("fdseq", "application/vnd.ms-package.xps-fixeddocumentsequence+xml");
            writer.addDefault("fdoc", "application/vnd.ms-package.xps-fixeddocument+xml");
            writer.addDefault("fpage", "application/vnd.ms-package.xps-fixedpage+xml");
            writer.addDefault("png", "image/png");
            writer.addDefault("ttf", "application/vnd.ms-opentype");
            writer.addRelationship("", new OpcRelationship("R1", FIXED_REPRESENTATION, "/FixedDocumentSequence.fdseq"));
            writeCoreProperties(writer, metadata);
            writer.writeXmlPart("FixedDocumentSequence.fdseq", xml -> {
                xml.writeStartElement("FixedDocumentSequence", XPS_NAMESPACE);
                xml.writeStartElement("DocumentReference");
                xml.writeAttributeString("Source", "/" + DOCUMENT);
                xml.writeEndElement();
                xml.writeEndElement();
            });

            var resources = new XpsResources(writer);

            // The document's language where it is a language tag, else "und" (undetermined), which XPS asks for when unknown.
            var tag = metadata.language();
            var language = tag != null && LANGUAGE_TAG.matcher(tag).matches() ? tag : "und";
            var sizes = new ArrayList<Size>();
            for (var entry : pages) {
                Cancellation.check();
                sizes.add(translatePage(file, entry, sizes.size() + 1, writer, resources, fonts, language, targets, named, warn));
            }

            resources.complete();
            if (!outline.isEmpty()) {
                writeStructure(writer, outline);
            }

            writer.writeXmlPart(DOCUMENT, xml -> writeFixedDocument(xml, sizes, targets));
        }
    }

    private static Size translatePage(PdfFile file, PdfPages.PageRef entry, int number, OpcPackageWriter writer, XpsResources resources, FontCollection fonts,
        String language, List<Target> targets, Map<String, Target> named, Consumer<String> warnAll) {
        var page = file.dictionary(new PdfReference(entry.page()));
        if (page == null) {
            throw new DocumentValidationException("PDF: a page object is missing.");
        }

        Consumer<String> warn = message -> warnAll.accept(message.replace("PDF raster:", "XPS:"));
        var size = PageFrame.of(file, page, entry.inherited(), 1, message -> { });
        var scale = Math.min(DEVICE_SCALE, Math.sqrt(ResourceLimits.DEFAULT.maxImagePixels() / 2.0 / Math.max(size.points() * size.pointsHigh(), 1)));
        var frame = PageFrame.of(file, page, entry.inherited(), scale, warn);
        var xps = new XpsPage(resources, scale);
        var painter = new PdfPagePainter(file, frame.width(), frame.height(), fonts, warn, xps);
        painter.run(PdfPages.readContents(file, page), file.dictionary(PageFrame.entry(page, entry.inherited(), "Resources")), frame.device());
        painter.drawAnnotations(page, frame.device());
        painter.flush();
        resources.endPage();
        links(file, page, frame.device(), xps, named, warnAll);
        for (var target : targets) {
            if (target.page == number) {
                // A named point where the bookmark's line starts, at the page's left edge.
                xps.target(target.name, frame.device().y(0, target.y));
            }
        }

        var width = frame.points() * 96 / 72;
        var height = frame.pointsHigh() * 96 / 72;
        var partName = "Documents/1/Pages/" + number + ".fpage";
        writer.addBinaryPart(partName, xps.markup(width, height, language).getBytes(StandardCharsets.UTF_8));
        writer.ensureRelationshipsPart(partName);
        var id = 0;
        for (var part : new TreeSet<>(xps.parts)) {
            writer.addRelationship(partName, new OpcRelationship("R" + ++id, REQUIRED_RESOURCE, part));
        }

        return new Size(width, height);
    }

    private static void writeStructure(OpcPackageWriter writer, List<Heading> outline) {
        writer.addDefault("struct", "application/vnd.ms-package.xps-documentstructure+xml");
        writer.addRelationship(DOCUMENT, new OpcRelationship("R1", STRUCTURE, "/Documents/1/Structure/DocStructure.struct"));
        writer.writeXmlPart("Documents/1/Structure/DocStructure.struct", xml -> {
            xml.writeStartElement("DocumentStructure", STRUCTURE);
            xml.writeStartElement("DocumentStructure.Outline", STRUCTURE);
            xml.writeStartElement("DocumentOutline", STRUCTURE);
            xml.writeAttributeString("xml", "lang", null, "und");
            for (var heading : outline) {
                xml.writeStartElement("OutlineEntry", STRUCTURE);
                xml.writeAttributeString("OutlineLevel", Integer.toString(heading.level));
                xml.writeAttributeString("OutlineTarget", "/" + DOCUMENT + "#" + heading.target);
                xml.writeAttributeString("Description", heading.title);
                xml.writeEndElement();
            }

            xml.writeEndElement();
            xml.writeEndElement();
            xml.writeEndElement();
        });
    }

    private static void writeFixedDocument(XmlWriter xml, List<Size> sizes, List<Target> targets) {
        xml.writeStartElement("FixedDocument", XPS_NAMESPACE);
        for (var index = 0; index < sizes.size(); index++) {
            var number = index + 1;
            xml.writeStartElement("PageContent");
            xml.writeAttributeString("Source", "/Documents/1/Pages/" + number + ".fpage");
            xml.writeAttributeString("Width", XpsPage.number(sizes.get(index).width));
            xml.writeAttributeString("Height", XpsPage.number(sizes.get(index).height));
            var names = targets.stream().filter(target -> target.page == number).toList();
            if (!names.isEmpty()) {
                xml.writeStartElement("PageContent.LinkTargets");
                for (var target : names) {
                    xml.writeStartElement("LinkTarget");
                    xml.writeAttributeString("Name", target.name);
                    xml.writeEndElement();
                }

                xml.writeEndElement();
            }

            xml.writeEndElement();
        }

        xml.writeEndElement();
    }

    /** Link annotations as transparent areas with the link's address: a web address, or the bookmark's named element. */
    private static void links(PdfFile file, PdfDictionary page, Affine device, XpsPage xps, Map<String, Target> targets, Consumer<String> warn) {
        var annotations = file.array(page.get("Annots"));
        if (annotations == null) {
            return;
        }

        for (var item : annotations.items()) {
            var annotation = file.dictionary(item);
            var corners = annotation == null || !"Link".equals(file.name(annotation.get("Subtype"))) ? null : file.array(annotation.get("Rect"));
            var rect = corners == null || corners.items().size() != 4 ? null : corners.items().stream().map(file::number).toList();
            if (rect == null || rect.contains(null)) {
                continue;
            }

            String address = null;
            var action = file.dictionary(annotation.get("A"));
            if (action != null && "URI".equals(file.name(action.get("S"))) && file.resolve(action.get("URI")) instanceof PdfString uri) {
                address = new String(uri.bytes(), StandardCharsets.ISO_8859_1);
            } else if (file.resolve(annotation.get("Dest")) instanceof PdfString name) {
                var target = targets.get(PdfTextString.decode(name.bytes()));
                address = target == null ? null : "/" + DOCUMENT + "#" + target.name;
            }

            if (address == null || !isUri(address)) {
                warn.accept("XPS: a link whose target cannot be written is left out.");
                continue;
            }

            var x1 = Math.min(rect.get(0), rect.get(2));
            var x2 = Math.max(rect.get(0), rect.get(2));
            var y1 = Math.max(rect.get(1), rect.get(3));
            var y2 = Math.min(rect.get(1), rect.get(3));
            var left = device.x(x1, y1);
            var top = device.y(x1, y1);
            var right = device.x(x2, y2);
            var bottom = device.y(x2, y2);
            xps.link(Math.min(left, right), Math.min(top, bottom), Math.abs(right - left), Math.abs(bottom - top), address);
        }
    }

    /** {@code Uri.TryCreate(address, UriKind.RelativeOrAbsolute, out _)}. */
    // shortcut: only the length and a web address's host and port are checked; .NET also refuses other schemes' bad hosts.
    private static boolean isUri(String address) {
        if (address.length() >= 65_520) {
            return false;
        }

        if (!address.regionMatches(true, 0, "http://", 0, 7) && !address.regionMatches(true, 0, "https://", 0, 8) && !address.regionMatches(true, 0, "ftp://", 0, 6)) {
            return true;
        }

        var host = HOST.matcher(address);
        return host.matches() && (host.group(1) == null || host.group(1).isEmpty() || Integer.parseInt(host.group(1)) <= 65_535);
    }

    private static void writeCoreProperties(OpcPackageWriter writer, DocumentMetadata metadata) {
        var keywords = metadata.keywords() == null || metadata.keywords().isEmpty() ? null : String.join(", ", metadata.keywords());
        if (metadata.title() == null && metadata.author() == null && metadata.subject() == null && keywords == null) {
            return;
        }

        writer.addOverride("/docProps/core.xml", "application/vnd.openxmlformats-package.core-properties+xml");
        writer.addRelationship("", new OpcRelationship("R2", "http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties", "/docProps/core.xml"));
        writer.writeXmlPart("docProps/core.xml", xml -> {
            xml.writeStartElement("cp", "coreProperties", CORE);
            element(xml, "dc", "title", DC, metadata.title());
            element(xml, "dc", "creator", DC, metadata.author());
            element(xml, "dc", "subject", DC, metadata.subject());
            element(xml, "cp", "keywords", CORE, keywords);
            xml.writeEndElement();
        });
    }

    private static void element(XmlWriter xml, String prefix, String name, String ns, String value) {
        if (value != null) {
            xml.writeElementString(prefix, name, ns, value);
        }
    }
}
