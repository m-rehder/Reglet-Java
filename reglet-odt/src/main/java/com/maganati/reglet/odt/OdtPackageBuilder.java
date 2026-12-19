package com.maganati.reglet.odt;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.FormField;
import com.maganati.reglet.Field;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageWrap;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.ShapeArrow;
import com.maganati.reglet.ShapeKind;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.DocumentLimits;
import com.maganati.reglet.internal.FieldScan;
import com.maganati.reglet.internal.ListScan;
import com.maganati.reglet.internal.MarkScan;
import com.maganati.reglet.internal.NamedStyleComparer;
import com.maganati.reglet.internal.NetUri;
import com.maganati.reglet.internal.NoteScan;
import com.maganati.reglet.internal.NumberingLookup;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.ReferenceScan;
import com.maganati.reglet.internal.TableLayout;
import com.maganati.reglet.internal.TableScan;
import com.maganati.reglet.internal.TemplatePackage;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.internal.ZipReader;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XmlException;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Builds the ODT package from a {@link PortableDocument}. */
final class OdtPackageBuilder {
    private static final XNamespace OFFICE = XNamespace.get(OdtNamespaces.OFFICE);
    private static final XNamespace TEXT = XNamespace.get(OdtNamespaces.TEXT);
    private static final XNamespace TABLE = XNamespace.get(OdtNamespaces.TABLE);
    private static final XNamespace STYLE = XNamespace.get(OdtNamespaces.STYLE);
    private static final XNamespace DRAW = XNamespace.get(OdtNamespaces.DRAW);
    private static final XNamespace XLINK = XNamespace.get(OdtNamespaces.XLINK);
    private static final XNamespace SVG = XNamespace.get(OdtNamespaces.SVG);

    /** The parts the writer generates itself; a kept block may not reference them. */
    private static final Set<String> GENERATED_PARTS = Set.of("mimetype", "content.xml", "styles.xml", "meta.xml", "settings.xml", "META-INF/manifest.xml");

    private OdtPackageBuilder() {}

    static void build(PortableDocument document, OutputStream output, OdtWriteOptions options, UnsupportedFeatureHandler handler) throws IOException {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(output, "output");
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(handler, "handler");

        Cancellation.check();
        DocumentLimits.enforce(document, options.limits());

        reportUnsupported(document, handler);

        try (OdtPackageWriter packageWriter = new OdtPackageWriter(output, options.encryption(), options.invalidXmlCharacters())) {
            boolean stylesPreserved = sourceStylesPreserved(document);
            PreservedBlocks preserved = computePreservedBlocks(document, stylesPreserved);
            SourceStyles sourceStyles = preserved != null ? preserved.styles() : SourceStyles.EMPTY;

            // A block written from its source XML does not need a generated image part (AF12).
            Set<Block> blocksWrittenFromSource = Collections.newSetFromMap(new IdentityHashMap<>());
            if (preserved != null) {
                blocksWrittenFromSource.addAll(preserved.blocks().keySet());
                blocksWrittenFromSource.addAll(preserved.covered());
            }
            Map<ImageBlock, OdtImageResource> images = OdtImageResources.register(packageWriter, document, options.limits(), blocksWrittenFromSource);
            if (images.keySet().stream().anyMatch(image -> !image.takesAnchorLine() && image.wrap() != ImageWrap.NONE)) {
                handler.report("ODT: a floating image without an anchor line is written in a paragraph of its own; LibreOffice shows that paragraph as an empty line.");
            }

            if (document.sections().stream().anyMatch(section -> !section.headerPushesBody())) {
                handler.report("ODT: a header that does not push the body is not supported; LibreOffice starts the body below a header taller than the top margin.");
            }
            Set<String> styleNames = new HashSet<>();
            for (XElement element : sourceStyles.elements()) {
                String name = element.attributeValue(STYLE.name("name"));
                if (name != null) {
                    styleNames.add(name);
                }
            }
            for (OdtImageResource resource : images.values()) {
                String baseName = resource.styleName;
                int suffix = 2;
                while (!styleNames.add(resource.styleName)) {
                    resource.styleName = baseName + "_" + suffix++;
                }
            }
            OdtEmbeddedFonts embeddedFonts = OdtEmbeddedFonts.embed(packageWriter, document, options.embeddedFonts(), options.invalidXmlCharacters(), handler);
            OdtContentWriter.Preserved content = preserved == null ? OdtContentWriter.Preserved.NONE
                    : new OdtContentWriter.Preserved(preserved.blocks(), sourceStyles.paragraphStart(), sourceStyles.textStart(), sourceStyles.tableNameStart(),
                            sourceStyles.cellStyleStart(), sourceStyles.rowStyleStart(), sourceStyles.tableStyleStart(), sourceStyles.tableBreakStart(),
                            sourceStyles.elements(), preserved.covered());
            OdtContentWriter.write(packageWriter, document, images, options.invalidXmlCharacters(), options.progress(), content, embeddedFonts);

            // AF13: styles.xml is adopted when the model adds no named styles, the defaults and the section
            // layout/bands are unchanged; otherwise it is regenerated.
            boolean stylesFromSource = stylesPreserved && tryPreserveSourcePart(packageWriter, document, "styles.xml", options.autoHyphenation());
            if (!stylesFromSource) {
                OdtStylesWriter.write(packageWriter, document, images, options.invalidXmlCharacters(), options.autoHyphenation(), embeddedFonts);
            }

            OdtMetaWriter.write(packageWriter, document, options.invalidXmlCharacters());

            // AF13: settings.xml is independent of the model, so a source one is kept verbatim.
            if (!tryPreserveSourcePart(packageWriter, document, "settings.xml", false)) {
                OdtSettingsWriter.write(packageWriter);
            }

            // AF11: carry over source package parts the builder does not generate (unknown custom parts, …)
            // byte-identically and list them in the regenerated manifest. Pictures and objects only while source XML
            // written again points to them (ADR-0036).
            List<XElement> sourceXml = new ArrayList<>();
            if (preserved != null) {
                sourceXml.addAll(preserved.blocks().values());
            }
            sourceXml.addAll(sourceStyles.elements());
            preserveSourceParts(packageWriter, document, sourceXml, stylesFromSource, handler);
        }
    }

    private record SourceStyles(int paragraphStart, int textStart, int cellStyleStart, int rowStyleStart, int tableStyleStart, int tableBreakStart,
            int tableNameStart, Set<String> names, List<XElement> elements) {
        static final SourceStyles EMPTY = new SourceStyles(0, 0, 0, 0, 0, 0, 0, Set.of(), List.of());
    }

    private record PreservedBlocks(Map<Block, XElement> blocks, SourceStyles styles, Set<Block> covered) {}

    /**
     * AF12/AF13: computes the source {@code content.xml} block elements that may be re-emitted verbatim for a changed
     * body — top-level blocks that are still the reader's instances (reference equality) and whose references
     * (styles, images, links) survive the rewrite. A paragraph with inline frames contributes its paragraph and image
     * blocks together, so the source element is written once and the derived blocks are skipped.
     */
    private static PreservedBlocks computePreservedBlocks(PortableDocument document, boolean stylesPreserved) {
        byte[] bytes = document.sourcePackage();
        List<Section> sourceSections = document.sourceSections();
        Map<Block, Integer> origins = document.sourceBlockOrigins();
        if (bytes == null || bytes.length == 0 || sourceSections == null || sourceSections.isEmpty() || origins == null || origins.isEmpty()) {
            return null;
        }

        List<Block> sourceBlocks = new ArrayList<>();
        for (Section section : sourceSections) {
            sourceBlocks.addAll(section.blocks());
        }
        List<Block> currentBlocks = new ArrayList<>();
        for (Section section : document.sections()) {
            currentBlocks.addAll(section.blocks());
        }
        if (sourceBlocks.isEmpty()) {
            return null;
        }

        List<XElement> elements;
        SourceStyles styles;
        Set<String> sourceParts = new HashSet<>();
        try {
            ZipReader archive = new ZipReader(bytes);
            ZipReader.Entry entry = archive.entry("content.xml");
            if (entry == null) {
                return null;
            }

            XElement root = ReaderGuard.loadXml(TemplatePackage.readEntry(entry)).root();
            XElement officeBody = root != null ? root.element(OFFICE.name("body")) : null;
            XElement body = officeBody != null ? officeBody.element(OFFICE.name("text")) : null;
            if (body == null) {
                return null;
            }

            List<XElement> bodyElements = body.elements();
            List<XElement> sectionElements = body.elements(TEXT.name("section"));
            if (sectionElements.size() == sourceSections.size() && bodyElements.stream()
                    .allMatch(element -> element.name() == TEXT.name("section") || element.name() == TEXT.name("user-field-decls"))) {
                elements = new ArrayList<>();
                for (XElement section : sectionElements) {
                    elements.addAll(section.elements());
                }
            } else if (sourceSections.size() == 1) {
                XElement container = sectionElements.isEmpty() ? body : sectionElements.get(0);
                elements = new ArrayList<>();
                for (XElement element : container.elements()) {
                    if (element.name() != TEXT.name("user-field-decls")) {
                        elements.add(element);
                    }
                }
            } else {
                return null;
            }

            for (ZipReader.Entry item : archive.entries()) {
                sourceParts.add(item.fullName());
            }
            styles = readStyleInfo(root.element(OFFICE.name("automatic-styles")), elements, stylesPreserved);
        } catch (IOException | XmlException | DocumentValidationException exception) {
            return null;
        }

        // The blocks the reader produced from one source element: a paragraph with inline frames yields the paragraph
        // and the images hoisted from its frames.
        Map<Integer, List<Block>> sourceGroups = new HashMap<>();
        for (Block block : sourceBlocks) {
            Integer origin = origins.get(block);
            if (origin == null || origin < 0 || origin >= elements.size()) {
                continue;
            }
            sourceGroups.computeIfAbsent(origin, key -> new ArrayList<>()).add(block);
        }

        if (sourceGroups.isEmpty()) {
            return null;
        }

        // The list styles the writer regenerates: one per numbering definition a list uses (OF-B01). A preserved block
        // may only reference one of them, otherwise its style reference would dangle.
        Set<String> listStyles = new HashSet<>();
        NumberingLookup numbering = new NumberingLookup(document.numbering());
        for (Section section : document.sections()) {
            for (ListBlock list : ListScan.collect(section.blocks())) {
                listStyles.add(OdtListStyles.styleName(numbering.definition(list)));
            }
        }

        Map<Block, Integer> currentPositions = new IdentityHashMap<>();
        for (int index = 0; index < currentBlocks.size(); index++) {
            if (currentPositions.putIfAbsent(currentBlocks.get(index), index) != null) {
                currentPositions.put(currentBlocks.get(index), -1); // a block may not be written twice
            }
        }

        Map<Block, XElement> result = new IdentityHashMap<>();
        Set<Block> covered = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<Integer> handled = new HashSet<>();
        for (Block block : currentBlocks) {
            Integer origin = origins.get(block);
            if (origin == null || origin < 0 || origin >= elements.size()) {
                continue;
            }
            List<Block> group = sourceGroups.get(origin);
            if (group == null || !handled.add(origin)) {
                continue;
            }

            // The whole group must still be present exactly once, contiguous and in source order; otherwise the source
            // element and the model disagree and both are regenerated.
            int[] positions = new int[group.size()];
            boolean complete = true;
            for (int index = 0; index < group.size(); index++) {
                Integer position = currentPositions.get(group.get(index));
                if (position == null || position < 0) {
                    complete = false;
                    break;
                }
                positions[index] = position;
            }
            if (!complete) {
                continue;
            }

            int first = positions[0];
            boolean ordered = true;
            for (int index = 1; index < positions.length; index++) {
                if (positions[index] != first + index) {
                    ordered = false;
                    break;
                }
            }

            if (!ordered || !isSelfContained(elements.get(origin), styles.names(), listStyles, sourceParts, stylesPreserved)) {
                continue;
            }

            result.put(currentBlocks.get(first), elements.get(origin));
            for (int index = 1; index < positions.length; index++) {
                covered.add(currentBlocks.get(first + index));
            }
        }

        return result.isEmpty() ? null : new PreservedBlocks(result, styles, covered);
    }

    /**
     * Reads the source automatic paragraph ({@code P})/text ({@code T}) styles that a kept block may reference: their
     * elements are preserved and the generated names start above the maxima.
     */
    private static SourceStyles readStyleInfo(XElement automaticStyles, List<XElement> elements, boolean stylesPreserved) {
        Set<String> names = new HashSet<>();
        List<XElement> styleElements = new ArrayList<>();
        int[] starts = new int[6]; // P, T, TC, TR, TT, TB
        String[] prefixes = {"P", "T", "TC", "TR", "TT", "TB"};
        if (automaticStyles != null) {
            // A graphic style may inherit from a named style in styles.xml. Only then may a preserved drawing reference
            // it; otherwise the parent would be missing.
            Set<String> automaticNames = new HashSet<>();
            for (XElement element : automaticStyles.elements(STYLE.name("style"))) {
                String name = element.attributeValue(STYLE.name("name"));
                if (name != null) {
                    automaticNames.add(name);
                }
            }
            for (XElement element : automaticStyles.elements(STYLE.name("style"))) {
                String name = element.attributeValue(STYLE.name("name"));
                if (name == null) {
                    continue;
                }

                if ("graphic".equals(element.attributeValue(STYLE.name("family")))) {
                    String parent = element.attributeValue(STYLE.name("parent-style-name"));
                    if (parent == null || stylesPreserved || automaticNames.contains(parent)) {
                        names.add(name);
                        styleElements.add(element);
                    }
                    continue;
                }

                // The first matching prefix wins, as in the C# else-if chain ("TC1" is not a "T" style: "C1" is no number).
                for (int index = 0; index < prefixes.length; index++) {
                    Integer number = numberedName(name, prefixes[index]);
                    if (number != null) {
                        names.add(name);
                        styleElements.add(element);
                        starts[index] = Math.max(starts[index], number);
                        break;
                    }
                }
            }
        }

        // Generated table names (Table1, …) start above the source ones, so a preserved table keeps its name without a
        // duplicate.
        int tableNameStart = 0;
        for (XElement item : elements) {
            for (XElement element : item.descendantsAndSelf(TABLE.name("table"))) {
                String name = element.attributeValue(TABLE.name("name"));
                Integer number = numberedName(name != null ? name : "", "Table");
                if (number != null) {
                    tableNameStart = Math.max(tableNameStart, number);
                }
            }
        }

        return new SourceStyles(starts[0], starts[1], starts[2], starts[3], starts[4], starts[5], tableNameStart, names, styleElements);
    }

    /** The number after the prefix ({@code int.TryParse(…, NumberStyles.None)}), or null. */
    private static Integer numberedName(String name, String prefix) {
        if (name.length() <= prefix.length() || !name.startsWith(prefix)) {
            return null;
        }
        return OdtComments.parseCount(name.substring(prefix.length()));
    }

    private static boolean isSelfContained(XElement element, Set<String> sourceStyleNames, Set<String> listStyles, Set<String> sourceParts,
            boolean stylesPreserved) {
        for (XElement node : element.descendantsAndSelf()) {
            // Tracked changes are modelled (ADR-0027): the regions and their markers are written from the model.
            if (node.name() == TEXT.name("change-start") || node.name() == TEXT.name("change-end") || node.name() == TEXT.name("change")) {
                return false;
            }

            for (XAttribute attribute : node.attributes()) {
                XName name = attribute.name();
                XNamespace namespace = name.namespace();
                String local = name.localName();
                String value = attribute.value();
                if (namespace == DRAW) {
                    // A graphic style name is a reference; the other drawing attributes (name, transform, layer, …)
                    // are data that survives verbatim.
                    if (local.equals("style-name") && !sourceStyleNames.contains(value) && !stylesPreserved) {
                        return false;
                    }
                    continue;
                }

                if (namespace == XLINK) {
                    // An image or linked part must be in the source package and carried over; an external URL is
                    // independent of the package. A '#bookmark' target is not preserved because it may point into a
                    // regenerated block.
                    if (local.equals("href") && !referenceSurvives(value, sourceParts)) {
                        return false;
                    }
                    continue;
                }

                if (namespace == SVG) {
                    // Geometry and text of a drawing (width, height, x, y, …) is data.
                    continue;
                }

                if (namespace == TABLE) {
                    // Model-derived table attributes and the fixed column/cell styles are safe.
                    if (local.equals("name") && node.name() == TABLE.name("table")) {
                        continue;
                    }
                    if (local.equals("style-name") && node.name() == TABLE.name("table") && sourceStyleNames.contains(value)) {
                        continue;
                    }
                    if (local.equals("style-name") && node.name() == TABLE.name("table-column") && isColumnStyle(value)) {
                        continue;
                    }
                    if (local.equals("style-name") && node.name() == TABLE.name("table-cell")
                            && (isFixedCellStyle(value) || sourceStyleNames.contains(value))) {
                        continue;
                    }
                    if (local.equals("style-name") && node.name() == TABLE.name("table-row") && sourceStyleNames.contains(value)) {
                        continue;
                    }
                    if ((local.equals("number-columns-spanned") || local.equals("number-rows-spanned")) && node.name() == TABLE.name("table-cell")) {
                        continue;
                    }
                    return false;
                }

                if (namespace != TEXT) {
                    continue;
                }

                // A drawing stores its anchor in the text namespace.
                if (local.equals("anchor-type") || local.equals("anchor-page-number")) {
                    continue;
                }

                // A plain heading is safe: the writer always emits Heading1..Heading6.
                if (node.name() == TEXT.name("h") && local.equals("outline-level")) {
                    continue;
                }

                // List styles are fixed names the writer always emits; the start value is model data.
                if (local.equals("style-name") && node.name() == TEXT.name("list") && listStyles.contains(value)) {
                    continue;
                }
                if (local.equals("start-value") && node.name() == TEXT.name("list-item")) {
                    continue;
                }

                // Automatic paragraph/text styles are preserved with the source names.
                if (local.equals("style-name")
                        && (node.name() == TEXT.name("p") || node.name() == TEXT.name("span") || node.name() == TEXT.name("h"))
                        && (sourceStyleNames.contains(value) || (node.name() == TEXT.name("h") && isHeadingStyle(value)))) {
                    continue;
                }

                return false;
            }
        }

        return true;
    }

    /**
     * Whether a drawing or link reference survives the rewrite: an external URL always does, an embedded part only
     * when the source package contains it and the writer does not replace it.
     */
    private static boolean referenceSurvives(String value, Set<String> sourceParts) {
        if (value.isEmpty()) {
            return false;
        }
        if (isAbsoluteUri(value)) {
            return true;
        }
        String path = NetUri.unescapeDataString(value);
        if (path.startsWith("./")) {
            path = path.substring(2);
        }
        return sourceParts.contains(path) && !GENERATED_PARTS.contains(path);
    }

    /** {@code Uri.TryCreate(value, UriKind.Absolute, out _)}. */
    // shortcut: a scheme ("https:", "c:") or a rooted path (.NET on Unix reads it as a file URI); .NET also checks the rest of the URI.
    private static boolean isAbsoluteUri(String value) {
        return value.startsWith("/") || value.matches("[A-Za-z][A-Za-z0-9+.-]*:.*");
    }

    private static boolean isHeadingStyle(String name) {
        return name.length() == 8 && name.startsWith("Heading") && name.charAt(7) >= '1' && name.charAt(7) <= '6';
    }

    private static boolean isColumnStyle(String name) {
        return name.startsWith("co") && name.endsWith("cm");
    }

    private static boolean isFixedCellStyle(String name) {
        return name.equals("Cell") || name.equals("CellR") || name.equals("CellU") || name.equals("CellRU");
    }

    /**
     * Whether the source styles part may be adopted: the model adds no named styles, the defaults are unchanged and the
     * section layout/bands are unchanged (they are written into styles.xml).
     */
    private static boolean sourceStylesPreserved(PortableDocument document) {
        return (document.styles().isEmpty() || NamedStyleComparer.unchanged(document.styles(), document.sourceStyles()))
                && NamedStyleComparer.characterStylesUnchanged(document.characterStyles(), document.sourceCharacterStyles())
                && Objects.equals(document.defaults(), document.sourceDefaults())
                && sectionsLayoutUnchanged(document);
    }

    private static boolean sectionsLayoutUnchanged(PortableDocument document) {
        List<Section> source = document.sourceSections();
        if (source == null || source.size() != document.sections().size()) {
            return false;
        }
        for (int index = 0; index < source.size(); index++) {
            Section before = source.get(index);
            Section after = document.sections().get(index);
            if (!Objects.equals(before.pageSize(), after.pageSize())
                    || !Objects.equals(before.margins(), after.margins())
                    || before.orientation() != after.orientation()
                    || !Objects.equals(before.textColumns(), after.textColumns())
                    || !Objects.equals(before.pageNumberStart(), after.pageNumberStart())
                    || !Objects.equals(before.header(), after.header())
                    || !Objects.equals(before.footer(), after.footer())
                    || !Objects.equals(before.firstHeader(), after.firstHeader())
                    || !Objects.equals(before.firstFooter(), after.firstFooter())
                    || !Objects.equals(before.evenHeader(), after.evenHeader())
                    || !Objects.equals(before.evenFooter(), after.evenFooter())) {
                return false;
            }
        }
        return true;
    }

    /** Writes a source part verbatim if the source is an ODT and contains it. */
    private static boolean tryPreserveSourcePart(OdtPackageWriter packageWriter, PortableDocument document, String partName, boolean autoHyphenation)
            throws IOException {
        byte[] bytes = document.sourcePackage();
        if (bytes == null || bytes.length == 0) {
            return false;
        }

        ZipReader source = new ZipReader(bytes);
        ZipReader.Entry entry = source.entry(partName);
        if (source.entry("content.xml") == null || entry == null) {
            return false;
        }

        byte[] data = TemplatePackage.readEntry(entry);
        if (autoHyphenation && partName.equals("styles.xml")) {
            XDocument styles = ReaderGuard.loadXml(data);
            OdtStylesWriter.ensureHyphenation(styles);
            data = TemplatePackage.saveXml(styles);
        }

        String mediaType = readManifestMediaTypes(source).getOrDefault(partName, OdtNamespaces.XML_CONTENT_TYPE);
        packageWriter.addBinaryPart(partName, mediaType, data);
        return true;
    }

    private static void preserveSourceParts(OdtPackageWriter packageWriter, PortableDocument document, List<XElement> sourceXml,
            boolean stylesFromSource, UnsupportedFeatureHandler handler) throws IOException {
        byte[] bytes = document.sourcePackage();
        if (bytes == null || bytes.length == 0) {
            return;
        }

        ZipReader source = new ZipReader(bytes);
        // Only a source package of this writer's own format may be reused.
        if (source.entry("content.xml") == null) {
            return;
        }

        Map<String, String> mediaTypes = readManifestMediaTypes(source);
        Set<String> referenced = new HashSet<>();
        List<XElement> xml = new ArrayList<>(sourceXml);
        ZipReader.Entry stylesEntry = source.entry("styles.xml");
        if (stylesFromSource && stylesEntry != null) {
            xml.add(ReaderGuard.loadXml(TemplatePackage.readEntry(stylesEntry)).root());
        }
        for (XElement element : xml) {
            for (XElement node : element.descendantsAndSelf()) {
                String href = node.attributeValue(XLINK.name("href"));
                if (href != null) {
                    referenced.add(packagePart(href));
                }
            }
        }

        boolean macrosReported = false;
        for (ZipReader.Entry entry : source.entries()) {
            String name = entry.fullName();
            if (name.isEmpty() || name.endsWith("/") || name.equals("mimetype") || name.equals("META-INF/manifest.xml") || packageWriter.hasPart(name)) {
                continue;
            }

            // A signature does not cover the changed document.
            if (OdtPreservedPackageWriter.isSignature(name)) {
                handler.report("ODT: the signature of the source document is removed; it does not cover the changed document.");
                continue;
            }

            // Macros are never carried into a changed document unasked (as in DOCX, ADR-0028).
            if (OdtPreservedPackageWriter.isMacro(name)) {
                if (!macrosReported) {
                    handler.report("ODT: the macros of the source document are removed.");
                    macrosReported = true;
                }
                continue;
            }

            // Pictures and embedded objects come from the model; a source copy nothing points to any more would keep
            // removed content in the package (ADR-0036).
            if (isModelPart(name) && referenced.stream().noneMatch(target -> name.equals(target) || name.startsWith(target + "/"))) {
                continue;
            }

            packageWriter.addBinaryPart(name, mediaTypes.getOrDefault(name, "application/octet-stream"), TemplatePackage.readEntry(entry));
        }
    }

    /** Pictures, object replacement images and embedded objects ("Object 1/content.xml"). */
    private static boolean isModelPart(String name) {
        return name.startsWith("Pictures/") || name.startsWith("ObjectReplacements/") || name.startsWith("Object ");
    }

    /** The package path of a local link ("./Object 1" → "Object 1", "Pictures/a%20b.png" → "Pictures/a b.png"). */
    private static String packagePart(String href) {
        String path = NetUri.unescapeDataString(href);
        if (path.startsWith("./")) {
            path = path.substring(2);
        }
        int end = path.length();
        while (end > 0 && path.charAt(end - 1) == '/') {
            end--;
        }
        return path.substring(0, end);
    }

    static Map<String, String> readManifestMediaTypes(ZipReader source) throws IOException {
        Map<String, String> result = new HashMap<>();
        ZipReader.Entry entry = source.entry("META-INF/manifest.xml");
        if (entry == null) {
            return result;
        }

        XDocument manifest = ReaderGuard.loadXml(TemplatePackage.readEntry(entry));
        XNamespace ns = XNamespace.get(OdtNamespaces.MANIFEST);
        if (manifest.root() != null) {
            for (XElement fileEntry : manifest.root().elements(ns.name("file-entry"))) {
                String path = fileEntry.attributeValue(ns.name("full-path"));
                String mediaType = fileEntry.attributeValue(ns.name("media-type"));
                if (path != null && !path.isEmpty() && mediaType != null && !mediaType.isEmpty()) {
                    result.put(path, mediaType);
                }
            }
        }
        return result;
    }

    private static boolean hasFormField(List<Block> blocks) {
        return blocks.stream().anyMatch(block -> block instanceof FormField
                || (block instanceof TableBlock table && table.rows().stream().anyMatch(row -> row.cells().stream().anyMatch(cell -> hasFormField(cell.blocks())))));
    }

    private static void reportUnsupported(PortableDocument document, UnsupportedFeatureHandler handler) {
        Set<String> sectionMessages = new LinkedHashSet<>();
        for (FormField field : OdtForms.collect(document).keySet()) {
            if (field.required() || field.fontSize() != null) {
                handler.report("ODT: 'Required' and 'FontSize' of the form field '" + field.name() + "' are not written (a form control has neither).");
            }
        }

        if (MarkScan.comments(document).elsewhere() > 0) {
            handler.report("ODT: a comment in a header, footer or note is not written.");
        }

        if (OdtEmbeddedObjects.hasUnstorable(document)) {
            handler.report("ODT: an embedded Open XML package object cannot be stored and is not written.");
        }

        for (String message : new LinkedHashSet<>(OdtRevisions.makePlan(document).messages)) {
            handler.report(message);
        }

        for (Section section : document.sections()) {
            Object[][] bands = {{section.header(), "header"}, {section.footer(), "footer"}, {section.firstHeader(), "first header"},
                    {section.firstFooter(), "first footer"}, {section.evenHeader(), "even header"}, {section.evenFooter(), "even footer"}};
            for (Object[] pair : bands) {
                HeaderFooter band = (HeaderFooter) pair[0];
                String label = (String) pair[1];
                if (band == null) {
                    continue;
                }
                if (OdtContentWriter.containsPageBreak(band.blocks())) {
                    handler.report("ODT: page breaks in the " + label + " are omitted.");
                }
                if (OdtCharts.hasChart(band.blocks())) {
                    handler.report("ODT: a chart in the " + label + " is not written.");
                }
                if (OdtEmbeddedObjects.has(band.blocks())) {
                    handler.report("ODT: an embedded object in the " + label + " is not written.");
                }
                if (OdtMath.has(band.blocks())) {
                    handler.report("ODT: an equation in the " + label + " is not written.");
                }
                if (hasFormField(band.blocks())) {
                    handler.report("ODT: form fields in the " + label + " are not written.");
                }
            }
        }

        // A page-number start in the first section needs a block that can carry the master page (a paragraph or table
        // style). Later sections carry it on their section break.
        if (!document.sections().isEmpty() && document.sections().get(0).pageNumberStart() != null
                && !OdtBreakPlan.create(document).isPageNumberStartApplied(1)) {
            sectionMessages.add("ODT: the starting page number of the first section is not rendered because it has no block that can carry it.");
        }
        for (String message : sectionMessages) {
            handler.report(message);
        }

        TableScan.reportEmptyTables(document, handler, "ODT");
        if (OdtForms.collect(document).keySet().stream().anyMatch(field -> field.placeholder() != null)) {
            handler.report("ODT: the placeholder of a form field is not written; ODF form fields have none.");
        }

        if (TableScan.enumerate(document).stream().anyMatch(TableLayout::usesAutoFit)) {
            handler.report("ODT: column widths by content (AutoFit) are not supported; the columns are written equally wide.");
        }

        // A marker has one width and keeps its proportions: an arrowhead longer or shorter than wide loses that.
        if (OdtShapes.enumerate(document).stream().map(OdtShapes.Entry::shape).anyMatch(shape -> shape.outline() != null
                && (shape.kind() == ShapeKind.LINE || shape.kind() == ShapeKind.FREEFORM)
                && ((shape.startArrow() != ShapeArrow.NONE && shape.startArrowLength() != shape.startArrowWidth())
                        || (shape.endArrow() != ShapeArrow.NONE && shape.endArrowLength() != shape.endArrowWidth())))) {
            handler.report("ODT: the length of an arrowhead is written as its width; a LibreOffice marker keeps its proportions.");
        }

        // OF-B04: a table cell has no rounded corners in ODF.
        if (TableScan.enumerate(document).stream().anyMatch(table -> table.cornerRadius() != null && table.cornerRadius().points() > 0)) {
            handler.report("ODT: rounded table corners are not supported; the table is written with square corners.");
        }

        // ODF has one fo:background-color for text: a highlight and a shading cannot coexist.
        if (OdtAutomaticStyles.hasDistinctHighlightAndBackground(document)) {
            handler.report("ODT: text highlight and text background share fo:background-color; the highlight wins and the background is not preserved.");
        }

        // A general field code without an ODF element keeps only its result as text (OF-C02).
        Set<String> fieldMessages = new LinkedHashSet<>();
        for (Field field : FieldScan.collect(document)) {
            if (OdtFields.map(field.instruction()) == null) {
                fieldMessages.add("ODT: the field '" + field.instruction() + "' is written as text; ODF has no element for it.");
            }
        }
        for (String message : fieldMessages) {
            handler.report(message);
        }

        Set<String> noteMessages = new LinkedHashSet<>();
        // Only a band that is written from the model loses its note: an adopted source styles.xml keeps the text:note
        // of its master pages as it is.
        if (!sourceStylesPreserved(document) && !NoteScan.collectBands(document).isEmpty()) {
            noteMessages.add("ODT: a note in a header or footer is written as text; LibreOffice shows no notes in a band.");
        }

        // A note of the body is written as text:note, which carries paragraphs and headings only.
        for (Footnote note : NoteScan.collectBody(document)) {
            for (Block block : note.blocks()) {
                if (!(block instanceof Paragraph) && !(block instanceof Heading)) {
                    noteMessages.add("ODT: " + block.getClass().getSimpleName() + " in a note is not rendered.");
                }
            }
        }
        for (String message : noteMessages) {
            handler.report(message);
        }

        // OF-C03: a link or a page reference whose bookmark is missing or sits in a band is written, but the jump
        // leads nowhere; Word and LibreOffice show an error for it.
        for (ReferenceScan.UnresolvedReference reference : ReferenceScan.find(document)) {
            handler.report("ODT: " + reference.message());
        }
    }
}
