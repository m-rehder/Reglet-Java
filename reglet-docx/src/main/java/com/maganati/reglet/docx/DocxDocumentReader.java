package com.maganati.reglet.docx;

import com.maganati.reglet.*;
import com.maganati.reglet.internal.*;
import com.maganati.reglet.internal.xml.*;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Reads a DOCX package (subset) into the content model: paragraphs, headings, text with formatting, lists, tables,
 * page breaks, fields, sections (page size/margins/orientation) and metadata from core/settings. Layout is not
 * preserved; unmappable content is reported instead of dropped silently.
 */
public final class DocxDocumentReader implements DocumentFormatReader {
    private static final XNamespace W = XNamespace.get(DocxConstants.WORDPROCESSING_ML);
    private static final XNamespace DC = XNamespace.get(DocxConstants.DUBLIN_CORE_NAMESPACE);
    private static final XNamespace CP = XNamespace.get(DocxConstants.CORE_PROPERTIES_NAMESPACE);
    private static final XNamespace DCTERMS = XNamespace.get(DocxConstants.DUBLIN_CORE_TERMS_NAMESPACE);
    private static final XNamespace R = XNamespace.get(DocxConstants.RELATIONSHIPS);
    private static final XNamespace A = XNamespace.get(DocxConstants.DRAWING_MAIN_NAMESPACE);
    private static final XNamespace WP = XNamespace.get(DocxConstants.DRAWING_WORDPROCESSING_NAMESPACE);

    /** Elements whose children are read like runs of the surrounding paragraph. */
    private static final Set<XName> RUN_CONTAINERS = Set.of(
            W.name("hyperlink"), W.name("smartTag"), W.name("customXml"), W.name("dir"), W.name("bdo"));

    /** Creates the reader. */
    public DocxDocumentReader() {}

    private static XName w(String name) {
        return W.name(name);
    }

    /** {@code (string?)element.Attribute(W + name)} of a child: {@code element.Element(W + child)?.Attribute(W + "val")}. */
    private static String wval(XElement parent, String child) {
        XElement element = parent != null ? parent.element(w(child)) : null;
        return element != null ? element.attributeValue(w("val")) : null;
    }

    private static String wattr(XElement element, String name) {
        return element != null ? element.attributeValue(w(name)) : null;
    }

    private static XElement child(XElement parent, String name) {
        return parent != null ? parent.element(w(name)) : null;
    }

    /** {@code double.TryParse(value, NumberStyles.Integer, …)}: white space and a sign around digits; null otherwise. */
    static Double integerDouble(String value) {
        if (value == null) {
            return null;
        }
        String text = value.strip();
        if (!text.matches("[+-]?[0-9]+")) {
            return null;
        }
        return Double.parseDouble(text);
    }

    /** {@code long.TryParse(value, NumberStyles.Integer, …)}; null on failure or overflow. */
    static Long integerLong(String value) {
        if (value == null) {
            return null;
        }
        String text = value.strip();
        if (!text.matches("[+-]?[0-9]+")) {
            return null;
        }
        try {
            return Long.parseLong(text.startsWith("+") ? text.substring(1) : text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** {@code int.TryParse(value, NumberStyles.None, …)}: digits only; null on failure or overflow. */
    static Integer digitsInt(String value) {
        if (value == null || value.isEmpty() || !value.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return null;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public ReadResult read(InputStream input) throws IOException {
        return read(input, DocxReadOptions.DEFAULT);
    }

    /**
     * Reads a DOCX from the stream; an encrypted document is opened with the password of {@code options} (OF-E01). The
     * stream stays open.
     *
     * @throws DocumentValidationException the password is wrong or the package is damaged
     */
    public ReadResult read(InputStream input, DocxReadOptions options) throws IOException {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(options, "options");

        return ReaderGuard.run("DOCX", () -> {
            // The bytes are kept as the preserved source so that unmodelled package parts survive a rewrite (AF05).
            byte[] sourcePackage = ReaderGuard.readAllBounded(input, "DOCX");

            // OF-E01: an encrypted DOCX is a compound file; the package inside it is the source.
            if (DocxAgileEncryption.isEncrypted(sourcePackage)) {
                if (options.password() == null || options.password().isEmpty()) {
                    throw new DocumentValidationException("The DOCX is encrypted; a password is required.");
                }
                sourcePackage = DocxAgileEncryption.decrypt(sourcePackage, options.password());
            }

            ZipReader zip = new ZipReader(sourcePackage);
            List<ReadWarning> warnings = new ArrayList<>();
            PortableDocument document = parse(zip, warnings, sourcePackage, options.keepMacros());
            SourcePreservation.markPristine(document);
            return ReadResult.of(document, warnings);
        });
    }

    private static PortableDocument parse(ZipReader zip, List<ReadWarning> warnings, byte[] sourcePackage, boolean keepMacros) throws IOException {
        DocumentMetadata metadata = readMetadata(zip).withMacroProject(readMacroProject(zip, keepMacros, warnings));
        XElement documentXml = readXml(zip, DocxConstants.DOCUMENT_PART);
        if (documentXml == null) {
            throw new DocumentValidationException("The DOCX package contains no word/document.xml.");
        }
        Cancellation.check();

        Map<String, NumberingDefinition> numbering = readNumbering(zip);
        XElement stylesPart = readXml(zip, DocxConstants.STYLES_PART);
        Map<String, StyleLink> paragraphLinks = readStyleLinks(stylesPart, "paragraph");
        Map<String, StyleLink> characterLinks = readStyleLinks(stylesPart, "character");
        Map<String, XElement> paragraphStyles = resolveStyleFormats(paragraphLinks, StyleLink::paragraph);
        Map<String, XElement> paragraphRunFormats = resolveStyleFormats(paragraphLinks, StyleLink::run);
        Map<String, XElement> characterStyles = resolveStyleFormats(characterLinks, StyleLink::run);
        XElement paragraphDefaults = readParagraphDefaults(stylesPart);
        List<ParagraphStyle> namedStyles = readNamedStyles(stylesPart, paragraphStyles, paragraphRunFormats);
        DocxResources resources = new DocxResources(zip, readRelationships(zip, DocxConstants.DOCUMENT_PART), readExternalRelationships(zip, DocxConstants.DOCUMENT_PART));
        resources.headingStyles = readHeadingStyles(stylesPart);
        resources.tableStyles = readTableStyles(stylesPart);
        resources.paragraphDefaults = paragraphDefaults;
        resources.paragraphStyleFormats = paragraphStyles;
        resources.paragraphStyleFormatsWithDefaults = withParagraphDefaults(paragraphDefaults, paragraphStyles);
        resources.paragraphRunFormats = paragraphRunFormats;
        resources.characterRunFormats = characterStyles;
        Set<String> namedIds = new HashSet<>();
        for (ParagraphStyle style : namedStyles) {
            if (style.styleName() != null) {
                namedIds.add(style.styleName());
            }
        }
        resources.namedStyleIds = namedIds;
        resources.notes = readNotes(zip, numbering, resources, warnings);
        resources.comments = DocxComments.read(readXml(zip, DocxConstants.COMMENTS_PART), readXml(zip, DocxConstants.COMMENTS_EXTENDED_PART),
                message -> warn(warnings, message));
        List<Section> sections = readSections(documentXml, numbering, resources, warnings);
        List<CharacterStyle> namedCharacterStyles = readCharacterStyles(stylesPart, characterStyles);
        // A link is only kept when its target is in the model or a style the writer generates.
        Set<String> characterNames = new HashSet<>();
        for (CharacterStyle style : namedCharacterStyles) {
            characterNames.add(style.name());
        }
        List<ParagraphStyle> linked = new ArrayList<>();
        for (ParagraphStyle style : namedStyles) {
            String link = style.linkedStyleName();
            linked.add(link != null && !characterNames.contains(link) && !BUILT_IN_STYLE_IDS.contains(link) ? style.withLinkedStyleName(null) : style);
        }
        namedStyles = linked;
        List<String> messages = new ArrayList<>();
        for (ReadWarning warning : warnings) {
            messages.add(warning.message());
        }
        return new PortableDocument(metadata, sections)
                .withDefaults(readDocumentDefaults(stylesPart))
                .withNumbering(new ArrayList<>(numbering.values()))
                .withStyles(namedStyles)
                .withSourceStyles(namedStyles)
                .withCharacterStyles(namedCharacterStyles)
                .withSourceCharacterStyles(namedCharacterStyles)
                .withSourcePackage(sourcePackage)
                .withSourceHasUnmodelledContent(!warnings.isEmpty())
                .withSourceUnmodelledWarnings(messages);
    }

    /** The read state of one package, shared by every part of the read. */
    private static final class DocxResources {
        final ZipReader zip;
        final Map<String, String> relationships;
        final Map<String, String> externalRelationships;
        Map<NoteKey, Footnote> notes;
        private Map<String, String> themeColors;
        /** Paragraph style id → heading level 1–6 (from styles.xml). */
        Map<String, Integer> headingStyles = Map.of();
        /** The media budget of this read. */
        final ReaderGuard.MediaBudget media;
        /** The chart point budget of this read. */
        final ReaderGuard.ChartBudget charts;
        /** The table styles of the document (style id → style). */
        Map<String, TableStyle> tableStyles = Map.of();
        /** The paragraph defaults ({@code w:docDefaults/w:pPrDefault}), the root of the inheritance. */
        XElement paragraphDefaults;
        /** The effective paragraph formatting per style id. */
        Map<String, XElement> paragraphStyleFormats = Map.of();
        /** The style formatting with the paragraph defaults merged under it. */
        Map<String, XElement> paragraphStyleFormatsWithDefaults = Map.of();
        /** The effective run formatting per paragraph style id. */
        Map<String, XElement> paragraphRunFormats = Map.of();
        /** The effective run formatting per character style id. */
        Map<String, XElement> characterRunFormats = Map.of();
        /** The paragraph style ids that exist in the model; a body paragraph keeps a reference only to one of them. */
        Set<String> namedStyleIds = Set.of();
        /** The names of the bookmark starts by {@code w:bookmarkStart/w:id} (OF-C03). */
        final Map<String, String> bookmarkNames;
        /** The comments of {@code word/comments.xml} by their {@code w:id} (ADR-0026). */
        Map<String, DocxComments.Entry> comments = Map.of();
        /** The ids of the comments already placed in the text. */
        final Set<String> commentsPlaced;
        /** The next model id for a tracked change (ADR-0027). */
        final int[] nextRevisionId;

        DocxResources(ZipReader zip, Map<String, String> relationships, Map<String, String> externalRelationships) {
            this.zip = zip;
            this.relationships = relationships;
            this.externalRelationships = externalRelationships;
            this.media = new ReaderGuard.MediaBudget();
            this.charts = new ReaderGuard.ChartBudget();
            this.bookmarkNames = new HashMap<>();
            this.commentsPlaced = new HashSet<>();
            this.nextRevisionId = new int[1];
        }

        private DocxResources(DocxResources other, Map<String, String> relationships, Map<String, String> externalRelationships) {
            this.zip = other.zip;
            this.relationships = relationships;
            this.externalRelationships = externalRelationships;
            this.notes = other.notes;
            this.themeColors = other.themeColors;
            this.headingStyles = other.headingStyles;
            this.media = other.media;
            this.charts = other.charts;
            this.tableStyles = other.tableStyles;
            this.paragraphDefaults = other.paragraphDefaults;
            this.paragraphStyleFormats = other.paragraphStyleFormats;
            this.paragraphStyleFormatsWithDefaults = other.paragraphStyleFormatsWithDefaults;
            this.paragraphRunFormats = other.paragraphRunFormats;
            this.characterRunFormats = other.characterRunFormats;
            this.namedStyleIds = other.namedStyleIds;
            this.bookmarkNames = other.bookmarkNames;
            this.comments = other.comments;
            this.commentsPlaced = other.commentsPlaced;
            this.nextRevisionId = other.nextRevisionId;
        }

        /** {@code resources with { Relationships = …, ExternalRelationships = … }}: the shared state stays shared. */
        DocxResources withRelationships(Map<String, String> relationships, Map<String, String> externalRelationships) {
            return new DocxResources(this, relationships, externalRelationships);
        }

        /** The theme colors ({@code dk1}, {@code accent1} …) as RGB hex, over the Office defaults. */
        Map<String, String> themeColors() {
            if (themeColors == null) {
                themeColors = readThemeColors(zip);
            }
            return themeColors;
        }
    }

    /** A note of the notes parts: endnote or footnote, and its id. */
    private record NoteKey(boolean endnote, String id) {}

    /** The document-wide run defaults ({@code w:docDefaults/w:rPrDefault}). */
    private static DocumentDefaults readDocumentDefaults(XElement styles) {
        DocumentDefaults defaults = DocumentDefaults.DEFAULT;
        XElement rPr = child(child(child(styles, "docDefaults"), "rPrDefault"), "rPr");
        if (rPr != null) {
            TextRun run = readTextRun("", rPr);
            defaults = defaults
                    .withFontFamily(run.fontFamily() != null ? run.fontFamily() : defaults.fontFamily())
                    .withEastAsianFontFamily(run.eastAsianFontFamily())
                    .withFontSize(run.fontSize() != null ? run.fontSize() : defaults.fontSize())
                    .withTextColor(run.color() != null ? run.color() : defaults.textColor());
        }

        XElement pPr = readParagraphDefaults(styles);
        if (pPr != null) {
            defaults = defaults.withParagraphStyle(readParagraphStyle(pPr));
        }
        return defaults;
    }

    /**
     * The paragraph defaults ({@code w:docDefaults/w:pPrDefault}) as the root of the paragraph inheritance. Values that
     * already match the built-in typography are dropped, so they are not written onto every paragraph.
     */
    private static XElement readParagraphDefaults(XElement styles) {
        XElement source = child(child(child(styles, "docDefaults"), "pPrDefault"), "pPr");
        if (source == null) {
            return null;
        }

        XElement pPr = new XElement(source);
        XElement spacing = pPr.element(w("spacing"));
        if (spacing != null) {
            XAttribute after = spacing.attribute(w("after"));
            Double afterPoints = after != null ? tryPoints(after.value()) : null;
            if (afterPoints != null && Math.abs(afterPoints - Typography.PARAGRAPH_SPACE_AFTER.points()) < 1e-9) {
                after.remove();
            }

            String lineRule = spacing.attributeValue(w("lineRule"));
            Double twips = NetFormat.tryParseDouble(spacing.attributeValue(w("line")));
            boolean single = (lineRule == null || lineRule.equals("auto")) && twips != null && Math.abs(twips - 240) < 1e-9;
            if (single) {
                removeAttribute(spacing, w("line"));
                removeAttribute(spacing, w("lineRule"));
            }

            if (!spacing.hasAttributes()) {
                spacing.remove();
            }
        }
        return pPr.hasElements() ? pPr : null;
    }

    private static void removeAttribute(XElement element, XName name) {
        XAttribute attribute = element.attribute(name);
        if (attribute != null) {
            attribute.remove();
        }
    }

    /** The style ids that the writer generates itself and that are therefore not read. */
    private static final Set<String> BUILT_IN_STYLE_IDS = Set.of(
            "Normal",
            "Heading1", "Heading2", "Heading3", "Heading4", "Heading5", "Heading6",
            "FootnoteText", "EndnoteText",
            "FootnoteReference", "EndnoteReference");

    /**
     * The named paragraph styles of the document (AC01). A style inherits the formatting of its parent style
     * ({@code w:basedOn}).
     */
    private static List<ParagraphStyle> readNamedStyles(XElement styles, Map<String, XElement> formats, Map<String, XElement> runFormats) {
        if (styles == null) {
            return List.of();
        }

        List<ParagraphStyle> result = new ArrayList<>();
        for (XElement style : styles.descendants(w("style"))) {
            if (!"paragraph".equals(wattr(style, "type"))) {
                continue;
            }

            String id = wattr(style, "styleId");
            if (id == null || BUILT_IN_STYLE_IDS.contains(id)) {
                continue;
            }

            ParagraphStyle paragraph = readParagraphStyle(formats.get(id));
            XElement rPr = runFormats.get(id);
            if (rPr != null) {
                paragraph = RunFormat.of(readTextRun("", rPr)).applyTo(paragraph);
            }

            String link = wval(style, "link");
            result.add(paragraph.withStyleName(id).withLinkedStyleName(link == null || link.isEmpty() ? null : link));
        }
        return result;
    }

    /** The named character styles of the document. A style inherits the formatting of its parent style. */
    private static List<CharacterStyle> readCharacterStyles(XElement styles, Map<String, XElement> formats) {
        if (styles == null) {
            return List.of();
        }

        List<CharacterStyle> result = new ArrayList<>();
        for (XElement style : styles.descendants(w("style"))) {
            if (!"character".equals(wattr(style, "type"))) {
                continue;
            }

            String id = wattr(style, "styleId");
            if (id == null || BUILT_IN_STYLE_IDS.contains(id)) {
                continue;
            }

            XElement rPr = formats.get(id);
            if (rPr == null) {
                continue;
            }

            TextRun run = readTextRun("", rPr);
            String link = wval(style, "link");
            result.add(new CharacterStyle(id)
                    .withLinkedStyleName(link == null || link.isEmpty() ? null : link)
                    .withBold(run.bold())
                    .withItalic(run.italic())
                    .withAllCaps(run.allCaps())
                    .withSmallCaps(run.smallCaps())
                    .withEffects(run.effects())
                    .withHidden(run.hidden())
                    .withUnderline(run.underline())
                    .withUnderlineStyle(run.underlineStyle())
                    .withUnderlineColor(run.underlineColor())
                    .withStrikethrough(run.strikethrough())
                    .withBaseline(run.baseline())
                    .withColor(run.color())
                    .withBackground(run.background())
                    .withHighlight(run.highlight())
                    .withFontSize(run.fontSize())
                    .withFontFamily(run.fontFamily())
                    .withKerning(run.kerning())
                    .withCharacterSpacing(run.characterSpacing())
                    .withHorizontalScaling(run.horizontalScaling())
                    .withPosition(run.position())
                    .withBorder(run.border()));
        }
        return result;
    }

    /** The effective formatting of every style, resolved once per read over its {@code w:basedOn} chain. */
    private static Map<String, XElement> resolveStyleFormats(Map<String, StyleLink> links, Function<StyleLink, XElement> format) {
        // Its own elements win over the inherited ones. DOCX inheritance works per element, so the parent's elements
        // are replaced by name.
        return StyleChain.<XElement>resolveAll(
                links.keySet(),
                id -> links.containsKey(id) ? links.get(id).basedOn() : null,
                links::containsKey,
                null,
                (parent, id) -> {
                    XElement own = format.apply(links.get(id));
                    if (own == null) {
                        return parent;
                    }

                    // A copy, because a style is the base of several others.
                    if (parent == null) {
                        return new XElement(own);
                    }

                    XElement merged = new XElement(parent);
                    override(merged, own);
                    return merged;
                });
    }

    /** Linkage of a style: the parent style and its direct formatting. */
    private record StyleLink(String basedOn, XElement paragraph, XElement run) {}

    /** The styles of one kind ({@code type}), built-in ones included. */
    private static Map<String, StyleLink> readStyleLinks(XElement styles, String type) {
        Map<String, StyleLink> result = new LinkedHashMap<>();
        if (styles == null) {
            return result;
        }

        for (XElement style : styles.descendants(w("style"))) {
            String id = wattr(style, "styleId");
            if (!type.equals(wattr(style, "type")) || id == null || id.isEmpty()) {
                continue;
            }
            result.put(id, new StyleLink(wval(style, "basedOn"), style.element(w("pPr")), style.element(w("rPr"))));
        }
        return result;
    }

    /**
     * Applies the formatting of a style over the inherited one: attributes win per attribute, container elements
     * (borders with several sides) merge their children. A container with repeated child names is a list (tab stops)
     * and replaces the inherited one.
     */
    // shortcut: tab stops inherited from a parent style are not merged (as in .NET).
    private static void override(XElement target, XElement own) {
        for (XAttribute attribute : own.attributes()) {
            target.setAttributeValue(attribute.name(), attribute.value());
            dropOppositeIndent(target, attribute.name());
        }

        for (XElement element : own.elements()) {
            // Tab stops are a set with clear entries, not a property tree; merge them (ADR-0018).
            if (element.name().equals(w("tabs"))) {
                mergeTabStops(target, element);
                continue;
            }

            XElement existing = target.element(element.name());
            if (existing != null && !hasRepeatedNames(existing) && !hasRepeatedNames(element)) {
                override(existing, element);
            } else {
                if (existing != null) {
                    existing.remove();
                }
                target.add(new XElement(element));
            }
        }
    }

    /**
     * Merges direct tab stops over the inherited ones: clear entries remove a position, other entries replace or add
     * it, and an empty element removes the whole inherited set.
     */
    private static void mergeTabStops(XElement target, XElement own) {
        XElement current = target.element(w("tabs"));
        if (!own.hasElements()) {
            if (current != null) {
                current.remove();
            }
            target.add(new XElement(own));
            return;
        }

        if (current == null) {
            target.add(new XElement(own));
            return;
        }

        for (XElement tab : own.elements(w("tab"))) {
            String position = tab.attributeValue(w("pos"));
            for (XElement match : new ArrayList<>(current.elements(w("tab")))) {
                if (Objects.equals(match.attributeValue(w("pos")), position)) {
                    match.remove();
                }
            }

            if (!"clear".equals(tab.attributeValue(w("val")))) {
                current.add(new XElement(tab));
            }
        }
    }

    /** Removes the twin of an indent attribute ({@code firstLine}/{@code hanging}, {@code left}/{@code start}, {@code right}/{@code end}). */
    private static void dropOppositeIndent(XElement target, XName attribute) {
        String twin = switch (attribute.equals(w(attribute.localName())) ? attribute.localName() : "") {
            case "firstLine" -> "hanging";
            case "hanging" -> "firstLine";
            case "left" -> "start";
            case "start" -> "left";
            case "right" -> "end";
            case "end" -> "right";
            default -> null;
        };
        if (twin != null) {
            target.setAttributeValue(w(twin), null);
        }
    }

    /** Whether an element holds several children of the same name (a list). */
    private static boolean hasRepeatedNames(XElement element) {
        Set<XName> names = new HashSet<>();
        for (XElement child : element.elements()) {
            if (!names.add(child.name())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Heading levels of the paragraph styles. Localized Word documents use style ids like "berschrift1" or "Titre1";
     * the level therefore comes from the style's {@code w:outlineLvl} or its built-in name ("heading 1"), following
     * {@code w:basedOn}.
     */
    private static Map<String, Integer> readHeadingStyles(XElement styles) {
        Map<String, Integer> result = new HashMap<>();
        if (styles == null) {
            return result;
        }

        Map<String, XElement> byId = new LinkedHashMap<>();
        for (XElement style : styles.elements(w("style"))) {
            String id = wattr(style, "styleId");
            if ("paragraph".equals(wattr(style, "type")) && id != null) {
                byId.putIfAbsent(id, style);
            }
        }

        // The level comes from the first style along the w:basedOn chain that has one.
        Map<String, Integer> levels = StyleChain.<Integer>resolveAll(
                byId.keySet(),
                id -> byId.containsKey(id) ? wval(byId.get(id), "basedOn") : null,
                byId::containsKey,
                null,
                (inherited, id) -> {
                    Integer own = headingLevelOf(byId.get(id));
                    return own != null ? own : inherited;
                });
        for (Map.Entry<String, Integer> entry : levels.entrySet()) {
            if (entry.getValue() != null) {
                result.put(entry.getKey(), entry.getValue());
            }
        }
        return result;
    }

    private static Integer headingLevelOf(XElement style) {
        String name = wval(style, "name");
        if (name != null && DocxPackageBuilder.startsWithIgnoreCase(name, "heading ")) {
            Integer named = digitsInt(name.substring(8));
            if (named != null) {
                return named >= 1 && named <= 6 ? named : null;
            }
        }

        Integer outline = digitsInt(wval(child(style, "pPr"), "outlineLvl"));
        return outline != null && outline >= 0 && outline <= 5 ? outline + 1 : null;
    }

    /** Reads the internal relationships of a document part. */
    private static Map<String, String> readRelationships(ZipReader zip, String partName) throws IOException {
        Map<String, String> result = new HashMap<>();
        XElement relationships = readXml(zip, OpcPackageWriter.relsPartName(partName));
        if (relationships == null) {
            return result;
        }

        for (XElement relationship : relationships.elements()) {
            String id = relationship.attributeValue(XName.of("Id"));
            String target = relationship.attributeValue(XName.of("Target"));
            if (id == null || target == null || "External".equals(relationship.attributeValue(XName.of("TargetMode")))) {
                continue;
            }

            String resolved = DocxPackageBuilder.resolveSourceTarget(partName, target);
            if (resolved != null) {
                result.put(id, resolved);
            }
        }
        return result;
    }

    private static DocumentMetadata readMetadata(ZipReader zip) throws IOException {
        XElement core = readXml(zip, DocxConstants.CORE_PROPERTIES_PART);
        String language = null;

        if (core != null) {
            // Our writer stores the language as dc:language in core.xml; that is the preferred source.
            List<XElement> found = core.descendants(DC.name("language"));
            language = found.isEmpty() ? null : found.get(0).value();
        }

        // Word itself usually stores the language in settings.xml as w:lang; as a fallback.
        XElement settings = readXml(zip, DocxConstants.SETTINGS_PART);
        if ((language == null || language.isEmpty()) && settings != null) {
            List<XElement> found = settings.descendants(w("lang"));
            language = found.isEmpty() ? null : found.get(0).attributeValue(w("val"));
        }

        // Document variables (w:docVars) are the values of DOCVARIABLE fields.
        Map<String, String> variables = null;
        if (settings != null) {
            for (XElement docVars : settings.elements(w("docVars"))) {
                for (XElement docVar : docVars.elements(w("docVar"))) {
                    String name = docVar.attributeValue(w("name"));
                    if (name != null && !name.isEmpty()) {
                        if (variables == null) {
                            variables = new LinkedHashMap<>();
                        }
                        String value = docVar.attributeValue(w("val"));
                        variables.putIfAbsent(name, value != null ? value : "");
                    }
                }
            }
        }

        List<CustomXmlPart> customXmlParts = readCustomXmlParts(zip);
        if (core == null) {
            return new DocumentMetadata().withLanguage(language).withVariables(variables).withCustomXmlParts(customXmlParts);
        }

        OffsetDateTime created = DocxDates.tryParse(readFirst(core, DCTERMS.name("created")));

        List<String> keywords = null;
        String keywordText = readFirst(core, CP.name("keywords"));
        if (!NetChar.isNullOrWhiteSpace(keywordText)) {
            keywords = new ArrayList<>();
            for (String part : keywordText.split("[,;]")) {
                String trimmed = NetText.trim(part);
                if (!trimmed.isEmpty()) {
                    keywords.add(trimmed);
                }
            }
        }

        return new DocumentMetadata()
                .withTitle(readFirst(core, DC.name("title")))
                .withAuthor(readFirst(core, DC.name("creator")))
                .withSubject(readFirst(core, DC.name("subject")))
                .withKeywords(keywords)
                .withLanguage(language)
                .withCreated(created)
                .withVariables(variables)
                .withCustomXmlParts(customXmlParts);
    }

    private static String readFirst(XElement core, XName name) {
        List<XElement> found = core.descendants(name);
        return found.isEmpty() ? null : found.get(0).value();
    }

    /** The VBA project the document part points to (ADR-0028): kept only on request, otherwise reported and dropped. */
    private static MacroProject readMacroProject(ZipReader zip, boolean keep, List<ReadWarning> warnings) throws IOException {
        XElement relationships = readXml(zip, OpcPackageWriter.relsPartName(DocxConstants.DOCUMENT_PART));
        if (relationships == null) {
            return null;
        }
        XElement relationship = null;
        for (XElement r : relationships.elements()) {
            if (DocxConstants.VBA_PROJECT_RELATIONSHIP.equals(r.attributeValue(XName.of("Type"))) && !"External".equals(r.attributeValue(XName.of("TargetMode")))) {
                relationship = r;
                break;
            }
        }
        String target = relationship != null ? relationship.attributeValue(XName.of("Target")) : null;
        String resolved = target != null ? DocxPackageBuilder.resolveSourceTarget(DocxConstants.DOCUMENT_PART, target) : null;
        ZipReader.Entry entry = resolved != null ? zip.entry(resolved) : null;
        if (entry == null || entry.length() <= 0) {
            return null;
        }

        if (!keep) {
            warn(warnings, "DOCX: the macro project is not read; set KeepMacros to keep it.");
            return null;
        }

        try (InputStream content = ReaderGuard.openBounded(entry)) {
            return new MacroProject(content.readAllBytes());
        }
    }

    /** The custom XML parts the document part points to ({@code customXml} relationships). */
    private static List<CustomXmlPart> readCustomXmlParts(ZipReader zip) throws IOException {
        XElement relationships = readXml(zip, OpcPackageWriter.relsPartName(DocxConstants.DOCUMENT_PART));
        if (relationships == null) {
            return null;
        }

        List<CustomXmlPart> result = null;
        for (XElement relationship : relationships.elements()) {
            if (!DocxConstants.CUSTOM_XML_RELATIONSHIP.equals(relationship.attributeValue(XName.of("Type")))
                    || "External".equals(relationship.attributeValue(XName.of("TargetMode")))) {
                continue;
            }
            String target = relationship.attributeValue(XName.of("Target"));
            String part = target != null ? DocxPackageBuilder.resolveSourceTarget(DocxConstants.DOCUMENT_PART, target) : null;
            if (part == null) {
                continue;
            }

            ZipReader.Entry entry = zip.entry(part);
            if (entry == null || entry.length() > 16 * 1024 * 1024) {
                continue;
            }

            String xml;
            try (InputStream stream = entry.open()) {
                xml = stripBom(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            }

            String itemId = null;
            XElement propsRelationships = readXml(zip, OpcPackageWriter.relsPartName(part));
            XElement propsRelationship = null;
            if (propsRelationships != null) {
                for (XElement r : propsRelationships.elements()) {
                    if (DocxConstants.CUSTOM_XML_PROPERTIES_RELATIONSHIP.equals(r.attributeValue(XName.of("Type")))) {
                        propsRelationship = r;
                        break;
                    }
                }
            }
            String propsTarget = propsRelationship != null ? propsRelationship.attributeValue(XName.of("Target")) : null;
            String propsPart = propsTarget != null ? DocxPackageBuilder.resolveSourceTarget(part, propsTarget) : null;
            XElement props = propsPart != null ? readXml(zip, propsPart) : null;
            if (props != null) {
                String id = null;
                for (XAttribute attribute : props.attributes()) {
                    if (attribute.name().localName().equals("itemID")) {
                        id = attribute.value();
                        break;
                    }
                }
                try {
                    itemId = id != null ? NetGuid.parseBraced(id).toUpperCase(Locale.ROOT) : null;
                } catch (IllegalArgumentException e) {
                    itemId = null;
                }
            }

            try {
                CustomXmlPart customXml = new CustomXmlPart(xml).withItemId(itemId);
                if (result == null) {
                    result = new ArrayList<>();
                }
                result.add(customXml);
            } catch (IllegalArgumentException e) {
                // Not well-formed or an empty part: skipped, the rest of the document stays readable.
            }
        }
        return result;
    }

    /** {@code StreamReader} drops a UTF-8 byte order mark. */
    private static String stripBom(String text) {
        return text.startsWith("﻿") ? text.substring(1) : text;
    }

    /** Reads a part's external relationships (hyperlink targets). */
    private static Map<String, String> readExternalRelationships(ZipReader zip, String partName) throws IOException {
        Map<String, String> result = new HashMap<>();
        XElement relationships = readXml(zip, OpcPackageWriter.relsPartName(partName));
        if (relationships == null) {
            return result;
        }

        for (XElement relationship : relationships.elements()) {
            if (!"External".equals(relationship.attributeValue(XName.of("TargetMode")))) {
                continue;
            }
            String id = relationship.attributeValue(XName.of("Id"));
            String target = relationship.attributeValue(XName.of("Target"));
            if (id != null && target != null) {
                result.put(id, target);
            }
        }
        return result;
    }

    /** Reads footnotes and endnotes into the model (AF18). */
    private static Map<NoteKey, Footnote> readNotes(ZipReader zip, Map<String, NumberingDefinition> numbering, DocxResources resources,
            List<ReadWarning> warnings) throws IOException {
        Map<NoteKey, Footnote> notes = new HashMap<>();
        // As in .NET, the notes are read with resources that do not know the notes yet.
        readNoteFile(zip, "word/footnotes.xml", w("footnote"), false, numbering, resources, warnings, notes);
        readNoteFile(zip, "word/endnotes.xml", w("endnote"), true, numbering, resources, warnings, notes);
        return notes;
    }

    private static void readNoteFile(ZipReader zip, String path, XName elementName, boolean endnote, Map<String, NumberingDefinition> numbering,
            DocxResources resources, List<ReadWarning> warnings, Map<NoteKey, Footnote> notes) throws IOException {
        XElement root = readXml(zip, path);
        if (root == null) {
            return;
        }

        for (XElement note : root.elements(elementName)) {
            String type = note.attributeValue(w("type"));
            if ("separator".equals(type) || "continuationSeparator".equals(type) || "continuationNotice".equals(type)) {
                continue;
            }

            String id = note.attributeValue(w("id"));
            if (id == null) {
                continue;
            }

            BlockCollector blocks = new BlockCollector();
            for (XElement child : note.elements()) {
                parseBodyElement(child, blocks, numbering, resources, warnings);
            }

            notes.put(new NoteKey(endnote, id), new Footnote(blocks.toList())
                    .withKind(endnote ? NoteKind.ENDNOTE : NoteKind.FOOTNOTE)
                    .withSourceId(NetFormat.tryParseInt(id)));
        }
    }

    private static List<Section> readSections(XElement documentXml, Map<String, NumberingDefinition> numbering, DocxResources resources,
            List<ReadWarning> warnings) throws IOException {
        XElement body = documentXml.element(w("body"));
        if (body == null) {
            throw new DocumentValidationException("word/document.xml contains no w:body.");
        }

        List<Section> sections = new ArrayList<>();
        BlockCollector currentBlocks = new BlockCollector();
        SectionProps pendingSectionProps = null;

        // Only the last element before the body's sectPr can be the closing paragraph; checking every child was quadratic.
        List<XElement> elements = body.elements();
        XElement last = null;
        for (XElement element : elements) {
            if (!element.name().equals(w("sectPr"))) {
                last = element;
            }
        }
        XElement closing = last != null && isBodyClosingParagraph(last) ? last : null;

        for (XElement child : elements) {
            Cancellation.check();

            if (child.name().equals(w("sectPr"))) {
                pendingSectionProps = parseSectionProperties(child);
                break; // The body-level sectPr comes last.
            }

            XElement boundarySectPr = child.name().equals(w("p")) ? child(child(child, "pPr"), "sectPr") : null;
            if (boundarySectPr != null) {
                // The paragraph with the section end may itself carry text.
                parseParagraph(child, currentBlocks, numbering, resources, warnings);
                sections.add(buildSection(currentBlocks.toList(), parseSectionProperties(boundarySectPr), numbering, resources, warnings));
                currentBlocks = new BlockCollector();
                continue;
            }

            if (child != closing) {
                parseBodyElement(child, currentBlocks, numbering, resources, warnings);
            }
        }

        sections.add(buildSection(currentBlocks.toList(), pendingSectionProps, numbering, resources, warnings));
        return sections;
    }

    private static Section buildSection(List<Block> blocks, SectionProps props, Map<String, NumberingDefinition> numbering, DocxResources resources,
            List<ReadWarning> warnings) throws IOException {
        Section section = new Section(blocks);
        if (props != null) {
            section = section
                    .withPageSize(props.pageSize())
                    .withMargins(props.margins())
                    .withOrientation(props.orientation())
                    .withHeader(readBand(props.headerReference(), numbering, resources, warnings, false))
                    .withFooter(readBand(props.footerReference(), numbering, resources, warnings, false))
                    .withFirstHeader(readBand(props.firstHeaderReference(), numbering, resources, warnings, true))
                    .withFirstFooter(readBand(props.firstFooterReference(), numbering, resources, warnings, true))
                    .withEvenHeader(readBand(props.evenHeaderReference(), numbering, resources, warnings, false))
                    .withEvenFooter(readBand(props.evenFooterReference(), numbering, resources, warnings, false))
                    .withTextColumns(props.textColumns())
                    .withStartType(props.startType())
                    .withPageBorders(props.pageBorders())
                    .withHeaderDistance(props.headerDistance())
                    .withFooterDistance(props.footerDistance());
        }
        return section;
    }

    /** Reads a header/footer part referenced by a sectPr relationship (phase AC). */
    private static HeaderFooter readBand(String relationshipId, Map<String, NumberingDefinition> numbering, DocxResources resources,
            List<ReadWarning> warnings, boolean keepEmpty) throws IOException {
        String path = relationshipId != null ? resources.relationships.get(relationshipId) : null;
        if (path == null) {
            return null;
        }

        XElement xml = readXml(resources.zip, path);
        if (xml == null) {
            warn(warnings, "DOCX: the header/footer part '" + path + "' is missing.");
            return null;
        }

        BlockCollector blocks = new BlockCollector();
        DocxResources bandResources = resources.withRelationships(readRelationships(resources.zip, path), readExternalRelationships(resources.zip, path));
        for (XElement child : xml.elements()) {
            if (!isClosingParagraph(child)) {
                parseBodyElement(child, blocks, numbering, bandResources, warnings);
            }
        }

        List<Block> result = blocks.toList();
        // An empty first-page band is kept: with w:titlePg it means "no band on page 1".
        return !result.isEmpty() || keepEmpty ? new HeaderFooter(result) : null;
    }

    /** Whether a paragraph holds nothing but its properties, empty runs and marks without content. */
    private static boolean isEmptyParagraph(XElement p) {
        for (XElement child : p.elements()) {
            boolean empty = switch (child.name().localName()) {
                case "pPr", "bookmarkStart", "bookmarkEnd", "proofErr", "permStart", "permEnd" -> true;
                case "r" -> child.elements().stream().allMatch(part -> part.name().equals(w("rPr")) || part.name().equals(w("lastRenderedPageBreak"))
                        || (part.name().equals(w("t")) && part.value().isEmpty()));
                default -> false;
            };
            if (!empty) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether a paragraph only closes a cell or a header/footer as the schema demands: the last element, empty, and
     * either right after a table or the bare {@code w:p} of an empty cell or band.
     */
    private static boolean isClosingParagraph(XElement element) {
        if (!element.name().equals(w("p")) || !element.elementsAfterSelf().isEmpty()
                || element.elements().stream().anyMatch(child -> !child.name().equals(w("pPr")))) {
            return false;
        }

        XElement previous = null;
        for (XElement sibling : element.elementsBeforeSelf()) {
            if (!sibling.name().equals(w("tcPr"))) {
                previous = sibling;
            }
        }
        return (previous != null && previous.name().equals(w("tbl"))) || (previous == null && element.element(w("pPr")) == null);
    }

    /**
     * Whether a paragraph is the one Reglet writes where the body does not end with a paragraph ({@link ClosingParagraph}):
     * empty, not after a paragraph, only the body's sectPr after it, and nothing but that spacing.
     */
    private static boolean isBodyClosingParagraph(XElement element) {
        List<XElement> before = element.elementsBeforeSelf();
        if (!element.name().equals(w("p")) || before.isEmpty() || before.get(before.size() - 1).name().equals(w("p"))
                || element.elementsAfterSelf().stream().anyMatch(sibling -> !sibling.name().equals(w("sectPr")))
                || element.elements().stream().anyMatch(child -> !child.name().equals(w("pPr")))) {
            return false;
        }

        XElement pPr = element.element(w("pPr"));
        List<XElement> properties = pPr != null ? pPr.elements() : List.of();
        XElement spacing = properties.size() == 1 ? properties.get(0) : null;
        return spacing != null && spacing.name().equals(w("spacing"))
                && "0".equals(spacing.attributeValue(w("before"))) && "0".equals(spacing.attributeValue(w("after")))
                && Long.toString(ClosingParagraph.LINE_TWIPS).equals(spacing.attributeValue(w("line")))
                && "exact".equals(spacing.attributeValue(w("lineRule")));
    }

    /** Reads an element of the body (or a cell): paragraph, table or content control. */
    private static void parseBodyElement(XElement element, BlockCollector blocks, Map<String, NumberingDefinition> numbering, DocxResources resources,
            List<ReadWarning> warnings) throws IOException {
        ReaderGuard.ensureStack();
        if (element.name().equals(w("p"))) {
            parseParagraph(element, blocks, numbering, resources, warnings);
        } else if (element.name().equals(w("tbl"))) {
            blocks.add(readTable(element, numbering, resources, warnings));
        } else if (element.name().equals(w("sdt")) && element.element(w("sdtContent")) != null) {
            for (XElement child : element.element(w("sdtContent")).elements()) {
                parseBodyElement(child, blocks, numbering, resources, warnings);
            }
        } else if (element.name().equals(w("customXml"))) {
            for (XElement child : element.elements()) {
                parseBodyElement(child, blocks, numbering, resources, warnings);
            }
        }
    }

    /**
     * Parses a paragraph and appends it to {@code blocks}: list paragraphs become list items of the currently open
     * list (or a new one), all others paragraph/heading/page-break blocks. Hard page breaks split a normal paragraph.
     */
    private static void parseParagraph(XElement p, BlockCollector blocks, Map<String, NumberingDefinition> numbering, DocxResources resources,
            List<ReadWarning> warnings) throws IOException {
        XElement pPr = p.element(w("pPr"));
        String styleName = wval(pPr, "pStyle");
        // The formatting of the referenced style counts for the paragraph; its own properties win.
        XElement effective = effectiveParagraphProperties(pPr, styleName, resources);
        // ADR-0010: the run formatting of the paragraph style stays on the style, the runs carry their own only.
        RunFormat runFormat = runFormatOf(styleName, resources);
        InlineReader reader = new InlineReader(resources, warnings, true);
        List<List<Inline>> segments = reader.read(p);

        // A picture in the line of text stays there (InlineImage); a paragraph of pictures alone becomes image blocks,
        // unless the paragraph centres them or sets them right: an image block has no alignment of its own.
        String jc = wval(effective, "jc");
        boolean aligned = "center".equals(jc) || "right".equals(jc);
        boolean hasText = aligned;
        if (!hasText) {
            for (List<Inline> segment : segments) {
                for (Inline inline : segment) {
                    boolean text = inline instanceof TextRun run ? !NetChar.isNullOrWhiteSpace(run.text())
                            : !(inline instanceof InlineImage || inline instanceof Bookmark || inline instanceof BookmarkEnd || inline instanceof Comment
                                    || inline instanceof CommentEnd || inline instanceof TrackedChange || inline instanceof TrackedChangeEnd);
                    hasText |= text;
                }
            }
        }
        if (!hasText && !reader.inLine.isEmpty()) {
            for (List<Inline> segment : segments) {
                segment.removeIf(inline -> inline instanceof InlineImage);
            }
        }

        for (Block image : reader.images) {
            if (!hasText || !(image instanceof ImageBlock picture) || !reader.inLine.contains(picture)) {
                blocks.add(image);
            }
        }

        XElement numPr = child(effective, "numPr");
        ListKindLevel list = numPr != null ? readListKind(numPr, numbering, warnings) : null;
        if (list != null) {
            List<Inline> inlines = merge(segments, warnings);

            // A list item keeps the run formatting of its paragraph style; the list provides the indent.
            ParagraphStyle itemStyle = runFormat != null ? runFormat.applyTo(ParagraphStyle.DEFAULT) : ParagraphStyle.DEFAULT;
            blocks.addListItem(list.definition(), list.level(),
                    !inlines.isEmpty() ? new ListItem(new Paragraph(inlines).withStyle(itemStyle)) : new ListItem(List.of()));
            return;
        }

        Integer level = headingLevel(styleName, pPr, resources);
        if (level != null) {
            ParagraphStyle style = runFormat != null ? runFormat.applyTo(readParagraphStyle(effective)) : readParagraphStyle(effective);
            blocks.add(new Heading(HeadingLevel.values()[level - 1], merge(segments, warnings)).withStyle(style.withStyleName(styleName)));
            return;
        }

        ParagraphStyle paragraphStyle = readParagraphStyle(effective);
        if (runFormat != null) {
            paragraphStyle = runFormat.applyTo(paragraphStyle);
        }

        // ADR-0011: keep the formatting that came from the named style separately, so an edit of the style definition
        // after reading reaches the paragraph and the writer states only the direct formatting.
        ParagraphStyle sourceBase = null;
        if (styleName != null) {
            XElement inherited = resources.paragraphStyleFormatsWithDefaults.get(styleName);
            if (inherited == null) {
                inherited = resources.paragraphDefaults;
            }
            sourceBase = readParagraphStyle(inherited);
            if (runFormat != null) {
                sourceBase = runFormat.applyTo(sourceBase);
            }

            if (resources.namedStyleIds.contains(styleName)) {
                paragraphStyle = paragraphStyle.withStyleName(styleName);
            }
        }

        paragraphStyle = liftMarkFont(paragraphStyle, segments, p);

        // An empty paragraph is a line of its own (its mark gives it height), unless it only carries a section boundary.
        boolean keepsEmpty = segments.size() == 1 && segments.get(0).isEmpty() && child(pPr, "sectPr") == null && isEmptyParagraph(p);
        for (int index = 0; index < segments.size(); index++) {
            // Empty pieces (e.g. a pure section boundary) are not adopted.
            if (!segments.get(index).isEmpty() || keepsEmpty) {
                blocks.add(new Paragraph(segments.get(index)).withStyle(paragraphStyle).withSourceStyleBase(sourceBase));
            }

            if (index < segments.size() - 1) {
                blocks.add(new PageBreak());
            }
        }
    }

    /**
     * A paragraph font Word stores on the mark and on every run: when all text runs share the mark's font or size, or
     * the paragraph has fields whose runs all carry it, it becomes the paragraph's again. Runs that carry exactly that
     * value leave it to the paragraph, runs with their own keep theirs; a mark equal to the paragraph's font is dropped.
     */
    private static ParagraphStyle liftMarkFont(ParagraphStyle style, List<List<Inline>> segments, XElement paragraph) {
        // shortcut: runs inside hyperlinks keep the mark as it is (as in .NET); lift them too when such paragraphs need it.
        List<Inline> inlines = new ArrayList<>();
        for (List<Inline> segment : segments) {
            inlines.addAll(segment);
        }
        if (inlines.stream().anyMatch(inline -> inline instanceof Hyperlink) || (style.markFontFamily() == null && style.markFontSize() == null)) {
            return style;
        }

        List<TextRun> runs = new ArrayList<>();
        for (Inline inline : inlines) {
            if (inline instanceof TextRun run) {
                runs.add(run);
            }
        }
        // The runs of the fields (fldChar/instrText and simple fields) show the formatting the fields have in the file.
        List<TextRun> fieldRuns = new ArrayList<>();
        for (XElement run : paragraph.descendants(w("r"))) {
            if (run.element(w("fldChar")) != null || run.element(w("instrText")) != null
                    || run.ancestors().stream().anyMatch(ancestor -> ancestor.name().equals(w("fldSimple")))) {
                fieldRuns.add(readTextRun("", run.element(w("rPr"))));
            }
        }
        String family = style.markFontFamily();
        Length size = style.markFontSize();
        boolean liftFamily = family != null && (runs.stream().allMatch(run -> family.equals(run.fontFamily()))
                || (!fieldRuns.isEmpty() && fieldRuns.stream().allMatch(run -> family.equals(run.fontFamily()))));
        boolean liftSize = size != null && (runs.stream().allMatch(run -> size.equals(run.fontSize()))
                || (!fieldRuns.isEmpty() && fieldRuns.stream().allMatch(run -> size.equals(run.fontSize()))));
        if (liftFamily || liftSize) {
            for (List<Inline> segment : segments) {
                for (int index = 0; index < segment.size(); index++) {
                    if (segment.get(index) instanceof TextRun run
                            && ((liftFamily && family.equals(run.fontFamily())) || (liftSize && size.equals(run.fontSize())))) {
                        RunFormat format = RunFormat.of(run);
                        segment.set(index, format
                                .withFontFamily(liftFamily && family.equals(run.fontFamily()) ? null : format.fontFamily())
                                .withFontSize(liftSize && size.equals(run.fontSize()) ? null : format.fontSize())
                                .toRun(run.text(), run.characterStyleName()));
                    }
                }
            }
        }

        return style
                .withFontFamily(liftFamily ? family : style.fontFamily())
                .withFontSize(liftSize ? size : style.fontSize())
                .withMarkFontFamily(liftFamily || Objects.equals(family, style.fontFamily()) ? null : family)
                .withMarkFontSize(liftSize || Objects.equals(size, style.fontSize()) ? null : size);
    }

    /** The paragraph properties in effect: the resolved style over the document defaults, the paragraph's own over both. */
    private static XElement effectiveParagraphProperties(XElement pPr, String styleName, DocxResources resources) {
        XElement inherited = styleName == null ? resources.paragraphDefaults : resources.paragraphStyleFormatsWithDefaults.get(styleName);
        if (inherited == null) {
            inherited = resources.paragraphDefaults;
        }
        if (inherited == null || pPr == null) {
            return inherited != null ? inherited : pPr;
        }

        XElement merged = new XElement(inherited);
        override(merged, pPr);
        return merged;
    }

    /** The style formatting with the paragraph defaults merged under it, resolved once per style. */
    private static Map<String, XElement> withParagraphDefaults(XElement defaults, Map<String, XElement> formats) {
        if (defaults == null) {
            return formats;
        }

        Map<String, XElement> result = new HashMap<>();
        for (Map.Entry<String, XElement> entry : formats.entrySet()) {
            if (entry.getValue() == null) {
                result.put(entry.getKey(), defaults);
                continue;
            }

            XElement merged = new XElement(defaults);
            override(merged, entry.getValue());
            result.put(entry.getKey(), merged);
        }
        return result;
    }

    /** Heading level from the paragraph style (styles.xml, or the "HeadingN" id) or a direct outline level. */
    private static Integer headingLevel(String styleName, XElement pPr, DocxResources resources) {
        if (styleName != null) {
            Integer fromStyles = resources.headingStyles.get(styleName);
            if (fromStyles != null) {
                return fromStyles;
            }

            if (styleName.startsWith("Heading")) {
                Integer level = digitsInt(styleName.substring("Heading".length()));
                if (level != null && level >= 1 && level <= 6) {
                    return level;
                }
            }
        }

        Integer outline = digitsInt(wval(pPr, "outlineLvl"));
        return outline != null && outline >= 0 && outline <= 5 ? outline + 1 : null;
    }

    /** Joins the pieces of a paragraph that cannot carry a page break. */
    private static List<Inline> merge(List<List<Inline>> segments, List<ReadWarning> warnings) {
        if (segments.size() > 1) {
            warn(warnings, "DOCX: page breaks in headings and list items are not mapped when reading.");
        }
        List<Inline> result = new ArrayList<>();
        for (List<Inline> segment : segments) {
            result.addAll(segment);
        }
        return result;
    }

    /** Adds a warning if the same message is not already present. */
    private static void warn(List<ReadWarning> warnings, String message) {
        for (ReadWarning warning : warnings) {
            if (warning.message().equals(message)) {
                return;
            }
        }
        warnings.add(new ReadWarning(message));
    }

    /**
     * Reads the inline content of a paragraph (text, formatting, fields, tab, line break). Runs in hyperlinks,
     * insertions, content controls and simple fields are read along; deleted text is not. The result is the pieces
     * between hard page breaks.
     */
    private static final class InlineReader {
        private static final XNamespace WPS = XNamespace.get(DocxConstants.WORDPROCESSING_SHAPE_NAMESPACE);
        private static final XNamespace MC = XNamespace.get("http://schemas.openxmlformats.org/markup-compatibility/2006");
        private static final XNamespace MATH = XNamespace.get(DocxMath.MATH_NAMESPACE);

        private final DocxResources resources;
        private final List<ReadWarning> warnings;
        private final boolean inlineImages;
        private final List<List<Inline>> segments = new ArrayList<>(List.of(new ArrayList<>()));

        /** Images found while reading (block level; hoisted by the caller). */
        final List<Block> images = new ArrayList<>();

        /** The {@code wp:inline} pictures, also kept at their place in the text as {@link InlineImage}. */
        final Set<ImageBlock> inLine = Collections.newSetFromMap(new IdentityHashMap<>());

        // Open complex fields (fldChar begin … separate … end).
        private final Deque<FieldState> fields = new ArrayDeque<>();

        InlineReader(DocxResources resources, List<ReadWarning> warnings, boolean inlineImages) {
            this.resources = resources;
            this.warnings = warnings;
            this.inlineImages = inlineImages;
        }

        private List<Inline> last() {
            return segments.get(segments.size() - 1);
        }

        List<List<Inline>> read(XElement paragraph) throws IOException {
            readContainer(paragraph);
            return segments;
        }

        private boolean inMappedFieldResult() {
            for (FieldState open : fields) {
                if (open.mapped && open.inResult) {
                    return true;
                }
            }
            return false;
        }

        private void readHyperlink(XElement hyperlink) throws IOException {
            String id = hyperlink.attributeValue(R.name("id"));
            String target = null;
            String anchor = hyperlink.attributeValue(w("anchor"));
            if (id != null && resources.externalRelationships != null && resources.externalRelationships.containsKey(id)) {
                target = resources.externalRelationships.get(id);
            } else if (anchor != null && !anchor.isEmpty()) {
                // A jump to a bookmark in this document.
                target = "#" + anchor;
            }

            if (target != null && !ReaderGuard.isAllowedLinkTarget(target)) {
                warn(warnings, "DOCX: a hyperlink with a disallowed target is read as text.");
                target = null;
            }

            if (target == null) {
                // A missing relationship: read the text only.
                readContainer(hyperlink);
                return;
            }

            InlineReader inner = new InlineReader(resources, warnings, false);
            inner.readContainer(hyperlink);
            images.addAll(inner.images);
            List<Inline> inlines = new ArrayList<>();
            for (List<Inline> segment : inner.segments) {
                inlines.addAll(segment);
            }
            if (!inlines.isEmpty()) {
                last().add(new Hyperlink(target, inlines));
            }
        }

        /**
         * Reads the start or end of a commented range (ADR-0026). The comment is added at its start, a reply shares the
         * anchor of its parent, and an end that follows its start directly leaves a point comment.
         */
        private void readCommentAnchor(XElement anchor) {
            if (inMappedFieldResult()) {
                return;
            }

            String id = anchor.attributeValue(w("id"));
            DocxComments.Entry entry = id != null ? resources.comments.get(id) : null;
            if (entry == null) {
                warn(warnings, "DOCX: a comment is not mapped when reading; its anchor is lost when the body changes.");
                return;
            }

            if (entry.isReply()) {
                return;
            }

            if (anchor.name().equals(w("commentRangeStart"))) {
                resources.commentsPlaced.add(id);
                last().add(entry.comment());
            } else {
                List<Inline> segment = last();
                if (segment.isEmpty() || !(segment.get(segment.size() - 1) instanceof Comment lastComment) || lastComment.id() != entry.comment().id()) {
                    segment.add(new CommentEnd(entry.comment().id()));
                }
            }
        }

        /**
         * Reads a tracked insertion or deletion (ADR-0027) as a marker pair around its content. A move is read as a
         * deletion at the old place and an insertion at the new one, and reported.
         */
        private void readTrackedChange(XElement change) throws IOException {
            if (inMappedFieldResult()) {
                readContainer(change);
                return;
            }

            boolean isMove = change.name().equals(w("moveFrom")) || change.name().equals(w("moveTo"));
            if (isMove) {
                warn(warnings, "DOCX: a moved text is read as a deletion and an insertion.");
            }

            TrackedChangeKind kind = change.name().equals(w("ins")) || change.name().equals(w("moveTo")) ? TrackedChangeKind.INSERTION : TrackedChangeKind.DELETION;
            String author = change.attributeValue(w("author"));
            int id = resources.nextRevisionId[0]++;
            last().add(new TrackedChange(id, kind, NetChar.isNullOrWhiteSpace(author) ? "Unknown" : author)
                    .withDate(DocxDates.tryParse(change.attributeValue(w("date")))));
            readContainer(change);
            last().add(new TrackedChangeEnd(id));
        }

        private void readContainer(XElement container) throws IOException {
            ReaderGuard.ensureStack();
            for (XElement child : container.elements()) {
                XName name = child.name();
                String bookmarkName = name.equals(w("bookmarkStart")) ? child.attributeValue(w("name")) : null;
                String endId = name.equals(w("bookmarkEnd")) ? child.attributeValue(w("id")) : null;
                if (name.equals(w("r"))) {
                    readRun(child);
                } else if (name.equals(w("hyperlink"))) {
                    if (inMappedFieldResult()) {
                        readContainer(child);
                    } else {
                        readHyperlink(child);
                    }
                } else if (bookmarkName != null && !NetChar.isNullOrWhiteSpace(bookmarkName) && !inMappedFieldResult()) {
                    String bookmarkId = child.attributeValue(w("id"));
                    if (bookmarkId != null) {
                        resources.bookmarkNames.put(bookmarkId, bookmarkName);
                    }
                    last().add(new Bookmark(bookmarkName));
                } else if (endId != null && !inMappedFieldResult() && resources.bookmarkNames.containsKey(endId)) {
                    String endedName = resources.bookmarkNames.get(endId);
                    // An end that follows its start directly is a zero-width target, not a range (OF-C03).
                    List<Inline> segment = last();
                    if (segment.isEmpty() || !(segment.get(segment.size() - 1) instanceof Bookmark lastBookmark) || !lastBookmark.name().equals(endedName)) {
                        segment.add(new BookmarkEnd(endedName));
                    }
                } else if (name.equals(w("commentRangeStart")) || name.equals(w("commentRangeEnd"))) {
                    readCommentAnchor(child);
                } else if (name.equals(w("ins")) || name.equals(w("del")) || name.equals(w("moveFrom")) || name.equals(w("moveTo"))) {
                    readTrackedChange(child);
                } else if (name.equals(w("moveFromRangeStart")) || name.equals(w("moveFromRangeEnd"))
                        || name.equals(w("moveToRangeStart")) || name.equals(w("moveToRangeEnd"))) {
                    // The range markers of a move are not needed: the text sits in moveFrom/moveTo.
                    continue;
                } else if (RUN_CONTAINERS.contains(name)) {
                    readContainer(child);
                } else if (name.equals(w("sdt")) && child.element(w("sdtContent")) != null) {
                    // ADR-0024: a text, drop-down or check box control becomes a form field (a block, hoisted before the
                    // paragraph like an image); another control is read as its text.
                    FormField formField = DocxFormControls.tryRead(child);
                    if (formField != null) {
                        images.add(formField);
                    } else {
                        readContainer(child.element(w("sdtContent")));
                    }
                } else if (name.equals(MATH.name("oMathPara")) || name.equals(MATH.name("oMath"))) {
                    // ADR-0031: a display equation is a block, hoisted after the paragraph like an image.
                    Equation equation = DocxMath.read(child, message -> warn(warnings, message));
                    if (equation != null) {
                        images.add(equation);
                        if (name.localName().equals("oMath") && child.parent() != null && child.parent().name().equals(w("p"))) {
                            warn(warnings, "DOCX: an equation inside a line of text is read as a display equation.");
                        }
                    }
                } else if (name.equals(w("fldSimple"))) {
                    String instruction = child.attributeValue(w("instr"));
                    Inline inline = fieldFor(instruction);
                    if (inline != null) {
                        if (!inMappedFieldResult()) {
                            // A general field keeps its code and its cached result.
                            last().add(inline instanceof Field field ? new Field(field.instruction(), limitedResult(child.value())) : inline);
                        }
                    } else {
                        readContainer(child); // cached field result
                    }
                }
            }
        }

        private void flush(StringBuilder text, XElement rPr) {
            if (!text.isEmpty()) {
                last().add(readTextRun(text.toString(), rPr));
                text.setLength(0);
            }
        }

        private void readRun(XElement run) throws IOException {
            XElement rPr = run.element(w("rPr"));
            StringBuilder text = new StringBuilder();

            for (XElement child : run.elements()) {
                XName name = child.name();
                if (name.equals(w("fldChar"))) {
                    flush(text, rPr);
                    handleFieldChar(child.attributeValue(w("fldCharType")));
                    continue;
                }

                if (name.equals(w("instrText")) || name.equals(w("delInstrText"))) {
                    FieldState field = fields.peek();
                    if (field != null && !field.inResult) {
                        field.instruction.append(child.value());
                    }
                    continue;
                }

                if (inMappedFieldResult()) {
                    // The cached result of a general field becomes its Result; the result of a typed field is already
                    // represented by the field inline.
                    String value = name.equals(w("t")) || name.equals(w("delText")) ? child.value()
                            : name.equals(w("tab")) ? "\t"
                            : name.equals(w("cr")) || name.equals(w("br")) ? "\n"
                            : "";
                    for (FieldState open : fields) {
                        if (open.general && open.inResult) {
                            if (open.result.length() + value.length() > ReaderGuard.maxTextLength()) {
                                throw new DocumentValidationException("DOCX: the cached field result exceeds the text limit.");
                            }
                            open.result.append(value);
                        }
                    }
                    continue;
                }

                if (name.equals(w("t")) || name.equals(w("delText"))) {
                    text.append(child.value());
                } else if (name.equals(w("tab"))) {
                    text.append('\t');
                } else if (name.equals(w("ptab"))) {
                    String alignmentValue = child.attributeValue(w("alignment"));
                    TabStopAlignment alignment = alignmentValue == null ? null : switch (alignmentValue) {
                        case "left" -> TabStopAlignment.LEFT;
                        case "center" -> TabStopAlignment.CENTER;
                        case "right" -> TabStopAlignment.RIGHT;
                        default -> null;
                    };
                    if (alignment == null) {
                        warn(warnings, "DOCX: an alignment tab without a valid alignment is read as a tab.");
                        text.append('\t');
                    } else {
                        flush(text, rPr);
                        String leaderValue = child.attributeValue(w("leader"));
                        TabStopLeader leader = leaderValue == null ? TabStopLeader.NONE : switch (leaderValue) {
                            case "dot", "middleDot" -> TabStopLeader.DOT;
                            case "hyphen" -> TabStopLeader.HYPHEN;
                            case "underscore" -> TabStopLeader.UNDERSCORE;
                            default -> TabStopLeader.NONE;
                        };
                        AlignmentTabRelativeTo relativeTo = "indent".equals(child.attributeValue(w("relativeTo")))
                                ? AlignmentTabRelativeTo.INDENT : AlignmentTabRelativeTo.MARGIN;
                        last().add(new AlignmentTab(alignment, leader, relativeTo));
                    }
                } else if (name.equals(w("cr"))) {
                    text.append('\n');
                } else if (name.equals(w("br"))) {
                    if ("page".equals(child.attributeValue(w("type")))) {
                        flush(text, rPr);
                        segments.add(new ArrayList<>());
                    } else {
                        text.append('\n');
                    }
                } else if (name.equals(w("noBreakHyphen"))) {
                    text.append('‑');
                } else if (name.equals(w("softHyphen"))) {
                    text.append('­');
                } else if (name.equals(w("drawing"))) {
                    readDrawing(child);
                } else if (name.equals(MC.name("AlternateContent"))) {
                    // Word writes shapes as a choice with a fallback; the choice is the real content.
                    XElement choice = child.element(MC.name("Choice"));
                    if (choice != null) {
                        for (XElement drawing : choice.elements(w("drawing"))) {
                            readDrawing(drawing);
                        }
                    }
                } else if (name.equals(w("pict")) || name.equals(w("object"))) {
                    if (!(name.equals(w("object")) && readEmbeddedObject(child))) {
                        warn(warnings, embeddedObjectMessage(child));
                    }
                } else if (name.equals(w("commentReference"))
                        && (inMappedFieldResult() || (child.attributeValue(w("id")) != null && resources.comments.containsKey(child.attributeValue(w("id")))))) {
                    // The marker after a commented range; the comment itself is read at its start. A comment without a
                    // range is a reference alone (LibreOffice): that is a point comment.
                    if (!inMappedFieldResult()) {
                        String referenceId = child.attributeValue(w("id"));
                        DocxComments.Entry point = resources.comments.get(referenceId);
                        if (!point.isReply() && resources.commentsPlaced.add(referenceId)) {
                            flush(text, rPr);
                            last().add(point.comment());
                        }
                    }
                } else if (name.equals(w("commentReference"))) {
                    warn(warnings, "DOCX: a comment is not mapped when reading; its anchor is lost when the body changes.");
                } else if (name.equals(w("footnoteReference")) || name.equals(w("endnoteReference"))) {
                    boolean endnote = name.equals(w("endnoteReference"));
                    String id = child.attributeValue(w("id"));
                    Footnote footnote = id != null && resources.notes != null ? resources.notes.get(new NoteKey(endnote, id)) : null;
                    if (footnote != null) {
                        last().add(footnote);
                    } else {
                        warn(warnings, "DOCX: a footnote/endnote reference without content is not mapped when reading.");
                    }
                }
            }

            flush(text, rPr);

            // A formatted but empty run is preserved (like an empty w:t).
            if (rPr != null && run.elements().stream().allMatch(child -> child.name().equals(w("rPr")) || child.name().equals(w("t")))
                    && run.elements(w("t")).stream().noneMatch(t -> !t.value().isEmpty())
                    && !inMappedFieldResult()) {
                last().add(readTextRun("", rPr));
            }
        }

        private void handleFieldChar(String type) {
            if ("begin".equals(type)) {
                fields.push(new FieldState());
            } else if ("separate".equals(type) && !fields.isEmpty()) {
                FieldState field = fields.peek();
                finishInstruction(field);
                field.inResult = true;
            } else if ("end".equals(type) && !fields.isEmpty()) {
                FieldState field = fields.pop();
                if (!field.inResult) {
                    finishInstruction(field); // a field without a cached result
                }

                // A general field gets its collected cached result at the end.
                if (field.general && field.locationSegment >= 0
                        && field.locationSegment < segments.size() && field.locationIndex < segments.get(field.locationSegment).size()) {
                    segments.get(field.locationSegment).set(field.locationIndex,
                            new Field(NetText.trim(field.instruction.toString()), field.inResult ? field.result.toString() : null));
                }
            }
        }

        private void finishInstruction(FieldState field) {
            if (field.instructionDone) {
                return;
            }

            field.instructionDone = true;
            Inline inline = fieldFor(field.instruction.toString());
            if (inline != null) {
                field.mapped = true;
                field.general = inline instanceof Field;
                // When called, the field itself is not yet in the result part; inMappedFieldResult only affects enclosing fields.
                if (!inMappedFieldResult()) {
                    field.locationSegment = segments.size() - 1;
                    field.locationIndex = last().size();
                    last().add(inline);
                }
            }
        }

        /** A cached field result within the text limit of a run. */
        private static String limitedResult(String result) {
            if (result.length() <= ReaderGuard.maxTextLength()) {
                return result;
            }
            throw new DocumentValidationException("DOCX: the cached field result exceeds the text limit.");
        }

        private static XElement firstDescendant(XElement element, String localName) {
            for (XElement node : element.descendants()) {
                if (node.name().localName().equals(localName)) {
                    return node;
                }
            }
            return null;
        }

        private static String localAttribute(XElement element, String localName) {
            for (XAttribute attribute : element.attributes()) {
                if (attribute.name().localName().equals(localName)) {
                    return attribute.value();
                }
            }
            return null;
        }

        /**
         * Reads a {@code w:object} with an {@code o:OLEObject} into an {@link EmbeddedObject} block (ADR-0029). Returns
         * false when the element holds no OLE object (the caller reports it).
         */
        private boolean readEmbeddedObject(XElement element) throws IOException {
            XElement ole = firstDescendant(element, "OLEObject");
            if (ole == null) {
                return false;
            }

            String progIdValue = localAttribute(ole, "ProgID");
            String progId = progIdValue != null ? progIdValue : "";
            String label = !progId.isEmpty() ? progId : "w:object";
            String relationship = ole.attributeValue(R.name("id"));
            String dataPath = resources.relationships.get(relationship != null ? relationship : "");
            ZipReader.Entry dataEntry = dataPath != null ? resources.zip.entry(dataPath) : null;
            if (dataEntry == null || dataEntry.length() <= 0) {
                warn(warnings, "DOCX: the embedded object '" + label + "' has no data part (a linked object?) and is not mapped when reading.");
                return true;
            }

            XElement shape = firstDescendant(element, "shape");
            String style = shape != null ? shape.attributeValue(XName.of("style")) : null;
            Length width = DocxEmbeddedObjects.parseStyleLength(style, "width");
            if (width == null) {
                width = twipsLength(element.attributeValue(w("dxaOrig")));
            }
            Length height = DocxEmbeddedObjects.parseStyleLength(style, "height");
            if (height == null) {
                height = twipsLength(element.attributeValue(w("dyaOrig")));
            }
            if (width == null || height == null) {
                warn(warnings, "DOCX: the embedded object '" + label + "' has no size and is not mapped when reading.");
                return true;
            }

            // Charged to the media budget: every reference becomes its own copy of the data.
            byte[] data;
            try {
                data = resources.media.read(dataEntry, ReaderGuard.MAX_DECODED_BYTES);
            } catch (DocumentValidationException exception) {
                warn(warnings, "DOCX: the embedded object '" + label + "' exceeds the size limit and is not mapped.");
                return true;
            }

            ImageBlock preview = null;
            XElement imageData = firstDescendant(element, "imagedata");
            String previewId = imageData != null ? imageData.attributeValue(R.name("id")) : null;
            if (previewId != null) {
                String previewPath = resources.relationships.get(previewId);
                ImageMediaType previewType = previewPath != null ? mediaTypeOf(previewPath) : null;
                ZipReader.Entry previewEntry = previewPath != null ? resources.zip.entry(previewPath) : null;
                if ((previewType == ImageMediaType.PNG || previewType == ImageMediaType.JPEG) && previewEntry != null) {
                    try {
                        byte[] bytes = resources.media.read(previewEntry, ResourceLimits.DEFAULT.maxImageBytes());
                        preview = bytes.length > 0 ? new ImageBlock(bytes, previewType) : null;
                    } catch (DocumentValidationException exception) {
                        warn(warnings, "DOCX: the preview of the embedded object '" + label + "' exceeds the size limit and is dropped.");
                    }
                } else {
                    warn(warnings, "DOCX: the preview of the embedded object '" + label + "' is not a PNG or JPEG and is dropped.");
                }
            }

            String extension = DocxPackageBuilder.extensionOf(dataPath);
            boolean isOle = extension.equalsIgnoreCase("bin");
            try {
                images.add(new EmbeddedObject(data, isOle ? EmbeddedObjectKind.OLE_STORAGE : EmbeddedObjectKind.PACKAGE, width, height)
                        .withProgId(progId)
                        .withPreview(preview)
                        .withFileExtension(isOle || extension.isEmpty() ? "bin" : extension));
            } catch (IllegalArgumentException exception) {
                warn(warnings, "DOCX: the embedded object '" + label + "' cannot be mapped (its data part name is unusual).");
            }
            return true;
        }

        private static Length twipsLength(String value) {
            Long twips = integerLong(value);
            return twips != null && twips > 0 ? Length.fromPoints(twips / 20.0) : null;
        }

        /** Names an embedded object by its OLE program id when one is present. */
        private static String embeddedObjectMessage(XElement element) {
            String programId = null;
            for (XElement node : element.descendants()) {
                if (node.name().localName().equals("OLEObject")) {
                    String value = localAttribute(node, "ProgID");
                    if (!NetChar.isNullOrWhiteSpace(value)) {
                        programId = value;
                        break;
                    }
                }
            }
            return programId != null
                    ? "DOCX: the embedded object '" + programId + "' is not mapped when reading."
                    : "DOCX: the embedded object 'w:" + element.name().localName() + "' is not mapped when reading.";
        }

        private static Inline fieldFor(String instruction) {
            List<String> parts = instruction != null ? NetText.splitWhitespace(instruction) : List.of();
            if (parts.isEmpty()) {
                return null;
            }

            String code = parts.get(0).toUpperCase(Locale.ROOT);
            switch (code) {
                case "PAGE":
                    return new PageNumberField();
                case "NUMPAGES":
                    return new PageCountField();
                case "DATE", "CREATEDATE", "SAVEDATE":
                    return new DateField();
                case "DOCPROPERTY": {
                    String property = firstArgument(instruction, parts);
                    if (property != null) {
                        return new DocPropertyField(property);
                    }
                    break;
                }
                case "DOCVARIABLE": {
                    String variable = firstArgument(instruction, parts);
                    if (variable != null) {
                        return new DocVariableField(variable);
                    }
                    break;
                }
                case "PAGEREF": {
                    String bookmark = argument(parts, 1);
                    if (bookmark != null) {
                        return new PageRefField(bookmark);
                    }
                    break;
                }
                default:
                    break;
            }
            // Any other field keeps its code (and later its cached result), like the ODT reader.
            return new Field(NetText.trim(instruction));
        }

        /** The first argument of a field code; quoted, it may hold spaces and {@code \"}. */
        private static String firstArgument(String instruction, List<String> parts) {
            if (parts.size() < 2 || !parts.get(1).startsWith("\"")) {
                return argument(parts, 1);
            }

            StringBuilder builder = new StringBuilder();
            for (int index = instruction.indexOf('"') + 1; index < instruction.length() && instruction.charAt(index) != '"'; index++) {
                index += instruction.charAt(index) == '\\' && index + 1 < instruction.length() ? 1 : 0;
                builder.append(instruction.charAt(index));
            }
            return builder.toString();
        }

        private static String argument(List<String> parts, int index) {
            return parts.size() > index ? NetText.trim(parts.get(index), '"') : null;
        }

        private static ImageMediaType mediaTypeOf(String path) {
            String extension = DocxPackageBuilder.extensionOf(path).toLowerCase(Locale.ROOT);
            return switch (extension) {
                case "png" -> ImageMediaType.PNG;
                case "jpg", "jpeg" -> ImageMediaType.JPEG;
                case "svg" -> ImageMediaType.SVG;
                default -> null;
            };
        }

        private static Length emu(String value) {
            Long emu = integerLong(value);
            return emu != null && emu > 0 ? Length.fromPoints(emu / 12700.0) : null;
        }

        private static String attr(XElement element, String name) {
            return element != null ? element.attributeValue(XName.of(name)) : null;
        }

        private static XElement wp(XElement element, String name) {
            return element != null ? element.element(WP.name(name)) : null;
        }

        /** The anchor, alignment and offsets of {@code wp:positionH} and {@code wp:positionV}. */
        private FloatPlacement imagePlacement(XElement anchor) {
            XElement horizontal = wp(anchor, "positionH");
            XElement vertical = wp(anchor, "positionV");
            String hFrom = attr(horizontal, "relativeFrom");
            HorizontalAnchor horizontalAnchor = hFrom == null ? HorizontalAnchor.COLUMN : switch (hFrom) {
                case "column" -> HorizontalAnchor.COLUMN;
                case "page" -> HorizontalAnchor.PAGE;
                case "margin" -> HorizontalAnchor.MARGIN;
                case "character" -> HorizontalAnchor.CHARACTER;
                default -> null;
            };
            String vFrom = attr(vertical, "relativeFrom");
            VerticalAnchor verticalAnchor = vFrom == null ? VerticalAnchor.PARAGRAPH : switch (vFrom) {
                case "paragraph" -> VerticalAnchor.PARAGRAPH;
                case "page" -> VerticalAnchor.PAGE;
                case "margin" -> VerticalAnchor.MARGIN;
                case "line" -> VerticalAnchor.LINE;
                default -> null;
            };
            XElement hAlign = wp(horizontal, "align");
            XElement vAlign = wp(vertical, "align");
            HorizontalFloatAlignment horizontalAlignment = hAlign == null ? null : switch (hAlign.value()) {
                case "left" -> HorizontalFloatAlignment.LEFT;
                case "center" -> HorizontalFloatAlignment.CENTER;
                case "right" -> HorizontalFloatAlignment.RIGHT;
                default -> null;
            };
            VerticalFloatAlignment verticalAlignment = vAlign == null ? null : switch (vAlign.value()) {
                case "top" -> VerticalFloatAlignment.TOP;
                case "center" -> VerticalFloatAlignment.CENTER;
                case "bottom" -> VerticalFloatAlignment.BOTTOM;
                default -> null;
            };
            if (horizontalAnchor == null || verticalAnchor == null || (hAlign != null && horizontalAlignment == null) || (vAlign != null && verticalAlignment == null)) {
                warn(warnings, "DOCX: an image position relative to an inner, outer, left or right margin, or an inside/outside alignment, is approximated when reading.");
            }
            return new FloatPlacement(
                    horizontalAnchor != null ? horizontalAnchor : HorizontalAnchor.COLUMN,
                    verticalAnchor != null ? verticalAnchor : VerticalAnchor.PARAGRAPH,
                    horizontalAlignment,
                    verticalAlignment,
                    positionOffset(horizontal),
                    positionOffset(vertical));
        }

        private static Length positionOffset(XElement position) {
            XElement offset = wp(position, "posOffset");
            Long value = offset != null ? integerLong(offset.value()) : null;
            return value != null ? Length.fromPoints(value / 12700.0) : null;
        }

        private static Double fraction(XElement rect, String name) {
            String value = rect.attributeValue(XName.of(name));
            if (value == null) {
                return 0.0;
            }
            if (value.endsWith("%")) {
                Double percentage = NetFormat.tryParseDouble(value.substring(0, value.length() - 1));
                if (percentage != null && Double.isFinite(percentage)) {
                    return percentage / 100;
                }
            }
            Integer n = NetFormat.tryParseInt(value);
            return n != null ? n / 100000.0 : null;
        }

        private static boolean inHalf(Double value) {
            return value != null && value >= 0 && value <= 0.5;
        }

        private ImageCrop imageCropOf(XElement drawing) {
            List<XElement> rects = drawing.descendants(A.name("srcRect"));
            if (rects.isEmpty()) {
                return null;
            }
            XElement rect = rects.get(0);
            Double left = fraction(rect, "l");
            Double top = fraction(rect, "t");
            Double right = fraction(rect, "r");
            Double bottom = fraction(rect, "b");
            if (inHalf(left) && inHalf(top) && inHalf(right) && inHalf(bottom) && left + right < 1 && top + bottom < 1) {
                return new ImageCrop(left, top, right, bottom);
            }
            warn(warnings, "DOCX: an image crop is outside the supported range and is not mapped when reading.");
            return null;
        }

        private static XElement firstOf(XElement root, XName name) {
            List<XElement> found = root.descendants(name);
            return found.isEmpty() ? null : found.get(0);
        }

        /** Reads a {@code w:drawing}: media part via the blip relationship, extent in EMU. */
        private void readDrawing(XElement drawing) throws IOException {
            XElement graphicData = firstOf(drawing, A.name("graphicData"));
            if (graphicData != null && DocxConstants.WORDPROCESSING_SHAPE_NAMESPACE.equals(graphicData.attributeValue(XName.of("uri")))) {
                XElement wsp = graphicData.element(WPS.name("wsp"));
                if (wsp != null) {
                    readShape(drawing, wsp);
                } else {
                    warn(warnings, "DOCX: a shape group or canvas is not mapped when reading.");
                }
                return;
            }

            // ADR-0025: a DrawingML chart.
            if (graphicData != null && DocxCharts.CHART_NAMESPACE.equals(graphicData.attributeValue(XName.of("uri")))) {
                Chart chart = readChart(drawing, graphicData);
                if (chart != null) {
                    images.add(chart);
                }
                return;
            }

            XElement blip = firstOf(drawing, A.name("blip"));
            String rasterEmbed = blip != null ? blip.attributeValue(R.name("embed")) : null;
            XElement svgBlip = blip != null ? firstOf(blip, XNamespace.get(DocxConstants.SVG_DRAWING_NAMESPACE).name("svgBlip")) : null;
            String svgEmbed = svgBlip != null ? svgBlip.attributeValue(R.name("embed")) : null;
            if (svgEmbed != null) {
                String svgPath = resources.relationships.get(svgEmbed);
                if (svgPath == null || mediaTypeOf(svgPath) != ImageMediaType.SVG || resources.zip.entry(svgPath) == null) {
                    warn(warnings, "DOCX: the SVG image is missing; its raster fallback is used when available.");
                    svgEmbed = null;
                }
            }
            String embed = svgEmbed != null ? svgEmbed : rasterEmbed;
            String path = embed != null ? resources.relationships.get(embed) : null;
            if (path == null) {
                warn(warnings, "DOCX: a drawing without a media part is not mapped when reading.");
                return;
            }

            ZipReader.Entry entry = resources.zip.entry(path);
            ImageMediaType mediaType = mediaTypeOf(path);
            if (entry == null || mediaType == null) {
                warn(warnings, "DOCX: the image part '" + path + "' cannot be mapped.");
                return;
            }

            // Bounded while inflating: a compressed image bomb must not occupy unbounded memory.
            byte[] bytes;
            try {
                bytes = resources.media.read(entry, ResourceLimits.DEFAULT.maxImageBytes());
            } catch (DocumentValidationException exception) {
                warn(warnings, "DOCX: the image part '" + path + "' exceeds the size limit and is not mapped.");
                return;
            }

            if (bytes.length == 0) {
                warn(warnings, "DOCX: the image part '" + path + "' is empty.");
                return;
            }

            ImageBlock fallback = null;
            if (mediaType == ImageMediaType.SVG && rasterEmbed != null && !rasterEmbed.equals(svgEmbed)) {
                String fallbackPath = resources.relationships.get(rasterEmbed);
                ZipReader.Entry fallbackEntry = fallbackPath != null ? resources.zip.entry(fallbackPath) : null;
                ImageMediaType fallbackType = fallbackPath != null ? mediaTypeOf(fallbackPath) : null;
                if (fallbackEntry != null && (fallbackType == ImageMediaType.PNG || fallbackType == ImageMediaType.JPEG)) {
                    try {
                        byte[] fallbackBytes = resources.media.read(fallbackEntry, ResourceLimits.DEFAULT.maxImageBytes());
                        if (fallbackBytes.length > 0) {
                            fallback = new ImageBlock(fallbackBytes, fallbackType);
                        }
                    } catch (DocumentValidationException exception) {
                        warn(warnings, "DOCX: an SVG raster fallback exceeds the size limit and is not mapped.");
                    }
                }
                if (fallback == null) {
                    warn(warnings, "DOCX: an SVG raster fallback could not be mapped when reading.");
                }
            }

            XElement extent = firstOf(drawing, WP.name("extent"));
            XElement anchor = drawing.element(WP.name("anchor"));
            ImageWrap wrap = readWrap(anchor);
            FloatPlacement placement = imagePlacement(anchor);
            XElement docPr = firstOf(drawing, WP.name("docPr"));
            ImageBlock block = new ImageBlock(bytes, mediaType)
                    .withAltText(docPr != null ? docPr.attributeValue(XName.of("descr")) : null)
                    .withWidth(emu(attr(extent, "cx")))
                    .withHeight(emu(attr(extent, "cy")))
                    .withWrap(wrap)
                    .withOffsetX(placement.offsetX())
                    .withOffsetY(placement.offsetY())
                    .withHorizontalRelativeTo(placement.horizontalRelativeTo())
                    .withVerticalRelativeTo(placement.verticalRelativeTo())
                    .withHorizontalAlignment(placement.horizontalAlignment())
                    .withVerticalAlignment(placement.verticalAlignment())
                    .withCrop(imageCropOf(drawing))
                    .withRasterFallback(fallback);
            images.add(block);
            if (inlineImages && anchor == null && !inMappedFieldResult()) {
                inLine.add(block);
                last().add(new InlineImage(block));
            }
        }

        private Chart readChart(XElement drawing, XElement graphicData) throws IOException {
            XElement chartElement = graphicData.element(XNamespace.get(DocxCharts.CHART_NAMESPACE).name("chart"));
            String id = chartElement != null ? chartElement.attributeValue(R.name("id")) : null;
            String path = id != null ? resources.relationships.get(id) : null;
            ZipReader.Entry entry = path != null ? resources.zip.entry(path) : null;
            if (entry == null) {
                warn(warnings, "DOCX: the chart part is missing and the chart is not mapped when reading.");
                return null;
            }

            XElement root;
            try {
                byte[] bytes = resources.media.read(entry, ResourceLimits.DEFAULT.maxImageBytes());
                root = ReaderGuard.loadXml(bytes).root();
            } catch (DocumentValidationException exception) {
                warn(warnings, "DOCX: the chart part '" + path + "' exceeds the size limit and is not mapped.");
                return null;
            } catch (XmlException exception) {
                warn(warnings, "DOCX: the chart part '" + path + "' is not well-formed and is not mapped.");
                return null;
            }

            XElement extent = firstOf(drawing, WP.name("extent"));
            XElement docPr = firstOf(drawing, WP.name("docPr"));
            String alt = docPr != null ? docPr.attributeValue(XName.of("descr")) : null;
            return DocxChartReader.read(root, emu(attr(extent, "cx")), emu(attr(extent, "cy")), alt == null || alt.isEmpty() ? null : alt,
                    resources.charts, message -> warn(warnings, message));
        }

        /** The wrap mode of an anchored drawing; {@link ImageWrap#NONE} for an inline one. */
        private ImageWrap readWrap(XElement anchor) {
            ImageWrap wrap = ImageWrap.NONE;
            if (anchor != null) {
                XElement square = anchor.element(WP.name("wrapSquare"));
                if (square != null) {
                    wrap = ImageWrap.SQUARE;
                    String sides = square.attributeValue(XName.of("wrapText"));
                    if (sides != null && !sides.equals("bothSides")) {
                        warn(warnings, "DOCX: one-sided image wrapping is approximated when reading.");
                    }
                } else if (anchor.element(WP.name("wrapTopAndBottom")) != null) {
                    wrap = ImageWrap.TOP_AND_BOTTOM;
                } else if (anchor.element(WP.name("wrapThrough")) != null) {
                    wrap = ImageWrap.THROUGH;
                } else if (anchor.element(WP.name("wrapNone")) != null) {
                    // OF-B06: behind and in front differ only in the layer.
                    String behind = anchor.attributeValue(XName.of("behindDoc"));
                    wrap = "1".equals(behind) || "true".equals(behind) ? ImageWrap.BEHIND : ImageWrap.IN_FRONT;
                } else {
                    wrap = ImageWrap.SQUARE;
                    warn(warnings, "DOCX: this image wrapping mode is approximated when reading.");
                }
            }
            return wrap;
        }

        private static XElement a(XElement element, String name) {
            return element != null ? element.element(A.name(name)) : null;
        }

        /**
         * Reads a shape or text box ({@code wps:wsp}, ADR-0022): preset geometries and custom paths with a solid fill and
         * outline. Anything else is reported and left out.
         */
        private void readShape(XElement drawing, XElement wsp) throws IOException {
            XElement spPr = wsp.element(WPS.name("spPr"));
            XElement extent = firstOf(drawing, WP.name("extent"));
            Length width = readEmu(attr(extent, "cx"));
            Length height = readEmu(attr(extent, "cy"));
            XElement anchor = drawing.element(WP.name("anchor"));
            XElement txbx = wsp.element(WPS.name("txbx"));
            XElement content = txbx != null ? txbx.element(w("txbxContent")) : null;
            String preset = attr(a(spPr, "prstGeom"), "prst");
            XElement custom = a(a(a(spPr, "custGeom"), "pathLst"), "path");

            ShapeKind kind = content != null ? ShapeKind.TEXT_BOX : custom != null ? ShapeKind.FREEFORM : preset == null ? null : switch (preset) {
                case "rect" -> ShapeKind.RECTANGLE;
                case "roundRect" -> ShapeKind.ROUND_RECTANGLE;
                case "ellipse" -> ShapeKind.ELLIPSE;
                case "line", "straightConnector1" -> ShapeKind.LINE;
                default -> null;
            };
            if (kind == null || width == null || height == null) {
                warn(warnings, "DOCX: the shape geometry '" + (preset != null ? preset : "custom") + "' is not mapped when reading.");
                return;
            }

            List<Block> blocks = null;
            if (content != null) {
                BlockCollector collector = new BlockCollector();
                for (XElement child : content.elements()) {
                    parseBodyElement(child, collector, new HashMap<>(), resources, warnings);
                }

                List<Block> all = collector.toList();
                blocks = new ArrayList<>();
                for (Block block : all) {
                    if (block instanceof Paragraph || block instanceof Heading) {
                        blocks.add(block);
                    }
                }
                if (blocks.size() != all.size()) {
                    warn(warnings, "DOCX: a text box holds only paragraphs when read; other content in it is not mapped.");
                }
            }

            List<ShapePathStep> steps = null;
            if (kind == ShapeKind.FREEFORM) {
                steps = readPath(custom, width, height);
                if (steps == null) {
                    warn(warnings, "DOCX: a custom shape path is not mapped when reading.");
                    return;
                }
            }

            XElement style = wsp.element(WPS.name("style"));
            ShapeColor fill = readShapeColor(spPr, "solidFill", a(spPr, "noFill") != null);
            XElement line = a(spPr, "ln");
            ShapeColor outline = readShapeColor(line, "solidFill", a(line, "noFill") != null);
            // Without its own fill or line, a shape takes the theme color of its style (a:fillRef, a:lnRef).
            if (fill.color() == null && fill.ok() && (spPr == null || spPr.elements().stream().noneMatch(e -> Set.of("noFill", "solidFill", "gradFill", "blipFill", "pattFill", "grpFill").contains(e.name().localName())))) {
                fill = readStyleColor(a(style, "fillRef"));
            }

            if (outline.color() == null && outline.ok() && (line == null || line.elements().stream().noneMatch(e -> Set.of("noFill", "solidFill", "gradFill", "pattFill").contains(e.name().localName())))) {
                outline = readStyleColor(a(style, "lnRef"));
            }
            if (!fill.ok() || !outline.ok()) {
                warn(warnings, "DOCX: a shape color that is not a plain RGB value is not mapped when reading.");
            }

            String dashValue = attr(a(line, "prstDash"), "val");
            ShapeDash dash = dashValue == null ? ShapeDash.SOLID : switch (dashValue) {
                case "dash", "sysDash", "lgDash", "dashDot", "lgDashDot" -> ShapeDash.DASH;
                case "sysDot", "dot" -> ShapeDash.DOT;
                default -> ShapeDash.SOLID;
            };
            Long lineEmu = integerLong(attr(line, "w"));
            Length outlineWidth = lineEmu != null && lineEmu > 0 ? Length.fromPoints(lineEmu / 12700.0) : Length.fromPoints(1);
            Long rot = integerLong(attr(a(spPr, "xfrm"), "rot"));
            double rotation = rot != null ? rot / 60000.0 : 0;
            FloatPlacement placement = imagePlacement(anchor);
            XElement docPr = firstOf(drawing, WP.name("docPr"));
            try {
                images.add(new DrawingShape(kind, width, height, blocks, steps)
                        .withFill(fill.color())
                        .withOutline(outline.color())
                        .withOutlineWidth(outlineWidth)
                        .withDash(dash)
                        .withRotation(rotation)
                        .withWrap(readWrap(anchor))
                        .withOffsetX(placement.offsetX())
                        .withOffsetY(placement.offsetY())
                        .withHorizontalRelativeTo(placement.horizontalRelativeTo())
                        .withVerticalRelativeTo(placement.verticalRelativeTo())
                        .withHorizontalAlignment(placement.horizontalAlignment())
                        .withVerticalAlignment(placement.verticalAlignment())
                        .withAltText(docPr != null ? docPr.attributeValue(XName.of("descr")) : null));
            } catch (IllegalArgumentException exception) {
                warn(warnings, "DOCX: a shape with an invalid size or path is not mapped when reading.");
            }
        }

        private static Length readEmu(String value) {
            Long emu = integerLong(value);
            return emu != null && emu >= 0 ? Length.fromPoints(emu / 12700.0) : null;
        }

        /** A color read from DrawingML; not ok for another kind of color. */
        private record ShapeColor(Color color, boolean ok) {}

        /** The RGB color below {@code container}/{@code fillName}. */
        private ShapeColor readShapeColor(XElement container, String fillName, boolean none) {
            XElement fill = a(container, fillName);
            return none || fill == null ? new ShapeColor(null, true) : readColorElement(fill);
        }

        /** The color of a style reference ({@code a:fillRef idx="1"} with a color child); index 0 means none. */
        private ShapeColor readStyleColor(XElement reference) {
            String idx = reference != null ? reference.attributeValue(XName.of("idx")) : null;
            return reference == null || idx == null || idx.equals("0") ? new ShapeColor(null, true) : readColorElement(reference);
        }

        /** An RGB ({@code srgbClr}) or theme color ({@code schemeClr}, {@code sysClr}), with its shade, tint and luminance changes. */
        private ShapeColor readColorElement(XElement holder) {
            XElement srgb = holder.element(A.name("srgbClr"));
            XElement scheme = holder.element(A.name("schemeClr"));
            XElement system = holder.element(A.name("sysClr"));
            XElement element = srgb != null ? srgb : scheme != null ? scheme : system;
            String rgb;
            if (srgb != null) {
                rgb = attr(srgb, "val");
            } else if (scheme != null) {
                String value = attr(scheme, "val");
                String name = value == null ? null : switch (value) {
                    case "tx1" -> "dk1";
                    case "bg1" -> "lt1";
                    case "tx2" -> "dk2";
                    case "bg2" -> "lt2";
                    default -> value;
                };
                rgb = name != null ? resources.themeColors().get(name) : null;
            } else {
                rgb = attr(system, "lastClr");
            }

            if (element == null || rgb == null || rgb.length() != 6 || !isHex(rgb)) {
                return new ShapeColor(null, false);
            }

            double[] channels = { Integer.parseInt(rgb.substring(0, 2), 16), Integer.parseInt(rgb.substring(2, 4), 16), Integer.parseInt(rgb.substring(4), 16) };
            for (XElement change : element.elements()) {
                Double thousandths = NetFormat.tryParseDouble(change.attributeValue(XName.of("val")));
                if (thousandths == null || !Double.isFinite(thousandths)) {
                    continue;
                }

                double factor = Math.clamp(thousandths / 100000.0, 0, 10);
                switch (change.name().localName()) {
                    case "shade" -> {
                        for (int i = 0; i < 3; i++) {
                            channels[i] = channels[i] * Math.min(1, factor);
                        }
                    }
                    case "tint" -> {
                        for (int i = 0; i < 3; i++) {
                            channels[i] = 255 - (255 - channels[i]) * Math.min(1, factor);
                        }
                    }
                    case "lumMod", "lumOff" -> {
                        double[] hsl = toHsl(channels);
                        double luminance = change.name().localName().equals("lumMod") ? hsl[2] * factor : hsl[2] + factor;
                        channels = fromHsl(hsl[0], hsl[1], Math.clamp(luminance, 0, 1));
                    }
                    default -> { }
                }
            }

            StringBuilder hex = new StringBuilder();
            for (double c : channels) {
                hex.append(String.format(Locale.ROOT, "%02X", (int) NetMath.round(Math.clamp(c, 0, 255))));
            }
            return new ShapeColor(Color.fromHex(hex.toString()), true);
        }

        private static double[] toHsl(double[] rgb) {
            double r = rgb[0] / 255;
            double g = rgb[1] / 255;
            double b = rgb[2] / 255;
            double max = Math.max(r, Math.max(g, b));
            double min = Math.min(r, Math.min(g, b));
            double l = (max + min) / 2;
            double d = max - min;
            if (d == 0) {
                return new double[] { 0, 0, l };
            }

            double s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
            double h = max == r ? ((g - b) / d) + (g < b ? 6 : 0) : max == g ? ((b - r) / d) + 2 : ((r - g) / d) + 4;
            return new double[] { h / 6, s, l };
        }

        private static double[] fromHsl(double h, double s, double l) {
            if (s == 0) {
                return new double[] { l * 255, l * 255, l * 255 };
            }

            double q = l < 0.5 ? l * (1 + s) : l + s - (l * s);
            double p = (2 * l) - q;
            return new double[] { hslChannel(p, q, h + (1.0 / 3)), hslChannel(p, q, h), hslChannel(p, q, h - (1.0 / 3)) };
        }

        private static double hslChannel(double p, double q, double t) {
            t = (t + 1) % 1;
            return 255 * (t < 1.0 / 6 ? p + ((q - p) * 6 * t) : t < 0.5 ? q : t < 2.0 / 3 ? p + ((q - p) * ((2.0 / 3) - t) * 6) : p);
        }

        private static Length[] point(XElement pt, double scaleX, double scaleY) {
            Long px = pt != null ? integerLong(attr(pt, "x")) : null;
            Long py = pt != null ? integerLong(attr(pt, "y")) : null;
            if (px == null || py == null) {
                return null;
            }
            return new Length[] { Length.fromPoints(px * scaleX), Length.fromPoints(py * scaleY) };
        }

        /** The steps of a custom path, scaled from the path's own size to the shape's size. */
        private static List<ShapePathStep> readPath(XElement path, Length width, Length height) {
            Long w = integerLong(attr(path, "w"));
            Long h = integerLong(attr(path, "h"));
            long pathWidth = w != null && w > 0 ? w : 0;
            long pathHeight = h != null && h > 0 ? h : 0;
            if (pathWidth == 0 || pathHeight == 0) {
                return null;
            }

            double scaleX = width.points() / pathWidth;
            double scaleY = height.points() / pathHeight;
            List<ShapePathStep> steps = new ArrayList<>();
            for (XElement element : path.elements()) {
                List<XElement> points = element.elements(A.name("pt"));
                String name = element.name().localName();
                if ((name.equals("moveTo") || name.equals("lnTo")) && points.size() == 1 && point(points.get(0), scaleX, scaleY) != null) {
                    Length[] p = point(points.get(0), scaleX, scaleY);
                    steps.add(new ShapePathStep(name.equals("moveTo") ? ShapePathCommand.MOVE_TO : ShapePathCommand.LINE_TO, p[0], p[1]));
                } else if (name.equals("cubicBezTo") && points.size() == 3 && point(points.get(0), scaleX, scaleY) != null
                        && point(points.get(1), scaleX, scaleY) != null && point(points.get(2), scaleX, scaleY) != null) {
                    Length[] p1 = point(points.get(0), scaleX, scaleY);
                    Length[] p2 = point(points.get(1), scaleX, scaleY);
                    Length[] p = point(points.get(2), scaleX, scaleY);
                    steps.add(new ShapePathStep(ShapePathCommand.CUBIC_TO, p[0], p[1], p1[0], p1[1], p2[0], p2[1]));
                } else if (name.equals("close")) {
                    steps.add(new ShapePathStep(ShapePathCommand.CLOSE, Length.ZERO, Length.ZERO));
                } else {
                    return null;
                }
            }
            return steps.isEmpty() ? null : steps;
        }

        private static final class FieldState {
            final StringBuilder instruction = new StringBuilder();
            boolean instructionDone;
            boolean mapped;
            boolean inResult;
            /** Whether the field is a general field whose cached result is collected. */
            boolean general;
            /** The collected cached result of a general field. */
            final StringBuilder result = new StringBuilder();
            /** Where the field inline sits (segment, index), so the end can set its result; -1 when nowhere. */
            int locationSegment = -1;
            int locationIndex = -1;
        }
    }

    private static boolean isHex(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (!NetChar.isAsciiHexDigit(value.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static XAttribute wattribute(XElement element, String name) {
        return element != null ? element.attribute(w(name)) : null;
    }

    /**
     * The direct formatting of a run. ADR-0010: tri-state - a property the run does not set stays null, so the
     * paragraph or character style applies; an explicit off ({@code w:b w:val="0"}) is false.
     */
    private static TextRun readTextRun(String text, XElement rPr) {
        XElement b = child(rPr, "b");
        XElement i = child(rPr, "i");
        XElement u = child(rPr, "u");
        String uVal = wattr(u, "val");
        Double spacing = tryPoints(wval(rPr, "spacing"));
        Double scaling = integerDouble(wval(rPr, "w"));
        XElement caps = child(rPr, "caps");
        XElement smallCaps = child(rPr, "smallCaps");
        XElement vanish = child(rPr, "vanish");
        String colorVal = wval(rPr, "color");
        Double halfPoints = integerDouble(wval(rPr, "sz"));
        XElement rFonts = child(rPr, "rFonts");
        String ascii = wattr(rFonts, "ascii");
        String eastAsia = wattr(rFonts, "eastAsia");
        return new TextRun(text.replace("\u000B", "\t"))
                .withBold(b != null ? isOn(b) : null)
                .withItalic(i != null ? isOn(i) : null)
                .withUnderline(u != null ? !(uVal != null ? uVal : "single").equals("none") : null)
                .withUnderlineStyle(uVal == null ? null : switch (uVal) {
                    case "double" -> TextUnderlineStyle.DOUBLE;
                    case "dotted" -> TextUnderlineStyle.DOTTED;
                    case "dash" -> TextUnderlineStyle.DASHED;
                    case "wave" -> TextUnderlineStyle.WAVE;
                    default -> null;
                })
                .withUnderlineColor(readHexColor(wattr(u, "color")))
                .withBackground(readHexColor(wattr(child(rPr, "shd"), "fill")))
                .withHighlight(DocxHighlight.colorOf(wval(rPr, "highlight")))
                .withCharacterSpacing(spacing != null && Double.isFinite(spacing) ? Length.fromPoints(spacing) : null)
                .withKerning(halfPointLength(wval(rPr, "kern"), true))
                .withPosition(halfPointLength(wval(rPr, "position"), false))
                .withHorizontalScaling(scaling != null && Double.isFinite(scaling) && scaling > 0 ? scaling : null)
                .withAllCaps(caps != null ? isOn(caps) : null)
                .withSmallCaps(smallCaps != null ? isOn(smallCaps) : null)
                .withHidden(vanish != null ? isOn(vanish) : null)
                .withEffects(effectsOf(rPr))
                .withBorder(readBorder(child(rPr, "bdr")))
                .withStrikethrough(strikethroughOf(rPr))
                .withBaseline(baselineOf(rPr))
                .withColor(colorVal != null && colorVal.length() == 6 && isHex(colorVal) ? Color.fromHex(colorVal) : null)
                .withFontSize(halfPoints != null && halfPoints > 0 ? Length.fromPoints(halfPoints / 2.0) : null)
                .withFontFamily(ascii != null && !NetChar.isNullOrWhiteSpace(ascii) ? ascii : null)
                .withEastAsianFontFamily(eastAsia != null && !NetChar.isNullOrWhiteSpace(eastAsia) ? eastAsia : null)
                .withCharacterStyleName(wval(rPr, "rStyle"));
    }

    private static Color readHexColor(String value) {
        return value != null && value.length() == 6 && isHex(value) ? Color.fromHex(value) : null;
    }

    private static Length halfPointLength(String value, boolean nonnegative) {
        Long halfPoints = integerLong(value);
        return halfPoints != null && (!nonnegative || halfPoints >= 0) ? Length.fromPoints(halfPoints / 2.0) : null;
    }

    /** The strikethrough of a run; {@code w:strike}/{@code w:dstrike} with {@code val="0"} is off. */
    private static TextStrikethrough strikethroughOf(XElement rPr) {
        XElement strike = child(rPr, "strike");
        if (strike != null) {
            return isOn(strike) ? TextStrikethrough.SINGLE : TextStrikethrough.NONE;
        }

        XElement doubleStrike = child(rPr, "dstrike");
        if (doubleStrike != null) {
            return isOn(doubleStrike) ? TextStrikethrough.DOUBLE : TextStrikethrough.NONE;
        }
        return null;
    }

    /** The vertical position of a run; {@code w:vertAlign w:val="baseline"} is off. */
    private static TextBaseline baselineOf(XElement rPr) {
        String value = wval(rPr, "vertAlign");
        if (value == null) {
            return null;
        }
        return switch (value) {
            case "superscript" -> TextBaseline.SUPERSCRIPT;
            case "subscript" -> TextBaseline.SUBSCRIPT;
            default -> TextBaseline.NORMAL;
        };
    }

    private static boolean isOn(XElement element) {
        if (element == null) {
            return false;
        }
        String value = element.attributeValue(w("val"));
        return !("0".equals(value) || "false".equals(value) || "off".equals(value) || "none".equals(value));
    }

    /** Reads the paragraph borders (AC01); a present {@code w:pBdr} is an explicit border state (ADR-0016). */
    private static ParagraphBorders readParagraphBorders(XElement pBdr) {
        if (pBdr == null) {
            return null;
        }
        return new ParagraphBorders()
                .withTop(readBorder(pBdr.element(w("top"))))
                .withLeft(readBorder(pBdr.element(w("left"))))
                .withBottom(readBorder(pBdr.element(w("bottom"))))
                .withRight(readBorder(pBdr.element(w("right"))));
    }

    private static boolean cleared(List<XElement> sides, String name, String alternative) {
        for (XElement side : sides) {
            String local = side.name().localName();
            if (local.equals(name) || local.equals(alternative)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Reads a table's border from the first outer side; {@code none} or {@code nil} on all four outer sides is
     * {@link ParagraphBorder#NONE} (no grid), not a missing border.
     */
    private static ParagraphBorder readTableBorder(XElement borders) {
        if (borders == null) {
            return null;
        }

        Set<String> names = Set.of("top", "left", "bottom", "right", "insideH", "insideV", "start", "end");
        List<XElement> sides = new ArrayList<>();
        for (XElement element : borders.elements()) {
            if (names.contains(element.name().localName())) {
                sides.add(element);
            }
        }
        // Only all four outer sides cleared mean no border; inner lines alone cleared keep the style's outer border.
        if (cleared(sides, "top", null) && cleared(sides, "bottom", null) && cleared(sides, "left", "start") && cleared(sides, "right", "end")
                && sides.stream().allMatch(side -> {
                    String value = side.attributeValue(w("val"));
                    return "none".equals(value) || "nil".equals(value);
                })) {
            return ParagraphBorder.NONE;
        }

        for (XElement side : sides) {
            String local = side.name().localName();
            if (local.equals("top") || local.equals("left") || local.equals("bottom") || local.equals("right")) {
                return readBorder(side);
            }
        }
        return readBorder(null);
    }

    /** Reads a single border side (the width is in eighths of a point). */
    private static ParagraphBorder readBorder(XElement element) {
        if (element == null) {
            return null;
        }

        String value = element.attributeValue(w("val"));
        if ("none".equals(value) || "nil".equals(value)) {
            return null;
        }

        BorderStyle style = value == null ? BorderStyle.SINGLE : switch (value) {
            case "double" -> BorderStyle.DOUBLE;
            case "dotted" -> BorderStyle.DOTTED;
            case "dashed" -> BorderStyle.DASHED;
            default -> BorderStyle.SINGLE;
        };

        Integer eighths = NetFormat.tryParseInt(element.attributeValue(w("sz")));
        Length width = eighths != null && eighths > 0 ? Length.fromPoints(eighths / 8.0) : null;
        Color color = parseHexColor(element.attributeValue(w("color")));
        return new ParagraphBorder(style, width, color);
    }

    /** Reads the paragraph shading (the fill color). */
    private static Color readShading(XElement shd) {
        String fill = wattr(shd, "fill");
        if (fill == null || fill.isEmpty() || fill.equals("auto")) {
            return null;
        }
        return parseHexColor(fill);
    }

    /** Reads the tab stops of a paragraph. */
    private static List<TabStop> readTabStops(XElement tabs) {
        if (tabs == null) {
            return null;
        }

        List<TabStop> stops = new ArrayList<>();
        for (XElement tab : tabs.elements(w("tab"))) {
            String value = tab.attributeValue(w("val"));
            // A clear entry removes an inherited stop; it is not a stop of the model (ADR-0018).
            if ("clear".equals(value)) {
                continue;
            }

            // OOXML allows a stop left of the margin; the model does not.
            Double position = tryPoints(tab.attributeValue(w("pos")));
            if (position == null || position < 0) {
                continue;
            }

            TabStopAlignment alignment = value == null ? TabStopAlignment.LEFT : switch (value) {
                case "right" -> TabStopAlignment.RIGHT;
                case "center" -> TabStopAlignment.CENTER;
                case "decimal" -> TabStopAlignment.DECIMAL;
                default -> TabStopAlignment.LEFT;
            };
            String leaderValue = tab.attributeValue(w("leader"));
            TabStopLeader leader = leaderValue == null ? TabStopLeader.NONE : switch (leaderValue) {
                case "dot" -> TabStopLeader.DOT;
                case "hyphen" -> TabStopLeader.HYPHEN;
                case "underscore" -> TabStopLeader.UNDERSCORE;
                default -> TabStopLeader.NONE;
            };
            stops.add(new TabStop(Length.fromPoints(position), alignment, leader));
        }
        return stops;
    }

    /** A color from a hex value (for example "FF0000"); null on an invalid value. */
    private static Color parseHexColor(String value) {
        if (value == null || value.isEmpty() || value.equals("auto") || value.length() != 6) {
            return null;
        }
        try {
            return Color.fromHex(value);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    /** The run formatting of a paragraph style (ADR-0010), or null when the style sets none. */
    private static RunFormat runFormatOf(String styleName, DocxResources resources) {
        XElement rPr = styleName != null ? resources.paragraphRunFormats.get(styleName) : null;
        if (rPr == null) {
            return null;
        }
        RunFormat format = RunFormat.of(readTextRun("", rPr));
        return format.isEmpty() ? null : format;
    }

    private static ParagraphStyle readParagraphStyle(XElement pPr) {
        if (pPr == null) {
            return ParagraphStyle.DEFAULT;
        }

        ParagraphStyle style = ParagraphStyle.DEFAULT;

        // Break control and the writing direction (AC01). A present element with an explicit off stays false.
        XElement keepNext = pPr.element(w("keepNext"));
        if (keepNext != null) {
            style = style.withKeepWithNext(isOn(keepNext));
        }
        XElement keepLines = pPr.element(w("keepLines"));
        if (keepLines != null) {
            style = style.withKeepTogether(isOn(keepLines));
        }
        // Word takes a missing w:widowControl as on; the model keeps only an explicit off (or on below an off).
        XElement widowControl = pPr.element(w("widowControl"));
        if (widowControl != null) {
            style = style.withWidowControl(isOn(widowControl));
        }
        XElement pageBreakBefore = pPr.element(w("pageBreakBefore"));
        if (pageBreakBefore != null) {
            style = style.withPageBreakBefore(isOn(pageBreakBefore));
        }
        XElement autoSpaceDE = pPr.element(w("autoSpaceDE"));
        if (autoSpaceDE != null) {
            style = style.withEastAsianLatinSpacing(isOn(autoSpaceDE));
        }
        XElement autoSpaceDN = pPr.element(w("autoSpaceDN"));
        if (autoSpaceDN != null) {
            style = style.withEastAsianDigitSpacing(isOn(autoSpaceDN));
        }
        XElement bidi = pPr.element(w("bidi"));
        if (bidi != null) {
            style = style.withRightToLeft(isOn(bidi));
        }

        ParagraphBorders borders = readParagraphBorders(pPr.element(w("pBdr")));
        if (borders != null) {
            style = style.withBorders(borders);
        }
        Color shading = readShading(pPr.element(w("shd")));
        if (shading != null) {
            style = style.withBackground(shading);
        }
        List<TabStop> tabStops = readTabStops(pPr.element(w("tabs")));
        if (tabStops != null) {
            style = style.withTabStops(tabStops);
        }

        XAttribute jc = wattribute(pPr.element(w("jc")), "val");
        if (jc != null) {
            style = style.withAlignment(switch (jc.value()) {
                case "center" -> TextAlignment.CENTER;
                case "right" -> TextAlignment.RIGHT;
                case "both" -> TextAlignment.JUSTIFY;
                default -> TextAlignment.LEFT;
            });
        }

        // The paragraph mark: only its font and size are modelled (they set the height of an empty paragraph).
        XElement markProperties = pPr.element(w("rPr"));
        if (markProperties != null) {
            TextRun mark = readTextRun("", markProperties);
            if (mark.fontFamily() != null || mark.fontSize() != null) {
                style = style.withMarkFontFamily(mark.fontFamily()).withMarkFontSize(mark.fontSize());
            }
        }

        XElement spacing = pPr.element(w("spacing"));
        if (spacing != null) {
            // Word accepts negative spacing; the model does not, so it is clamped to 0.
            Double before = tryPoints(spacing.attributeValue(w("before")));
            if (before != null) {
                style = style.withSpaceBefore(Length.fromPoints(Math.max(0, before)));
            }

            Double after = tryPoints(spacing.attributeValue(w("after")));
            if (after != null) {
                style = style.withSpaceAfter(Length.fromPoints(Math.max(0, after)));
            }

            // The line spacing: "auto" is a multiple of 240 twips, the other rules a height.
            Double line = NetFormat.tryParseDouble(spacing.attributeValue(w("line")));
            if (line != null && Double.isFinite(line) && line > 0) { // Word treats 0 as automatic; the model has no such value.
                String rule = spacing.attributeValue(w("lineRule"));
                LineSpacing lineSpacing = "atLeast".equals(rule) ? LineSpacing.atLeast(Length.fromPoints(line / 20.0))
                        : "exact".equals(rule) ? LineSpacing.exactly(Length.fromPoints(line / 20.0))
                        : LineSpacing.multiple(line / 240.0);
                style = style.withLineSpacing(lineSpacing);
            }
        }

        XElement ind = pPr.element(w("ind"));
        if (ind != null) {
            XAttribute leftAttribute = ind.attribute(w("left")) != null ? ind.attribute(w("left")) : ind.attribute(w("start"));
            Double left = tryPoints(leftAttribute != null ? leftAttribute.value() : null);
            if (left != null) {
                style = style.withLeftIndent(Length.fromPoints(left));
            }

            XAttribute rightAttribute = ind.attribute(w("right")) != null ? ind.attribute(w("right")) : ind.attribute(w("end"));
            Double right = tryPoints(rightAttribute != null ? rightAttribute.value() : null);
            if (right != null) {
                style = style.withRightIndent(Length.fromPoints(right));
            }

            Double firstLine = tryPoints(ind.attributeValue(w("firstLine")));
            Double hanging = firstLine == null ? tryPoints(ind.attributeValue(w("hanging"))) : null;
            if (firstLine != null) {
                style = style.withFirstLineIndent(Length.fromPoints(firstLine));
            } else if (hanging != null) {
                style = style.withFirstLineIndent(Length.fromPoints(-hanging));
            }
        }
        return style;
    }

    /** Twips (1/20 pt) to points; null on an invalid value. */
    private static Double tryPoints(String value) {
        Double twips = integerDouble(value);
        return twips != null ? twips / 20.0 : null;
    }

    /** The table styles of the document (AJ01). A table refers to its style by id ({@code w:tblStyle}). */
    private static Map<String, TableStyle> readTableStyles(XElement styles) {
        Map<String, TableStyle> result = new HashMap<>();
        if (styles == null) {
            return result;
        }

        for (XElement style : styles.descendants(w("style"))) {
            if (!"table".equals(wattr(style, "type"))) {
                continue;
            }

            String id = wattr(style, "styleId");
            if (id == null) {
                continue;
            }

            String name = wval(style, "name");
            XElement tblPr = style.element(w("tblPr"));
            ParagraphBorder border = readTableBorder(child(tblPr, "tblBorders"));
            Length padding = readCellMargins(child(tblPr, "tblCellMar"))[0];

            result.put(id, new TableStyle(name != null && !name.isEmpty() ? name : id)
                    .withBorder(border)
                    .withCellPadding(padding)
                    .withHeaderBackground(readConditionalBackground(style, "firstRow"))
                    .withBandBackground(readConditionalBackground(style, "band1Horz"))
                    .withLastRowBackground(readConditionalBackground(style, "lastRow"))
                    .withFirstColumnBackground(readConditionalBackground(style, "firstCol"))
                    .withLastColumnBackground(readConditionalBackground(style, "lastCol"))
                    .withHeaderRow(readConditionalArea(style, "firstRow"))
                    .withBandRow(readConditionalArea(style, "band1Horz"))
                    .withLastRow(readConditionalArea(style, "lastRow"))
                    .withFirstColumn(readConditionalArea(style, "firstCol"))
                    .withLastColumn(readConditionalArea(style, "lastCol")));
        }
        return result;
    }

    private static XElement conditional(XElement style, String type) {
        for (XElement element : style.elements(w("tblStylePr"))) {
            if (type.equals(wattr(element, "type"))) {
                return element;
            }
        }
        return null;
    }

    /** The background of a conditional table format (the fill of the shading). */
    private static Color readConditionalBackground(XElement style, String type) {
        XElement conditional = conditional(style, type);
        if (conditional == null) {
            return null;
        }

        // The shading lives in w:tcPr (ISO/IEC 29500-1); older files of this library wrote it under w:tblStylePr.
        XElement shading = child(child(conditional, "tcPr"), "shd");
        if (shading == null) {
            shading = conditional.element(w("shd"));
        }
        return shading == null ? null : readShading(shading);
    }

    /** The borders and the text formatting of a conditional table format. */
    private static TableStyleArea readConditionalArea(XElement style, String type) {
        XElement conditional = conditional(style, type);
        if (conditional == null) {
            return null;
        }

        XElement borders = child(child(conditional, "tcPr"), "tcBorders");
        if (borders == null) {
            borders = conditional.element(w("tcBorders"));
        }
        ParagraphBorder border = null;
        if (borders != null) {
            XElement first = null;
            for (XElement element : borders.elements()) {
                String local = element.name().localName();
                if (local.equals("top") || local.equals("left") || local.equals("bottom") || local.equals("right")) {
                    first = element;
                    break;
                }
            }
            border = readBorder(first);
        }

        XElement rPr = conditional.element(w("rPr"));
        Boolean bold = child(rPr, "b") != null ? isOn(child(rPr, "b")) : null;
        Boolean italic = child(rPr, "i") != null ? isOn(child(rPr, "i")) : null;
        Color color = parseHexColor(wval(rPr, "color"));

        if (border == null && bold == null && italic == null && color == null) {
            return null;
        }
        return new TableStyleArea().withBorder(border).withBold(bold).withItalic(italic).withTextColor(color);
    }

    private static Length cellSide(XElement side, long minimum) {
        Long twips = integerLong(wattr(side, "w"));
        return twips != null && twips >= minimum ? Length.fromPoints(twips / 20.0) : null;
    }

    /** The left (horizontal) and top (vertical) cell margin; null where it is absent or invalid. */
    private static Length[] readCellMargins(XElement margins) {
        if (margins == null) {
            return new Length[2];
        }
        XElement left = margins.element(w("left")) != null ? margins.element(w("left")) : margins.element(w("start"));
        return new Length[] { cellSide(left, 1), cellSide(margins.element(w("top")), 0) };
    }

    /**
     * Reads a table (AJ01): the style, the borders, the cell padding, the width in percent, the column widths, the row
     * heights and the cell properties (spans, background, vertical alignment and borders).
     */
    private static TableBlock readTable(XElement tbl, Map<String, NumberingDefinition> numbering, DocxResources resources, List<ReadWarning> warnings)
            throws IOException {
        XElement tblPr = tbl.element(w("tblPr"));
        String styleId = wval(tblPr, "tblStyle");
        TableStyle style = styleId != null ? resources.tableStyles.get(styleId) : null;

        ParagraphBorder border = readTableBorder(child(tblPr, "tblBorders"));

        Length[] padding = readCellMargins(child(tblPr, "tblCellMar"));
        Length horizontalPadding = padding[0];
        Length verticalPadding = padding[1];
        boolean uniformPadding = Objects.equals(horizontalPadding, verticalPadding);
        XElement tblInd = child(tblPr, "tblInd");
        String indType = wattr(tblInd, "type");
        Long indentTwips = tblInd != null && (indType == null || indType.equals("dxa")) ? integerLong(wattr(tblInd, "w")) : null;
        Length leftIndent = indentTwips != null && indentTwips != 0 ? Length.fromPoints(indentTwips / 20.0) : null;

        boolean fixedLayout = "fixed".equals(wattr(child(tblPr, "tblLayout"), "type"));
        Double widthPercent = null;
        XElement width = child(tblPr, "tblW");
        if (width != null && "pct".equals(wattr(width, "type")) && wattr(width, "w") != null) {
            Double percent = NetFormat.tryParseDouble(wattr(width, "w"));
            if (percent != null) {
                widthPercent = Math.clamp(percent / 50.0, 0.01, TableBlock.MAX_WIDTH_PERCENT);
            }
        }

        List<Length> columnWidths = null;
        XElement grid = tbl.element(w("tblGrid"));
        if (grid != null) {
            columnWidths = new ArrayList<>();
            for (XElement gridCol : grid.elements(w("gridCol"))) {
                Long twips = integerLong(wattr(gridCol, "w"));
                if (twips != null && twips > 0) {
                    columnWidths.add(Length.fromPoints(twips / 20.0));
                }
            }
        }

        List<XElement> rowElements = tbl.elements(w("tr"));
        // Every cell width "auto" outside a fixed layout: Word sizes the columns by their content, the grid is an estimate.
        List<XElement> cellWidths = new ArrayList<>();
        for (XElement tr : rowElements) {
            for (XElement tc : tr.elements(w("tc"))) {
                cellWidths.add(child(child(tc, "tcPr"), "tcW"));
            }
        }
        boolean autoFit = !fixedLayout && widthPercent == null && !cellWidths.isEmpty()
                && cellWidths.stream().allMatch(cellWidth -> "auto".equals(wattr(cellWidth, "type")));
        if (autoFit) {
            columnWidths = null;
        }

        // What a cell gets from the table when it has no margins of its own.
        Length tableHorizontal = horizontalPadding != null ? horizontalPadding
                : style != null && style.cellPadding() != null ? style.cellPadding() : Typography.TABLE_CELL_PADDING_HORIZONTAL;
        Length tableVertical = verticalPadding != null ? verticalPadding
                : style != null && style.cellPadding() != null ? style.cellPadding() : Typography.TABLE_CELL_PADDING_VERTICAL;
        List<List<ParsedCell>> parsedRows = new ArrayList<>();
        for (XElement tr : rowElements) {
            parsedRows.add(readTableCells(tr, numbering, resources, warnings));
        }

        List<TableRow> rows = new ArrayList<>();
        for (int rowIndex = 0; rowIndex < rowElements.size(); rowIndex++) {
            List<TableCell> cells = new ArrayList<>();
            for (ParsedCell parsed : parsedRows.get(rowIndex)) {
                if (parsed.verticalMerge() == VerticalMerge.CONTINUE) {
                    continue; // the cell is covered by the row span of the cell above
                }

                int rowSpan = parsed.verticalMerge() == VerticalMerge.RESTART ? countRowSpan(parsedRows, rowIndex, parsed.gridStart()) : 1;
                cells.add(withOwnPadding(parsed.cell(), parsed.horizontal(), parsed.vertical(), tableHorizontal, tableVertical)
                        .withRowSpan(Math.min(rowSpan, TableCell.MAX_SPAN)));
            }

            XElement trPr = rowElements.get(rowIndex).element(w("trPr"));
            RowHeight height = readRowHeight(rowElements.get(rowIndex));
            XElement cantSplit = child(trPr, "cantSplit");
            rows.add(new TableRow(cells)
                    .withHeader(height.isHeader())
                    .withHeight(height.height())
                    .withHeightRule(height.rule())
                    .withKeepTogether(cantSplit != null && isOn(cantSplit)));
        }

        boolean hasWidths = columnWidths != null && !columnWidths.isEmpty();
        return new TableBlock(rows)
                .withStyle(style)
                .withBorder(border)
                .withCellPadding(uniformPadding ? horizontalPadding : null)
                .withCellPaddingHorizontal(uniformPadding ? null : horizontalPadding)
                .withCellPaddingVertical(uniformPadding ? null : verticalPadding)
                .withLeftIndent(leftIndent)
                .withWidthPercent(widthPercent)
                .withColumnWidths(hasWidths ? columnWidths : null)
                .withFixedColumnWidths(fixedLayout && hasWidths)
                .withAutoFit(autoFit)
                .withColumnWidthPercents(readColumnPercents(rowElements.isEmpty() ? null : rowElements.get(0), columnWidths != null ? columnWidths.size() : 0));
    }

    /**
     * The column percents of a table whose first row gives every column a {@code w:tcW w:type="pct"} of its own (no
     * spans); null otherwise, so the grid widths apply.
     */
    private static List<Double> readColumnPercents(XElement firstRow, int columns) {
        List<Double> percents = new ArrayList<>();
        if (firstRow != null) {
            for (XElement tc : firstRow.elements(w("tc"))) {
                XElement tcPr = tc.element(w("tcPr"));
                XElement width = child(tcPr, "tcW");
                Double fiftieths = width != null ? NetFormat.tryParseDouble(wattr(width, "w")) : null;
                if (child(tcPr, "gridSpan") != null || width == null || !"pct".equals(wattr(width, "type"))
                        || fiftieths == null || !Double.isFinite(fiftieths) || fiftieths <= 0) {
                    return null;
                }
                percents.add(fiftieths / 50.0);
            }
        }

        // Rounded fiftieths can sum a little past 100; the writers stretch the shares anyway.
        double total = 0;
        for (double percent : percents) {
            total += percent;
        }
        if (percents.size() != columns || columns <= 0) {
            return null;
        }
        if (total > 100) {
            List<Double> scaled = new ArrayList<>();
            for (double percent : percents) {
                scaled.add(percent * 100 / total);
            }
            return scaled;
        }
        return percents;
    }

    /** The number of rows a vertically merged cell covers. */
    private static int countRowSpan(List<List<ParsedCell>> rows, int rowIndex, int gridStart) {
        int span = 1;
        for (int index = rowIndex + 1; index < rows.size(); index++) {
            boolean continued = rows.get(index).stream().anyMatch(cell -> cell.gridStart() == gridStart && cell.verticalMerge() == VerticalMerge.CONTINUE);
            if (!continued) {
                break;
            }
            span++;
        }
        return span;
    }

    private record RowHeight(Length height, TableRowHeightRule rule, boolean isHeader) {}

    /** The height of a table row. */
    private static RowHeight readRowHeight(XElement tr) {
        XElement trPr = tr.element(w("trPr"));
        boolean isHeader = child(trPr, "tblHeader") != null;

        Length height = null;
        TableRowHeightRule rule = TableRowHeightRule.AUTO;
        XElement trHeight = child(trPr, "trHeight");
        if (trHeight != null) {
            Long twips = integerLong(trHeight.attributeValue(w("val")));
            if (twips != null && twips > 0) {
                height = Length.fromPoints(twips / 20.0);
            }

            String hRule = trHeight.attributeValue(w("hRule"));
            rule = "exact".equals(hRule) ? TableRowHeightRule.EXACTLY : "atLeast".equals(hRule) ? TableRowHeightRule.AT_LEAST : TableRowHeightRule.AUTO;
        }
        return new RowHeight(height, rule, isHeader);
    }

    /** The vertical merge of a cell (the row span). */
    private enum VerticalMerge {
        NONE, RESTART, CONTINUE,
    }

    /** A cell of a table with its position in the grid and its own margins. */
    private record ParsedCell(TableCell cell, int gridStart, VerticalMerge verticalMerge, Length horizontal, Length vertical) {}

    private static List<ParsedCell> readTableCells(XElement tr, Map<String, NumberingDefinition> numbering, DocxResources resources, List<ReadWarning> warnings)
            throws IOException {
        List<ParsedCell> cells = new ArrayList<>();
        int column = 0;
        for (XElement tc : tr.elements(w("tc"))) {
            BlockCollector cellBlocks = new BlockCollector();
            for (XElement cellChild : tc.elements()) {
                if (isClosingParagraph(cellChild)) {
                    continue;
                }
                parseBodyElement(cellChild, cellBlocks, numbering, resources, warnings);
            }

            XElement tcPr = tc.element(w("tcPr"));
            Integer span = NetFormat.tryParseInt(wval(tcPr, "gridSpan"));
            int columnSpan = span != null && span > 1 ? Math.min(span, TableCell.MAX_SPAN) : 1;

            // In OOXML a vMerge without a value continues the merge; "restart" starts it.
            XElement vMerge = child(tcPr, "vMerge");
            String vMergeValue = wattr(vMerge, "val");
            VerticalMerge verticalMerge = vMerge == null ? VerticalMerge.NONE
                    : (vMergeValue != null ? vMergeValue : "continue").equals("restart") ? VerticalMerge.RESTART : VerticalMerge.CONTINUE;

            String vAlign = wval(tcPr, "vAlign");
            TableCellVerticalAlignment alignment = "center".equals(vAlign) ? TableCellVerticalAlignment.CENTER
                    : "bottom".equals(vAlign) ? TableCellVerticalAlignment.BOTTOM : TableCellVerticalAlignment.TOP;

            ParagraphBorders borders = readCellBorders(child(tcPr, "tcBorders"));

            TableCell cell = new TableCell(cellBlocks.toList())
                    .withColumnSpan(columnSpan)
                    .withVerticalAlignment(alignment)
                    .withBackground(readShading(child(tcPr, "shd")))
                    .withBorders(borders);

            XElement tcMar = child(tcPr, "tcMar");
            Length horizontal = null;
            Length vertical = null;
            if (tcMar != null) {
                horizontal = cellOwnSide(tcMar.element(w("left")) != null ? tcMar.element(w("left")) : tcMar.element(w("start")));
                vertical = cellOwnSide(tcMar.element(w("top")));
            }
            cells.add(new ParsedCell(cell, column, verticalMerge, horizontal, vertical));
            column += columnSpan;
        }
        return cells;
    }

    /** One side of a cell's own margin ({@code w:tcMar}); 0 is a valid margin here. */
    private static Length cellOwnSide(XElement side) {
        Long twips = integerLong(wattr(side, "w"));
        String type = wattr(side, "type");
        return twips != null && twips >= 0 && twips <= 31680 && (type == null || type.equals("dxa")) ? Length.fromPoints(twips / 20.0) : null;
    }

    /**
     * The padding of a cell from its own margins: a side equal to what the table gives is left to the table; equal axes
     * become {@code TableCell.padding}.
     */
    private static TableCell withOwnPadding(TableCell cell, Length ownHorizontal, Length ownVertical, Length tableHorizontal, Length tableVertical) {
        Length horizontal = Objects.equals(ownHorizontal, tableHorizontal) ? null : ownHorizontal;
        Length vertical = Objects.equals(ownVertical, tableVertical) ? null : ownVertical;
        if (horizontal == null && vertical == null) {
            return cell;
        }
        return Objects.equals(horizontal, vertical) ? cell.withPadding(horizontal) : cell.withPaddingHorizontal(horizontal).withPaddingVertical(vertical);
    }

    /** Reads the borders of a table cell (per side). */
    private static ParagraphBorders readCellBorders(XElement borders) {
        if (borders == null) {
            return null;
        }

        ParagraphBorder top = readCellBorder(borders.element(w("top")));
        ParagraphBorder left = readCellBorder(borders.element(w("left")));
        if (left == null) {
            left = readCellBorder(borders.element(w("start")));
        }
        ParagraphBorder bottom = readCellBorder(borders.element(w("bottom")));
        ParagraphBorder right = readCellBorder(borders.element(w("right")));
        if (right == null) {
            right = readCellBorder(borders.element(w("end")));
        }

        if (top == null && left == null && bottom == null && right == null) {
            return null;
        }
        return new ParagraphBorders().withTop(top).withLeft(left).withBottom(bottom).withRight(right);
    }

    private static ParagraphBorder readCellBorder(XElement element) {
        String value = wattr(element, "val");
        return "none".equals(value) || "nil".equals(value) ? new ParagraphBorder(BorderStyle.NONE) : readBorder(element);
    }

    private record ListKindLevel(NumberingDefinition definition, int level) {}

    private static ListKindLevel readListKind(XElement numPr, Map<String, NumberingDefinition> numbering, List<ReadWarning> warnings) {
        String numId = wval(numPr, "numId");

        // numId 0 removes the numbering (e.g. inherited from the paragraph style).
        if ("0".equals(numId)) {
            return null;
        }

        int level = 0;
        Integer parsed = NetFormat.tryParseInt(wval(numPr, "ilvl"));
        if (parsed != null && parsed >= 0) {
            level = parsed;
        }

        if (numId == null) {
            return null;
        }

        NumberingDefinition definition = numbering.get(numId);
        if (definition != null) {
            return new ListKindLevel(definition, level);
        }

        // A dangling id is not a list: the paragraph is read without a marker and reported.
        warnings.add(new ReadWarning("DOCX: the numbering id '" + numId + "' has no definition; the list is read as text."));
        return null;
    }

    private static Map<String, NumberingDefinition> readNumbering(ZipReader zip) throws IOException {
        XElement numbering = readXml(zip, DocxConstants.NUMBERING_PART);
        if (numbering == null) {
            return new LinkedHashMap<>();
        }

        // abstractNumId → levels. Every level has its own format, start value and number formatting (AJ04).
        Map<String, List<NumberingLevel>> levelsByAbstractId = new HashMap<>();
        for (XElement entry : numbering.elements(w("abstractNum"))) {
            // Word uses nine levels; a malformed definition with more keeps the first nine.
            List<NumberingLevel> levels = new ArrayList<>();
            for (XElement lvl : entry.elements(w("lvl"))) {
                if (levels.size() == NumberingDefinition.MAX_LEVELS) {
                    break;
                }
                levels.add(readNumberingLevel(lvl));
            }
            if (levels.isEmpty()) {
                levels.add(new NumberingLevel());
            }
            String abstractNumId = wattr(entry, "abstractNumId");
            levelsByAbstractId.put(abstractNumId != null ? abstractNumId : "", levels);
        }

        Set<String> usedNames = new HashSet<>();
        Map<String, NumberingDefinition> result = new LinkedHashMap<>();
        int fallback = 0;
        for (XElement num : numbering.elements(w("num"))) {
            String numId = wattr(num, "numId");
            numId = numId != null ? numId : "";

            // Duplicate numId entries: the first wins instead of aborting the read.
            if (result.containsKey(numId)) {
                continue;
            }

            String abstractId = wval(num, "abstractNumId");
            List<NumberingLevel> abstractLevels = levelsByAbstractId.get(abstractId != null ? abstractId : "");
            List<NumberingLevel> levels = abstractLevels != null ? new ArrayList<>(abstractLevels) : new ArrayList<>(List.of(new NumberingLevel()));
            applyLevelOverrides(num, levels);

            String name = "Numbering" + numId;
            if (!NumberingDefinition.isNcName(name) || !usedNames.add(name)) {
                do {
                    name = "Numbering" + (++fallback);
                } while (!usedNames.add(name));
            }

            result.put(numId, new NumberingDefinition(name, levels));
        }
        return result;
    }

    /** The text effects of a run: null when none of the four properties is present. */
    private static TextEffects effectsOf(XElement rPr) {
        if (rPr == null) {
            return null;
        }

        boolean found = false;
        TextEffects effects = TextEffects.NONE;
        String[] names = { "outline", "shadow", "emboss", "imprint" };
        TextEffects[] flags = { TextEffects.OUTLINE, TextEffects.SHADOW, TextEffects.EMBOSS, TextEffects.ENGRAVE };
        for (int i = 0; i < names.length; i++) {
            XElement element = rPr.element(w(names[i]));
            if (element != null) {
                found = true;
                if (isOn(element)) {
                    effects = effects.or(flags[i]);
                }
            }
        }
        return found ? effects : null;
    }

    /** Reads one {@code w:lvl} of a numbering definition. */
    private static NumberingLevel readNumberingLevel(XElement level) {
        String numberFormat = wval(level, "numFmt");
        boolean isBullet = "bullet".equals(numberFormat);

        // AJ04: the color and the weight of the number (the run properties of the level).
        XElement levelProperties = level.element(w("rPr"));
        String suffix = wval(level, "suff");
        return new NumberingLevel()
                .withKind(isBullet ? ListKind.BULLET : ListKind.NUMBER)
                .withFormat(isBullet ? ListNumberFormat.DECIMAL : numberFormatOf(numberFormat))
                .withStart(numberOf(level.element(w("start"))))
                .withSuffix("space".equals(suffix) ? ListSuffix.SPACE : "nothing".equals(suffix) ? ListSuffix.NOTHING : ListSuffix.TAB)
                .withNumberColor(parseHexColor(wval(levelProperties, "color")))
                .withNumberBold(child(levelProperties, "b") != null && isOn(child(levelProperties, "b")));
    }

    /**
     * Applies {@code w:lvlOverride} of a {@code w:num}: a restarted level ({@code w:startOverride}) or a fully
     * overridden level ({@code w:lvl}), so a list can restart without a new definition.
     */
    private static void applyLevelOverrides(XElement num, List<NumberingLevel> levels) {
        for (XElement over : num.elements(w("lvlOverride"))) {
            Integer ilvl = NetFormat.tryParseInt(wattr(over, "ilvl"));
            if (ilvl == null || ilvl < 0 || ilvl >= NumberingDefinition.MAX_LEVELS) {
                continue;
            }

            XElement level = over.element(w("lvl"));
            XElement start = over.element(w("startOverride"));
            if (level == null && start == null) {
                continue;
            }

            while (levels.size() <= ilvl) {
                levels.add(levels.get(levels.size() - 1));
            }

            levels.set(ilvl, level == null ? levels.get(ilvl).withStart(numberOf(start)) : readNumberingLevel(level));
        }
    }

    /** An optional integer value element ({@code w:start}, {@code w:startOverride}). */
    private static int numberOf(XElement element) {
        Integer value = NetFormat.tryParseInt(wattr(element, "val"));
        return value != null && value >= 1 ? value : 1;
    }

    /** The number format of a list level (AC01). */
    private static ListNumberFormat numberFormatOf(String value) {
        if (value == null) {
            return ListNumberFormat.DECIMAL;
        }
        return switch (value) {
            case "upperRoman" -> ListNumberFormat.UPPER_ROMAN;
            case "lowerRoman" -> ListNumberFormat.LOWER_ROMAN;
            case "upperLetter" -> ListNumberFormat.UPPER_LETTER;
            case "lowerLetter" -> ListNumberFormat.LOWER_LETTER;
            default -> ListNumberFormat.DECIMAL;
        };
    }

    private static SectionProps parseSectionProperties(XElement sectPr) {
        XElement pgSz = sectPr.element(w("pgSz"));
        double width = parseTwips(wattr(pgSz, "w"), PageSize.A4.width().points());
        double height = parseTwips(wattr(pgSz, "h"), PageSize.A4.height().points());
        String orient = wattr(pgSz, "orient");

        // Word allows negative top/bottom margins; the model does not, so they are clamped. A missing or invalid page
        // size falls back to A4.
        XElement pgMar = sectPr.element(w("pgMar"));
        PageMargins margin = new PageMargins(
                Length.fromPoints(Math.abs(parseTwips(wattr(pgMar, "top"), 72))),
                Length.fromPoints(Math.max(0, parseTwips(wattr(pgMar, "right"), 72))),
                Length.fromPoints(Math.abs(parseTwips(wattr(pgMar, "bottom"), 72))),
                Length.fromPoints(Math.max(0, parseTwips(wattr(pgMar, "left"), 72))));
        if (width <= 0 || height <= 0) {
            width = PageSize.A4.width().points();
            height = PageSize.A4.height().points();
        }

        XElement titlePg = sectPr.element(w("titlePg"));
        boolean titlePage = titlePg != null && isOn(titlePg);
        return new SectionProps(
                new PageSize(Length.fromPoints(width), Length.fromPoints(height)),
                margin,
                "landscape".equals(orient) ? PageOrientation.LANDSCAPE : PageOrientation.PORTRAIT,
                bandReference(sectPr, "headerReference", "default"),
                bandReference(sectPr, "footerReference", "default"),
                // Word uses the first-page bands only with w:titlePg.
                titlePage ? bandReference(sectPr, "headerReference", "first") : null,
                titlePage ? bandReference(sectPr, "footerReference", "first") : null,
                bandReference(sectPr, "headerReference", "even"),
                bandReference(sectPr, "footerReference", "even"),
                readColumns(sectPr),
                readStartType(sectPr),
                readPageBorders(sectPr),
                bandDistance(pgMar, "header"),
                bandDistance(pgMar, "footer"));
    }

    /** The header or footer distance of {@code w:pgMar}; null for a missing value or Word's default 0.5 in. */
    private static Length bandDistance(XElement pgMar, String name) {
        Long twips = integerLong(wattr(pgMar, name));
        return twips != null && twips >= 0 && twips != 720 ? Length.fromPoints(twips / 20.0) : null;
    }

    /** Reads the page border of a section ({@code w:pgBorders}, AJ05). */
    private static PageBorders readPageBorders(XElement sectPr) {
        XElement borders = sectPr.element(w("pgBorders"));
        if (borders == null) {
            return null;
        }

        ParagraphBorder top = readBorder(borders.element(w("top")));
        ParagraphBorder left = readBorder(borders.element(w("left")));
        ParagraphBorder bottom = readBorder(borders.element(w("bottom")));
        ParagraphBorder right = readBorder(borders.element(w("right")));
        if (top == null && left == null && bottom == null && right == null) {
            return null;
        }

        String space = wattr(borders.element(w("top")), "space");
        if (space == null) {
            space = wattr(borders.element(w("left")), "space");
        }
        Integer points = NetFormat.tryParseInt(space);
        return new PageBorders().withTop(top).withLeft(left).withBottom(bottom).withRight(right)
                .withOffset(points != null ? Length.fromPoints(points) : null);
    }

    /** Reads the break type of a section ({@code w:type}). */
    private static SectionStartType readStartType(XElement sectPr) {
        String value = wval(sectPr, "type");
        if (value == null) {
            return SectionStartType.NEXT_PAGE;
        }
        return switch (value) {
            case "continuous" -> SectionStartType.CONTINUOUS;
            case "oddPage" -> SectionStartType.ODD_PAGE;
            case "evenPage" -> SectionStartType.EVEN_PAGE;
            default -> SectionStartType.NEXT_PAGE;
        };
    }

    /** Reads the number of text columns of a section (AC01). */
    private static Integer readColumns(XElement sectPr) {
        Integer count = NetFormat.tryParseInt(wattr(sectPr.element(w("cols")), "num"));
        if (count == null || count < 1) {
            return null;
        }
        return count > 1 ? count : null;
    }

    /** The relationship id of a header/footer reference of the given type. */
    private static String bandReference(XElement sectPr, String elementName, String type) {
        for (XElement reference : sectPr.elements(w(elementName))) {
            String referenceType = reference.attributeValue(w("type"));
            if ((referenceType != null ? referenceType : "default").equals(type)) {
                return reference.attributeValue(R.name("id"));
            }
        }
        return null;
    }

    /** Twips to points; fallback if no valid value is present. */
    private static double parseTwips(String value, double fallbackPoints) {
        Double twips = integerDouble(value);
        return twips != null ? twips / 20.0 : fallbackPoints;
    }

    /** The colors of the Office theme; the theme part of the file overrides them. */
    private static Map<String, String> readThemeColors(ZipReader zip) {
        Map<String, String> colors = new HashMap<>(Map.ofEntries(
                Map.entry("dk1", "000000"), Map.entry("lt1", "FFFFFF"), Map.entry("dk2", "44546A"), Map.entry("lt2", "E7E6E6"),
                Map.entry("accent1", "4472C4"), Map.entry("accent2", "ED7D31"), Map.entry("accent3", "A5A5A5"), Map.entry("accent4", "FFC000"),
                Map.entry("accent5", "5B9BD5"), Map.entry("accent6", "70AD47"), Map.entry("hlink", "0563C1"), Map.entry("folHlink", "954F72")));
        try {
            XElement theme = readXml(zip, "word/theme/theme1.xml");
            List<XElement> schemes = theme != null ? theme.descendants(A.name("clrScheme")) : List.of();
            if (!schemes.isEmpty()) {
                for (XElement entry : schemes.get(0).elements()) {
                    XElement srgb = entry.element(A.name("srgbClr"));
                    XElement sys = entry.element(A.name("sysClr"));
                    String rgb = srgb != null ? srgb.attributeValue(XName.of("val")) : null;
                    if (rgb == null && sys != null) {
                        rgb = sys.attributeValue(XName.of("lastClr"));
                    }
                    if (rgb != null && rgb.length() == 6 && isHex(rgb)) {
                        colors.put(entry.name().localName(), rgb.toUpperCase(Locale.ROOT));
                    }
                }
            }
        } catch (XmlException | IOException exception) {
            // A broken theme part: the Office defaults stay.
        }
        return colors;
    }

    private static XElement readXml(ZipReader zip, String part) throws IOException {
        ZipReader.Entry entry = zip.entry(part);
        if (entry == null) {
            return null;
        }
        try (InputStream stream = ReaderGuard.openBounded(entry)) {
            return ReaderGuard.loadXml(stream).root();
        }
    }

    private record SectionProps(PageSize pageSize, PageMargins margins, PageOrientation orientation, String headerReference, String footerReference,
            String firstHeaderReference, String firstFooterReference, String evenHeaderReference, String evenFooterReference, Integer textColumns,
            SectionStartType startType, PageBorders pageBorders, Length headerDistance, Length footerDistance) {}

    /**
     * Collects blocks and combines consecutive list items of the same numbering into one list. The level of an item
     * ({@code w:ilvl}) opens a nested list inside the item of the level above.
     */
    private static final class BlockCollector {
        private final List<Block> blocks = new ArrayList<>();

        /** The open lists by nesting position. */
        private final List<OpenList> open = new ArrayList<>();

        /** An open list: its items, its nesting position and its level in the numbering. */
        private record OpenList(NumberingDefinition definition, int level, int sourceLevel, List<List<Block>> items) {}

        void add(Block block) {
            closeLevels(0);
            blocks.add(block);
        }

        /**
         * Adds a list item. The level is the depth of the item inside the numbering; the items of a deeper level become a
         * nested list inside the last item of the level above.
         */
        void addListItem(NumberingDefinition definition, int level, ListItem item) {
            // A level deeper than the open ones has no parent: it becomes the next level.
            int target = Math.min(level, open.size());

            // The levels below the item end here.
            closeLevels(target + 1);

            if (open.size() > target && open.get(target).definition().name().equals(definition.name())) {
                open.get(target).items().add(new ArrayList<>(item.blocks()));
                return;
            }

            // A different numbering at the level: the list of the level ends here.
            closeLevels(target);

            OpenList list = new OpenList(definition, target, level, new ArrayList<>());
            list.items().add(new ArrayList<>(item.blocks()));
            open.add(list);
        }

        List<Block> toList() {
            closeLevels(0);
            return blocks;
        }

        /**
         * Closes the levels from the given one on: their lists become nested lists inside the last item of the level
         * above, the outermost one a block of its own.
         */
        private void closeLevels(int from) {
            while (open.size() > from) {
                OpenList list = open.remove(open.size() - 1);

                List<ListItem> items = new ArrayList<>();
                for (List<Block> item : list.items()) {
                    items.add(new ListItem(item));
                }
                // w:ilvl selects the level; keep it as the minimum nesting depth.
                ListBlock block = new ListBlock(list.definition().name(), items)
                        .withNestingLevel(Math.clamp(list.sourceLevel() + 1, 1, ListBlock.MAX_NESTING_LEVEL));

                if (list.level() == 0 || open.isEmpty()) {
                    blocks.add(block);
                    continue;
                }

                // The nested list belongs to the last item of the list above.
                OpenList parent = open.get(open.size() - 1);
                if (parent.items().isEmpty()) {
                    blocks.add(block);
                    continue;
                }

                parent.items().get(parent.items().size() - 1).add(block);
            }
        }
    }
}
