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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

            // A Flat OPC file (one XML file, ADR-0053) is read as the package it describes, which is also the source.
            if (DocxFlatOpc.isXml(sourcePackage)) {
                sourcePackage = DocxFlatOpc.toPackage(sourcePackage);
            }

            // OF-E01: an encrypted DOCX is a compound file; the package inside it is the source.
            if (DocxAgileEncryption.isEncrypted(sourcePackage)) {
                if (options.password() == null || options.password().isEmpty()) {
                    throw new DocumentValidationException("The DOCX is encrypted; a password is required.");
                }
                sourcePackage = DocxAgileEncryption.decrypt(sourcePackage, options.password());
            }

            ZipReader zip = new ZipReader(sourcePackage);
            if (DocxStrict.isStrict(zip)) {
                sourcePackage = DocxStrict.toTransitional(sourcePackage);
                zip = new ZipReader(sourcePackage);
            }
            WarningList warnings = new WarningList();
            PortableDocument document = parse(zip, warnings, sourcePackage, options.keepMacros());
            SourcePreservation.markPristine(document);
            return ReadResult.of(document, warnings);
        });
    }

    private static PortableDocument parse(ZipReader zip, WarningList warnings, byte[] sourcePackage, boolean keepMacros) throws IOException {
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
        resources.numbering = numbering;
        resources.defaultFontSize = readDocumentDefaults(stylesPart).fontSize();
        resources.tableStyles = readTableStyles(stylesPart);
        resources.defaultParagraphStyleId = defaultStyleId(stylesPart, "paragraph", paragraphLinks);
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
                .withDefaults(readDocumentDefaults(stylesPart).withAddParagraphSpacing(addsParagraphSpacing(readXml(zip, DocxConstants.SETTINGS_PART))))
                // Level indents that are both the defaults are left unset in the model (null means the default; our writer
                // always states them). The items were read against the levels as written (itemStyle).
                .withNumbering(numbering.values().stream().map(DocxDocumentReader::withoutDefaultIndents).toList())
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
        private Boolean evenAndOddHeaders;
        /** Paragraph style id → heading level 1–6 (from styles.xml). */
        Map<String, Integer> headingStyles = Map.of();
        /** The numbering definitions (numbering.xml), for the lists inside text boxes. */
        Map<String, NumberingDefinition> numbering = Map.of();
        /** The media budget of this read. */
        final ReaderGuard.MediaBudget media;
        /** The chart point budget of this read. */
        final ReaderGuard.ChartBudget charts;
        /** The table styles of the document (style id → style). */
        Map<String, TableStyle> tableStyles = Map.of();
        /** The paragraph defaults ({@code w:docDefaults/w:pPrDefault}), the root of the inheritance. */
        XElement paragraphDefaults;
        Length defaultFontSize = DocumentDefaults.DEFAULT.fontSize();
        /** The id of the default paragraph style ({@code w:default="1"}, usually Normal): a paragraph without {@code w:pStyle} has its formatting. */
        String defaultParagraphStyleId;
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
            this.evenAndOddHeaders = other.evenAndOddHeaders;
            this.headingStyles = other.headingStyles;
            this.numbering = other.numbering;
            this.media = other.media;
            this.charts = other.charts;
            this.tableStyles = other.tableStyles;
            this.paragraphDefaults = other.paragraphDefaults;
            this.defaultFontSize = other.defaultFontSize;
            this.defaultParagraphStyleId = other.defaultParagraphStyleId;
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

        /** Whether the settings turn on different bands for even pages ({@code w:evenAndOddHeaders}); Word ignores the even bands otherwise. */
        boolean evenAndOddHeaders() throws IOException {
            if (evenAndOddHeaders == null) {
                XElement settings = readXml(zip, DocxConstants.SETTINGS_PART);
                XElement setting = settings != null ? settings.element(W.name("evenAndOddHeaders")) : null;
                evenAndOddHeaders = setting != null && isOn(setting);
            }
            return evenAndOddHeaders;
        }
    }

    /** A note of the notes parts: endnote or footnote, and its id. */
    private record NoteKey(boolean endnote, String id) {}

    /** An on/off value that is on: missing, or "1", "true" or "on". */
    private static boolean isOnValue(String value) {
        return value == null || value.equals("1") || value.equals("true") || value.equals("on");
    }

    /**
     * Whether the document's settings say the spaces between paragraphs add up ({@code w:doNotUseHTMLParagraphAutoSpacing}
     * in {@code w:compat}); without it Word uses the larger of the two.
     */
    private static boolean addsParagraphSpacing(XElement settings) {
        XElement setting = child(child(settings, "compat"), "doNotUseHTMLParagraphAutoSpacing");
        return setting != null && isOnValue(setting.attributeValue(w("val")));
    }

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

    /**
     * The id of the default style of one kind ({@code w:default="1"}, ISO/IEC 29500-1 17.7.4.17), or null when the document
     * marks none or the marked style is not among {@code links}. Several marked: the first one.
     */
    private static String defaultStyleId(XElement styles, String type, Map<String, StyleLink> links) {
        if (styles == null) {
            return null;
        }
        for (XElement style : styles.elements(w("style"))) {
            String marked = wattr(style, "default");
            String id = wattr(style, "styleId");
            if (type.equals(wattr(style, "type")) && marked != null && isOnValue(marked) && id != null && !id.isEmpty() && links.containsKey(id)) {
                return id;
            }
        }
        return null;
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
            if (entry.getValue() != null && entry.getValue() > 0) {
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

        // 0 marks a style that states body text (Word's "TOC Heading" is based on "heading 1" with level 9): it does not
        // take the level of its base.
        return outlineLevel(child(style, "pPr"));
    }

    /** The heading level of a w:outlineLvl: 1 to 6, 0 for body text and levels Reglet has no heading for, null without one. */
    private static Integer outlineLevel(XElement pPr) {
        Integer outline = digitsInt(wval(pPr, "outlineLvl"));
        return outline == null ? null : outline >= 0 && outline <= 5 ? outline + 1 : 0;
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

        OffsetDateTime created = DocxDates.tryParse(readFirst(core, DCTERMS.name("created")), java.time.ZoneId.systemDefault());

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
    private static MacroProject readMacroProject(ZipReader zip, boolean keep, WarningList warnings) throws IOException {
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
                xml = decode(stream.readAllBytes());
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

    /** The text as {@code StreamReader} reads it: UTF-16 with a byte order mark, else UTF-8; the mark is dropped. */
    private static String decode(byte[] bytes) {
        boolean utf16 = bytes.length >= 2 && (bytes[0] == (byte) 0xFF && bytes[1] == (byte) 0xFE || bytes[0] == (byte) 0xFE && bytes[1] == (byte) 0xFF);
        String text = new String(bytes, utf16 ? StandardCharsets.UTF_16 : StandardCharsets.UTF_8);
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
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
            WarningList warnings) throws IOException {
        Map<NoteKey, Footnote> notes = new HashMap<>();
        // As in .NET, the notes are read with resources that do not know the notes yet.
        readNoteFile(zip, "word/footnotes.xml", w("footnote"), false, numbering, resources, warnings, notes);
        readNoteFile(zip, "word/endnotes.xml", w("endnote"), true, numbering, resources, warnings, notes);
        return notes;
    }

    private static void readNoteFile(ZipReader zip, String path, XName elementName, boolean endnote, Map<String, NumberingDefinition> numbering,
            DocxResources resources, WarningList warnings, Map<NoteKey, Footnote> notes) throws IOException {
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
            WarningList warnings) throws IOException {
        XElement body = documentXml.element(w("body"));
        if (body == null) {
            throw new DocumentValidationException("word/document.xml contains no w:body.");
        }

        List<Section> sections = new ArrayList<>();
        BlockCollector currentBlocks = new BlockCollector();
        SectionProps pendingSectionProps = null;
        SectionProps previousProps = null;

        // Only the last element before the body's sectPr can be the closing paragraph; checking every child was quadratic.
        List<XElement> elements = body.elements();
        XElement last = null;
        for (XElement element : elements) {
            if (!element.name().equals(w("sectPr"))) {
                last = element;
            }
        }
        XElement closing = last != null && isBodyClosingParagraph(last) ? last : null;

        for (XElement child : withTablesOfContents(elements)) {
            Cancellation.check();

            if (child.name().equals(w("sectPr"))) {
                pendingSectionProps = parseSectionProperties(child);
                break; // The body-level sectPr comes last.
            }

            XElement boundarySectPr = child.name().equals(w("p")) ? child(child(child, "pPr"), "sectPr") : null;
            if (boundarySectPr != null) {
                // The paragraph with the section end may itself carry text.
                parseParagraph(child, currentBlocks, numbering, resources, warnings);
                previousProps = inherit(parseSectionProperties(boundarySectPr), previousProps);
                sections.add(buildSection(currentBlocks.toList(), previousProps, numbering, resources, warnings));
                currentBlocks = new BlockCollector();
                continue;
            }

            if (child != closing) {
                parseBodyElement(child, currentBlocks, numbering, resources, warnings);
            }
        }

        sections.add(buildSection(currentBlocks.toList(), inherit(pendingSectionProps, previousProps), numbering, resources, warnings));
        return sections;
    }

    /**
     * A section without a band reference of a kind shows the band of the section before it (Word); an explicit reference,
     * even to an empty band, stays its own.
     */
    private static SectionProps inherit(SectionProps props, SectionProps previous) {
        if (props == null || previous == null) {
            return props;
        }
        return new SectionProps(props.pageSize(), props.margins(), props.orientation(),
                props.headerReference() != null ? props.headerReference() : previous.headerReference(),
                props.footerReference() != null ? props.footerReference() : previous.footerReference(),
                props.firstHeaderReference(), props.firstFooterReference(),
                props.evenHeaderReference() != null ? props.evenHeaderReference() : previous.evenHeaderReference(),
                props.evenFooterReference() != null ? props.evenFooterReference() : previous.evenFooterReference(),
                props.textColumns(), props.startType(), props.pageBorders(), props.headerDistance(), props.footerDistance(),
                props.pageNumberStart(), props.pageNumberFormat());
    }

    private static Section buildSection(List<Block> blocks, SectionProps props, Map<String, NumberingDefinition> numbering, DocxResources resources,
            WarningList warnings) throws IOException {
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
                    // Without w:evenAndOddHeaders Word shows the default bands on even pages too.
                    .withEvenHeader(resources.evenAndOddHeaders() ? readBand(props.evenHeaderReference(), numbering, resources, warnings, false) : null)
                    .withEvenFooter(resources.evenAndOddHeaders() ? readBand(props.evenFooterReference(), numbering, resources, warnings, false) : null)
                    .withTextColumns(props.textColumns())
                    .withStartType(props.startType())
                    .withPageBorders(props.pageBorders())
                    .withHeaderDistance(props.headerDistance())
                    .withFooterDistance(props.footerDistance())
                    .withPageNumberStart(props.pageNumberStart())
                    .withPageNumberFormat(props.pageNumberFormat());
        }
        return section;
    }

    /** Reads a header/footer part referenced by a sectPr relationship (phase AC). */
    private static HeaderFooter readBand(String relationshipId, Map<String, NumberingDefinition> numbering, DocxResources resources,
            WarningList warnings, boolean keepEmpty) throws IOException {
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
            WarningList warnings) throws IOException {
        ReaderGuard.ensureStack();
        if (element.name().equals(w("p"))) {
            parseParagraph(element, blocks, numbering, resources, warnings);
        } else if (element.name().equals(w("tbl"))) {
            blocks.add(readTable(element, numbering, resources, warnings));
        } else if (element.name().equals(w("sdt")) && element.element(w("sdtContent")) != null) {
            for (XElement child : withTablesOfContents(element.element(w("sdtContent")).elements())) {
                parseBodyElement(child, blocks, numbering, resources, warnings);
            }
        } else if (element.name().equals(TOC_GROUP)) {
            readTableOfContents(element, blocks, numbering, resources, warnings);
        } else if (element.name().equals(w("customXml"))) {
            for (XElement child : element.elements()) {
                parseBodyElement(child, blocks, numbering, resources, warnings);
            }
        }
    }

    /** The element that holds the paragraphs of a table of contents field ({@link #withTablesOfContents}). */
    private static final XName TOC_GROUP = XName.of("urn:reglet:docx-reader", "table-of-contents");

    /**
     * The elements with the paragraphs of a {@code TOC} field that runs over several paragraphs (as Word writes one: it
     * begins in the first entry and ends in the last) held together in one {@link #TOC_GROUP} element, so they become one
     * {@link TableOfContents} with its entries. A field that ends in its own paragraph, or one with a section break or
     * something other than paragraphs inside, stays as it is.
     */
    private static List<XElement> withTablesOfContents(List<XElement> list) {
        int[] closes = tocCloses(list);
        List<XElement> result = new ArrayList<>(list.size());
        for (int index = 0; index < list.size(); index++) {
            int end = closes[index];
            if (end > 0) {
                result.add(new XElement(TOC_GROUP, list.subList(index, end + 1).toArray()));
                index = end;
            } else {
                result.add(list.get(index));
            }
        }
        return result;
    }

    /**
     * For each paragraph that opens a {@code TOC} field, the index of the paragraph that closes it (the first after it where
     * the fields begun since are all ended and one more), when that comes before a section break or anything other than a
     * paragraph; otherwise -1. One pass: each paragraph's field count is taken once, and the open TOC fields wait in a heap
     * by the depth that closes them (a file can hold many that never close).
     */
    private static int[] tocCloses(List<XElement> list) {
        int[] closes = new int[list.size()];
        Arrays.fill(closes, -1);
        PriorityQueue<long[]> open = new PriorityQueue<>(Comparator.comparingLong(entry -> -entry[1])); // index, the depth that closes it (deepest first)
        long depth = 0; // fields begun less ended, over the paragraphs so far
        for (int index = 0; index < list.size(); index++) {
            XElement element = list.get(index);
            if (!element.name().equals(w("p")) || child(child(element, "pPr"), "sectPr") != null) {
                open.clear();
                depth = 0;
                continue;
            }

            for (XElement node : element.descendants(w("fldChar"))) {
                String type = node.attributeValue(w("fldCharType"));
                depth += "begin".equals(type) ? 1 : "end".equals(type) ? -1 : 0;
            }
            while (!open.isEmpty() && depth <= open.peek()[1]) {
                closes[(int) open.poll()[0]] = index;
            }

            if (openTocBegin(element) != null) {
                // Closed where the depth after this paragraph falls by one.
                open.add(new long[] { index, depth - 1 });
            }
        }
        return closes;
    }

    /**
     * The run (a child of the paragraph) that begins a {@code TOC} field the paragraph leaves open, when that is the only
     * field it leaves open; otherwise null.
     */
    private static XElement openTocBegin(XElement paragraph) {
        record Open(XElement run, StringBuilder code) {}
        List<Open> open = new ArrayList<>();
        for (XElement node : paragraph.descendants()) {
            if (node.name().equals(w("fldChar"))) {
                String type = node.attributeValue(w("fldCharType"));
                if ("begin".equals(type)) {
                    open.add(new Open(node.parent(), new StringBuilder()));
                } else if ("end".equals(type) && !open.isEmpty()) {
                    open.remove(open.size() - 1);
                }
            } else if (node.name().equals(w("instrText")) && !open.isEmpty()) {
                open.get(open.size() - 1).code().append(node.value());
            }
        }
        if (open.size() != 1) {
            return null;
        }
        XElement run = open.get(0).run();
        return run.parent() == paragraph && run.name().equals(w("r"))
                && DocxPackageBuilder.startsWithIgnoreCase(NetText.trim(open.get(0).code().toString()), "TOC") ? run : null;
    }

    /**
     * A {@code TOC} field over several paragraphs: its entries as the document shows them, without the field's begin, code
     * and separator (first paragraph) and its end (last paragraph), each read as a paragraph.
     */
    private static void readTableOfContents(XElement group, BlockCollector blocks, Map<String, NumberingDefinition> numbering, DocxResources resources,
            WarningList warnings) throws IOException {
        List<XElement> paragraphs = group.elements().stream().map(XElement::new).toList();
        XElement first = paragraphs.get(0);
        List<XElement> runs = List.copyOf(first.elements(w("r")));
        int begin = runs.indexOf(openTocBegin(first));
        int separate = begin;
        while (separate < runs.size() && !"separate".equals(wattr(child(runs.get(separate), "fldChar"), "fldCharType"))) {
            separate++;
        }
        boolean hasResult = separate < runs.size();
        StringBuilder code = new StringBuilder();
        for (XElement run : runs.subList(begin, separate)) {
            run.elements(w("instrText")).forEach(text -> code.append(text.value()));
        }
        for (XElement run : runs.subList(begin, hasResult ? separate + 1 : separate)) {
            run.remove();
        }

        // The field's end: the last end in the last paragraph, with its run (an end straight in the paragraph alone).
        XElement end = null;
        for (XElement node : paragraphs.get(paragraphs.size() - 1).descendants(w("fldChar"))) {
            if ("end".equals(node.attributeValue(w("fldCharType")))) {
                end = node;
            }
        }
        if (end != null) {
            (end.parent() != null && end.parent().name().equals(w("r")) ? end.parent() : end).remove();
        }

        BlockCollector collected = new BlockCollector();
        for (XElement paragraph : paragraphs) {
            parseParagraph(paragraph, collected, numbering, resources, warnings);
        }

        List<Block> read = collected.toList();
        if (!hasResult || read.stream().anyMatch(block -> !(block instanceof Paragraph))) {
            // Not entries a table of contents can hold (no result, or a list or heading inside): the paragraphs as they
            // are, without the field.
            read.forEach(blocks::add);
            return;
        }

        List<Paragraph> entries = read.stream().map(Paragraph.class::cast).filter(entry -> !entry.inlines().isEmpty()).toList();
        blocks.add(new TableOfContents().withMaxLevel(tocLevels(code.toString())).withEntries(entries.isEmpty() ? null : entries));
    }

    private static final Pattern TOC_LEVELS = Pattern.compile("\\\\o\\s*\"?\\s*\\d+\\s*-\\s*(\\d+)", Pattern.UNICODE_CHARACTER_CLASS);

    /** The deepest level of a TOC field code's {@code \o "1-3"} switch (1–6), or 3. */
    private static int tocLevels(String code) {
        Matcher match = TOC_LEVELS.matcher(code);
        Integer level = match.find() ? digitsInt(match.group(1)) : null;
        return level != null ? Math.clamp(level, 1, 6) : 3;
    }

    /**
     * Parses a paragraph and appends it to {@code blocks}: list paragraphs become list items of the currently open
     * list (or a new one), all others paragraph/heading/page-break blocks. Hard page breaks split a normal paragraph.
     */
    private static void parseParagraph(XElement p, BlockCollector blocks, Map<String, NumberingDefinition> numbering, DocxResources resources,
            WarningList warnings) throws IOException {
        XElement pPr = p.element(w("pPr"));
        // A paragraph without w:pStyle has the default paragraph style (usually Normal), as one that names it.
        String ownStyle = wval(pPr, "pStyle");
        String styleName = ownStyle != null ? ownStyle : resources.defaultParagraphStyleId;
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

            // A list item keeps the formatting of its paragraph (style and own) with the run formatting of its style; its
            // indent is the one Word lays it out with, stated against the level's (itemStyle).
            int index = Math.min(list.level(), NumberingDefinition.MAX_LEVELS - 1);
            ParagraphStyle itemStyle = itemStyle(pPr, styleName, effective, list.definition().levels().get(index), index, resources);
            if (runFormat != null) {
                itemStyle = runFormat.applyTo(itemStyle);
            }
            // Word numbers an empty list paragraph too.
            blocks.addListItem(list.definition(), list.level(),
                    !inlines.isEmpty() || isEmptyParagraph(p) ? new ListItem(new Paragraph(inlines).withStyle(itemStyle)) : new ListItem(List.of()));
            blocks.continuationLeft = ListIndents.itemLeft(list.definition().levels().get(index), index, itemStyle);
            return;
        }

        Integer level = headingLevel(styleName, pPr, resources);
        if (level != null) {
            ParagraphStyle style = runFormat != null ? runFormat.applyTo(readParagraphStyle(effective)) : readParagraphStyle(effective);
            if (styleName != null && resources.headingStyles.containsKey(styleName)) {
                // The document defines its heading style: what it leaves unset is off or zero, as in Word, not the writers'
                // heading defaults (bold, space before, kept with the next paragraph).
                style = style.withBold(style.bold() != null ? style.bold() : Boolean.FALSE)
                        .withSpaceBefore(style.spaceBefore() != null ? style.spaceBefore() : Length.ZERO)
                        .withKeepWithNext(style.keepWithNext() != null ? style.keepWithNext() : Boolean.FALSE);
            }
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

        // A further paragraph of a list item, as Word and Reglet write it: no number, the item's text indent and no
        // first-line indent of its own. It joins the item instead of following the list.
        if (blocks.inList() && blocks.continuationLeft != null && segments.size() == 1 && (!segments.get(0).isEmpty() || isEmptyParagraph(p))) {
            XElement inheritedFormat = styleName == null ? resources.paragraphDefaults : resources.paragraphStyleFormatsWithDefaults.get(styleName);
            if (inheritedFormat == null) {
                inheritedFormat = resources.paragraphDefaults;
            }
            Indent own = indentOf(child(pPr, "ind"));
            Indent inheritedIndent = indentOf(child(inheritedFormat, "ind"));
            Double left = own.left() != null ? own.left() : inheritedIndent.left();
            double first = own.firstLine() != null ? own.firstLine() : inheritedIndent.firstLine() != null ? inheritedIndent.firstLine() : 0;
            if (left != null && Math.abs(left - blocks.continuationLeft) < 0.01 && Math.abs(first) < 0.01) {
                blocks.addToLastItem(new Paragraph(segments.get(0)).withStyle(paragraphStyle.withLeftIndent(null).withFirstLineIndent(null)).withSourceStyleBase(sourceBase));
                return;
            }
        }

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

    /**
     * The paragraph formatting of a list item. Its indent is the one Word lays the paragraph out with: the paragraph's own
     * {@code w:ind} over the numbering level's over the paragraph style's, attribute by attribute (ISO/IEC 29500-1, 17.9.23).
     * The model states it against the level's indent ({@link ListIndents}): the left indent as what the item adds to the
     * level's, the first-line indent only when it differs from the level's. Spacing that the style's
     * {@code w:contextualSpacing} takes away between list paragraphs is left to the writers' list spacing; a zero stays.
     */
    private static ParagraphStyle itemStyle(XElement pPr, String styleName, XElement effective, NumberingLevel level, int index, DocxResources resources) {
        ParagraphStyle style = readParagraphStyle(effective);
        XElement inherited = styleName == null ? null : resources.paragraphStyleFormatsWithDefaults.get(styleName);
        Indent styleIndent = indentOf(child(inherited != null ? inherited : resources.paragraphDefaults, "ind"));
        Indent own = indentOf(child(pPr, "ind"));
        double left = own.left() != null ? own.left()
                : level.leftIndent() != null ? level.leftIndent().points()
                : styleIndent.left() != null ? styleIndent.left() : 0;
        double first = own.firstLine() != null ? own.firstLine()
                : level.firstLineIndent() != null ? level.firstLineIndent().points()
                : styleIndent.firstLine() != null ? styleIndent.firstLine() : 0;
        double added = left - ListIndents.left(level, index);
        style = style.withLeftIndent(Math.abs(added) < 0.01 ? null : Length.fromPoints(added))
                .withFirstLineIndent(Math.abs(first - ListIndents.firstLine(level)) < 0.01 ? null : Length.fromPoints(first));

        XElement contextual = child(effective, "contextualSpacing");
        if (contextual != null && isOn(contextual)) {
            // A zero stays: there is nothing for the contextual spacing to take away, and unset would let a writer put its
            // default spacing there.
            style = style.withSpaceBefore(style.spaceBefore() != null && style.spaceBefore().points() == 0 ? style.spaceBefore() : null)
                    .withSpaceAfter(style.spaceAfter() != null && style.spaceAfter().points() == 0 ? style.spaceAfter() : null);
        }
        return style;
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
        // The paragraph's own outline level comes before its style's, as in Word.
        Integer direct = outlineLevel(pPr);
        if (direct != null) {
            return direct > 0 ? direct : null;
        }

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

        return null;
    }

    /** Joins the pieces of a paragraph that cannot carry a page break. */
    private static List<Inline> merge(List<List<Inline>> segments, WarningList warnings) {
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
    private static void warn(WarningList warnings, String message) {
        warnings.addOnce(message);
    }

    /**
     * Reads the inline content of a paragraph (text, formatting, fields, tab, line break). Runs in hyperlinks,
     * insertions, content controls and simple fields are read along; deleted text is not. The result is the pieces
     * between hard page breaks.
     */
    private static final class InlineReader {
        private static final XNamespace WPS = XNamespace.get(DocxConstants.WORDPROCESSING_SHAPE_NAMESPACE);
        private static final XNamespace WPG = XNamespace.get(DocxConstants.WORDPROCESSING_GROUP_NAMESPACE);
        private static final XNamespace WPC = XNamespace.get(DocxConstants.WORDPROCESSING_CANVAS_NAMESPACE);
        private static final XNamespace VML = XNamespace.get("urn:schemas-microsoft-com:vml");
        private static final XNamespace VML_WORD = XNamespace.get("urn:schemas-microsoft-com:office:word");
        private static final int MAX_GROUP_DEPTH = 32;
        private static final XNamespace MC = XNamespace.get("http://schemas.openxmlformats.org/markup-compatibility/2006");
        private static final XNamespace MATH = XNamespace.get(DocxMath.MATH_NAMESPACE);

        private final DocxResources resources;
        private final WarningList warnings;
        private final boolean inlineImages;
        private final List<List<Inline>> segments = new ArrayList<>(List.of(new ArrayList<>()));

        /** Images found while reading (block level; hoisted by the caller). */
        final List<Block> images = new ArrayList<>();

        /** The {@code wp:inline} pictures, also kept at their place in the text as {@link InlineImage}. */
        final Set<ImageBlock> inLine = Collections.newSetFromMap(new IdentityHashMap<>());

        // Open complex fields (fldChar begin … separate … end).
        private final Deque<FieldState> fields = new ArrayDeque<>();

        InlineReader(DocxResources resources, WarningList warnings, boolean inlineImages) {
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
                            last().add(inline instanceof Field field ? new Field(field.instruction(), limitedResult(child.value()))
                                    : inline instanceof PageRefField pageRef && !child.value().isEmpty() ? pageRef.withResult(limitedResult(child.value()))
                                    : inline);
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
                    String lock = child.attributeValue(w("fldLock"));
                    handleFieldChar(child.attributeValue(w("fldCharType")), "1".equals(lock) || "true".equals(lock) || "on".equals(lock));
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
                    if (!(name.equals(w("object")) ? readEmbeddedObject(child) : readVmlTextBox(child))) {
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

        private void handleFieldChar(String type, boolean locked) {
            if ("begin".equals(type)) {
                FieldState state = new FieldState();
                state.locked = locked;
                fields.push(state);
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
                    List<Inline> segment = segments.get(field.locationSegment);
                    String result = field.inResult ? field.result.toString() : null;
                    Inline current = segment.get(field.locationIndex);
                    if (current instanceof PageRefField pageRef) {
                        segment.set(field.locationIndex, pageRef.withResult(result == null || result.isEmpty() ? null : result));
                    } else if (current instanceof DateField
                            && (result == null || result.isEmpty() || !(field.locked || keepsDate(field.instruction.toString())))) {
                        // DATE is today's date when Word opens the document; a locked one, and the creation and save dates,
                        // keep the date they show (a date field has no stored value of its own).
                    } else {
                        segment.set(field.locationIndex, new Field(NetText.trim(field.instruction.toString()), result));
                    }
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
                // (a page reference keeps its cached page number as well)
                // (a page reference keeps its cached page number as well, a date field the date it shows)
                field.general = inline instanceof Field || inline instanceof PageRefField || inline instanceof DateField;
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
                        // A GIF, BMP or TIFF preview becomes PNG, an EMF or WMF one SVG; the bytes decide the type.
                        ImageReading.Picture picture = bytes.length > 0
                                ? ImageReading.forReading(bytes, previewType, "DOCX", previewPath, message -> warn(warnings, message), resources.media) : null;
                        preview = picture != null ? new ImageBlock(picture.data(), picture.type()) : null;
                    } catch (DocumentValidationException exception) {
                        warn(warnings, "DOCX: the preview of the embedded object '" + label + "' exceeds the size limit and is dropped.");
                    }
                } else {
                    warn(warnings, "DOCX: the preview of the embedded object '" + label + "' is not a picture that can be read and is dropped.");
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

        /** A creation or save date shows a date of the document, not today's. */
        private static boolean keepsDate(String instruction) {
            String trimmed = instruction.stripLeading();
            return trimmed.regionMatches(true, 0, "CREATEDATE", 0, 10) || trimmed.regionMatches(true, 0, "SAVEDATE", 0, 8);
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
                    return new DateField().withFormat(datePictureOf(instruction));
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

        private static final Pattern DATE_PICTURE_SWITCH = Pattern.compile("\\\\@\\s*(?:\"([^\"]*)\"|(\\S+))", Pattern.UNICODE_CHARACTER_CLASS);

        /** The date picture of a date field code ({@code \@ "M/d/yy"}), or null. */
        private static String datePictureOf(String instruction) {
            Matcher match = DATE_PICTURE_SWITCH.matcher(instruction);
            if (!match.find()) {
                return null;
            }
            String picture = match.group(1) != null ? match.group(1) : match.group(2);
            return !picture.isEmpty() && picture.length() <= DatePicture.MAX_LENGTH ? picture : null;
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
                // Converted when read (ADR-0053): rasters to PNG, metafiles to SVG; the bytes decide.
                case "gif", "bmp", "dib", "tif", "tiff", "emf", "wmf" -> ImageMediaType.PNG;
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
            for (XElement element : graphicData != null ? graphicData.elements() : List.<XElement>of()) {
                if (element.name().equals(WPG.name("wgp")) || element.name().equals(WPC.name("wpc"))) {
                    readGroup(drawing, element);
                    return;
                }
            }
            if (graphicData != null && DocxConstants.WORDPROCESSING_SHAPE_NAMESPACE.equals(graphicData.attributeValue(XName.of("uri")))) {
                XElement wsp = graphicData.element(WPS.name("wsp"));
                if (wsp != null) {
                    readShape(drawing, wsp);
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

            // The bytes decide the type: BMP, GIF and TIFF become PNG, a picture under another name is taken as it is.
            ImageReading.Picture picture = ImageReading.forReading(bytes, mediaType, "DOCX", path, message -> warn(warnings, message), resources.media);
            if (picture == null) {
                return;
            }
            bytes = picture.data();
            mediaType = picture.type();

            ImageBlock fallback = null;
            if (mediaType == ImageMediaType.SVG && svgEmbed != null && rasterEmbed != null && !rasterEmbed.equals(svgEmbed)) {
                String fallbackPath = resources.relationships.get(rasterEmbed);
                ZipReader.Entry fallbackEntry = fallbackPath != null ? resources.zip.entry(fallbackPath) : null;
                ImageMediaType fallbackType = fallbackPath != null ? mediaTypeOf(fallbackPath) : null;
                if (fallbackEntry != null && (fallbackType == ImageMediaType.PNG || fallbackType == ImageMediaType.JPEG)) {
                    try {
                        byte[] fallbackBytes = resources.media.read(fallbackEntry, ResourceLimits.DEFAULT.maxImageBytes());
                        ImageReading.Picture raster = fallbackBytes.length > 0
                                ? ImageReading.forReading(fallbackBytes, fallbackType, "DOCX", fallbackPath, message -> warn(warnings, message), resources.media) : null;
                        if (raster != null && raster.type() != ImageMediaType.SVG) {
                            fallback = new ImageBlock(raster.data(), raster.type());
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
            if (anchor != null && !inGroup) {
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

        private static ShapeArrowSize arrowSize(String value) {
            return "sm".equals(value) ? ShapeArrowSize.SMALL : "lg".equals(value) ? ShapeArrowSize.LARGE : ShapeArrowSize.MEDIUM;
        }

        private static ShapeArrow arrow(XElement end) {
            String type = attr(end, "type");
            return type == null ? ShapeArrow.NONE : switch (type) {
                case "triangle" -> ShapeArrow.TRIANGLE;
                case "stealth" -> ShapeArrow.STEALTH;
                case "diamond" -> ShapeArrow.DIAMOND;
                case "oval" -> ShapeArrow.OVAL;
                case "arrow" -> ShapeArrow.OPEN;
                default -> ShapeArrow.NONE;
            };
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

            // The text of a line or a custom path is its label.
            ShapeKind kind = content != null && custom == null && !"line".equals(preset) && !"straightConnector1".equals(preset) ? ShapeKind.TEXT_BOX
                : custom != null ? ShapeKind.FREEFORM : preset == null ? null : switch (preset) {
                case "rect" -> ShapeKind.RECTANGLE;
                case "roundRect" -> ShapeKind.ROUND_RECTANGLE;
                case "ellipse" -> ShapeKind.ELLIPSE;
                // A line of the model falls to the right; flipped in one direction it rises.
                case "line", "straightConnector1" -> flipped(spPr, "flipH") != flipped(spPr, "flipV")
                        && width != null && width.points() > 0 && height != null && height.points() > 0 ? ShapeKind.FREEFORM : ShapeKind.LINE;
                default -> null;
            };
            if (kind == null || width == null || height == null) {
                warn(warnings, "DOCX: the shape geometry '" + (preset != null ? preset : "custom") + "' is not mapped when reading.");
                return;
            }

            List<Block> blocks = content == null ? null : readTextBoxContent(content);

            List<ShapePathStep> steps = null;
            if (kind == ShapeKind.FREEFORM) {
                steps = custom != null ? readPath(custom, width, height) : List.of(
                        new ShapePathStep(ShapePathCommand.MOVE_TO, Length.ZERO, height), new ShapePathStep(ShapePathCommand.LINE_TO, width, Length.ZERO));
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
            // a:headEnd is the start of the path, a:tailEnd its end; a line flipped horizontally runs the other way than the model's.
            boolean marked = kind == ShapeKind.LINE || kind == ShapeKind.FREEFORM;
            XElement head = a(line, "headEnd");
            XElement tail = a(line, "tailEnd");
            ShapeArrow startArrow = marked ? arrow(head) : ShapeArrow.NONE;
            ShapeArrow endArrow = marked ? arrow(tail) : ShapeArrow.NONE;
            ShapeArrowSize[] startSize = {arrowSize(attr(head, "w")), arrowSize(attr(head, "len"))};
            ShapeArrowSize[] endSize = {arrowSize(attr(tail, "w")), arrowSize(attr(tail, "len"))};
            if (custom == null && flipped(spPr, "flipH")) {
                ShapeArrow swap = startArrow;
                startArrow = endArrow;
                endArrow = swap;
                ShapeArrowSize[] swapSize = startSize;
                startSize = endSize;
                endSize = swapSize;
            }
            Long lineEmu = integerLong(attr(line, "w"));
            Length outlineWidth = lineEmu != null && lineEmu > 0 ? Length.fromPoints(lineEmu / 12700.0) : Length.fromPoints(1);
            Long rot = integerLong(attr(a(spPr, "xfrm"), "rot"));
            double rotation = rot != null ? rot / 60000.0 : 0;
            FloatPlacement placement = imagePlacement(anchor);
            if (kind == ShapeKind.TEXT_BOX && fill.color() == null && outline.color() == null && rotation == 0 && placement.offsetX() != null
                    && "none".equals(attr(wsp.element(WPS.name("bodyPr")), "wrap"))) {
                Fitted fitted = fitUnwrapped(blocks, width, placement.offsetX().points(), placement);
                width = fitted.width();
                placement = fitted.placement();
            }
            XElement docPr = firstOf(drawing, WP.name("docPr"));
            try {
                images.add(new DrawingShape(kind, width, height, blocks, steps)
                        .withFill(fill.color())
                        .withOutline(outline.color())
                        .withOutlineWidth(outlineWidth)
                        .withDash(dash)
                        .withStartArrow(startArrow)
                        .withEndArrow(endArrow)
                        .withStartArrowWidth(startSize[0])
                        .withStartArrowLength(startSize[1])
                        .withEndArrowWidth(endSize[0])
                        .withEndArrowLength(endSize[1])
                        .withRotation(rotation)
                        .withWrap(readWrap(anchor))
                        .withOffsetX(placement.offsetX())
                        .withOffsetY(placement.offsetY())
                        .withHorizontalRelativeTo(placement.horizontalRelativeTo())
                        .withVerticalRelativeTo(placement.verticalRelativeTo())
                        .withHorizontalAlignment(placement.horizontalAlignment())
                        .withVerticalAlignment(placement.verticalAlignment())
                        .withAltText(docPr != null ? docPr.attributeValue(XName.of("descr")) : null)
                        .withTextInsets(kind == ShapeKind.TEXT_BOX ? bodyInsets(wsp.element(WPS.name("bodyPr"))) : null)
                        .withGrowsWithText(kind == ShapeKind.TEXT_BOX && wsp.element(WPS.name("bodyPr")) != null && wsp.element(WPS.name("bodyPr")).element(A.name("spAutoFit")) != null));
            } catch (IllegalArgumentException exception) {
                warn(warnings, "DOCX: a shape with an invalid size or path is not mapped when reading.");
            }
        }

        private static boolean flipped(XElement spPr, String name) {
            String value = attr(a(spPr, "xfrm"), name);
            return "1".equals(value) || "true".equals(value);
        }

        /** The place of a group's coordinates in points, seen from the top left corner of the outermost group. */
        private record GroupScale(double x, double y, double scaleX, double scaleY) {
            double left(double value) {
                return x + (value * scaleX);
            }

            double top(double value) {
                return y + (value * scaleY);
            }

            /** The scale inside a group at this place whose own coordinates start at (x, y) and span (spanX, spanY). */
            static GroupScale inside(double left, double top, double width, double height, double x, double y, double spanX, double spanY) {
                double scaleX = spanX > 0 ? width / spanX : 1;
                double scaleY = spanY > 0 ? height / spanY : 1;
                return new GroupScale(left - (x * scaleX), top - (y * scaleY), scaleX, scaleY);
            }
        }

        /**
         * Reads a group ({@code wpg:wgp}) or canvas ({@code wpc:wpc}) as a {@link PositionedArea} that stands in the text
         * flow or floats as the group does.
         */
        private void readGroup(XElement drawing, XElement group) throws IOException {
            XElement extent = firstOf(drawing, WP.name("extent"));
            Length width = readEmu(attr(extent, "cx"));
            Length height = readEmu(attr(extent, "cy"));
            if (width == null || width.points() <= 0 || height == null || height.points() <= 0) {
                warn(warnings, "DOCX: a shape group without a size is not mapped when reading.");
                return;
            }

            XElement anchor = drawing.element(WP.name("anchor"));
            String altText = attr(firstOf(drawing, WP.name("docPr")), "descr");
            ImageWrap wrap = readWrap(anchor);
            FloatPlacement placement = imagePlacement(anchor);
            int first = images.size();
            inGroup = true;
            readGroupMembers(group, GroupScale.inside(0, 0, width.points(), height.points(), 0, 0, width.points() * 12700, height.points() * 12700),
                    width, height, 0);
            inGroup = false;
            finishGroup(first, width, height, wrap, placement, altText);
        }

        private void readGroupMembers(XElement parent, GroupScale outer, Length width, Length height, int depth) throws IOException {
            GroupScale scale = outer;
            XElement xfrm = a(parent.element(WPG.name("grpSpPr")), "xfrm");
            if (xfrm != null) {
                XElement off = a(xfrm, "off");
                XElement ext = a(xfrm, "ext");
                XElement chOff = a(xfrm, "chOff") != null ? a(xfrm, "chOff") : off;
                XElement chExt = a(xfrm, "chExt") != null ? a(xfrm, "chExt") : ext;
                // The outermost group fills the drawing, whatever its own offset says.
                scale = depth == 0
                        ? GroupScale.inside(0, 0, width.points(), height.points(), number(chOff, "x"), number(chOff, "y"), number(chExt, "cx"), number(chExt, "cy"))
                        : GroupScale.inside(outer.left(number(off, "x")), outer.top(number(off, "y")), number(ext, "cx") * outer.scaleX(),
                                number(ext, "cy") * outer.scaleY(), number(chOff, "x"), number(chOff, "y"), number(chExt, "cx"), number(chExt, "cy"));
                String rotation = attr(xfrm, "rot");
                if (rotation != null && !rotation.equals("0") || flipped(parent.element(WPG.name("grpSpPr")), "flipH") || flipped(parent.element(WPG.name("grpSpPr")), "flipV")) {
                    warn(warnings, "DOCX: the rotation or flip of a shape group is not mapped when reading.");
                }
            }

            for (XElement member : parent.elements()) {
                String name = member.name().localName();
                if (member.name().equals(WPG.name("grpSp")) || member.name().equals(WPG.name("wgp"))) {
                    if (depth < MAX_GROUP_DEPTH) {
                        readGroupMembers(member, scale, width, height, depth + 1);
                    } else {
                        warn(warnings, "DOCX: shape groups nested too deep are not mapped when reading.");
                    }
                } else if (member.name().equals(WPS.name("wsp")) || name.equals("pic")) {
                    readGroupMember(member, scale);
                } else if (name.equals("graphicFrame") || name.equals("contentPart")) {
                    warn(warnings, "DOCX: a chart, ink or other object in a shape group is not mapped when reading.");
                }
            }
        }

        /** The member as a floating drawing of its own, read like any other. */
        private void readGroupMember(XElement member, GroupScale scale) throws IOException {
            XElement spPr = null;
            for (XElement element : member.elements()) {
                if (element.name().localName().equals("spPr")) {
                    spPr = element;
                    break;
                }
            }
            XElement xfrm = a(spPr, "xfrm");
            XElement off = a(xfrm, "off");
            XElement ext = a(xfrm, "ext");
            readDrawing(new XElement(w("drawing"), new XElement(WP.name("anchor"),
                    groupPosition("positionH", scale.left(number(off, "x"))),
                    groupPosition("positionV", scale.top(number(off, "y"))),
                    new XElement(WP.name("extent"),
                            new XAttribute(XName.of("cx"), toEmu(number(ext, "cx") * scale.scaleX())),
                            new XAttribute(XName.of("cy"), toEmu(number(ext, "cy") * scale.scaleY()))),
                    new XElement(A.name("graphic"), new XElement(A.name("graphicData"),
                            new XAttribute(XName.of("uri"), member.name().namespaceName()), member)))));
        }

        private static XElement groupPosition(String name, double points) {
            return new XElement(WP.name(name), new XElement(WP.name("posOffset"), toEmu(Math.max(0, points))));
        }

        private static double number(XElement element, String name) {
            Long value = integerLong(attr(element, name));
            return value != null ? value : 0;
        }

        private static long toEmu(double points) {
            return (long) Math.clamp(NetMath.round(points * 12700), -1e12, 1e12);
        }

        /** Whether the drawing being read is the member of a group: its offsets count from the group, and it has no wrapping. */
        private boolean inGroup;

        /**
         * Makes the shapes read for a group, from {@code first} on, one {@link PositionedArea}, in which a picture is the
         * content of a text box.
         */
        private void finishGroup(int first, Length width, Length height, ImageWrap wrap, FloatPlacement placement, String altText) {
            List<DrawingShape> items = new ArrayList<>();
            List<Block> read = images.subList(first, images.size());
            for (Block block : read) {
                if (block instanceof ImageBlock image) {
                    items.add(new DrawingShape(ShapeKind.TEXT_BOX, image.width() != null ? image.width() : width, image.height() != null ? image.height() : height,
                            List.of(new Paragraph(List.of(new InlineImage(image)))), null)
                            .withOffsetX(image.offsetX())
                            .withOffsetY(image.offsetY()));
                } else if (block instanceof DrawingShape shape) {
                    items.add(shape);
                }
            }
            read.clear();
            if (items.isEmpty()) {
                return;
            }

            if (items.size() > PositionedArea.MAX_ITEMS) {
                warn(warnings, "DOCX: only the first " + PositionedArea.MAX_ITEMS + " shapes of a shape group are mapped when reading.");
                items = items.subList(0, PositionedArea.MAX_ITEMS);
            }

            images.add(new PositionedArea(width, height, items)
                    .withAltText(altText)
                    .withWrap(wrap)
                    .withOffsetX(placement.offsetX())
                    .withOffsetY(placement.offsetY())
                    .withHorizontalRelativeTo(placement.horizontalRelativeTo())
                    .withVerticalRelativeTo(placement.verticalRelativeTo())
                    .withHorizontalAlignment(placement.horizontalAlignment())
                    .withVerticalAlignment(placement.verticalAlignment()));
        }

        private record Fitted(Length width, FloatPlacement placement) {}

        /**
         * Word does not break the lines of a text box with {@code wrap="none"}; they run over its edge. The model breaks and
         * clips them, so an invisible box is made wide enough for its longest paragraph, to the side its alignment leaves.
         */
        // shortcut: the width is estimated (0.75 em a character, a full em for East Asian text); measure it when a wide font loses text.
        private Fitted fitUnwrapped(List<Block> blocks, Length width, double left, FloatPlacement placement) {
            double needed = 0;
            TextAlignment alignment = TextAlignment.LEFT;
            for (Block block : blocks) {
                if (!(block instanceof Paragraph paragraph)) {
                    continue;
                }
                double text = 0;
                for (Inline inline : paragraph.inlines()) {
                    if (inline instanceof TextRun run) {
                        Length size = run.fontSize() != null ? run.fontSize()
                                : paragraph.style().fontSize() != null ? paragraph.style().fontSize() : resources.defaultFontSize;
                        text += size.points() * run.text().chars().mapToDouble(character -> character >= 0x1100 ? 1 : 0.75).sum();
                    }
                }
                if (text > needed) {
                    needed = text;
                    alignment = paragraph.style().alignment() != null ? paragraph.style().alignment() : TextAlignment.LEFT;
                }
            }

            double extra = Math.min(needed, 2000) - width.points();
            if (extra <= 0) {
                return new Fitted(width, placement);
            }

            double shift = alignment == TextAlignment.CENTER ? extra / 2 : alignment == TextAlignment.RIGHT ? extra : 0;
            // A member of a group cannot start left of it.
            shift = inGroup ? Math.min(shift, Math.max(0, left)) : shift;
            double grown = alignment == TextAlignment.CENTER ? 2 * shift : alignment == TextAlignment.RIGHT ? shift : extra;
            return new Fitted(Length.fromPoints(width.points() + grown), new FloatPlacement(placement.horizontalRelativeTo(), placement.verticalRelativeTo(),
                    placement.horizontalAlignment(), placement.verticalAlignment(), Length.fromPoints(left - shift), placement.offsetY()));
        }

        private List<Block> readTextBoxContent(XElement content) throws IOException {
            BlockCollector collector = new BlockCollector();
            for (XElement child : content.elements()) {
                parseBodyElement(child, collector, resources.numbering, resources, warnings);
            }

            TextBoxContent.Flat flat = TextBoxContent.flatten(collector.toList());
            if (flat.simplified()) {
                warn(warnings, "DOCX: a box or picture inside a text box gives its blocks when read; other content in it is not mapped.");
            }
            return flat.blocks();
        }

        private static XElement vmlText(XElement shape) {
            return child(shape.element(VML.name("textbox")), "txbxContent");
        }

        /**
         * Reads a text box as Word 2007 and older write it (VML: a shape in {@code w:pict} with {@code v:textbox}): its size,
         * position, wrapping, fill and outline, and the text boxes of a group. False for any other picture.
         */
        private boolean readVmlTextBox(XElement pict) throws IOException {
            XElement group = pict.element(VML.name("group"));
            if (group != null) {
                return readVmlGroup(pict, group);
            }

            List<XElement> vmlLines = pict.elements(VML.name("line"));
            if (vmlLines.size() == 1 && pict.elements().stream().filter(element -> element.name().namespace().equals(VML)).count() == 1) {
                return readVmlLine(pict, vmlLines.get(0));
            }

            List<XElement> shapes = pict.elements().stream().filter(element -> vmlText(element) != null).toList();
            if (shapes.size() != 1) {
                return false;
            }

            XElement shape = shapes.get(0);
            Map<String, String> style = vmlStyle(shape);
            Double width = vmlLength(style.get("width"));
            Double height = vmlLength(style.get("height"));
            if (width == null || width <= 0 || height == null || height <= 0) {
                return false;
            }

            FloatPlacement placement = vmlPlacement(pict, shape, style);
            ShapeColor fill = vmlOff(attr(shape, "filled")) ? new ShapeColor(null, true) : vmlColor(attr(shape, "fillcolor"), "white");
            ShapeColor outline = vmlOff(attr(shape, "stroked")) ? new ShapeColor(null, true) : vmlColor(attr(shape, "strokecolor"), "black");
            if (!fill.ok() || !outline.ok()) {
                warn(warnings, "DOCX: a shape color that is not a plain RGB value is not mapped when reading.");
            }

            try {
                List<Block> blocks = readTextBoxContent(vmlText(shape));
                Double weight = vmlLength(attr(shape, "strokeweight"));
                images.add(new DrawingShape(ShapeKind.TEXT_BOX, Length.fromPoints(width), Length.fromPoints(height), blocks, null)
                        .withFill(fill.color())
                        .withOutline(outline.color())
                        .withOutlineWidth(Length.fromPoints(weight != null && weight > 0 ? weight : 0.75))
                        .withTextInsets(vmlInsets(attr(shape.element(VML.name("textbox")), "inset")))
                        // mso-fit-shape-to-text sits in the style of v:textbox.
                        .withGrowsWithText(Arrays.stream(Objects.toString(attr(shape.element(VML.name("textbox")), "style"), "").replace(" ", "").split(";"))
                                .anyMatch(part -> part.equals("mso-fit-shape-to-text:t") || part.equals("mso-fit-shape-to-text:true")))
                        .withWrap(inGroup ? ImageWrap.NONE : vmlWrap(shape, style))
                        .withOffsetX(placement.offsetX())
                        .withOffsetY(placement.offsetY())
                        .withHorizontalRelativeTo(placement.horizontalRelativeTo())
                        .withVerticalRelativeTo(placement.verticalRelativeTo())
                        .withHorizontalAlignment(placement.horizontalAlignment())
                        .withVerticalAlignment(placement.verticalAlignment())
                        .withAltText(attr(shape, "alt")));
                return true;
            } catch (IllegalArgumentException exception) {
                return false;
            }
        }

        /**
         * Reads a line as Word 2007 and older write it ({@code v:line} from one point to another): its outline, dash and
         * arrowheads ({@code v:stroke}), placed by its ends. False without both ends.
         */
        private boolean readVmlLine(XElement pict, XElement line) {
            double[] from = vmlPoint(attr(line, "from") != null ? attr(line, "from") : "0,0");
            double[] to = vmlPoint(attr(line, "to") != null ? attr(line, "to") : "0,0");
            if (from == null || to == null || (from[0] == to[0] && from[1] == to[1])) {
                return false;
            }
            Map<String, String> style = vmlStyle(line);
            ShapeColor outline = vmlOff(attr(line, "stroked")) ? new ShapeColor(null, true) : vmlColor(attr(line, "strokecolor"), "black");
            if (!outline.ok()) {
                warn(warnings, "DOCX: a shape color that is not a plain RGB value is not mapped when reading.");
            }
            XElement stroke = line.element(VML.name("stroke"));
            String dashStyle = attr(stroke, "dashstyle");
            ShapeDash dash = dashStyle == null || "solid".equals(dashStyle) ? ShapeDash.SOLID
                    : "dot".equals(dashStyle) || "shortdot".equals(dashStyle) || "1 1".equals(dashStyle) ? ShapeDash.DOT : ShapeDash.DASH;

            // A line of the model falls to the right from its start; one drawn the other way swaps its ends, one that rises is a path.
            boolean backwards = to[0] < from[0] || (to[0] == from[0] && to[1] < from[1]);
            double[] start = backwards ? to : from;
            double[] end = backwards ? from : to;
            double width = Math.abs(to[0] - from[0]);
            double height = Math.abs(to[1] - from[1]);
            boolean rises = end[1] < start[1];
            List<ShapePathStep> steps = rises
                    ? List.of(new ShapePathStep(ShapePathCommand.MOVE_TO, Length.ZERO, Length.fromPoints(height)),
                            new ShapePathStep(ShapePathCommand.LINE_TO, Length.fromPoints(width), Length.ZERO))
                    : null;
            String startEnd = backwards ? "end" : "start";
            String endEnd = backwards ? "start" : "end";
            FloatPlacement placement = vmlPlacement(pict, line, style);
            boolean floating = "absolute".equals(style.get("position"));
            Double weight = vmlLength(attr(line, "strokeweight"));
            try {
                images.add(new DrawingShape(rises ? ShapeKind.FREEFORM : ShapeKind.LINE, Length.fromPoints(width), Length.fromPoints(height), null, steps)
                        .withOutline(outline.color())
                        .withOutlineWidth(Length.fromPoints(weight != null && weight > 0 ? weight : 0.75))
                        .withDash(dash)
                        .withStartArrow(vmlArrow(attr(stroke, startEnd + "arrow")))
                        .withStartArrowWidth(vmlArrowSize(attr(stroke, startEnd + "arrowwidth")))
                        .withStartArrowLength(vmlArrowSize(attr(stroke, startEnd + "arrowlength")))
                        .withEndArrow(vmlArrow(attr(stroke, endEnd + "arrow")))
                        .withEndArrowWidth(vmlArrowSize(attr(stroke, endEnd + "arrowwidth")))
                        .withEndArrowLength(vmlArrowSize(attr(stroke, endEnd + "arrowlength")))
                        .withWrap(inGroup ? ImageWrap.NONE : vmlWrap(line, style))
                        // The ends place a floating line: they count from its anchor.
                        .withOffsetX(floating ? Length.fromPoints(Math.min(from[0], to[0]) + (placement.offsetX() != null ? placement.offsetX().points() : 0)) : null)
                        .withOffsetY(floating ? Length.fromPoints(Math.min(from[1], to[1]) + (placement.offsetY() != null ? placement.offsetY().points() : 0)) : null)
                        .withHorizontalRelativeTo(placement.horizontalRelativeTo())
                        .withVerticalRelativeTo(placement.verticalRelativeTo())
                        .withAltText(attr(line, "alt")));
                return true;
            } catch (IllegalArgumentException exception) {
                return false;
            }
        }

        private static double[] vmlPoint(String value) {
            String[] parts = value.split(",");
            if (parts.length != 2) {
                return null;
            }
            Double x = vmlLength(parts[0].trim());
            Double y = vmlLength(parts[1].trim());
            return x == null || y == null ? null : new double[] {x, y};
        }

        private static ShapeArrow vmlArrow(String value) {
            return value == null ? ShapeArrow.NONE : switch (value) {
                case "block" -> ShapeArrow.TRIANGLE;
                case "classic" -> ShapeArrow.STEALTH;
                case "diamond" -> ShapeArrow.DIAMOND;
                case "oval" -> ShapeArrow.OVAL;
                case "open" -> ShapeArrow.OPEN;
                default -> ShapeArrow.NONE;
            };
        }

        private static ShapeArrowSize vmlArrowSize(String value) {
            return value == null ? ShapeArrowSize.MEDIUM : switch (value) {
                case "narrow", "short" -> ShapeArrowSize.SMALL;
                case "wide", "long" -> ShapeArrowSize.LARGE;
                default -> ShapeArrowSize.MEDIUM;
            };
        }

        private static boolean vmlOff(String value) {
            return "f".equals(value) || "false".equals(value) || "0".equals(value);
        }

        private static ImageWrap vmlWrap(XElement shape, Map<String, String> style) {
            if (!"absolute".equals(style.get("position"))) {
                return ImageWrap.NONE;
            }
            String type = attr(shape.element(VML_WORD.name("wrap")), "type");
            return switch (type != null ? type : "") {
                case "square" -> ImageWrap.SQUARE;
                case "topAndBottom" -> ImageWrap.TOP_AND_BOTTOM;
                case "tight", "through" -> ImageWrap.THROUGH;
                default -> style.getOrDefault("z-index", "").startsWith("-") ? ImageWrap.BEHIND : ImageWrap.IN_FRONT;
            };
        }

        private static FloatPlacement vmlPlacement(XElement pict, XElement shape, Map<String, String> style) {
            boolean floating = "absolute".equals(style.get("position"));

            // Word places a box in a table cell against the cell, whatever its position names, unless that is switched off.
            boolean inCell = pict.ancestors().stream().anyMatch(ancestor -> ancestor.name().equals(w("tc")))
                    && !vmlOff(shape.attributeValue(XName.of("urn:schemas-microsoft-com:office:office", "allowincell")));
            Double x = floating ? vmlLength(style.get("margin-left")) : null;
            Double y = floating ? vmlLength(style.get("margin-top")) : null;
            return new FloatPlacement(
                    switch (inCell ? "" : style.getOrDefault("mso-position-horizontal-relative", "")) {
                        case "page" -> HorizontalAnchor.PAGE;
                        case "margin" -> HorizontalAnchor.MARGIN;
                        case "char" -> HorizontalAnchor.CHARACTER;
                        default -> HorizontalAnchor.COLUMN;
                    },
                    switch (inCell ? "" : style.getOrDefault("mso-position-vertical-relative", "")) {
                        case "page" -> VerticalAnchor.PAGE;
                        case "margin" -> VerticalAnchor.MARGIN;
                        case "line" -> VerticalAnchor.LINE;
                        default -> VerticalAnchor.PARAGRAPH;
                    },
                    switch (floating ? style.getOrDefault("mso-position-horizontal", "") : "") {
                        case "left" -> HorizontalFloatAlignment.LEFT;
                        case "center" -> HorizontalFloatAlignment.CENTER;
                        case "right" -> HorizontalFloatAlignment.RIGHT;
                        default -> null;
                    },
                    switch (floating ? style.getOrDefault("mso-position-vertical", "") : "") {
                        case "top" -> VerticalFloatAlignment.TOP;
                        case "center" -> VerticalFloatAlignment.CENTER;
                        case "bottom" -> VerticalFloatAlignment.BOTTOM;
                        default -> null;
                    },
                    x != null ? Length.fromPoints(x) : null,
                    y != null ? Length.fromPoints(y) : null);
        }

        private static Map<String, String> vmlStyle(XElement shape) {
            Map<String, String> style = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            String value = attr(shape, "style");
            for (String declaration : (value != null ? value : "").split(";")) {
                int colon = declaration.indexOf(':');
                if (colon > 0) {
                    style.put(NetText.trim(declaration.substring(0, colon)), NetText.trim(declaration.substring(colon + 1)));
                }
            }
            return style;
        }

        /** Reads the text boxes of a VML group, placed as {@link #readGroup} does; other members are reported. False without any. */
        private boolean readVmlGroup(XElement pict, XElement group) throws IOException {
            Map<String, String> style = vmlStyle(group);
            Double width = vmlLength(style.get("width"));
            Double height = vmlLength(style.get("height"));
            if (width == null || width <= 0 || height == null || height <= 0) {
                return false;
            }

            int first = images.size();
            inGroup = true;
            readVmlMembers(group, vmlScale(group, 0, 0, width, height), 0);
            inGroup = false;
            if (images.size() == first) {
                return false;
            }

            finishGroup(first, Length.fromPoints(width), Length.fromPoints(height), vmlWrap(group, style), vmlPlacement(pict, group, style), attr(group, "alt"));
            return true;
        }

        private static GroupScale vmlScale(XElement element, double left, double top, double width, double height) {
            double[] origin = vmlPair(attr(element, "coordorigin"), 0);
            double[] span = vmlPair(attr(element, "coordsize"), 1000);
            return GroupScale.inside(left, top, width, height, origin[0], origin[1], span[0], span[1]);
        }

        private static double[] vmlPair(String value, double missing) {
            String[] parts = (value != null ? value : "").split(",", -1);
            return new double[] { vmlNumber(parts[0], missing), vmlNumber(parts.length > 1 ? parts[1] : null, missing) };
        }

        private static double vmlNumber(String value, double missing) {
            Double number = NetFormat.tryParseDouble(value);
            return number != null && Math.abs(number) < 1e9 ? number : missing;
        }

        private void readVmlMembers(XElement parent, GroupScale scale, int depth) throws IOException {
            for (XElement member : parent.elements()) {
                if (!member.name().namespace().equals(VML) || member.name().localName().equals("shapetype")) {
                    continue;
                }

                Map<String, String> place = vmlStyle(member);
                double left = scale.left(vmlNumber(place.get("left"), 0));
                double top = scale.top(vmlNumber(place.get("top"), 0));
                double width = vmlNumber(place.get("width"), 0) * scale.scaleX();
                double height = vmlNumber(place.get("height"), 0) * scale.scaleY();
                if (member.name().localName().equals("group") && depth < MAX_GROUP_DEPTH) {
                    readVmlMembers(member, vmlScale(member, left, top, width, height), depth + 1);
                    continue;
                }

                XElement single = new XElement(member);
                single.setAttributeValue(XName.of("style"), "position:absolute;margin-left:" + NetFormat.fixed(Math.max(0, left), 3)
                        + "pt;margin-top:" + NetFormat.fixed(Math.max(0, top), 3) + "pt;width:" + NetFormat.fixed(width, 3) + "pt;height:" + NetFormat.fixed(height, 3) + "pt");
                if (member.element(VML.name("textbox")) == null || !readVmlTextBox(new XElement(w("pict"), single))) {
                    warn(warnings, "DOCX: a shape without text in a VML group is not mapped when reading.");
                }
            }
        }

        /**
         * The insets of a text box (a:bodyPr lIns, tIns, rIns, bIns in EMU); a missing one is Word's default (0.1 in left and
         * right, 0.05 in top and bottom). An invalid value is the default too.
         */
        private static PageMargins bodyInsets(XElement bodyPr) {
            return new PageMargins(bodyInset(bodyPr, "tIns", 45720), bodyInset(bodyPr, "rIns", 91440), bodyInset(bodyPr, "bIns", 45720), bodyInset(bodyPr, "lIns", 91440));
        }

        private static Length bodyInset(XElement bodyPr, String name, long fallback) {
            Long emu = integerLong(bodyPr != null ? bodyPr.attributeValue(XName.of(name)) : null);
            return Length.fromPoints((emu != null && emu >= 0 && emu <= 51206400 ? emu : fallback) / 12700.0);
        }

        /** The insets of a VML text box (v:textbox inset: left, top, right, bottom; a missing one is the default). */
        private static PageMargins vmlInsets(String inset) {
            String[] parts = (inset != null ? inset : "").split(",", -1);
            return new PageMargins(vmlInset(parts, 1, 3.6), vmlInset(parts, 2, 7.2), vmlInset(parts, 3, 3.6), vmlInset(parts, 0, 7.2));
        }

        private static Length vmlInset(String[] parts, int index, double fallback) {
            Double points = index < parts.length ? vmlLength(parts[index].trim()) : null;
            return Length.fromPoints(points != null && points >= 0 && points <= 4032 ? points : fallback);
        }

        /** A VML length in points; a number without a unit counts pixels. */
        private static Double vmlLength(String value) {
            if (value == null || value.isEmpty()) {
                return null;
            }

            double factor = switch (value.length() < 2 ? "" : value.substring(value.length() - 2).toLowerCase(Locale.ROOT)) {
                case "pt" -> 1;
                case "in" -> 72;
                case "cm" -> 72 / 2.54;
                case "mm" -> 72 / 25.4;
                case "pc" -> 12;
                case "px" -> 0.75;
                default -> 0;
            };
            Double number = NetFormat.tryParseDouble(factor == 0 ? value : value.substring(0, value.length() - 2));
            return number != null && Math.abs(number) < 1e6 ? (Double) (number * (factor == 0 ? 0.75 : factor)) : null;
        }

        /** A VML color ("#9bbb59 [3206]", "white [3212]"): the value before the theme index; not ok for another name. */
        private static ShapeColor vmlColor(String value, String missing) {
            String name = (value != null ? value : missing).split(" ", -1)[0].toLowerCase(Locale.ROOT);
            if (name.equals("white") || name.equals("window")) {
                return new ShapeColor(Color.fromHex("FFFFFF"), true);
            }
            if (name.equals("black") || name.equals("windowtext")) {
                return new ShapeColor(Color.fromHex("000000"), true);
            }
            if (name.matches("#[0-9a-f]{3}")) {
                return new ShapeColor(Color.fromHex(name.replaceAll("[0-9a-f]", "$0$0")), true);
            }
            return name.matches("#[0-9a-f]{6}") ? new ShapeColor(Color.fromHex(name), true) : new ShapeColor(null, false);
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
            /** Whether the field is locked (w:fldLock): Word does not update it. */
            boolean locked;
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
                case "right", "end" -> TabStopAlignment.RIGHT;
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
                case "right", "end" -> TextAlignment.RIGHT;
                case "both" -> TextAlignment.JUSTIFY;
                default -> TextAlignment.LEFT;
            });
        }

        // The paragraph mark: its font and size (they set the height of an empty paragraph) and its weight (a list's number
        // has it) are modelled.
        XElement markProperties = pPr.element(w("rPr"));
        if (markProperties != null) {
            TextRun mark = readTextRun("", markProperties);
            if (mark.fontFamily() != null || mark.fontSize() != null || mark.bold() != null) {
                style = style.withMarkFontFamily(mark.fontFamily()).withMarkFontSize(mark.fontSize()).withMarkBold(mark.bold());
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

    private record Indent(Double left, Double firstLine) {}

    /**
     * The left indent and the first-line indent (negative: hanging) a {@code w:ind} sets, in points; null for one it does
     * not set. A hanging indent wins over a first-line one (ISO/IEC 29500-1, 17.3.1.12).
     */
    private static Indent indentOf(XElement ind) {
        if (ind == null) {
            return new Indent(null, null);
        }
        String left = wattr(ind, "left");
        Double hanging = tryPoints(wattr(ind, "hanging"));
        return new Indent(tryPoints(left != null ? left : wattr(ind, "start")), hanging != null ? (Double) (-hanging) : tryPoints(wattr(ind, "firstLine")));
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
    private static TableBlock readTable(XElement tbl, Map<String, NumberingDefinition> numbering, DocxResources resources, WarningList warnings)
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

        List<XElement> rowElements = tableChildren(tbl, w("tr"));
        // Every cell width "auto" outside a fixed layout: Word sizes the columns by their content, the grid is an estimate.
        List<XElement> cellWidths = new ArrayList<>();
        for (XElement tr : rowElements) {
            for (XElement tc : tableChildren(tr, w("tc"))) {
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
        Map<Integer, Integer> covered = new HashMap<>(); // grid column of a merged cell: the first row below it
        for (int rowIndex = 0; rowIndex < rowElements.size(); rowIndex++) {
            List<TableCell> cells = new ArrayList<>();
            for (ParsedCell parsed : parsedRows.get(rowIndex)) {
                if (parsed.verticalMerge() == VerticalMerge.CONTINUE && covered.getOrDefault(parsed.gridStart(), 0) > rowIndex) {
                    continue; // the cell is covered by the row span of the cell above
                }

                // A continuation without a cell above to continue starts the merge itself, as in Word.
                int rowSpan = parsed.verticalMerge() == VerticalMerge.NONE ? 1 : countRowSpan(parsedRows, rowIndex, parsed.gridStart());
                covered.put(parsed.gridStart(), rowIndex + Math.min(rowSpan, TableCell.MAX_SPAN));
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

        // The writers take a width for every column: grid columns no cell reaches are left out, and columns missing in the grid
        // get the average width (a partial set wider than the page could not be laid out).
        int columns = columnWidths != null && !columnWidths.isEmpty() ? TableLayout.logicalColumns(new TableBlock(rows)) : 0;
        if (columnWidths != null && !columnWidths.isEmpty() && columnWidths.size() != columns) {
            double sum = 0;
            for (Length each : columnWidths) {
                sum += each.points();
            }
            Length average = Length.fromPoints(sum / columnWidths.size());
            columnWidths = new ArrayList<>(columnWidths.subList(0, Math.min(columns, columnWidths.size())));
            while (columnWidths.size() < columns) {
                columnWidths.add(average);
            }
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
            for (XElement tc : tableChildren(firstRow, w("tc"))) {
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

    /** The rows of a table or the cells of a row, also those inside content controls and custom XML. */
    private static List<XElement> tableChildren(XElement parent, XName name) {
        ReaderGuard.ensureStack();
        List<XElement> result = new ArrayList<>();
        for (XElement child : parent.elements()) {
            if (child.name().equals(name)) {
                result.add(child);
            } else if (child.name().equals(w("sdt"))) {
                for (XElement content : child.elements(w("sdtContent"))) {
                    result.addAll(tableChildren(content, name));
                }
            } else if (child.name().equals(w("customXml"))) {
                result.addAll(tableChildren(child, name));
            }
        }
        return result;
    }

    /** A cell of a table with its position in the grid and its own margins. */
    private record ParsedCell(TableCell cell, int gridStart, VerticalMerge verticalMerge, Length horizontal, Length vertical) {}

    private static List<ParsedCell> readTableCells(XElement tr, Map<String, NumberingDefinition> numbering, DocxResources resources, WarningList warnings)
            throws IOException {
        List<ParsedCell> cells = new ArrayList<>();
        int column = 0;
        for (XElement tc : tableChildren(tr, w("tc"))) {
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

    private static ListKindLevel readListKind(XElement numPr, Map<String, NumberingDefinition> numbering, WarningList warnings) {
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

        // A definition that only names a numbering style (w:numStyleLink, as a list of a "list style" is written) has the
        // levels of the definition that defines that style (w:styleLink).
        Map<String, XElement> styleDefinitions = new HashMap<>();
        for (XElement entry : numbering.elements(w("abstractNum"))) {
            String styleName = wval(entry, "styleLink");
            if (styleName != null && !styleName.isEmpty() && entry.element(w("lvl")) != null) {
                styleDefinitions.putIfAbsent(styleName, entry);
            }
        }

        for (XElement entry : numbering.elements(w("abstractNum"))) {
            XElement source = entry.element(w("lvl")) == null ? styleDefinitions.getOrDefault(wval(entry, "numStyleLink"), entry) : entry;

            // Word uses nine levels; a malformed definition with more keeps the first nine.
            List<NumberingLevel> levels = new ArrayList<>();
            for (XElement lvl : source.elements(w("lvl"))) {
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
        Integer ilvl = NetFormat.tryParseInt(wattr(level, "ilvl"));
        int index = ilvl != null ? Math.clamp(ilvl, 0, NumberingDefinition.MAX_LEVELS - 1) : 0;
        String text = wval(level, "lvlText");
        XElement fonts = child(levelProperties, "rFonts");
        String font = wattr(fonts, "ascii") != null ? wattr(fonts, "ascii") : wattr(fonts, "hAnsi");
        Indent indent = indentOf(child(level.element(w("pPr")), "ind"));
        XElement legal = level.element(w("isLgl"));

        // Word 6's numbering (w:legacy, kept by documents made from old ones): with a legacyIndent the text starts at the
        // paragraph's indent as after a tab; without one it follows the number after legacySpace, with no tab, as Word lays
        // it out (though its ListLevel.TrailingCharacter reports a tab). Word takes the indents from the paragraph and its
        // style, not from legacyIndent.
        String suff = wval(level, "suff");
        ListSuffix suffix = "space".equals(suff) ? ListSuffix.SPACE : "nothing".equals(suff) ? ListSuffix.NOTHING : ListSuffix.TAB;
        XElement legacy = level.element(w("legacy"));
        if (legacy != null && wattr(legacy, "legacy") != null && isOnValue(wattr(legacy, "legacy"))) {
            Double legacyIndent = tryPoints(wattr(legacy, "legacyIndent"));
            Double legacySpace = tryPoints(wattr(legacy, "legacySpace"));
            suffix = legacyIndent != null && legacyIndent > 0 ? ListSuffix.TAB : legacySpace != null && legacySpace > 0 ? ListSuffix.SPACE : ListSuffix.NOTHING;
        }

        return new NumberingLevel()
                .withLeftIndent(indent.left() != null ? Length.fromPoints(indent.left()) : null)
                .withFirstLineIndent(indent.firstLine() != null ? Length.fromPoints(indent.firstLine()) : null)
                // The marker's text: Word's lvlText is the model's pattern ("%1.%2", "Section %1.%2"); a bullet becomes Unicode.
                .withLabel(isBullet ? ListNumbers.bulletOrNull(text, font, index) : ListNumbers.patternOrNull(text, index))
                .withLegalNumbering(!isBullet && legal != null && isOn(legal))
                .withKind(isBullet ? ListKind.BULLET : ListKind.NUMBER)
                .withFormat(isBullet ? ListNumberFormat.DECIMAL : numberFormatOf(numberFormat))
                .withStart(numberOf(level.element(w("start"))))
                .withSuffix(suffix)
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
            case "decimalZero" -> ListNumberFormat.DECIMAL_ZERO;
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
                // Word states the page as it lies; the model turns the page size for landscape.
                "landscape".equals(orient) ? new PageSize(Length.fromPoints(height), Length.fromPoints(width))
                        : new PageSize(Length.fromPoints(width), Length.fromPoints(height)),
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
                bandDistance(pgMar, "footer"),
                // The first page number; null continues the numbering.
                digitsInt(wattr(sectPr.element(w("pgNumType")), "start")),
                pageNumberFormatOf(wattr(sectPr.element(w("pgNumType")), "fmt")));
    }

    /** A numbering definition whose levels state the default indents (36 pt a level, hanging 18 pt) as unset. */
    private static NumberingDefinition withoutDefaultIndents(NumberingDefinition definition) {
        List<NumberingLevel> levels = new ArrayList<>(definition.levels());
        for (int index = 0; index < levels.size(); index++) {
            NumberingLevel level = levels.get(index);
            if (ListIndents.areDefault(level.leftIndent() != null ? level.leftIndent().points() : null,
                    level.firstLineIndent() != null ? level.firstLineIndent().points() : null, index)) {
                levels.set(index, level.withLeftIndent(null).withFirstLineIndent(null));
            }
        }
        return levels.equals(definition.levels()) ? definition : new NumberingDefinition(definition.name(), levels);
    }

    /** How a section shows its page numbers ({@code w:pgNumType w:fmt}); null for Arabic numerals or a format the model lacks. */
    private static ListNumberFormat pageNumberFormatOf(String value) {
        ListNumberFormat format = numberFormatOf(value);
        return format == ListNumberFormat.DECIMAL ? null : format;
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
            SectionStartType startType, PageBorders pageBorders, Length headerDistance, Length footerDistance,
            Integer pageNumberStart, ListNumberFormat pageNumberFormat) {}
}
