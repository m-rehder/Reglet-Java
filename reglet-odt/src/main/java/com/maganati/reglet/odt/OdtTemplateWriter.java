package com.maganati.reglet.odt;

import com.maganati.reglet.Block;
import com.maganati.reglet.ColumnBreak;
import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.CharacterStyle;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TemplateContent;
import com.maganati.reglet.TemplateContentKind;
import com.maganati.reglet.internal.BookmarkScan;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.DocumentLimits;
import com.maganati.reglet.internal.ImageGuard;
import com.maganati.reglet.internal.ListScan;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.TableScan;
import com.maganati.reglet.internal.TemplatePackage;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.internal.XmlFragment;
import com.maganati.reglet.internal.ZipReader;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XNode;
import com.maganati.reglet.internal.xml.XText;
import com.maganati.reglet.internal.xml.XmlException;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipException;
import java.util.zip.ZipOutputStream;

/**
 * Writes a {@link PortableDocument} based on an ODT template: the package of the template is adopted, the
 * {@code {{Name}}} placeholders in body and header/footer are bound, and for inserted content automatic styles, images
 * and manifest entries are added. Named styles and page design of the template are preserved.
 */
final class OdtTemplateWriter {
    private static final XNamespace OFFICE = XNamespace.get(OdtNamespaces.OFFICE);
    private static final XNamespace TEXT = XNamespace.get(OdtNamespaces.TEXT);
    private static final XNamespace STYLE = XNamespace.get(OdtNamespaces.STYLE);
    private static final XNamespace MANIFEST = XNamespace.get(OdtNamespaces.MANIFEST);
    private static final XNamespace FO = XNamespace.get(OdtNamespaces.FO);

    private static final String CONTENT_PART = "content.xml";
    private static final String STYLES_PART = "styles.xml";
    private static final String MANIFEST_PART = "META-INF/manifest.xml";
    private static final String THUMBNAIL_PART = "Thumbnails/thumbnail.png";
    private static final Set<String> BAND_NAMES = Set.of("header", "header-left", "header-first", "footer", "footer-left", "footer-first");

    private OdtTemplateWriter() {}

    private record Addition(String partName, String mediaType, byte[] data) {}

    static void build(PortableDocument document, DocumentTemplate template, OutputStream output, OdtWriteOptions options, UnsupportedFeatureHandler handler)
            throws IOException {
        try {
            buildCore(document, template, output, options, handler);
        } catch (ZipException exception) {
            throw new DocumentValidationException("The ODT template is not a valid ODF package.", exception);
        } catch (XmlException exception) {
            throw new DocumentValidationException("The ODT template contains invalid XML.", exception);
        }
    }

    private static void buildCore(PortableDocument document, DocumentTemplate template, OutputStream output, OdtWriteOptions options,
            UnsupportedFeatureHandler handler) throws IOException {
        DocumentLimits.enforce(document, options.limits());
        Cancellation.check();
        template.validateTypes();

        ZipReader source = new ZipReader(template.rawData());
        ZipReader.Entry contentEntry = source.entry(CONTENT_PART);
        if (contentEntry == null) {
            throw new DocumentValidationException("The ODT template contains no content.xml.");
        }
        XDocument content = ReaderGuard.loadXml(TemplatePackage.readEntry(contentEntry));

        List<Block> bodyBlocks = new ArrayList<>();
        for (Section section : document.sections()) {
            bodyBlocks.addAll(section.blocks());
        }
        Map<String, TemplateContent> bindings = new LinkedHashMap<>(template.placeholders());
        List<XElement> bodySections = null;
        boolean perSection = false;
        String bodyName = template.bodyPlaceholder();
        if (bodyName != null) {
            if (document.sections().size() > 1) {
                List<XElement> sections = body(content).elements(TEXT.name("section"));
                perSection = sections.size() == document.sections().size() && sections.stream().allMatch(section -> containsPlaceholder(section, bodyName));
                if (perSection) {
                    bodySections = sections;
                }
            }

            if (perSection) {
                // The body placeholder occurs once per template section; each occurrence receives the blocks of the
                // model section at the same position (S02/S03).
                bindings.remove(bodyName);
            } else {
                bindings.put(bodyName, TemplateContent.fromBlocks(bodyBlocks));
                if (document.sections().size() > 1) {
                    handler.report("ODT: multiple sections in the template are merged into one area.");
                }
            }
        }

        // All blocks that are produced (for styles, images, table names).
        List<Block> insertedBlocks = new ArrayList<>();
        for (TemplateContent value : bindings.values()) {
            if (value.kind() == TemplateContentKind.BLOCK) {
                insertedBlocks.addAll(value.blocks());
            } else {
                insertedBlocks.add(new Paragraph(value.inlines()));
            }
        }
        if (bodyName == null || perSection) {
            insertedBlocks.addAll(bodyBlocks);
        }

        if (TableScan.enumerate(insertedBlocks).stream().anyMatch(table -> table.cornerRadius() != null && table.cornerRadius().points() > 0)) {
            handler.report("ODT: rounded table corners are not supported; the table is written with square corners.");
        }

        ZipReader.Entry stylesEntry = source.entry(STYLES_PART);
        XDocument stylesXml = stylesEntry != null ? ReaderGuard.loadXml(TemplatePackage.readEntry(stylesEntry)) : null;
        boolean stylesChanged = false;
        if (options.autoHyphenation() && stylesXml != null) {
            OdtStylesWriter.ensureHyphenation(stylesXml);
            stylesChanged = true;
        }

        double availableWidth = templateContentWidth(content, stylesXml);

        List<Addition> additions = new ArrayList<>();
        Map<ImageBlock, OdtImageResource> images = registerImages(source, insertedBlocks, options, additions);

        String[] prefixes = choosePrefixes(content, stylesXml);
        double defaultFontSize = document.defaults().fontSize().points();
        Map<OdtTextStyleKey, String> textStyles = OdtAutomaticStyles.collect(insertedBlocks, prefixes[0], 0, document.characterStyles(), defaultFontSize);
        OdtParagraphStyles paragraphStyles = OdtParagraphStyles.collect(List.of(insertedBlocks), prefixes[1], false, null, 0, 0, 0, 0, defaultFontSize,
                document.styles(), document.sourceStyles());
        paragraphStyles.characterStyles = document.characterStyles();
        paragraphStyles.bookmarkRanges = BookmarkScan.collect(document).rangeNames();
        paragraphStyles.images = images;
        List<Double> columnWidths = OdtContentWriter.collectTemplateColumnWidths(insertedBlocks, availableWidth);
        boolean needsPageBreakStyle = insertedBlocks.stream().anyMatch(OdtTemplateWriter::containsPageBreak);

        List<XElement> styleFragment = new ArrayList<>();
        for (XNode node : XmlFragment.write(writer -> OdtContentWriter.writeTemplateAutomaticStyles(writer, textStyles, paragraphStyles, columnWidths,
                needsPageBreakStyle, options.invalidXmlCharacters(), document.numbering(), images, ListScan.collect(insertedBlocks)),
                OdtTemplateBinder.FRAGMENT_NAMESPACES)) {
            if (node instanceof XElement element) {
                styleFragment.add(element);
            }
        }

        Map<String, String> renameMap = renameCollidingStyles(content, stylesXml, styleFragment);
        applyStyleRenames(styleFragment, renameMap);
        List<XElement> copies = new ArrayList<>();
        for (XElement element : styleFragment) {
            copies.add(new XElement(element));
        }
        appendAutomaticStyles(content, copies);

        OdtTemplateBinder binder = new OdtTemplateBinder(content, textStyles, paragraphStyles, images, availableWidth, options.invalidXmlCharacters(), renameMap,
                template.conditions(), template.repeats(), template.regionData(), document.numbering(), handler, options.limits());
        Set<String> found = new HashSet<>();
        if (perSection && bodySections != null) {
            for (int index = 0; index < bodySections.size(); index++) {
                Map<String, TemplateContent> sectionBindings = new LinkedHashMap<>(bindings);
                sectionBindings.put(bodyName, TemplateContent.fromBlocks(document.sections().get(index).blocks()));
                found.addAll(binder.bind(bodySections.get(index), sectionBindings));
            }
        } else {
            found.addAll(binder.bind(content, bindings));
        }

        if (bodyName != null && !found.contains(bodyName)) {
            handler.report("ODT: body placeholder '{{" + bodyName + "}}' was not found in the template; the content is appended.");
            binder.append(content, bodyBlocks);
        } else if (bodyName == null && !bodyBlocks.isEmpty()) {
            binder.append(content, bodyBlocks);
        }

        // The character styles of the model that the template lacks are added, so the span styles that name them as
        // parent resolve; a style the template defines stays the template's.
        if (stylesXml != null && addMissingCharacterStyles(stylesXml, document)) {
            stylesChanged = true;
        }

        if (stylesXml != null) {
            List<XElement> bands = new ArrayList<>();
            for (XElement node : stylesXml.descendants()) {
                if (node.name().namespace() == STYLE && BAND_NAMES.contains(node.name().localName())) {
                    bands.add(node);
                }
            }
            Map<String, TemplateContent> bandBindings = new LinkedHashMap<>(template.placeholders());
            OdtTemplateBinder bandBinder = new OdtTemplateBinder(stylesXml, textStyles, paragraphStyles, images, availableWidth, options.invalidXmlCharacters(),
                    renameMap, template.conditions(), template.repeats(), template.regionData(), document.numbering(), handler, options.limits());
            boolean modified = false;
            for (XElement band : bands) {
                Cancellation.check();
                StringBuilder text = new StringBuilder();
                for (XNode node : band.descendantNodes()) {
                    if (node instanceof XText value) {
                        text.append(value.value());
                    }
                }
                if (text.indexOf("{{") < 0) {
                    continue;
                }
                found.addAll(bandBinder.bind(band, bandBindings));
                modified = true;
            }
            if (modified) {
                appendAutomaticStyles(stylesXml, styleFragment);
                stylesChanged = true;
            }
            if (!stylesChanged) {
                stylesXml = null;
            }
        }

        reportMissingBindings(template, found, handler);

        ZipReader.Entry manifestEntry = source.entry(MANIFEST_PART);
        XDocument manifest = manifestEntry == null ? null : ReaderGuard.loadXml(TemplatePackage.readEntry(manifestEntry));
        if (source.entry(OdtSignatureWriter.SIGNATURE_PART_NAME) != null) {
            handler.report("ODT: the signature of the template is removed; it does not cover the filled document.");
        }

        if (manifest != null) {
            for (XElement element : manifest.root().elements()) {
                String path = element.attributeValue(MANIFEST.name("full-path"));
                if (OdtSignatureWriter.SIGNATURE_PART_NAME.equals(path) || THUMBNAIL_PART.equals(path) || "Thumbnails/".equals(path)) {
                    element.remove();
                }
            }
            for (Addition addition : additions) {
                manifest.root().add(new XElement(MANIFEST.name("file-entry"), new XAttribute(MANIFEST.name("full-path"), addition.partName()),
                        new XAttribute(MANIFEST.name("media-type"), addition.mediaType())));
            }
        }

        writePackage(source, output, content, stylesXml, manifest, additions);
    }

    private static void writePackage(ZipReader source, OutputStream output, XDocument content, XDocument styles, XDocument manifest, List<Addition> additions)
            throws IOException {
        ZipOutputStream target = new ZipOutputStream(new FilterOutputStream(output) {
            @Override
            public void write(byte[] buffer, int offset, int count) throws IOException {
                out.write(buffer, offset, count);
            }

            @Override
            public void close() throws IOException {
                flush();
            }
        });

        // ODF package rule: mimetype MUST be the first entry and uncompressed.
        OdtZip.write(target, "mimetype", OdtNamespaces.MIME_TYPE.getBytes(StandardCharsets.US_ASCII), false);

        for (ZipReader.Entry entry : source.entries()) {
            String name = entry.fullName();
            // A signature does not match the filled document, and the preview shows the empty template.
            if (name.equals("mimetype") || name.endsWith("/") || name.substring(name.lastIndexOf('/') + 1).isEmpty()
                    || name.equals(OdtSignatureWriter.SIGNATURE_PART_NAME) || name.equals(THUMBNAIL_PART)) {
                continue;
            }

            byte[] data;
            if (name.equals(CONTENT_PART)) {
                data = TemplatePackage.saveXml(content);
            } else if (name.equals(STYLES_PART) && styles != null) {
                data = TemplatePackage.saveXml(styles);
            } else if (name.equals(MANIFEST_PART) && manifest != null) {
                data = TemplatePackage.saveXml(manifest);
            } else {
                data = TemplatePackage.readEntry(entry);
            }
            OdtZip.write(target, name, data, true);
        }

        for (Addition addition : additions) {
            OdtZip.write(target, addition.partName(), addition.data(), true);
        }
        target.close();
    }

    private static Map<ImageBlock, OdtImageResource> registerImages(ZipReader source, List<Block> blocks, OdtWriteOptions options, List<Addition> additions) {
        Map<ImageBlock, OdtImageResource> resources = new LinkedHashMap<>();
        Set<String> used = new HashSet<>();
        for (ZipReader.Entry entry : source.entries()) {
            used.add(entry.fullName());
        }
        for (ImageBlock image : OdtImageResources.enumerateImages(blocks)) {
            if (resources.containsKey(image)) {
                continue;
            }
            ImageGuard.check(image, options.limits());
            OdtImageResources.Media media = OdtImageResources.media(image.mediaType());
            String partName = nextPictureName(used, media.extension());
            resources.put(image, new OdtImageResource(partName, media.mediaType()));
            additions.add(new Addition(partName, media.mediaType(), image.rawData()));
        }
        return resources;
    }

    private static String nextPictureName(Set<String> used, String extension) {
        for (int index = 1;; index++) {
            String name = "Pictures/image" + index + "." + extension;
            if (used.add(name)) {
                return name;
            }
        }
    }

    /** Adds the model's character styles the template lacks; false when there is none. */
    private static boolean addMissingCharacterStyles(XDocument styles, PortableDocument document) {
        Set<String> existing = new HashSet<>();
        for (XElement element : styles.descendants(STYLE.name("style"))) {
            String name = element.attributeValue(STYLE.name("name"));
            if ("text".equals(element.attributeValue(STYLE.name("family"))) && name != null) {
                existing.add(name);
            }
        }
        List<CharacterStyle> missing = new ArrayList<>();
        for (CharacterStyle style : document.characterStyles()) {
            if (!existing.contains(style.name())) {
                missing.add(style);
            }
        }
        if (missing.isEmpty()) {
            return false;
        }

        XElement root = styles.root();
        XElement container = root != null ? root.element(OFFICE.name("styles")) : null;
        if (container == null) {
            // ODF order: font-face-decls, styles, automatic-styles, master-styles.
            container = new XElement(OFFICE.name("styles"));
            XElement fonts = root != null ? root.element(OFFICE.name("font-face-decls")) : null;
            if (fonts != null) {
                fonts.addAfterSelf(container);
            } else if (root != null) {
                root.addFirst(container);
            }
        }

        List<XElement> fragment = new ArrayList<>();
        for (XNode node : XmlFragment.write(writer -> OdtStylesWriter.writeNamedCharacterStyles(writer, missing, document.defaults().fontSize().points()),
                OdtTemplateBinder.FRAGMENT_NAMESPACES)) {
            if (node instanceof XElement element) {
                fragment.add(element);
            }
        }
        container.add(fragment.toArray());
        return true;
    }

    /** Chooses style prefixes that do not yet occur in the template: text first, then paragraph. */
    private static String[] choosePrefixes(XDocument content, XDocument styles) {
        Set<String> existing = existingStyleNames(content);
        if (styles != null) {
            existing.addAll(existingStyleNames(styles));
        }
        for (int attempt = 0;; attempt++) {
            String suffix = attempt == 0 ? "PD" : "PD" + attempt;
            String textPrefix = suffix + "T";
            String paragraphPrefix = suffix + "P";
            if (existing.stream().noneMatch(name -> name.startsWith(textPrefix)) && existing.stream().noneMatch(name -> name.startsWith(paragraphPrefix))) {
                return new String[] {textPrefix, paragraphPrefix};
            }
        }
    }

    /** Renames generated styles whose name already occurs in the template, and returns the mapping (generated → final). */
    private static Map<String, String> renameCollidingStyles(XDocument content, XDocument styles, List<XElement> styleFragment) {
        Set<String> existing = existingStyleNames(content);
        if (styles != null) {
            existing.addAll(existingStyleNames(styles));
        }
        Map<String, String> map = new HashMap<>();
        for (XElement element : styleFragment) {
            XAttribute name = element.attribute(STYLE.name("name"));
            if (name == null || !existing.contains(name.value())) {
                continue;
            }
            for (int index = 2;; index++) {
                String candidate = name.value() + "_PD" + (index == 2 ? "" : Integer.toString(index));
                if (existing.add(candidate)) {
                    map.put(name.value(), candidate);
                    name.setValue(candidate);
                    break;
                }
            }
        }
        return map;
    }

    private static void applyStyleRenames(List<XElement> styleFragment, Map<String, String> map) {
        if (map.isEmpty()) {
            return;
        }
        for (XElement element : styleFragment) {
            for (XElement descendant : element.descendantsAndSelf()) {
                for (XAttribute attribute : descendant.attributes()) {
                    String mapped = attribute.name().localName().equals("style-name") ? map.get(attribute.value()) : null;
                    if (mapped != null) {
                        attribute.setValue(mapped);
                    }
                }
            }
        }
    }

    private static Set<String> existingStyleNames(XDocument content) {
        Set<String> names = new HashSet<>();
        XElement automaticStyles = content.root() != null ? content.root().element(OFFICE.name("automatic-styles")) : null;
        if (automaticStyles != null) {
            for (XElement element : automaticStyles.elements()) {
                String name = element.attributeValue(STYLE.name("name"));
                if (name != null) {
                    names.add(name);
                }
            }
        }
        return names;
    }

    private static void appendAutomaticStyles(XDocument content, List<XElement> styleFragment) {
        XElement root = content.root();
        if (root == null) {
            throw new DocumentValidationException("ODT: content.xml without a root element.");
        }
        XElement automaticStyles = root.element(OFFICE.name("automatic-styles"));
        if (automaticStyles == null) {
            automaticStyles = new XElement(OFFICE.name("automatic-styles"));
            XElement body = root.element(OFFICE.name("body"));
            if (body == null) {
                body = root.element(OFFICE.name("master-styles"));
            }
            if (body != null) {
                body.addBeforeSelf(automaticStyles);
            } else {
                root.add(automaticStyles);
            }
        }
        automaticStyles.add(styleFragment.toArray());
    }

    /** Available text width from the template's page template (fallback: A4 with 1 inch margin). */
    private static double templateContentWidth(XDocument content, XDocument styles) {
        for (XDocument document : new XDocument[] {styles, content}) {
            if (document == null) {
                continue;
            }
            // The layout of the page style the text uses, not the first one in the file.
            XElement master = null;
            for (XElement page : document.descendants(STYLE.name("master-page"))) {
                if (master == null || ("Standard".equals(page.attributeValue(STYLE.name("name"))) && !"Standard".equals(master.attributeValue(STYLE.name("name"))))) {
                    master = page;
                }
            }
            String layoutName = master != null ? master.attributeValue(STYLE.name("page-layout-name")) : null;
            List<XElement> layouts = document.descendants(STYLE.name("page-layout"));
            XElement layout = null;
            for (XElement candidate : layouts) {
                if (java.util.Objects.equals(candidate.attributeValue(STYLE.name("name")), layoutName)) {
                    layout = candidate;
                    break;
                }
            }
            if (layout == null && !layouts.isEmpty()) {
                layout = layouts.get(0);
            }
            XElement properties = layout != null ? layout.element(STYLE.name("page-layout-properties")) : null;
            if (properties == null) {
                continue;
            }

            Length width = OdtDocumentReader.parseLength(properties.attributeValue(FO.name("page-width")));
            Length left = OdtDocumentReader.parseLength(properties.attributeValue(FO.name("margin-left")));
            Length right = OdtDocumentReader.parseLength(properties.attributeValue(FO.name("margin-right")));
            if (width != null && width.points() > 0) {
                return Math.max(1, width.points() - (left != null ? left.points() : 0) - (right != null ? right.points() : 0));
            }
        }
        return PageSize.A4.width().points() - PageMargins.NORMAL.left().points() - PageMargins.NORMAL.right().points();
    }

    private static boolean containsPageBreak(Block block) {
        if (block instanceof PageBreak || block instanceof ColumnBreak) {
            return true;
        }
        if (block instanceof ListBlock list) {
            for (ListItem item : list.items()) {
                if (item.blocks().stream().anyMatch(OdtTemplateWriter::containsPageBreak)) {
                    return true;
                }
            }
        }
        if (block instanceof TableBlock table) {
            for (TableRow row : table.rows()) {
                for (TableCell cell : row.cells()) {
                    if (cell.blocks().stream().anyMatch(OdtTemplateWriter::containsPageBreak)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static XElement body(XDocument content) {
        XElement officeBody = content.root() != null ? content.root().element(OFFICE.name("body")) : null;
        XElement text = officeBody != null ? officeBody.element(OFFICE.name("text")) : null;
        if (text == null) {
            throw new DocumentValidationException("The ODT template contains no body (office:text).");
        }
        return text;
    }

    /** Whether a section contains the marker of a placeholder in its text. */
    private static boolean containsPlaceholder(XElement section, String name) {
        StringBuilder text = new StringBuilder();
        for (XNode node : section.descendantNodes()) {
            if (node instanceof XText value) {
                text.append(value.value());
            }
        }
        return text.indexOf(DocumentTemplate.marker(name)) >= 0;
    }

    /** Reports bindings whose placeholder never occurred in the body or a band. Without this the content would be dropped silently. */
    private static void reportMissingBindings(DocumentTemplate template, Set<String> found, UnsupportedFeatureHandler handler) {
        for (String name : new TreeMap<>(template.placeholders()).keySet()) {
            if (!found.contains(name) && !name.equals(template.bodyPlaceholder())) {
                handler.report("ODT: the bound placeholder '{{" + name + "}}' is not present in the template; its content is not written.");
            }
        }
    }
}
