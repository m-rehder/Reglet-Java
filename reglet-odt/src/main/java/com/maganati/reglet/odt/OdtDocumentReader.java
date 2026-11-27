package com.maganati.reglet.odt;

import com.maganati.reglet.*;
import com.maganati.reglet.internal.FloatPlacement;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NetUri;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.RunFormat;
import com.maganati.reglet.internal.SourcePreservation;
import com.maganati.reglet.internal.StyleChain;
import com.maganati.reglet.internal.ZipReader;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XNode;
import com.maganati.reglet.internal.xml.XText;
import com.maganati.reglet.internal.xml.XmlException;
import java.io.IOException;
import java.io.InputStream;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads an ODT package (subset) into the content model: paragraphs, headings, text with formatting, lists (also
 * nested), tables, page number fields, sections (page/margins/orientation) and metadata from meta.xml. Layout is not
 * preserved; not mappable content is reported instead of dropped silently.
 */
public final class OdtDocumentReader implements DocumentFormatReader {
    private static final XNamespace OFFICE = XNamespace.get(OdtNamespaces.OFFICE);
    private static final XNamespace TEXT = XNamespace.get(OdtNamespaces.TEXT);
    private static final XNamespace TABLE = XNamespace.get(OdtNamespaces.TABLE);
    private static final XNamespace STYLE = XNamespace.get(OdtNamespaces.STYLE);
    private static final XNamespace FO = XNamespace.get(OdtNamespaces.FO);
    private static final XNamespace REGLET_NS = XNamespace.get(OdtNamespaces.REGLET);
    private static final XNamespace DC = XNamespace.get(OdtNamespaces.DUBLIN_CORE);
    private static final XNamespace META = XNamespace.get(OdtNamespaces.META);
    private static final XNamespace DRAW = XNamespace.get(OdtNamespaces.DRAW);
    private static final XNamespace SVG = XNamespace.get(OdtNamespaces.SVG);
    private static final XNamespace XLINK = XNamespace.get(OdtNamespaces.XLINK);

    /**
     * ODF field elements the model cannot represent. Their displayed text is kept, and the reader reports the concrete
     * field so a changed document does not lose it silently.
     */
    private static final Set<String> UNMAPPED_FIELD_ELEMENTS = Set.of(
            "chapter", "page-continuation", "page-variable-set", "page-variable-get",
            "sheet-name", "creation-date", "creation-time", "description",
            "user-field-input", "sequence-ref", "expression", "text-input",
            "database-display", "database-next", "database-row-select", "database-row-number",
            "database-name", "table-formula", "cell-address", "measure", "time",
            "editing-duration", "editing-cycles", "print-date", "print-time", "printed-by",
            "modification-date", "modification-time", "author-name", "author-initials",
            "variable-set", "variable-get", "variable-input", "reference-ref");

    /** Creates the reader. */
    public OdtDocumentReader() {}

    @Override
    public ReadResult read(InputStream input) throws IOException {
        return read(input, OdtReadOptions.DEFAULT);
    }

    /**
     * Reads an ODT from the stream; an encrypted package is opened with the password of {@code options} (OF-E05). The
     * stream stays open.
     *
     * @throws DocumentValidationException the password is missing or wrong, or the package is damaged
     */
    public ReadResult read(InputStream input, OdtReadOptions options) throws IOException {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(options, "options");

        return ReaderGuard.run("ODT", () -> {
            // The bytes are kept as the preserved source so that unmodelled package parts survive a rewrite and an
            // unchanged document can be written back byte-identically (phase AF, AF11).
            byte[] sourcePackage = ReaderGuard.readAllBounded(input, "ODT");

            // An encrypted package is decrypted to a plain in-memory package first, so the rest of the reader sees the
            // same parts and the preserved source is a plain ODT (OF-E05).
            byte[] decrypted = OdtEncryption.tryDecryptPackage(sourcePackage, options.password());
            byte[] packageBytes = decrypted != null ? decrypted : sourcePackage;

            ZipReader zip = new ZipReader(packageBytes);
            List<ReadWarning> warnings = new ArrayList<>();
            PortableDocument document = parse(zip, warnings, packageBytes);
            SourcePreservation.markPristine(document);
            return ReadResult.of(document, warnings);
        });
    }

    private static PortableDocument parse(ZipReader zip, List<ReadWarning> warnings, byte[] sourcePackage) throws IOException {
        DocumentMetadata metadata = readMetadata(zip);
        XElement content = readXml(zip, "content.xml");
        if (content == null) {
            throw new DocumentValidationException("The ODT package contains no content.xml.");
        }
        metadata = metadata.withVariables(readUserFields(content));
        XElement styles = readXml(zip, "styles.xml");

        ParagraphFormat paragraphDefaults = readDefaultParagraphFormat(styles);
        DocumentDefaults documentDefaults = readDocumentDefaults(styles).withParagraphStyle(paragraphDefaults.toStyle());
        List<CharacterStyle> characterStyles = readNamedCharacterStyles(styles, documentDefaults.fontSize());
        XElement runDefaults = readDefaultRunProperties(styles);
        Map<String, ParagraphStyleLink> paragraphStyles = readParagraphStyles(content, styles);
        Map<String, TextStyle> textStyles = readTextStyles(content, characterStyles);
        Map<String, TextRun> paragraphRunFormats = readParagraphRunFormats(paragraphStyles, runDefaults, documentDefaults.fontSize());
        List<ParagraphStyle> namedStyles = readNamedStyles(styles, paragraphStyles, paragraphRunFormats);
        Map<String, SectionProps> pageLayouts = readPageLayouts(styles);
        Map<String, String> masterPages = readMasterPages(styles);
        ReadContext context = new ReadContext(zip, paragraphStyles, textStyles, readListDefinitions(content, styles), readTableBreaks(content, styles), warnings);
        context.formats = new ParagraphFormatResolver(paragraphStyles, paragraphDefaults);
        context.controls = OdtForms.readControls(content);
        context.comments = OdtComments.read(content, message -> warn(warnings, message));
        context.revisions = OdtRevisions.read(content);
        context.cellStyles = readCellStyles(content, styles, warnings);
        context.columnStyles = readColumnStyles(content, styles, warnings);
        context.rowStyles = readRowStyles(content, styles, warnings);
        context.tableStyles = readTableStyles(content, styles, warnings);
        context.graphicStyles = readGraphicStyles(content, styles, warnings);
        context.bandGraphicStyles = readGraphicStyles(null, styles, warnings);
        context.paragraphDefaults = paragraphDefaults;
        context.defaultFontSize = documentDefaults.fontSize();
        context.paragraphRunFormats = paragraphRunFormats;
        Set<String> namedStyleNames = new HashSet<>();
        for (ParagraphStyle style : namedStyles) {
            if (style.styleName() != null) {
                namedStyleNames.add(style.styleName());
            }
        }
        context.namedStyleNames = namedStyleNames;
        context.paragraphRunDefault = runDefaults == null ? new TextRun("")
                : runOf(readCharacterStyle("default", runDefaults, documentDefaults.fontSize()), null, null);
        ReadContext bandContext = context;
        if (styles != null) {
            bandContext = context.copy();
            XElement automatic = styles.element(OFFICE.name("automatic-styles"));
            bandContext.textStyles = readTextStyles(automatic != null ? automatic : new XElement(OFFICE.name("automatic-styles")), characterStyles);
            bandContext.cellStyles = readCellStyles(null, styles, warnings);
            bandContext.columnStyles = readColumnStyles(null, styles, warnings);
            bandContext.rowStyles = readRowStyles(null, styles, warnings);
            bandContext.tableStyles = readTableStyles(null, styles, warnings);
        }
        Map<String, MasterBands> masterPageBands = readMasterPageBands(styles, bandContext, pageLayouts);

        List<Section> sections = readSections(content, context, pageLayouts, masterPages, masterPageBands);
        List<String> messages = new ArrayList<>();
        for (ReadWarning warning : warnings) {
            messages.add(warning.message());
        }
        return new PortableDocument(metadata, sections)
                .withDefaults(documentDefaults)
                .withNumbering(context.numbering)
                .withStyles(namedStyles)
                .withSourceStyles(namedStyles)
                .withCharacterStyles(characterStyles)
                .withSourceCharacterStyles(characterStyles)
                .withSourcePackage(sourcePackage)
                .withSourceBlockOrigins(context.blockOrigins.origins())
                .withSourceHasUnmodelledContent(!warnings.isEmpty())
                .withSourceUnmodelledWarnings(messages);
    }

    private static DocumentMetadata readMetadata(ZipReader zip) throws IOException {
        XElement meta = readXml(zip, "meta.xml");
        if (meta == null) {
            return new DocumentMetadata();
        }

        List<String> keywords = new ArrayList<>();
        for (XElement keyword : meta.descendants(META.name("keyword"))) {
            if (!keyword.value().isEmpty()) {
                keywords.add(keyword.value());
            }
        }

        List<XElement> creation = meta.descendants(META.name("creation-date"));
        OffsetDateTime created = creation.isEmpty() ? null : OdtDates.tryParseLocal(creation.get(0).value());
        return new DocumentMetadata()
                .withTitle(firstValue(meta, DC.name("title")))
                .withAuthor(firstValue(meta, DC.name("creator")))
                .withSubject(firstValue(meta, DC.name("subject")))
                .withKeywords(keywords.isEmpty() ? null : keywords)
                .withLanguage(firstValue(meta, DC.name("language")))
                .withCreated(created);
    }

    /**
     * The declared user fields ({@code text:user-field-decl}) as document variables; a string field carries
     * {@code office:string-value}, other types {@code office:value}.
     */
    private static Map<String, String> readUserFields(XElement content) {
        Map<String, String> variables = null;
        for (XElement declaration : content.descendants(TEXT.name("user-field-decl"))) {
            String name = declaration.attributeValue(TEXT.name("name"));
            if (name != null && !name.isEmpty()) {
                String value = declaration.attributeValue(OFFICE.name("string-value"));
                if (value == null) {
                    value = declaration.attributeValue(OFFICE.name("value"));
                }
                if (variables == null) {
                    variables = new LinkedHashMap<>();
                }
                variables.putIfAbsent(name, value != null ? value : "");
            }
        }
        return variables;
    }

    private static String firstValue(XElement root, XName name) {
        List<XElement> found = root.descendants(name);
        String value = found.isEmpty() ? null : found.get(0).value();
        return value == null || value.isEmpty() ? null : value;
    }

    /** The cell styles, including properties inherited from named styles. */
    private record CellStyle(Color background, Length paddingHorizontal, Length paddingVertical, ParagraphBorders borders,
            TableCellVerticalAlignment verticalAlignment) {}

    /** A style with its parent and its own properties element. */
    private record Link(String parent, XElement properties) {}

    private record ColumnStyle(Length width, Double weight) {}

    private record RowStyle(Length height, TableRowHeightRule rule, boolean keepTogether) {}

    /** A non-negative length, or null. */
    private static Length padding(String text) {
        Length padding = parseLength(text);
        return padding != null && padding.points() >= 0 ? padding : null;
    }

    private static List<XElement> stylesOf(XElement root) {
        return root == null ? List.of() : root.descendants(STYLE.name("style"));
    }

    private static String attr(XElement element, XNamespace ns, String name) {
        return element == null ? null : element.attributeValue(ns.name(name));
    }

    private static Map<String, CellStyle> readCellStyles(XElement content, XElement styles, List<ReadWarning> warnings) {
        Map<String, Link> links = new LinkedHashMap<>();
        for (XElement root : new XElement[] {styles, content}) {
            for (XElement style : stylesOf(root)) {
                String name = attr(style, STYLE, "name");
                if (!"table-cell".equals(attr(style, STYLE, "family")) || name == null || name.isEmpty()) {
                    continue;
                }
                XElement source = style.element(STYLE.name("table-cell-properties"));
                XElement properties = source != null ? new XElement(source) : null;
                if (properties != null) {
                    for (String kind : new String[] {"border", "padding"}) {
                        XAttribute all = properties.attribute(FO.name(kind));
                        if (all == null) {
                            continue;
                        }
                        for (String side : new String[] {"top", "right", "bottom", "left"}) {
                            if (properties.attribute(FO.name(kind + "-" + side)) == null) {
                                properties.setAttributeValue(FO.name(kind + "-" + side), all.value());
                            }
                        }
                    }
                }
                links.put(name, new Link(attr(style, STYLE, "parent-style-name"), properties));
            }
        }
        if (hasBrokenChain(links)) {
            warn(warnings, "ODT: a table cell style has a missing or cyclic parent and may be incomplete.");
        }
        Map<String, XElement> resolved = resolveAllProperties(links);
        Map<String, CellStyle> result = new HashMap<>();
        for (String name : links.keySet()) {
            XElement properties = resolved.get(name);
            Color background = null;
            Length horizontal = null;
            Length vertical = null;
            ParagraphBorders borders = null;
            TableCellVerticalAlignment verticalAlignment = TableCellVerticalAlignment.TOP;
            if (properties != null) {
                String fill = attr(properties, FO, "background-color");
                if (fill != null && !fill.isEmpty() && !fill.equalsIgnoreCase("transparent")) {
                    background = parseColor(fill);
                }

                String uniform = attr(properties, FO, "padding");
                String left = attr(properties, FO, "padding-left");
                String top = attr(properties, FO, "padding-top");
                horizontal = padding(left != null ? left : uniform);
                vertical = padding(top != null ? top : uniform);

                String general = attr(properties, FO, "border");
                ParagraphBorder topBorder = parseCellBorder(orElse(attr(properties, FO, "border-top"), general));
                ParagraphBorder rightBorder = parseCellBorder(orElse(attr(properties, FO, "border-right"), general));
                ParagraphBorder bottomBorder = parseCellBorder(orElse(attr(properties, FO, "border-bottom"), general));
                ParagraphBorder leftBorder = parseCellBorder(orElse(attr(properties, FO, "border-left"), general));
                if (topBorder != null || rightBorder != null || bottomBorder != null || leftBorder != null) {
                    borders = new ParagraphBorders().withTop(topBorder).withRight(rightBorder).withBottom(bottomBorder).withLeft(leftBorder);
                }
                String align = attr(properties, STYLE, "vertical-align");
                verticalAlignment = "middle".equals(align) ? TableCellVerticalAlignment.CENTER
                        : "bottom".equals(align) ? TableCellVerticalAlignment.BOTTOM : TableCellVerticalAlignment.TOP;
            }
            result.put(name, new CellStyle(background, horizontal, vertical, borders, verticalAlignment));
        }
        return result;
    }

    private static String orElse(String value, String fallback) {
        return value != null ? value : fallback;
    }

    private static ParagraphBorder parseCellBorder(String value) {
        String trimmed = value != null ? value.strip() : null;
        return "none".equals(trimmed) || "hidden".equals(trimmed) ? new ParagraphBorder(BorderStyle.NONE) : parseBorder(value);
    }

    /** Column widths from automatic and named styles, including inheritance. */
    private static Map<String, ColumnStyle> readColumnStyles(XElement content, XElement styles, List<ReadWarning> warnings) {
        Map<String, Link> links = new LinkedHashMap<>();
        for (XElement root : new XElement[] {styles, content}) {
            for (XElement style : stylesOf(root)) {
                String name = attr(style, STYLE, "name");
                if ("table-column".equals(attr(style, STYLE, "family")) && name != null && !name.isEmpty()) {
                    links.put(name, new Link(attr(style, STYLE, "parent-style-name"), style.element(STYLE.name("table-column-properties"))));
                }
            }
        }
        if (hasBrokenChain(links)) {
            warn(warnings, "ODT: a table column style has a missing or cyclic parent and may be incomplete.");
        }
        Map<String, XElement> resolved = resolveAllProperties(links);
        Map<String, ColumnStyle> result = new HashMap<>();
        for (String name : links.keySet()) {
            XElement properties = resolved.get(name);
            Length width = parseLength(attr(properties, STYLE, "column-width"));
            if (width == null || width.points() <= 0) {
                width = null;
            }
            String relative = attr(properties, STYLE, "rel-column-width");
            relative = relative != null ? relative.strip() : null;
            Double weight = null;
            if (relative != null && relative.length() > 1 && relative.endsWith("*")) {
                String digits = relative.substring(0, relative.length() - 1);
                if (!digits.isEmpty() && digits.chars().allMatch(c -> c >= '0' && c <= '9')) {
                    try {
                        long number = Long.parseLong(digits);
                        weight = number > 0 ? (double) number : null;
                    } catch (NumberFormatException e) {
                        weight = null;
                    }
                }
            }
            // An automatic column is what the file asks for, not a width that got lost.
            boolean automatic = "true".equals(attr(properties, STYLE, "use-optimal-column-width"));
            if (width != null || weight != null || automatic) {
                result.put(name, new ColumnStyle(width, weight));
            }
        }
        return result;
    }

    private record RowValues(String height, boolean minimum, String optimal, String keep) {}

    private static Map<String, RowStyle> readRowStyles(XElement content, XElement styles, List<ReadWarning> warnings) {
        Map<String, Link> links = new LinkedHashMap<>();
        for (XElement root : new XElement[] {styles, content}) {
            for (XElement style : stylesOf(root)) {
                String name = attr(style, STYLE, "name");
                if ("table-row".equals(attr(style, STYLE, "family")) && name != null && !name.isEmpty()) {
                    links.put(name, new Link(attr(style, STYLE, "parent-style-name"), style.element(STYLE.name("table-row-properties"))));
                }
            }
        }

        if (hasBrokenChain(links)) {
            warn(warnings, "ODT: a table row style has a missing or cyclic parent and may be incomplete.");
        }
        // The nearest style along the chain that states a height wins (StyleChain, linear time).
        Map<String, RowValues> heights = StyleChain.resolveAll(links.keySet(), name -> links.containsKey(name) ? links.get(name).parent() : null,
                links::containsKey, new RowValues(null, false, null, null), (inherited, name) -> {
                    XElement properties = links.get(name).properties();
                    String optimal = orElse(attr(properties, STYLE, "use-optimal-row-height"), inherited.optimal());
                    String keep = orElse(attr(properties, FO, "keep-together"), inherited.keep());
                    String exact = attr(properties, STYLE, "row-height");
                    if (exact != null) {
                        return new RowValues(exact, false, optimal, keep);
                    }
                    String least = attr(properties, STYLE, "min-row-height");
                    if (least != null) {
                        return new RowValues(least, true, optimal, keep);
                    }
                    return new RowValues(inherited.height(), inherited.minimum(), optimal, keep);
                });
        Map<String, RowStyle> result = new HashMap<>();
        for (String name : links.keySet()) {
            RowValues values = heights.get(name);
            boolean keep = "always".equals(values.keep());
            Length height = values.height() != null ? parseLength(values.height()) : null;
            if (height != null && height.points() > 0) {
                // Earlier Reglet versions wrote a minimum height as row-height with optimal=true.
                TableRowHeightRule rule = values.minimum() || "true".equals(values.optimal()) || "1".equals(values.optimal())
                        ? TableRowHeightRule.AT_LEAST : TableRowHeightRule.EXACTLY;
                result.put(name, new RowStyle(height, rule, keep));
            } else if (keep) {
                result.put(name, new RowStyle(null, TableRowHeightRule.AUTO, true));
            }
        }
        return result;
    }

    /** The properties of a table style: width, border and default cell padding. */
    private record TableStyleInfo(String relative, Length absolute, ParagraphBorder border, Length padding, Length paddingHorizontal,
            Length paddingVertical, Length leftIndent) {}

    private record TableValues(String width, String absolute, String border, String padding, String left, String top, String margin) {}

    private static String first(String... values) {
        for (String value : values) {
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static Map<String, TableStyleInfo> readTableStyles(XElement content, XElement styles, List<ReadWarning> warnings) {
        Map<String, Link> links = new LinkedHashMap<>();
        for (XElement root : new XElement[] {styles, content}) {
            for (XElement style : stylesOf(root)) {
                String name = attr(style, STYLE, "name");
                if ("table".equals(attr(style, STYLE, "family")) && name != null && !name.isEmpty()) {
                    links.put(name, new Link(attr(style, STYLE, "parent-style-name"), style.element(STYLE.name("table-properties"))));
                }
            }
        }
        if (hasBrokenChain(links)) {
            warn(warnings, "ODT: a table style has a missing or cyclic parent and may be incomplete.");
        }
        // Each value comes from the nearest style along the chain that states it (StyleChain).
        Map<String, TableValues> values = StyleChain.resolveAll(links.keySet(), name -> links.containsKey(name) ? links.get(name).parent() : null,
                links::containsKey, new TableValues(null, null, null, null, null, null, null), (inherited, name) -> {
                    XElement p = links.get(name).properties();
                    // Reglet's own attributes; files from Reglet 1.5 and older carry them as fo:* (outside the schema).
                    return new TableValues(
                            first(attr(p, STYLE, "rel-width"), inherited.width()),
                            first(attr(p, STYLE, "width"), inherited.absolute()),
                            first(attr(p, REGLET_NS, "border"), attr(p, FO, "border"), inherited.border()),
                            first(attr(p, REGLET_NS, "padding"), attr(p, FO, "padding"), inherited.padding()),
                            first(attr(p, REGLET_NS, "padding-left"), attr(p, FO, "padding-left"), inherited.left()),
                            first(attr(p, REGLET_NS, "padding-top"), attr(p, FO, "padding-top"), inherited.top()),
                            first(attr(p, FO, "margin-left"), inherited.margin()));
                });
        Map<String, TableStyleInfo> result = new HashMap<>();
        for (String name : links.keySet()) {
            TableValues v = values.get(name);
            Length length = parseLength(v.absolute());
            if (length == null || length.points() <= 0) {
                length = null;
            }
            ParagraphBorder tableBorder = parseBorder(v.border());
            Length tablePadding = padding(v.padding());
            Length horizontal = padding(v.left());
            Length vertical = padding(v.top());
            Length indent = parseLength(v.margin());
            Length leftIndent = indent != null && indent.points() != 0 ? indent : null;
            if (v.width() != null || length != null || tableBorder != null || tablePadding != null || horizontal != null || vertical != null
                    || leftIndent != null) {
                result.put(name, new TableStyleInfo(v.width(), length, tableBorder, tablePadding, horizontal, vertical, leftIndent));
            }
        }
        return result;
    }

    /**
     * The document-wide run defaults ({@code style:default-style} of the paragraph family): the root of the run
     * formatting that styles and runs inherit.
     */
    private static DocumentDefaults readDocumentDefaults(XElement styles) {
        XElement defaultStyle = defaultStyle(styles);
        XElement textProperties = defaultStyle != null ? defaultStyle.element(STYLE.name("text-properties")) : null;
        if (textProperties == null) {
            return DocumentDefaults.DEFAULT;
        }

        CharacterStyle format = readCharacterStyle("Standard", textProperties, null);
        DocumentDefaults defaults = DocumentDefaults.DEFAULT;
        // ODF stores the family either as a font-face name or as a CSS-style family list.
        String family = format.fontFamily() != null ? format.fontFamily() : firstFontFamily(attr(textProperties, FO, "font-family"));
        if (family != null) {
            defaults = defaults.withFontFamily(family);
        }
        String eastAsian = eastAsianFont(textProperties);
        if (eastAsian != null) {
            defaults = defaults.withEastAsianFontFamily(eastAsian);
        }
        if (format.fontSize() != null) {
            defaults = defaults.withFontSize(format.fontSize());
        }
        if (format.color() != null) {
            defaults = defaults.withTextColor(format.color());
        }
        return defaults;
    }

    /** The run properties of {@code style:default-style} that the runs inherit (bold, italic, …); font, size and colour stay in the defaults. */
    private static XElement readDefaultRunProperties(XElement styles) {
        XElement defaultStyle = defaultStyle(styles);
        XElement textProperties = defaultStyle != null ? defaultStyle.element(STYLE.name("text-properties")) : null;
        if (textProperties == null) {
            return null;
        }

        XElement properties = new XElement(textProperties);
        for (XName name : new XName[] {STYLE.name("font-name"), STYLE.name("font-name-asian"), FO.name("font-family"), FO.name("font-size"), FO.name("color")}) {
            XAttribute attribute = properties.attribute(name);
            if (attribute != null) {
                attribute.remove();
            }
        }
        return properties.hasAttributes() ? properties : null;
    }

    /** The {@code style:default-style} of the paragraph family. */
    private static XElement defaultStyle(XElement styles) {
        XElement container = styles != null ? styles.element(OFFICE.name("styles")) : null;
        if (container == null) {
            return null;
        }
        for (XElement style : container.elements(STYLE.name("default-style"))) {
            if ("paragraph".equals(attr(style, STYLE, "family"))) {
                return style;
            }
        }
        return null;
    }

    /**
     * The paragraph defaults ({@code style:default-style} of the paragraph family) as the root of the paragraph
     * inheritance. The built-in spacing is dropped so it is not materialized on every paragraph.
     */
    private static ParagraphFormat readDefaultParagraphFormat(XElement styles) {
        XElement defaultStyle = defaultStyle(styles);
        ParagraphFormat format = defaultStyle != null ? readParagraphFormat(defaultStyle) : null;
        if (format == null) {
            return ParagraphFormat.EMPTY;
        }

        // On is the model's default: only an explicit off stays.
        if (Boolean.TRUE.equals(format.widowControl())) {
            format = format.withWidowControl(null);
        }

        if (format.spaceAfter() != null && Math.abs(format.spaceAfter().points() - Typography.PARAGRAPH_SPACE_AFTER.points()) < 1e-9) {
            format = format.withSpaceAfter(null);
        }
        return format;
    }

    /** The first family of an ODF font list ({@code 'Georgia', serif}); quotes are stripped. */
    private static String firstFontFamily(String value) {
        if (value == null) {
            return null;
        }
        String first = value.split(",", -1)[0].strip();
        int start = 0;
        int end = first.length();
        while (start < end && (first.charAt(start) == '\'' || first.charAt(start) == '"')) {
            start++;
        }
        while (end > start && (first.charAt(end - 1) == '\'' || first.charAt(end - 1) == '"')) {
            end--;
        }
        first = first.substring(start, end);
        return NetChar.isNullOrWhiteSpace(first) ? null : first;
    }

    /**
     * The named character styles of the document ({@code style:family="text"} in {@code office:styles}). A named style
     * inherits the properties of its parent style ({@code style:parent-style-name}).
     */
    private static List<CharacterStyle> readNamedCharacterStyles(XElement styles, Length defaultFontSize) {
        XElement container = styles != null ? styles.element(OFFICE.name("styles")) : null;
        if (container == null) {
            return List.of();
        }

        Map<String, Link> links = new LinkedHashMap<>();
        for (XElement style : container.elements(STYLE.name("style"))) {
            String name = attr(style, STYLE, "name");
            if ("text".equals(attr(style, STYLE, "family")) && name != null && !name.isEmpty()) {
                links.put(name, new Link(attr(style, STYLE, "parent-style-name"), style.element(STYLE.name("text-properties"))));
            }
        }

        Map<String, XElement> resolved = resolveAllProperties(links);
        List<CharacterStyle> result = new ArrayList<>(links.size());
        for (XElement style : container.elements(STYLE.name("style"))) {
            String name = attr(style, STYLE, "name");
            if (!"text".equals(attr(style, STYLE, "family")) || name == null || name.isEmpty()) {
                continue;
            }
            String parent = attr(style, STYLE, "parent-style-name");
            result.add(readCharacterStyle(name, mergeProperties(parent != null ? resolved.get(parent) : null, style.element(STYLE.name("text-properties"))),
                    defaultFontSize));
        }
        return result;
    }

    /** The properties of a style over the given inherited ones (child attributes win). */
    private static XElement mergeProperties(XElement parent, XElement own) {
        if (parent == null && own == null) {
            return null;
        }
        XElement merged = new XElement(STYLE.name("text-properties"));
        if (parent != null) {
            for (XAttribute attribute : parent.attributes()) {
                merged.setAttributeValue(attribute.name(), attribute.value());
            }
        }
        if (own != null) {
            for (XAttribute attribute : own.attributes()) {
                merged.setAttributeValue(attribute.name(), attribute.value());
            }
        }
        return merged;
    }

    /**
     * Every style's properties merged over its parent chain: an attribute that the style itself sets wins over the
     * parent (ODF inheritance works per attribute). Each style is resolved once (StyleChain).
     */
    private static Map<String, XElement> resolveAllProperties(Map<String, Link> links) {
        return StyleChain.resolveAll(links.keySet(), name -> links.containsKey(name) ? links.get(name).parent() : null, links::containsKey,
                (XElement) null, (parent, name) -> mergeProperties(parent, links.get(name).properties()));
    }

    /** Whether a style's parent is missing or its chain is cyclic. */
    private static boolean hasBrokenChain(Map<String, Link> links) {
        return StyleChain.hasBrokenChain(links.keySet(), name -> links.containsKey(name) ? links.get(name).parent() : null, links::containsKey);
    }

    /**
     * A text style as a run uses it: the own formatting (automatic style) and, for a named character style, the
     * reference whose formatting stays in the style definition.
     */
    private record TextStyle(XElement properties, String namedName, Length namedFontSize) {}

    private record Named(XElement properties, String namedName) {}

    /**
     * Text styles of the document: the named character styles from styles.xml and the automatic text styles from
     * content.xml. A reference to a named character style becomes the run's character style name.
     */
    private static Map<String, TextStyle> readTextStyles(XElement content, List<CharacterStyle> characterStyles) {
        Set<String> named = new HashSet<>();
        for (CharacterStyle style : characterStyles) {
            named.add(style.name());
        }
        Map<String, Link> links = new LinkedHashMap<>();
        for (XElement style : content.descendants(STYLE.name("style"))) {
            String name = attr(style, STYLE, "name");
            if (!"text".equals(attr(style, STYLE, "family")) || name == null || name.isEmpty()) {
                continue;
            }
            // An automatic text style inherits from a named one via style:parent-style-name; files of older versions
            // of this library used style:text-style-name.
            String parent = attr(style, STYLE, "parent-style-name");
            links.put(name, new Link(parent != null ? parent : attr(style, STYLE, "text-style-name"), style.element(STYLE.name("text-properties"))));
        }

        Map<String, TextStyle> result = new HashMap<>();
        for (CharacterStyle style : characterStyles) {
            // Only the reference: the formatting lives in the style definition (as in DOCX), so a later change of the
            // style reaches the runs.
            // shortcut: a named character style cannot switch a paragraph-style toggle off; the model's CharacterStyle
            // has no "not set" state.
            result.put(style.name(), new TextStyle(null, style.name(), style.fontSize()));
        }

        // A named parent ends the chain as a reference; each style is resolved once (StyleChain).
        Map<String, Named> resolved = StyleChain.resolveAll(links.keySet(), name -> links.containsKey(name) ? links.get(name).parent() : null,
                links::containsKey, new Named(null, null),
                (parent, name) -> new Named(mergeProperties(parent.properties(), links.get(name).properties()), parent.namedName()),
                parent -> named.contains(parent) ? new StyleChain.Stop<>(true, new Named(null, parent)) : new StyleChain.Stop<>(false, null));
        for (String name : links.keySet()) {
            Named value = resolved.get(name);
            Length namedFontSize = null;
            if (value.namedName() != null) {
                for (CharacterStyle style : characterStyles) {
                    if (style.name().equals(value.namedName())) {
                        namedFontSize = style.fontSize();
                    }
                }
            }
            result.put(name, new TextStyle(value.properties(), value.namedName(), namedFontSize));
        }
        return result;
    }

    /**
     * Reads the character format of a text style (the shared subset of the model). ADR-0010: a property the style does
     * not set stays null, so the inherited value applies; an explicit {@code normal}/{@code none} is false or
     * {@link TextUnderlineStyle#NONE}.
     */
    private static CharacterStyle readCharacterStyle(String name, XElement tp, Length inheritedFontSize) {
        String weight = attr(tp, FO, "font-weight");
        String fontStyle = attr(tp, FO, "font-style");
        String underline = attr(tp, STYLE, "text-underline-style");
        String lineThrough = attr(tp, STYLE, "text-line-through-style");
        TextStrikethrough strikethrough = null;
        if (lineThrough != null) {
            strikethrough = switch (lineThrough) {
                case "double" -> TextStrikethrough.DOUBLE;
                case "none" -> TextStrikethrough.NONE;
                default -> "double".equals(attr(tp, STYLE, "text-line-through-type")) ? TextStrikethrough.DOUBLE : TextStrikethrough.SINGLE;
            };
        }
        String transform = attr(tp, FO, "text-transform");
        String variant = attr(tp, FO, "font-variant");
        String display = attr(tp, TEXT, "display");
        String family = attr(tp, STYLE, "font-name");
        Length size = tp != null ? parseLength(attr(tp, FO, "font-size")) : null;
        return new CharacterStyle(name)
                .withBold(weight != null ? isBold(weight) : null)
                .withItalic(fontStyle != null ? fontStyle.equals("italic") || fontStyle.equals("oblique") : null)
                .withUnderline(underline != null ? !underline.equals("none") : null)
                .withUnderlineStyle(underlineStyleOf(tp))
                .withUnderlineColor(parseColor(attr(tp, STYLE, "text-underline-color")))
                .withStrikethrough(strikethrough)
                .withBaseline(readBaseline(attr(tp, STYLE, "text-position")))
                .withAllCaps(transform != null ? transform.equals("uppercase") : null)
                .withSmallCaps(variant != null ? variant.equals("small-caps") : null)
                .withHidden(display != null ? display.equals("none") : null)
                .withEffects(effectsOf(tp))
                .withFontFamily(family != null && !family.isEmpty() && !NetChar.isNullOrWhiteSpace(family) ? family : null)
                .withFontSize(size != null && size.points() > 0 ? size : null)
                .withColor(tp != null ? parseColor(attr(tp, FO, "color")) : null)
                // shortcut: ODT writes background and highlight to fo:background-color, so a highlight reads back as a
                // background; split them when the model needs the difference.
                .withBackground(tp != null ? parseColor(attr(tp, FO, "background-color")) : null)
                .withCharacterSpacing(readLetterSpacing(attr(tp, FO, "letter-spacing")))
                .withHorizontalScaling(readTextScale(attr(tp, STYLE, "text-scale")))
                .withBorder(parseBorder(attr(tp, FO, "border")))
                // ODF has a boolean, the model a minimum font size: "true" is kerning from every size, "false" cannot
                // switch an inherited kerning off.
                .withKerning("true".equals(attr(tp, STYLE, "letter-kerning")) ? Length.ZERO : null)
                .withPosition(readPosition(tp, inheritedFontSize));
    }

    private static Length readLetterSpacing(String value) {
        return value != null && value.strip().equals("normal") ? Length.ZERO : parseLength(value);
    }

    private static TextUnderlineStyle underlineStyleOf(XElement properties) {
        String value = attr(properties, STYLE, "text-underline-style");
        if (value == null) {
            return null;
        }
        if (value.equals("none")) {
            return TextUnderlineStyle.NONE;
        }
        if ("double".equals(attr(properties, STYLE, "text-underline-type")) || value.equals("double")) {
            return TextUnderlineStyle.DOUBLE;
        }
        return switch (value) {
            case "dotted" -> TextUnderlineStyle.DOTTED;
            case "dash", "dashed" -> TextUnderlineStyle.DASHED;
            case "wave" -> TextUnderlineStyle.WAVE;
            default -> null;
        };
    }

    private static Double readTextScale(String value) {
        if (value == null || !value.endsWith("%")) {
            return null;
        }
        Double scale = NetFormat.tryParseDouble(value.substring(0, value.length() - 1));
        return scale == null || !Double.isFinite(scale) || scale <= 0 ? null : scale;
    }

    /** The text effects of a text-properties element; null when it has none of the three attributes. */
    private static TextEffects effectsOf(XElement tp) {
        String outline = attr(tp, STYLE, "text-outline");
        String shadow = attr(tp, FO, "text-shadow");
        String relief = attr(tp, STYLE, "font-relief");
        if (outline == null && shadow == null && relief == null) {
            return null;
        }
        TextEffects effects = TextEffects.NONE;
        if ("true".equals(outline)) {
            effects = effects.or(TextEffects.OUTLINE);
        }
        if (shadow != null && !shadow.equals("none")) {
            effects = effects.or(TextEffects.SHADOW);
        }
        if ("embossed".equals(relief)) {
            effects = effects.or(TextEffects.EMBOSS);
        } else if ("engraved".equals(relief)) {
            effects = effects.or(TextEffects.ENGRAVE);
        }
        return effects;
    }

    /** The first space-separated part of a value, or null. */
    private static String firstPart(String value) {
        if (value == null) {
            return null;
        }
        for (String part : value.split(" ", -1)) {
            if (!part.isEmpty()) {
                return part;
            }
        }
        return null;
    }

    private static TextBaseline readBaseline(String value) {
        String first = firstPart(value);
        if (first == null) {
            return null;
        }
        return switch (first) {
            case "super" -> TextBaseline.SUPERSCRIPT;
            case "sub" -> TextBaseline.SUBSCRIPT;
            case "0%" -> TextBaseline.NORMAL;
            default -> null;
        };
    }

    private static Length readPosition(XElement properties, Length inheritedFontSize) {
        String text = attr(properties, STYLE, "text-position");
        String value = null;
        if (text != null) {
            for (String part : text.split("\\s+")) {
                if (!part.isEmpty()) {
                    value = part;
                    break;
                }
            }
        }
        if (value == null || !value.endsWith("%")) {
            return null;
        }
        Double percent = NetFormat.tryParseDouble(value.substring(0, value.length() - 1));
        if (percent == null || !Double.isFinite(percent)) {
            return null;
        }
        if (percent == 0) {
            // An explicit zero switches off a shift inherited from the paragraph style.
            return Length.ZERO;
        }

        Length own = parseLength(attr(properties, FO, "font-size"));
        Length fontSize = own != null ? own : inheritedFontSize;
        if (fontSize == null || fontSize.points() <= 0) {
            return null;
        }
        double points = fontSize.points() * (percent / 100.0);
        return Double.isFinite(points) ? Length.fromPoints(points) : null;
    }

    /** The font of a text style for East Asian characters ({@code style:font-name-asian}), if any. */
    private static String eastAsianFont(XElement properties) {
        String family = attr(properties, STYLE, "font-name-asian");
        return family != null && !NetChar.isNullOrWhiteSpace(family) ? family : null;
    }

    /** The formatting of a text style as run formatting. */
    private static TextRun runOf(CharacterStyle style, String characterStyleName, String eastAsianFontFamily) {
        return new TextRun("")
                .withEastAsianFontFamily(eastAsianFontFamily)
                .withBold(style.bold())
                .withItalic(style.italic())
                .withUnderline(style.underline())
                .withUnderlineStyle(style.underlineStyle())
                .withUnderlineColor(style.underlineColor())
                .withStrikethrough(style.strikethrough())
                .withBaseline(style.baseline())
                .withAllCaps(style.allCaps())
                .withSmallCaps(style.smallCaps())
                .withEffects(style.effects())
                .withHidden(style.hidden())
                .withFontFamily(style.fontFamily())
                .withFontSize(style.fontSize())
                .withColor(style.color())
                .withBackground(style.background())
                .withHighlight(style.highlight())
                .withKerning(style.kerning())
                .withCharacterSpacing(style.characterSpacing())
                .withHorizontalScaling(style.horizontalScaling())
                .withPosition(style.position())
                .withBorder(style.border())
                .withCharacterStyleName(characterStyleName);
    }
    /**
     * The list styles of the package as numbering definitions, one per {@code text:list-style}: every
     * {@code text:list-level-style-*} becomes the level with its number. Lists that use the same style therefore share
     * one definition (OF-B01).
     */
    private static Map<String, NumberingDefinition> readListDefinitions(XElement content, XElement styles) {
        Map<String, NumberingDefinition> result = new HashMap<>();
        Set<String> used = new HashSet<>();
        for (XElement root : new XElement[] {styles, content}) {
            if (root == null) {
                continue;
            }
            for (XElement style : root.descendants(TEXT.name("list-style"))) {
                String styleName = attr(style, STYLE, "name");
                if (styleName == null) {
                    continue;
                }
                List<NumberingLevel> levels = readListLevels(style);
                if (levels.isEmpty()) {
                    continue;
                }
                // The style name is the definition name, so the model keeps the identity of the source; a name ODF
                // allows but the model does not is replaced.
                String name = NumberingDefinition.isNcName(styleName) && used.add(styleName) ? styleName : nextDefinitionName(used);
                result.put(styleName, new NumberingDefinition(name, levels));
            }
        }
        return result;
    }

    /** The levels of a {@code text:list-style}, level 1 first, without gaps. */
    private static List<NumberingLevel> readListLevels(XElement style) {
        TreeMap<Integer, NumberingLevel> byLevel = new TreeMap<>();
        for (XElement level : style.elements()) {
            boolean bullet = level.name() == TEXT.name("list-level-style-bullet");
            if (level.name() != TEXT.name("list-level-style-number") && !bullet) {
                continue;
            }
            Integer parsed = OdtComments.parseCount(attr(level, TEXT, "level"));
            int number = parsed != null && parsed >= 1 && parsed <= NumberingDefinition.MAX_LEVELS ? parsed : 1;
            XElement properties = level.element(STYLE.name("text-properties"));
            String color = attr(properties, FO, "color");
            Integer parsedStart = OdtComments.parseCount(attr(level, TEXT, "start-value"));
            int start = parsedStart != null && parsedStart >= 1 ? parsedStart : 1;
            XElement levelProperties = level.element(STYLE.name("list-level-properties"));
            XElement alignment = levelProperties != null ? levelProperties.element(STYLE.name("list-level-label-alignment")) : null;
            String followedBy = attr(alignment, TEXT, "label-followed-by");
            ListSuffix suffix = "space".equals(followedBy) ? ListSuffix.SPACE : "nothing".equals(followedBy) ? ListSuffix.NOTHING : ListSuffix.TAB;
            byLevel.put(number, new NumberingLevel()
                    .withKind(bullet ? ListKind.BULLET : ListKind.NUMBER)
                    .withFormat(numberFormatOf(attr(level, STYLE, "num-format")))
                    .withStart(start)
                    .withSuffix(suffix)
                    .withNumberColor(color != null ? Color.tryParseHex(color).orElse(null) : null)
                    .withNumberBold(isBold(attr(properties, FO, "font-weight"))));
        }

        if (byLevel.isEmpty()) {
            return List.of();
        }

        // A level without a style of its own repeats the one before it; levels before the first defined one repeat the
        // first (the model keeps nine levels without gaps).
        List<NumberingLevel> levels = new ArrayList<>(NumberingDefinition.MAX_LEVELS);
        NumberingLevel current = byLevel.firstEntry().getValue();
        for (int number = 1; number <= NumberingDefinition.MAX_LEVELS; number++) {
            NumberingLevel level = byLevel.get(number);
            if (level != null) {
                current = level;
            }
            levels.add(current);
        }
        return levels;
    }

    /** A definition name that is free and a valid NCName. */
    private static String nextDefinitionName(Set<String> used) {
        for (int index = 1;; index++) {
            String name = "Numbering" + index;
            if (used.add(name)) {
                return name;
            }
        }
    }

    /** "bold" or a numeric weight of at least 600 (ODF uses the XSL-FO values). */
    private static boolean isBold(String weight) {
        if ("bold".equals(weight)) {
            return true;
        }
        Integer numeric = OdtComments.parseCount(weight);
        return numeric != null && numeric >= 600;
    }

    /** The number format of a list level (ODF uses the XSL-FO values). */
    private static ListNumberFormat numberFormatOf(String value) {
        if (value == null) {
            return ListNumberFormat.DECIMAL;
        }
        return switch (value) {
            case "i" -> ListNumberFormat.LOWER_ROMAN;
            case "I" -> ListNumberFormat.UPPER_ROMAN;
            case "a" -> ListNumberFormat.LOWER_LETTER;
            case "A" -> ListNumberFormat.UPPER_LETTER;
            default -> ListNumberFormat.DECIMAL;
        };
    }

    /** Page layouts (pm1 …) from styles.xml: name → (size, margins, orientation, borders). */
    private static Map<String, SectionProps> readPageLayouts(XElement styles) {
        Map<String, SectionProps> result = new LinkedHashMap<>();
        if (styles == null) {
            return result;
        }

        for (XElement layout : styles.descendants(STYLE.name("page-layout"))) {
            String name = attr(layout, STYLE, "name");
            List<XElement> found = layout.descendants(STYLE.name("page-layout-properties"));
            XElement props = found.isEmpty() ? null : found.get(0);
            if (name == null || props == null) {
                continue;
            }

            // LibreOffice writes lengths in cm or in; negative or missing values fall back.
            double width = points(attr(props, FO, "page-width"), PageSize.A4.width().points());
            double height = points(attr(props, FO, "page-height"), PageSize.A4.height().points());
            if (width <= 0 || height <= 0) {
                width = PageSize.A4.width().points();
                height = PageSize.A4.height().points();
            }

            result.put(name, new SectionProps(
                    new PageSize(Length.fromPoints(width), Length.fromPoints(height)),
                    new PageMargins(
                            Length.fromPoints(Math.max(0, points(attr(props, FO, "margin-top"), 72))),
                            Length.fromPoints(Math.max(0, points(attr(props, FO, "margin-right"), 72))),
                            Length.fromPoints(Math.max(0, points(attr(props, FO, "margin-bottom"), 72))),
                            Length.fromPoints(Math.max(0, points(attr(props, FO, "margin-left"), 72)))),
                    "landscape".equals(attr(props, STYLE, "print-orientation")) || width > height ? PageOrientation.LANDSCAPE : PageOrientation.PORTRAIT,
                    readPageBorders(props)));
        }
        return result;
    }

    /** Reads the page border of a page layout (AJ05): the border strings of the four sides. */
    private static PageBorders readPageBorders(XElement props) {
        ParagraphBorder top = parseBorder(attr(props, FO, "border-top"));
        ParagraphBorder bottom = parseBorder(attr(props, FO, "border-bottom"));
        ParagraphBorder left = parseBorder(attr(props, FO, "border-left"));
        ParagraphBorder right = parseBorder(attr(props, FO, "border-right"));
        if (top == null && bottom == null && left == null && right == null) {
            return null;
        }
        return new PageBorders().withTop(top).withBottom(bottom).withLeft(left).withRight(right);
    }

    /** Parses a border string (for example "0.5pt solid #000000"). */
    private static ParagraphBorder parseBorder(String value) {
        if (NetChar.isNullOrWhiteSpace(value)) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        for (String part : value.split(" ", -1)) {
            if (!part.isEmpty()) {
                parts.add(part);
            }
        }
        if (parts.size() < 2) {
            return null;
        }

        double width = points(parts.get(0), 0.5);
        if (width <= 0) {
            return null;
        }

        BorderStyle style = switch (parts.get(1).toLowerCase(Locale.ROOT)) {
            case "double" -> BorderStyle.DOUBLE;
            case "dotted" -> BorderStyle.DOTTED;
            case "dashed" -> BorderStyle.DASHED;
            case "none", "hidden" -> BorderStyle.NONE;
            default -> BorderStyle.SINGLE;
        };
        if (style == BorderStyle.NONE) {
            return null;
        }

        Color color = parts.size() > 2 ? parseColor(parts.get(2)) : null;
        return new ParagraphBorder(style, Length.fromPoints(width), color);
    }

    /** The header/footer blocks of a master page (styles.xml). */
    private record MasterBands(HeaderFooter header, HeaderFooter footer, HeaderFooter firstHeader, HeaderFooter firstFooter, HeaderFooter evenHeader,
            HeaderFooter evenFooter) {}

    private static Map<String, MasterBands> readMasterPageBands(XElement styles, ReadContext context, Map<String, SectionProps> pageLayouts) {
        Map<String, MasterBands> result = new LinkedHashMap<>();
        if (styles == null) {
            return result;
        }

        for (XElement master : styles.descendants(STYLE.name("master-page"))) {
            String name = attr(master, STYLE, "name");
            if (name == null) {
                continue;
            }

            // A table in a band with relative columns needs the width of its page layout.
            String layoutName = attr(master, STYLE, "page-layout-name");
            SectionProps layout = layoutName != null ? pageLayouts.get(layoutName) : null;
            ReadContext masterContext = context;
            if (layout != null) {
                masterContext = context.copy();
                masterContext.availableWidth = contentWidth(layout.pageSize(), layout.margins(), layout.orientation());
            }
            result.put(name, new MasterBands(
                    readBand(master.element(STYLE.name("header")), masterContext),
                    readBand(master.element(STYLE.name("footer")), masterContext),
                    readBand(master.element(STYLE.name("header-first")), masterContext),
                    readBand(master.element(STYLE.name("footer-first")), masterContext),
                    readBand(master.element(STYLE.name("header-left")), masterContext),
                    readBand(master.element(STYLE.name("footer-left")), masterContext)));
        }
        return result;
    }

    private static HeaderFooter readBand(XElement band, ReadContext context) {
        if (band == null) {
            return null;
        }
        return new HeaderFooter("false".equals(attr(band, STYLE, "display")) ? List.of() : readBlocks(context, band.elements(), null, null));
    }

    private static Map<String, String> readMasterPages(XElement styles) {
        Map<String, String> result = new HashMap<>();
        if (styles == null) {
            return result;
        }
        for (XElement master : styles.descendants(STYLE.name("master-page"))) {
            String name = attr(master, STYLE, "name");
            String layout = attr(master, STYLE, "page-layout-name");
            if (name != null && layout != null) {
                result.put(name, layout);
            }
        }
        return result;
    }

    private static List<Section> readSections(XElement content, ReadContext context, Map<String, SectionProps> pageLayouts,
            Map<String, String> masterPages, Map<String, MasterBands> masterPageBands) {
        Map<String, ParagraphStyleLink> paragraphStyles = context.paragraphStyles;
        // The master page of every paragraph style: the nearest one along its parent chain, each style resolved once.
        Map<String, String> styleMasterPages = StyleChain.resolveAll(paragraphStyles.keySet(),
                name -> paragraphStyles.containsKey(name) ? paragraphStyles.get(name).parent() : null, paragraphStyles::containsKey,
                (String) null, (inherited, name) -> paragraphStyles.get(name).masterPage() != null ? paragraphStyles.get(name).masterPage() : inherited);
        XElement officeBody = content.element(OFFICE.name("body"));
        XElement bodyText = officeBody != null ? officeBody.element(OFFICE.name("text")) : null;
        if (bodyText == null) {
            throw new DocumentValidationException("content.xml contains no office:text.");
        }

        // Our writer puts each section into a text:section. Foreign files (LibreOffice, Word) usually have content
        // directly in office:text; contiguous content outside a text:section therefore form their own section.
        List<Section> sections = new ArrayList<>();
        List<XElement> loose = new ArrayList<>();
        for (XElement element : bodyText.elements()) {
            if (element.name() != TEXT.name("section")) {
                loose.add(element);
                continue;
            }
            if (loose.stream().anyMatch(OdtDocumentReader::isContent)) {
                addSection(withoutUserFields(loose), context, styleMasterPages, masterPages, pageLayouts, masterPageBands, sections);
            }
            loose = new ArrayList<>();
            addSection(element.elements(), context, styleMasterPages, masterPages, pageLayouts, masterPageBands, sections);
        }

        if (loose.stream().anyMatch(OdtDocumentReader::isContent) || sections.isEmpty()) {
            addSection(withoutUserFields(loose), context, styleMasterPages, masterPages, pageLayouts, masterPageBands, sections);
        }
        return sections;
    }

    private static List<XElement> withoutUserFields(List<XElement> elements) {
        List<XElement> result = new ArrayList<>();
        for (XElement element : elements) {
            if (element.name() != TEXT.name("user-field-decls")) {
                result.add(element);
            }
        }
        return result;
    }

    private static void addSection(List<XElement> elements, ReadContext context, Map<String, String> styleMasterPages, Map<String, String> masterPages,
            Map<String, SectionProps> pageLayouts, Map<String, MasterBands> masterPageBands, List<Section> sections) {
        com.maganati.reglet.internal.Cancellation.check();
        SectionLookup found = resolveSectionProps(elements, styleMasterPages, masterPages, pageLayouts);
        SectionProps props = found.props();
        PageSize pageSize = props != null ? props.pageSize() : PageSize.A4;
        PageMargins margins = props != null ? props.margins() : PageMargins.NORMAL;
        PageOrientation orientation = props != null ? props.orientation() : PageOrientation.PORTRAIT;
        // Relative column widths need the width of the text area; it is known before the blocks are read, so a table
        // without an absolute width can still be resolved.
        ReadContext sectionContext = context.copy();
        sectionContext.availableWidth = contentWidth(pageSize, margins, orientation);
        List<Block> blocks = readBlocks(sectionContext, elements, null, context.blockOrigins);

        MasterBands bands = null;
        if (!masterPageBands.isEmpty()) {
            bands = found.masterPage() != null && masterPageBands.containsKey(found.masterPage())
                    ? masterPageBands.get(found.masterPage()) : masterPageBands.values().iterator().next();
        }
        sections.add(new Section(blocks)
                .withPageSize(pageSize)
                .withMargins(margins)
                .withOrientation(orientation)
                .withPageBorders(props != null ? props.pageBorders() : null)
                .withHeader(bands != null ? bands.header() : null)
                .withFooter(bands != null ? bands.footer() : null)
                .withFirstHeader(bands != null ? bands.firstHeader() : null)
                .withFirstFooter(bands != null ? bands.firstFooter() : null)
                .withEvenHeader(bands != null ? bands.evenHeader() : null)
                .withEvenFooter(bands != null ? bands.evenFooter() : null));
    }

    /** The width of the text area of a page in points. */
    private static double contentWidth(PageSize pageSize, PageMargins margins, PageOrientation orientation) {
        double width = orientation == PageOrientation.LANDSCAPE ? pageSize.height().points() : pageSize.width().points();
        return width - margins.left().points() - margins.right().points();
    }

    private record SectionLookup(SectionProps props, String masterPage) {}

    /**
     * Determines the page layout of a section. The section break is represented by a paragraph style with
     * {@code style:master-page-name}; the first paragraph of the section whose style names a master page determines the
     * page layout.
     */
    private static SectionLookup resolveSectionProps(List<XElement> sectionElements, Map<String, String> styleMasterPages, Map<String, String> masterPages,
            Map<String, SectionProps> pageLayouts) {
        for (XElement section : sectionElements) {
            for (XElement element : section.descendantsAndSelf()) {
                if (element.name() != TEXT.name("p") && element.name() != TEXT.name("h")) {
                    continue;
                }
                String styleName = attr(element, TEXT, "style-name");
                String masterPage = styleName == null ? null : styleMasterPages.get(styleName);
                String layoutName = masterPage != null ? masterPages.get(masterPage) : null;
                SectionProps layout = layoutName != null ? pageLayouts.get(layoutName) : null;
                if (layout != null) {
                    return new SectionLookup(layout, masterPage);
                }
            }
        }

        // Fallback for sections without their own break (e.g. the first) or foreign files: the first page layout.
        for (SectionProps fallback : pageLayouts.values()) {
            return new SectionLookup(fallback, null);
        }
        return new SectionLookup(null, null);
    }

    /** The style names that the writer generates itself and that are therefore not read. */
    private static final Set<String> BUILT_IN_STYLE_NAMES = Set.of("Standard", "Heading1", "Heading2", "Heading3", "Heading4", "Heading5", "Heading6");

    /**
     * The named paragraph styles of the document (phase AC, AC01). A style inherits the properties of its parent style
     * ({@code style:parent-style-name}).
     */
    private static List<ParagraphStyle> readNamedStyles(XElement styles, Map<String, ParagraphStyleLink> links, Map<String, TextRun> runFormats) {
        XElement container = styles != null ? styles.element(OFFICE.name("styles")) : null;
        if (container == null) {
            return List.of();
        }

        ParagraphFormatResolver parents = new ParagraphFormatResolver(links, ParagraphFormat.EMPTY);
        List<ParagraphStyle> result = new ArrayList<>();
        for (XElement style : container.elements(STYLE.name("style"))) {
            if (!"paragraph".equals(attr(style, STYLE, "family"))) {
                continue;
            }
            String name = attr(style, STYLE, "name");
            if (name == null || BUILT_IN_STYLE_NAMES.contains(name)) {
                continue;
            }

            ParagraphStyle paragraph = resolveNamedStyle(style, name, parents);
            // ADR-0010: the run formatting of the style belongs to its definition. The readers do not bake it into the
            // runs, so it has to stay on the named style (as in DOCX).
            TextRun runFormat = runFormats.get(name);
            if (runFormat != null) {
                paragraph = RunFormat.of(runFormat).applyTo(paragraph);
            }
            result.add(paragraph);
        }
        return result;
    }

    /** The formatting of a named paragraph style: its own properties win over the inherited ones of its parent chain. */
    private static ParagraphStyle resolveNamedStyle(XElement style, String name, ParagraphFormatResolver parents) {
        String parentName = attr(style, STYLE, "parent-style-name");
        ParagraphFormat parent = parentName != null ? parents.resolve(parentName) : ParagraphFormat.EMPTY;
        ParagraphFormat own = readParagraphFormat(style);
        return ParagraphFormat.merge(parent, own != null ? own : ParagraphFormat.EMPTY).toStyle().withStyleName(name);
    }

    /**
     * Paragraph styles from content.xml (automatic) and styles.xml (shared) with {@code style:master-page-name} and
     * {@code style:parent-style-name}. Automatic styles take priority.
     */
    private static Map<String, ParagraphStyleLink> readParagraphStyles(XElement content, XElement styles) {
        Map<String, ParagraphStyleLink> result = new LinkedHashMap<>();
        for (XElement root : new XElement[] {styles, content}) {
            if (root == null) {
                continue;
            }
            for (XElement style : root.descendants(STYLE.name("style"))) {
                if (!"paragraph".equals(attr(style, STYLE, "family"))) {
                    continue;
                }
                String name = attr(style, STYLE, "name");
                if (name == null) {
                    continue;
                }
                result.put(name, new ParagraphStyleLink(attr(style, STYLE, "master-page-name"), attr(style, STYLE, "parent-style-name"),
                        readParagraphFormat(style), style.element(STYLE.name("text-properties"))));
            }
        }
        return result;
    }

    /** Linkage of a paragraph style: master page, parent style and direct formatting. */
    private record ParagraphStyleLink(String masterPage, String parent, ParagraphFormat format, XElement textProperties) {}

    /** Direct formatting of a paragraph style (a subset of ODF). */
    private record ParagraphFormat(TextAlignment alignment, Length leftIndent, Length rightIndent, Length firstLineIndent, Length spaceBefore,
            Length spaceAfter, LineSpacing lineSpacing, Color background, Boolean rightToLeft, Boolean breakBefore, Boolean keepWithNext,
            Boolean keepTogether, List<TabStop> tabStops, ParagraphBorders borders, Boolean widowControl, Boolean autoSpace) {
        static final ParagraphFormat EMPTY = new ParagraphFormat(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);

        boolean isEmpty() {
            return alignment == null && leftIndent == null && rightIndent == null && firstLineIndent == null && spaceBefore == null
                    && spaceAfter == null && lineSpacing == null && background == null && rightToLeft == null && breakBefore == null
                    && keepWithNext == null && keepTogether == null && tabStops == null && borders == null && widowControl == null && autoSpace == null;
        }

        ParagraphFormat withWidowControl(Boolean value) {
            return new ParagraphFormat(alignment, leftIndent, rightIndent, firstLineIndent, spaceBefore, spaceAfter, lineSpacing, background, rightToLeft,
                    breakBefore, keepWithNext, keepTogether, tabStops, borders, value, autoSpace);
        }

        ParagraphFormat withSpaceAfter(Length value) {
            return new ParagraphFormat(alignment, leftIndent, rightIndent, firstLineIndent, spaceBefore, value, lineSpacing, background, rightToLeft,
                    breakBefore, keepWithNext, keepTogether, tabStops, borders, widowControl, autoSpace);
        }

        private static <T> T or(T child, T parent) {
            return child != null ? child : parent;
        }

        static ParagraphFormat merge(ParagraphFormat parent, ParagraphFormat child) {
            return new ParagraphFormat(
                    or(child.alignment, parent.alignment),
                    or(child.leftIndent, parent.leftIndent),
                    or(child.rightIndent, parent.rightIndent),
                    or(child.firstLineIndent, parent.firstLineIndent),
                    or(child.spaceBefore, parent.spaceBefore),
                    or(child.spaceAfter, parent.spaceAfter),
                    or(child.lineSpacing, parent.lineSpacing),
                    or(child.background, parent.background),
                    or(child.rightToLeft, parent.rightToLeft),
                    or(child.breakBefore, parent.breakBefore),
                    or(child.keepWithNext, parent.keepWithNext),
                    or(child.keepTogether, parent.keepTogether),
                    or(child.tabStops, parent.tabStops),
                    or(child.borders, parent.borders),
                    or(child.widowControl, parent.widowControl),
                    or(child.autoSpace, parent.autoSpace));
        }

        ParagraphStyle toStyle() {
            ParagraphStyle style = ParagraphStyle.DEFAULT;
            if (alignment != null) {
                style = style.withAlignment(alignment);
            }
            if (leftIndent != null) {
                style = style.withLeftIndent(leftIndent);
            }
            if (rightIndent != null) {
                style = style.withRightIndent(rightIndent);
            }
            if (firstLineIndent != null) {
                style = style.withFirstLineIndent(firstLineIndent);
            }
            // ODF allows negative vertical margins; the model does not.
            if (spaceBefore != null) {
                style = style.withSpaceBefore(Length.fromPoints(Math.max(0, spaceBefore.points())));
            }
            if (spaceAfter != null) {
                style = style.withSpaceAfter(Length.fromPoints(Math.max(0, spaceAfter.points())));
            }
            if (lineSpacing != null) {
                style = style.withLineSpacing(lineSpacing);
            }
            if (background != null) {
                style = style.withBackground(background);
            }
            if (rightToLeft != null) {
                style = style.withRightToLeft(rightToLeft);
            }
            if (breakBefore != null) {
                style = style.withPageBreakBefore(breakBefore);
            }
            if (keepWithNext != null) {
                style = style.withKeepWithNext(keepWithNext);
            }
            if (keepTogether != null) {
                style = style.withKeepTogether(keepTogether);
            }
            if (widowControl != null) {
                style = style.withWidowControl(widowControl);
            }
            if (autoSpace != null) {
                style = style.withEastAsianLatinSpacing(autoSpace).withEastAsianDigitSpacing(autoSpace);
            }
            if (tabStops != null) {
                // ODF counts from the paragraph indent, the model from the margin.
                double indent = leftIndent != null ? leftIndent.points() : 0;
                List<TabStop> stops = new ArrayList<>();
                for (TabStop tab : tabStops) {
                    stops.add(new TabStop(Length.fromPoints(tab.position().points() + indent), tab.alignment(), tab.leader()));
                }
                style = style.withTabStops(stops);
            }
            if (borders != null) {
                style = style.withBorders(borders);
            }
            return style;
        }
    }

    private static Boolean triState(String value, String on, String off) {
        if (on.equals(value)) {
            return true;
        }
        return off.equals(value) ? false : null;
    }

    private static ParagraphFormat readParagraphFormat(XElement style) {
        XElement properties = style.element(STYLE.name("paragraph-properties"));
        if (properties == null) {
            return null;
        }

        LineSpacing lineSpacing = parseLineHeight(attr(properties, FO, "line-height"));
        if (lineSpacing == null) {
            Length atLeast = parseLength(attr(properties, STYLE, "line-height-at-least"));
            lineSpacing = atLeast != null && atLeast.points() > 0 ? LineSpacing.atLeast(atLeast) : null;
        }
        if (lineSpacing == null) {
            lineSpacing = parseLineHeight(attr(properties, STYLE, "line-height")); // written by earlier versions
        }
        String writingMode = attr(properties, STYLE, "writing-mode");
        Boolean rightToLeft = "rl-tb".equals(writingMode) ? Boolean.TRUE : "lr-tb".equals(writingMode) || "lr".equals(writingMode) ? Boolean.FALSE : null;
        ParagraphFormat format = new ParagraphFormat(
                parseAlignment(attr(properties, FO, "text-align")),
                parseLength(attr(properties, FO, "margin-left")),
                parseLength(attr(properties, FO, "margin-right")),
                parseLength(attr(properties, FO, "text-indent")),
                parseLength(attr(properties, FO, "margin-top")),
                parseLength(attr(properties, FO, "margin-bottom")),
                lineSpacing,
                parseColor(attr(properties, FO, "background-color")),
                rightToLeft,
                triState(attr(properties, FO, "break-before"), "page", "auto"),
                triState(attr(properties, FO, "keep-with-next"), "always", "auto"),
                triState(attr(properties, FO, "keep-together"), "always", "auto"),
                readTabStops(properties.element(STYLE.name("tab-stops"))),
                readParagraphBorders(properties),
                readWidowControl(properties),
                triState(attr(properties, STYLE, "text-autospace"), "ideograph-alpha", "none"));
        return format.isEmpty() ? null : format;
    }

    /** Widow and orphan control: on when either keeps lines, off when those stated are 0, else not stated. */
    private static Boolean readWidowControl(XElement properties) {
        Integer widows = NetFormat.tryParseInt(attr(properties, FO, "widows"));
        Integer orphans = NetFormat.tryParseInt(attr(properties, FO, "orphans"));
        if ((widows != null && widows > 0) || (orphans != null && orphans > 0)) {
            return true;
        }
        return widows != null || orphans != null ? false : null;
    }

    private static ParagraphBorders readParagraphBorders(XElement properties) {
        // Present border attributes are an explicit border state; all "none" values mean "no borders" and must not
        // inherit the style (ADR-0016).
        boolean present = false;
        ParagraphBorder[] sides = new ParagraphBorder[4];
        String[] names = {"border-top", "border-right", "border-bottom", "border-left"};
        for (int index = 0; index < names.length; index++) {
            XAttribute attribute = properties.attribute(FO.name(names[index]));
            if (attribute != null) {
                present = true;
                sides[index] = parseBorder(attribute.value());
            }
        }
        return present ? new ParagraphBorders().withTop(sides[0]).withRight(sides[1]).withBottom(sides[2]).withLeft(sides[3]) : null;
    }

    /** Reads the tab stops of a paragraph style (phase AC, AC01). */
    private static List<TabStop> readTabStops(XElement tabStops) {
        if (tabStops == null) {
            return null;
        }
        List<TabStop> stops = new ArrayList<>();
        for (XElement tab : tabStops.elements(STYLE.name("tab-stop"))) {
            Length position = parseLength(attr(tab, STYLE, "position"));
            if (position == null || position.points() < 0) {
                continue;
            }
            String type = attr(tab, STYLE, "type");
            TabStopAlignment alignment = "center".equals(type) ? TabStopAlignment.CENTER : "right".equals(type) ? TabStopAlignment.RIGHT
                    : "char".equals(type) ? TabStopAlignment.DECIMAL : TabStopAlignment.LEFT;
            String leaderText = attr(tab, STYLE, "leader-text");
            TabStopLeader leader = ".".equals(leaderText) ? TabStopLeader.DOT : "-".equals(leaderText) ? TabStopLeader.HYPHEN
                    : "_".equals(leaderText) ? TabStopLeader.UNDERSCORE : TabStopLeader.NONE;
            stops.add(new TabStop(position, alignment, leader));
        }
        return stops;
    }

    private static TextAlignment parseAlignment(String value) {
        if (value == null) {
            return null;
        }
        return switch (value) {
            case "center" -> TextAlignment.CENTER;
            case "right", "end" -> TextAlignment.RIGHT;
            case "justify" -> TextAlignment.JUSTIFY;
            case "left", "start" -> TextAlignment.LEFT;
            default -> null;
        };
    }

    static Length parseLength(String value) {
        if (NetChar.isNullOrWhiteSpace(value)) {
            return null;
        }
        String text = value.strip();
        String number = text.length() >= 2 ? text.substring(0, text.length() - 2) : "";
        if (text.endsWith("pt")) {
            return Length.fromPoints(parseNumber(number));
        }
        if (text.endsWith("cm")) {
            return Length.fromCentimeters(parseNumber(number));
        }
        if (text.endsWith("mm")) {
            return Length.fromMillimeters(parseNumber(number));
        }
        if (text.endsWith("in")) {
            return Length.fromInches(parseNumber(number));
        }
        if (text.endsWith("pc")) {
            return Length.fromPoints(parseNumber(number) * 12);
        }
        if (text.endsWith("px")) {
            return Length.fromPoints(parseNumber(number) * 0.75);
        }
        return null;
    }

    private static double points(String value, double fallback) {
        Length length = parseLength(value);
        return length != null ? length.points() : fallback;
    }

    private static double parseNumber(String text) {
        Double value = NetFormat.tryParseDouble(text);
        return value != null && Double.isFinite(value) ? value : 0;
    }

    private static LineSpacing parseLineHeight(String value) {
        if (NetChar.isNullOrWhiteSpace(value)) {
            return null;
        }
        String text = value.strip();
        if (text.endsWith("%")) {
            Double percent = NetFormat.tryParseDouble(text.substring(0, text.length() - 1));
            if (percent != null) {
                return Double.isFinite(percent) && percent > 0 ? LineSpacing.multiple(percent / 100.0) : null;
            }
        }
        Length length = parseLength(text);
        return length != null && length.points() > 0 ? LineSpacing.exactly(length) : null;
    }

    private static Color parseColor(String value) {
        if (NetChar.isNullOrWhiteSpace(value) || value.equalsIgnoreCase("transparent")) {
            return null;
        }
        try {
            return Color.fromHex(value);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    /**
     * The paragraph style of an element: its resolved paragraph formatting (parent chain, defaults) and, ADR-0010, the
     * run formatting of the style, so the writers apply it as the base of the runs.
     */
    private static ParagraphStyle resolveParagraphStyle(XElement element, ReadContext context) {
        String name = attr(element, TEXT, "style-name");
        return name != null ? resolveParagraphStyle(name, context) : resolveRunFormat(null, context).applyTo(context.paragraphDefaults.toStyle());
    }

    /**
     * The formatting a paragraph inherits from its named style (parent chain and run formatting included, ADR-0011)
     * without any direct formatting of the paragraph.
     */
    private static ParagraphStyle resolveParagraphStyle(String name, ReadContext context) {
        return resolveRunFormat(name, context).applyTo(context.formats.resolve(name).toStyle());
    }

    /** The run formatting of a paragraph style (the default when the style sets none). */
    private static RunFormat resolveRunFormat(String name, ReadContext context) {
        TextRun named = context.paragraphRunFormats.get(name != null ? name : "");
        return RunFormat.of(named != null ? named : context.paragraphRunDefault);
    }

    private static ParagraphStyle resolveParagraphStyleBase(XElement element, ReadContext context) {
        String name = attr(element, TEXT, "style-name");
        return name != null ? resolveParagraphStyle(name, context) : context.paragraphDefaults.toStyle();
    }

    /**
     * The paragraph formats of all styles along their {@code style:parent-style-name} chain over the defaults. Each
     * style is resolved once (StyleChain); a style left out (the writer's own heading style) ends the chain like a
     * missing one.
     */
    private static final class ParagraphFormatResolver {
        private final Map<String, ParagraphStyleLink> styles;
        private final ParagraphFormat defaults;
        private final Map<String, Map<String, ParagraphFormat>> excluding = new HashMap<>();
        private Map<String, ParagraphFormat> all;

        ParagraphFormatResolver(Map<String, ParagraphStyleLink> styles, ParagraphFormat defaults) {
            this.styles = styles;
            this.defaults = defaults;
        }

        ParagraphFormat resolve(String name) {
            if (all == null) {
                all = build(null);
            }
            return all.getOrDefault(name, defaults);
        }

        ParagraphFormat resolveExcluding(String name, String excluded) {
            return excluding.computeIfAbsent(excluded, this::build).getOrDefault(name, defaults);
        }

        private Map<String, ParagraphFormat> build(String excluded) {
            return StyleChain.resolveAll(styles.keySet(), name -> styles.containsKey(name) ? styles.get(name).parent() : null,
                    name -> !name.equals(excluded) && styles.containsKey(name), defaults,
                    (parent, name) -> ParagraphFormat.merge(parent, styles.get(name).format() != null ? styles.get(name).format() : ParagraphFormat.EMPTY));
        }
    }

    /**
     * The run formatting of every paragraph style with the inherited text properties merged in; the own attributes win
     * over the parent's (ODF inheritance works per attribute).
     */
    private static Map<String, TextRun> readParagraphRunFormats(Map<String, ParagraphStyleLink> styles, XElement defaults, Length defaultFontSize) {
        Map<String, XElement> properties = StyleChain.resolveAll(styles.keySet(), name -> styles.containsKey(name) ? styles.get(name).parent() : null,
                styles::containsKey, defaults, (parent, name) -> mergeProperties(parent, styles.get(name).textProperties()));
        Map<String, TextRun> result = new HashMap<>();
        for (String name : styles.keySet()) {
            if (name.isEmpty()) {
                continue;
            }
            result.put(name, runOf(readCharacterStyle(name, properties.get(name), defaultFontSize), null, eastAsianFont(properties.get(name))));
        }
        return result;
    }

    /** Runs start without formatting: the paragraph style provides the base (ADR-0010). */
    private static final TextRun EMPTY_RUN_FORMAT = new TextRun("");
    /**
     * Reads a sequence of block elements. A page break that the writer absorbed into the following paragraph or table
     * style ({@code fo:break-before="page"}) is read back as a page break, except before the first block (there it is
     * the section break).
     */
    private static List<Block> readBlocks(ReadContext context, List<XElement> elements, String listStyle, BlockOriginRecorder origins) {
        List<Block> blocks = new ArrayList<>();
        for (XElement element : elements) {
            int first = blocks.size();
            Integer origin = origins != null ? origins.next() : null;
            if (!blocks.isEmpty() && breaksBefore(context, element) && !(blocks.get(blocks.size() - 1) instanceof PageBreak)) {
                blocks.add(new PageBreak());
            }

            readBlock(context, element, blocks, listStyle);
            if (origin != null) {
                origins.record(blocks, first, origin);
            }
        }
        return blocks;
    }

    private static boolean breaksBefore(ReadContext context, XElement element) {
        if (element.name() == TABLE.name("table")) {
            String tableStyle = attr(element, TABLE, "style-name");
            return tableStyle != null && context.tableBreaks.contains(tableStyle);
        }
        String styleName = attr(element, TEXT, "style-name");
        return (element.name() == TEXT.name("p") || element.name() == TEXT.name("h"))
                && !isPageBreakParagraph(element)
                && styleName != null
                && Boolean.TRUE.equals(context.formats.resolve(styleName).breakBefore());
    }

    private static final XName DRAW_FRAME = DRAW.name("frame");
    private static final Set<XName> BASIC_SHAPES = Set.of(DRAW.name("rect"), DRAW.name("ellipse"), DRAW.name("line"), DRAW.name("path"));

    private static void readBlock(ReadContext context, XElement element, List<Block> blocks, String listStyle) {
        ReaderGuard.ensureStack();
        if (element.name() == TEXT.name("h")) {
            HeadingLevel level = outlineLevel(element);
            String headingStyleName = attr(element, TEXT, "style-name");
            // The formatting of the writer's named heading style (HeadingN) is the heading default and not direct
            // formatting of this heading.
            ParagraphStyle headingStyle = headingStyleName != null
                    ? context.formats.resolveExcluding(headingStyleName, Heading.styleNameFor(level)).toStyle()
                    : context.paragraphDefaults.toStyle();
            TextRun headingRunFormat = headingStyleName != null ? context.paragraphRunFormats.get(headingStyleName) : null;
            Length headingFontSize = headingRunFormat != null ? headingRunFormat.fontSize() : null;
            List<Inline> inlines = readInlineContent(element.nodes(), EMPTY_RUN_FORMAT, context, headingFontSize != null ? headingFontSize : context.defaultFontSize);
            blocks.add(new Heading(level, inlines).withStyle(withoutBreak(headingStyle).withStyleName(Heading.styleNameFor(level))));
            readFrames(context, element, blocks);
        } else if (element.name() == TEXT.name("p")) {
            String paragraphStyleName = attr(element, TEXT, "style-name");
            ParagraphStyle paragraphStyle = withoutBreak(resolveParagraphStyle(element, context));
            List<Inline> inlines = readInlineContent(element.nodes(), EMPTY_RUN_FORMAT, context,
                    paragraphStyle.fontSize() != null ? paragraphStyle.fontSize() : context.defaultFontSize);
            if (isPageBreakParagraph(element)) {
                blocks.add(new PageBreak());
            } else if (!inlines.isEmpty()) {
                boolean keepsReference = paragraphStyleName != null && context.namedStyleNames.contains(paragraphStyleName);
                blocks.add(new Paragraph(inlines)
                        .withStyle(keepsReference ? paragraphStyle.withStyleName(paragraphStyleName) : paragraphStyle)
                        // ADR-0011: the formatting of the named style is kept apart, so a later edit of the style reaches
                        // this paragraph and the writer writes a reference.
                        .withSourceStyleBase(keepsReference ? withoutBreak(resolveParagraphStyleBase(element, context)) : null));
            }
            readFrames(context, element, blocks);
        } else if (element.name() == TEXT.name("list")) {
            blocks.add(readList(context, element, listStyle));
        } else if (element.name() == TABLE.name("table")) {
            blocks.add(readTable(context, element));
        } else if (element.name() == DRAW_FRAME) {
            Block frameBlock = readFrame(context, element);
            if (frameBlock != null) {
                blocks.add(frameBlock);
            }
        }
    }

    /**
     * Images and shapes are anchored to paragraphs in ODT; they are read as block-level images and shapes. A frame or
     * shape inside another one, or inside a group (a diagram, ADR-0030), belongs to it and is not read on its own.
     */
    private static void readFrames(ReadContext context, XElement paragraph, List<Block> blocks) {
        // ADR-0024: a form control placed in the paragraph becomes a form field block.
        for (XElement control : paragraph.descendants(DRAW.name("control"))) {
            FormField formField = OdtForms.toField(control, context.controls);
            if (formField != null) {
                blocks.add(formField);
            } else {
                warn(context.warnings, "ODT: a form control that is not a text, check box, list box or radio button is not mapped when reading.");
            }
        }

        for (XElement frame : paragraph.descendants()) {
            if (frame.name() != DRAW_FRAME && !BASIC_SHAPES.contains(frame.name())) {
                continue;
            }
            boolean nested = false;
            for (XElement ancestor : frame.ancestors()) {
                if (ancestor == paragraph) {
                    break;
                }
                if (ancestor.name() == DRAW_FRAME || BASIC_SHAPES.contains(ancestor.name()) || ancestor.name() == DRAW.name("g")) {
                    nested = true;
                    break;
                }
            }
            if (nested) {
                continue;
            }

            if (frame.name() != DRAW_FRAME || frame.element(DRAW.name("text-box")) != null) {
                DrawingShape shape = readShape(context, frame);
                if (shape != null) {
                    blocks.add(shape);
                }
            } else {
                Block frameBlock = readFrame(context, frame);
                if (frameBlock != null) {
                    blocks.add(frameBlock);
                }
            }
        }
    }

    private static boolean inStyles(XElement element) {
        return element.ancestors().stream().anyMatch(ancestor -> ancestor.name() == OFFICE.name("document-styles"));
    }

    private static ImageWrap wrapOf(boolean anchored, String wrap, String runThrough) {
        if (!anchored) {
            return ImageWrap.NONE;
        }
        if ("none".equals(wrap)) {
            return ImageWrap.TOP_AND_BOTTOM;
        }
        if ("run-through".equals(wrap)) {
            return "foreground".equals(runThrough) ? ImageWrap.IN_FRONT : ImageWrap.BEHIND;
        }
        return ImageWrap.SQUARE;
    }

    private static final Pattern TRANSFORM = Pattern.compile("^\\s*rotate\\s*\\(\\s*(\\S+?)\\s*\\)\\s*translate\\s*\\(\\s*(\\S+)\\s+(\\S+?)\\s*\\)\\s*$");

    /**
     * Reads a shape or text box (ADR-0022): {@code draw:rect}, {@code draw:ellipse}, {@code draw:line},
     * {@code draw:path} and a frame with a text box. Solid fill and outline are mapped; a rotated line comes back as an
     * unrotated line between its end points.
     */
    private static DrawingShape readShape(ReadContext context, XElement element) {
        List<ReadWarning> warnings = context.warnings;
        String name = attr(element, DRAW, "style-name");
        Map<String, XElement> graphicStyles = inStyles(element) ? context.bandGraphicStyles : context.graphicStyles;
        XElement properties = name != null ? graphicStyles.get(name) : null;
        String anchorType = attr(element, TEXT, "anchor-type");
        boolean anchored = anchorType != null && !anchorType.equals("as-char");
        FloatPlacement placement = anchored ? readFramePlacement(properties, warnings) : DEFAULT_PLACEMENT;
        ImageWrap shapeWrap = wrapOf(anchored, attr(properties, STYLE, "wrap"), attr(properties, STYLE, "run-through"));

        Length width;
        Length height;
        double x;
        double y;
        boolean isLine = element.name().localName().equals("line");
        if (isLine) {
            Double[] points = new Double[4];
            String[] names = {"x1", "y1", "x2", "y2"};
            for (int index = 0; index < 4; index++) {
                Length value = readImageLength(attr(element, SVG, names[index]), false, warnings);
                points[index] = value != null ? value.points() : null;
            }
            for (Double point : points) {
                if (point == null) {
                    warn(warnings, "ODT: a line without end points is not mapped when reading.");
                    return null;
                }
            }
            width = Length.fromPoints(Math.abs(points[2] - points[0]));
            height = Length.fromPoints(Math.abs(points[3] - points[1]));
            x = Math.min(points[0], points[2]);
            y = Math.min(points[1], points[3]);
            if ((points[2] - points[0]) * (points[3] - points[1]) < 0) {
                warn(warnings, "ODT: a line that rises from left to right is approximated when reading.");
            }
        } else {
            width = readImageLength(attr(element, SVG, "width"), true, warnings);
            height = readImageLength(attr(element, SVG, "height"), true, warnings);
            Length xLength = readImageLength(attr(element, SVG, "x"), false, warnings);
            Length yLength = readImageLength(attr(element, SVG, "y"), false, warnings);
            x = xLength != null ? xLength.points() : 0;
            y = yLength != null ? yLength.points() : 0;
        }

        if (width == null || height == null) {
            String drawingName = attr(element, DRAW, "name");
            warn(warnings, NetChar.isNullOrWhiteSpace(drawingName)
                    ? "ODT: the drawing object 'draw:" + element.name().localName() + "' is not mapped when reading."
                    : "ODT: the drawing object 'draw:" + element.name().localName() + "' ('" + drawingName + "') is not mapped when reading.");
            return null;
        }

        // "rotate (a) translate (tx ty)": the shape turns about its top left corner, then moves by t.
        double rotation = 0.0;
        String transform = attr(element, DRAW, "transform");
        if (!isLine && transform != null) {
            Matcher match = TRANSFORM.matcher(transform);
            Double radians = match.matches() ? NetFormat.tryParseDouble(match.group(1)) : null;
            Length tx = radians != null && Double.isFinite(radians) ? readImageLength(match.group(2), false, warnings) : null;
            Length ty = tx != null ? readImageLength(match.group(3), false, warnings) : null;
            if (ty != null) {
                rotation = -radians * 180.0 / Math.PI;
                double halfWidth = width.points() / 2;
                double halfHeight = height.points() / 2;
                double[] r = OdtShapes.rotate(halfWidth, halfHeight, 0, 0, rotation);
                x = tx.points() + r[0] - halfWidth;
                y = ty.points() + r[1] - halfHeight;
            } else {
                warn(warnings, "ODT: a shape transform other than rotate and translate is not mapped when reading.");
            }
        }

        String fillKind = attr(properties, DRAW, "fill");
        Color fill = null;
        java.util.Optional<Color> fillColor = "solid".equals(fillKind) ? tryParseHex(attr(properties, DRAW, "fill-color")) : java.util.Optional.empty();
        if (fillColor.isPresent()) {
            fill = fillColor.get();
        } else if (fillKind != null && !fillKind.equals("none") && !fillKind.equals("solid")) {
            warn(warnings, "ODT: the shape fill '" + fillKind + "' is not mapped when reading.");
        }

        String strokeKind = attr(properties, DRAW, "stroke");
        Color outline = null;
        ShapeDash dash = ShapeDash.SOLID;
        Length outlineWidth = Length.fromPoints(1);
        if ("solid".equals(strokeKind) || "dash".equals(strokeKind)) {
            outline = tryParseHex(attr(properties, SVG, "stroke-color")).orElse(Color.BLACK);
            Length strokeWidth = parseLength(attr(properties, SVG, "stroke-width"));
            if (strokeWidth != null && strokeWidth.points() > 0) {
                outlineWidth = strokeWidth;
            }
            if (strokeKind.equals("dash")) {
                String strokeDash = attr(properties, DRAW, "stroke-dash");
                dash = strokeDash != null && strokeDash.toLowerCase(Locale.ROOT).contains("dot") ? ShapeDash.DOT : ShapeDash.DASH;
            }
        } else if (strokeKind != null && !strokeKind.equals("none")) {
            warn(warnings, "ODT: the shape outline '" + strokeKind + "' is not mapped when reading.");
        }

        ShapeKind kind;
        List<Block> content = null;
        List<ShapePathStep> steps = null;
        switch (element.name().localName()) {
            case "frame" -> {
                kind = ShapeKind.TEXT_BOX;
                content = new ArrayList<>();
                for (XElement child : element.element(DRAW.name("text-box")).elements()) {
                    List<Block> read = new ArrayList<>();
                    readBlock(context, child, read, null);
                    boolean other = false;
                    for (Block block : read) {
                        if (block instanceof Paragraph || block instanceof Heading) {
                            content.add(block);
                        } else {
                            other = true;
                        }
                    }
                    if (other) {
                        warn(warnings, "ODT: a text box holds only paragraphs when read; other content in it is not mapped.");
                    }
                }
            }
            case "ellipse" -> kind = ShapeKind.ELLIPSE;
            case "line" -> kind = ShapeKind.LINE;
            case "path" -> {
                kind = ShapeKind.FREEFORM;
                steps = readShapePath(element, width, height);
                if (steps == null) {
                    warn(warnings, "ODT: a path other than absolute M, L, C and Z commands is not mapped when reading.");
                    return null;
                }
            }
            default -> {
                XAttribute radius = element.attribute(DRAW.name("corner-radius"));
                Length radiusLength = radius != null ? parseLength(radius.value()) : null;
                kind = radiusLength != null && radiusLength.points() > 0 ? ShapeKind.ROUND_RECTANGLE : ShapeKind.RECTANGLE;
            }
        }

        try {
            XElement title = element.element(SVG.name("title"));
            return new DrawingShape(kind, width, height, content, steps)
                    .withFill(fill)
                    .withOutline(outline)
                    .withOutlineWidth(outlineWidth)
                    .withDash(dash)
                    .withRotation(rotation)
                    .withWrap(shapeWrap)
                    .withOffsetX(anchored ? Length.fromPoints(x) : null)
                    .withOffsetY(anchored ? Length.fromPoints(y) : null)
                    .withHorizontalRelativeTo(placement.horizontalRelativeTo())
                    .withVerticalRelativeTo(placement.verticalRelativeTo())
                    .withHorizontalAlignment(placement.horizontalAlignment())
                    .withVerticalAlignment(placement.verticalAlignment())
                    .withAltText(title != null ? title.value() : null);
        } catch (IllegalArgumentException exception) {
            warn(warnings, "ODT: a shape with an invalid size or path is not mapped when reading.");
            return null;
        }
    }

    /** {@code Color.TryParseHex}; a null text is no color. */
    private static java.util.Optional<Color> tryParseHex(String text) {
        return text == null ? java.util.Optional.empty() : Color.tryParseHex(text);
    }

    private static final Pattern PATH_TOKEN = Pattern.compile("[A-Za-z]|[-+]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][-+]?\\d+)?");

    /** The steps of {@code svg:d} (absolute M, L, C, Z), scaled from the view box to the shape's size. */
    private static List<ShapePathStep> readShapePath(XElement element, Length width, Length height) {
        String viewBox = attr(element, SVG, "viewBox");
        List<Double> box = new ArrayList<>();
        for (String part : (viewBox != null ? viewBox : "").split("[ ,\\t]")) {
            if (!part.isEmpty()) {
                Double value = NetFormat.tryParseDouble(part);
                box.add(value != null ? value : Double.NaN);
            }
        }
        if (box.size() != 4 || box.stream().anyMatch(value -> !Double.isFinite(value)) || box.get(2) <= 0 || box.get(3) <= 0) {
            return null;
        }

        String data = attr(element, SVG, "d");
        List<String> tokens = new ArrayList<>();
        Matcher matcher = PATH_TOKEN.matcher(data != null ? data : "");
        while (matcher.find()) {
            tokens.add(matcher.group());
        }
        double scaleX = width.points() / box.get(2);
        double scaleY = height.points() / box.get(3);
        List<ShapePathStep> steps = new ArrayList<>();
        int[] index = {0};
        while (index[0] < tokens.size()) {
            String command = tokens.get(index[0]++);
            Length[] values;
            switch (command) {
                case "M", "L" -> {
                    values = take(tokens, index, 2, box, scaleX, scaleY);
                    if (values == null) {
                        return null;
                    }
                    steps.add(new ShapePathStep(command.equals("M") ? ShapePathCommand.MOVE_TO : ShapePathCommand.LINE_TO, values[0], values[1]));
                }
                case "C" -> {
                    values = take(tokens, index, 6, box, scaleX, scaleY);
                    if (values == null) {
                        return null;
                    }
                    steps.add(new ShapePathStep(ShapePathCommand.CUBIC_TO, values[4], values[5], values[0], values[1], values[2], values[3]));
                }
                case "Z", "z" -> steps.add(new ShapePathStep(ShapePathCommand.CLOSE, Length.ZERO, Length.ZERO));
                default -> {
                    return null;
                }
            }
        }
        return steps.isEmpty() ? null : steps;
    }

    private static Length[] take(List<String> tokens, int[] index, int count, List<Double> box, double scaleX, double scaleY) {
        Length[] values = new Length[count];
        for (int i = 0; i < count; i++) {
            Double number = index[0] < tokens.size() ? NetFormat.tryParseDouble(tokens.get(index[0])) : null;
            if (number == null || !Double.isFinite(number)) {
                return null;
            }
            index[0]++;
            values[i] = Length.fromPoints(i % 2 == 0 ? (number - box.get(0)) * scaleX : (number - box.get(1)) * scaleY);
        }
        return values;
    }

    /** The break before a paragraph is represented by a separate page break block. */
    private static ParagraphStyle withoutBreak(ParagraphStyle style) {
        return Boolean.TRUE.equals(style.pageBreakBefore()) ? style.withPageBreakBefore(false) : style;
    }

    /** Table styles (automatic and shared) that start the table on a new page. */
    private static Set<String> readTableBreaks(XElement content, XElement styles) {
        Set<String> result = new HashSet<>();
        for (XElement root : new XElement[] {styles, content}) {
            for (XElement style : stylesOf(root)) {
                String name = attr(style, STYLE, "name");
                XElement properties = style.element(STYLE.name("table-properties"));
                if ("table".equals(attr(style, STYLE, "family")) && name != null && "page".equals(attr(properties, FO, "break-before"))) {
                    result.add(name);
                }
            }
        }
        return result;
    }
    /** The style tables and the warning list shared while reading one package; {@link #copy()} shares the mutable parts. */
    private static final class ReadContext implements Cloneable {
        final ZipReader zip;
        final Map<String, ParagraphStyleLink> paragraphStyles;
        Map<String, TextStyle> textStyles;
        final Map<String, NumberingDefinition> listDefinitions;
        final Set<String> tableBreaks;
        final List<ReadWarning> warnings;
        TableReadBudget tableBudget = new TableReadBudget();
        /** The media budget of this read (shared by copies). */
        ReaderGuard.MediaBudget media = new ReaderGuard.MediaBudget();
        /** The chart point budget of this read (shared by copies). */
        ReaderGuard.ChartBudget charts = new ReaderGuard.ChartBudget();
        /** The form controls of {@code office:forms} by id (ADR-0024). */
        Map<String, XElement> controls = Map.of();
        /** The comments of {@code content.xml} (ADR-0026). */
        OdtComments.Comments comments = OdtComments.Comments.EMPTY;
        /** The tracked changes of {@code content.xml} (ADR-0027). */
        OdtRevisions.Source revisions = new OdtRevisions.Source();
        /** The numbering definitions collected while reading; a list style adds its own. */
        List<NumberingDefinition> numbering = new ArrayList<>();
        Map<String, CellStyle> cellStyles = Map.of();
        Map<String, ColumnStyle> columnStyles = Map.of();
        Map<String, RowStyle> rowStyles = Map.of();
        Map<String, TableStyleInfo> tableStyles = Map.of();
        Map<String, XElement> graphicStyles = Map.of();
        Map<String, XElement> bandGraphicStyles = Map.of();
        /** Where each top-level block came from, used by the writer (AF12). */
        BlockOriginRecorder blockOrigins = new BlockOriginRecorder();
        /** The run formatting per paragraph style name, resolved once per read. */
        Map<String, TextRun> paragraphRunFormats = Map.of();
        /** The paragraph defaults ({@code style:default-style}), the root of the inheritance. */
        ParagraphFormat paragraphDefaults = ParagraphFormat.EMPTY;
        /** The paragraph formats of all styles over the defaults, each resolved once. */
        ParagraphFormatResolver formats = new ParagraphFormatResolver(Map.of(), ParagraphFormat.EMPTY);
        /** The paragraph style names that exist in the model; a body paragraph keeps a reference only to one of them (ADR-0011). */
        Set<String> namedStyleNames = Set.of();
        /** The document font size, the last fallback for a numeric baseline shift. */
        Length defaultFontSize = DocumentDefaults.DEFAULT.fontSize();
        /** The width of the text area of the current section in points. */
        double availableWidth = PageSize.A4.width().points() - PageMargins.NORMAL.left().points() - PageMargins.NORMAL.right().points();
        /** The run formatting of {@code style:default-style} for paragraphs without a style. */
        TextRun paragraphRunDefault = new TextRun("");
        private Map<String, String> listNames = new HashMap<>();

        ReadContext(ZipReader zip, Map<String, ParagraphStyleLink> paragraphStyles, Map<String, TextStyle> textStyles,
                Map<String, NumberingDefinition> listDefinitions, Set<String> tableBreaks, List<ReadWarning> warnings) {
            this.zip = zip;
            this.paragraphStyles = paragraphStyles;
            this.textStyles = textStyles;
            this.listDefinitions = listDefinitions;
            this.tableBreaks = tableBreaks;
            this.warnings = warnings;
        }

        /** A shallow copy, as C# {@code with}: the budgets, lists and recorders stay shared. */
        ReadContext copy() {
            try {
                return (ReadContext) super.clone();
            } catch (CloneNotSupportedException e) {
                throw new AssertionError(e);
            }
        }

        /**
         * The name of the numbering definition of a list style with the given start value of its first item; the
         * definition is created once, so all lists that use the style share it (OF-B01).
         */
        String listName(String styleName, int start) {
            String key = styleName + "\u0000" + start;
            String existing = listNames.get(key);
            if (existing != null) {
                return existing;
            }

            NumberingDefinition template = listDefinitions.get(styleName);
            if (template == null) {
                template = fallbackDefinition(styleName);
            }
            NumberingDefinition definition;
            if (start == template.levels().get(0).start()) {
                definition = new NumberingDefinition(uniqueName(template.name()), template.levels());
            } else {
                List<NumberingLevel> levels = new ArrayList<>(template.levels());
                levels.set(0, levels.get(0).withStart(start));
                definition = new NumberingDefinition(uniqueName(template.name() + "_" + start), levels);
            }
            numbering.add(definition);
            listNames.put(key, definition.name());
            return definition.name();
        }

        /** A definition for a list style the package does not define. */
        private static NumberingDefinition fallbackDefinition(String styleName) {
            return new NumberingDefinition("ListFallback", List.of(new NumberingLevel().withKind(styleName.contains("Bullet") ? ListKind.BULLET : ListKind.NUMBER)));
        }

        /** A definition name that is free in this document and a valid NCName. */
        private String uniqueName(String name) {
            if (NumberingDefinition.isNcName(name) && numbering.stream().noneMatch(entry -> entry.name().equals(name))) {
                return name;
            }
            for (int index = 1;; index++) {
                String candidate = name + "_" + index;
                if (numbering.stream().noneMatch(entry -> entry.name().equals(candidate))) {
                    return candidate;
                }
            }
        }
    }

    private static final class TableReadBudget {
        long rows;
        long cells;

        void add(long addedRows, long addedCells) {
            if (addedRows > ResourceLimits.DEFAULT.maxBlocks() - rows || addedCells > ResourceLimits.DEFAULT.maxTableCells() - cells) {
                throw new DocumentValidationException("ODT: expanded tables exceed the reader resource limits.");
            }
            rows += addedRows;
            cells += addedCells;
        }
    }

    private static Map<String, XElement> readGraphicStyles(XElement content, XElement styles, List<ReadWarning> warnings) {
        Map<String, Link> links = new LinkedHashMap<>();
        for (XElement document : new XElement[] {styles, content}) {
            for (XElement style : stylesOf(document)) {
                String name = attr(style, STYLE, "name");
                if ("graphic".equals(attr(style, STYLE, "family")) && name != null) {
                    links.put(name, new Link(attr(style, STYLE, "parent-style-name"), style.element(STYLE.name("graphic-properties"))));
                }
            }
        }
        if (hasBrokenChain(links)) {
            warn(warnings, "ODT: a graphic style has a missing or cyclic parent and may be incomplete.");
        }
        Map<String, XElement> resolved = resolveAllProperties(links);
        Map<String, XElement> result = new HashMap<>();
        for (String name : links.keySet()) {
            if (resolved.get(name) != null) {
                result.put(name, resolved.get(name));
            }
        }
        return result;
    }

    /** The package path of a local link: unescaped, without "./" and surrounding slashes. */
    private static String localPath(String href) {
        String path = NetUri.unescapeDataString(href);
        return trimSlashes(path.startsWith("./") ? path.substring(2) : path);
    }

    private static String trimSlashes(String path) {
        int start = 0;
        int end = path.length();
        while (start < end && path.charAt(start) == '/') {
            start++;
        }
        while (end > start && path.charAt(end - 1) == '/') {
            end--;
        }
        return path.substring(start, end);
    }

    /** A frame with a chart object (ADR-0025) becomes a chart, any other frame is read as an image. */
    private static Block readFrame(ReadContext context, XElement frame) {
        XElement ole = frame.element(DRAW.name("object-ole"));
        if (ole != null) {
            return readEmbeddedObject(context, frame, ole);
        }

        XElement obj = frame.element(DRAW.name("object"));
        String href = attr(obj, XLINK, "href");
        if (obj == null || href == null || href.isEmpty()) {
            return readImage(context, frame);
        }

        String folder = localPath(href);
        ZipReader.Entry entry = context.zip.entry(folder + "/content.xml");
        if (entry == null) {
            warn(context.warnings, "ODT: the embedded object '" + href + "' is missing and is not mapped when reading.");
            return null;
        }

        XElement root;
        try {
            root = ReaderGuard.loadXml(context.media.read(entry, ResourceLimits.DEFAULT.maxImageBytes())).root();
        } catch (DocumentValidationException | XmlException | IOException exception) {
            warn(context.warnings, "ODT: the embedded object '" + href + "' cannot be read and is not mapped.");
            return null;
        }

        XElement titleElement = frame.element(SVG.name("title"));
        Equation equation = OdtMath.read(root, titleElement != null ? titleElement.value() : null, message -> warn(context.warnings, message));
        if (equation != null) {
            String paragraphStyle = frame.parent() != null ? frame.parent().attributeValue(TEXT.name("style-name")) : null;
            TextAlignment alignment = OdtMath.alignmentOf(paragraphStyle);
            return alignment != null ? new Equation(equation.root()).withAltText(equation.altText()).withAlignment(alignment) : equation;
        }

        if (!OdtChartReader.isChart(root)) {
            warn(context.warnings, "ODT: the embedded object '" + href + "' is not a chart and is not mapped when reading.");
            return null;
        }

        String alt = titleElement != null ? titleElement.value() : null;
        return OdtChartReader.read(root, parseLength(attr(frame, SVG, "width")), parseLength(attr(frame, SVG, "height")),
                alt == null || alt.isEmpty() ? null : alt, context.charts, message -> warn(context.warnings, message));
    }

    private static String partOf(XElement element) {
        String href = attr(element, XLINK, "href");
        return href != null && !href.isEmpty() && !href.contains("://") ? localPath(href) : null;
    }

    private static boolean startsWith(byte[] bytes, int... prefix) {
        if (bytes.length < prefix.length) {
            return false;
        }
        for (int index = 0; index < prefix.length; index++) {
            if ((bytes[index] & 0xFF) != prefix[index]) {
                return false;
            }
        }
        return true;
    }

    /** A frame with {@code draw:object-ole} becomes an {@link EmbeddedObject} (ADR-0029). */
    private static Block readEmbeddedObject(ReadContext context, XElement frame, XElement ole) {
        String name = partOf(ole);
        ZipReader.Entry entry = name != null ? context.zip.entry(name) : null;
        if (entry == null || entry.length() <= 0) {
            warn(context.warnings, "ODT: the embedded object '" + (name != null ? name : "draw:object-ole")
                    + "' has no data part (a linked object?) and is not mapped when reading.");
            return null;
        }

        Length width = parseLength(attr(frame, SVG, "width"));
        Length height = parseLength(attr(frame, SVG, "height"));
        if (width == null || width.points() <= 0 || height == null || height.points() <= 0) {
            warn(context.warnings, "ODT: the embedded object '" + name + "' has no size and is not mapped when reading.");
            return null;
        }

        // Charged to the media budget: every reference becomes its own copy of the data.
        byte[] data;
        try {
            data = context.media.read(entry, ReaderGuard.MAX_DECODED_BYTES);
        } catch (DocumentValidationException | IOException exception) {
            warn(context.warnings, "ODT: the embedded object '" + name + "' exceeds the size limit and is not mapped.");
            return null;
        }

        ImageBlock preview = null;
        XElement image = frame.element(DRAW.name("image"));
        String previewName = image != null ? partOf(image) : null;
        ZipReader.Entry previewEntry = previewName != null ? context.zip.entry(previewName) : null;
        if (previewEntry != null && previewEntry.length() > 0) {
            try {
                byte[] bytes = context.media.read(previewEntry, ResourceLimits.DEFAULT.maxImageBytes());
                if (startsWith(bytes, 0x89, 0x50, 0x4E, 0x47)) {
                    preview = new ImageBlock(bytes, ImageMediaType.PNG);
                } else if (startsWith(bytes, 0xFF, 0xD8, 0xFF)) {
                    preview = new ImageBlock(bytes, ImageMediaType.JPEG);
                } else {
                    warn(context.warnings, "ODT: the preview of the embedded object '" + name + "' is not a PNG or JPEG and is dropped.");
                }
            } catch (DocumentValidationException | IOException exception) {
                warn(context.warnings, "ODT: the preview of the embedded object '" + name + "' exceeds the size limit and is dropped.");
            }
        }

        return new EmbeddedObject(data, EmbeddedObjectKind.OLE_STORAGE, width, height).withPreview(preview);
    }

    private static ImageBlock readImage(ReadContext context, XElement frame) {
        List<ReadWarning> warnings = context.warnings;
        XElement image = frame.element(DRAW.name("image"));
        String href = attr(image, XLINK, "href");
        if (href == null || href.isEmpty()) {
            warn(warnings, "ODT: a frame without an image is not mapped when reading.");
            return null;
        }

        String path = NetUri.unescapeDataString(href);
        ZipReader.Entry entry = context.zip.entry(path.startsWith("./") ? path.substring(2) : path);
        if (entry == null) {
            warn(warnings, "ODT: the image part '" + href + "' is missing.");
            return null;
        }

        // Bounded while inflating: a compressed image bomb must not occupy unbounded memory. An oversized image is
        // left out instead of failing the whole document.
        byte[] bytes;
        try {
            bytes = context.media.read(entry, ResourceLimits.DEFAULT.maxImageBytes());
        } catch (DocumentValidationException | IOException exception) {
            warn(warnings, "ODT: the image part '" + href + "' exceeds the size limit and is not mapped.");
            return null;
        }

        ImageMediaType mediaType = mediaTypeOf(href);
        if (bytes.length == 0 || mediaType == null) {
            warn(warnings, "ODT: the image part '" + href + "' cannot be mapped.");
            return null;
        }

        String name = attr(frame, DRAW, "style-name");
        Map<String, XElement> graphicStyles = inStyles(frame) ? context.bandGraphicStyles : context.graphicStyles;
        XElement properties = name != null ? graphicStyles.get(name) : null;
        String anchorType = attr(frame, TEXT, "anchor-type");
        boolean anchored = anchorType != null && !anchorType.equals("as-char");
        String wrap = orElse(attr(properties, STYLE, "wrap"), attr(frame, STYLE, "wrap"));
        if (anchored && wrap != null && !wrap.equals("none") && !wrap.equals("parallel") && !wrap.equals("run-through")) {
            warn(warnings, "ODT: image wrap '" + wrap + "' is approximated when reading.");
        }
        if (anchored && !"paragraph".equals(anchorType)) {
            warn(warnings, "ODT: an image anchor other than paragraph is approximated when reading.");
        }
        FloatPlacement placement = anchored ? readFramePlacement(properties, warnings) : DEFAULT_PLACEMENT;
        // OF-B06: run-through carries the layer in style:run-through (background = behind the text).
        ImageWrap imageWrap = wrapOf(anchored, wrap, attr(properties, STYLE, "run-through"));
        Length width = readImageLength(attr(frame, SVG, "width"), true, warnings);
        Length height = readImageLength(attr(frame, SVG, "height"), true, warnings);
        String clip = orElse(attr(properties, FO, "clip"), attr(frame, FO, "clip"));
        XElement title = frame.element(SVG.name("title"));
        return new ImageBlock(bytes, mediaType)
                .withAltText(title != null ? title.value() : attr(frame, DRAW, "name"))
                .withWidth(width)
                .withHeight(height)
                .withWrap(imageWrap)
                .withOffsetX(anchored ? readImageLength(attr(frame, SVG, "x"), false, warnings) : null)
                .withOffsetY(anchored ? readImageLength(attr(frame, SVG, "y"), false, warnings) : null)
                .withHorizontalRelativeTo(placement.horizontalRelativeTo())
                .withVerticalRelativeTo(placement.verticalRelativeTo())
                .withHorizontalAlignment(placement.horizontalAlignment())
                .withVerticalAlignment(placement.verticalAlignment())
                .withCrop(readImageCrop(clip, width, height, warnings));
    }

    /** {@code default(FloatPlacement)}: the first anchors, no alignment, no offsets. */
    private static final FloatPlacement DEFAULT_PLACEMENT = new FloatPlacement(HorizontalAnchor.COLUMN, VerticalAnchor.PARAGRAPH, null, null, null, null);

    /** The anchor and alignment of a frame from its graphic style; the offsets are svg:x and svg:y. */
    private static FloatPlacement readFramePlacement(XElement properties, List<ReadWarning> warnings) {
        String horizontalPos = attr(properties, STYLE, "horizontal-pos");
        String verticalPos = attr(properties, STYLE, "vertical-pos");
        String horizontalRel = attr(properties, STYLE, "horizontal-rel");
        String verticalRel = attr(properties, STYLE, "vertical-rel");
        HorizontalAnchor horizontal = horizontalRel == null || horizontalRel.equals("paragraph") || horizontalRel.equals("paragraph-content") ? HorizontalAnchor.COLUMN
                : switch (horizontalRel) {
                    case "page" -> HorizontalAnchor.PAGE;
                    case "page-content" -> HorizontalAnchor.MARGIN;
                    case "char" -> HorizontalAnchor.CHARACTER;
                    default -> null;
                };
        VerticalAnchor vertical = verticalRel == null || verticalRel.equals("paragraph") || verticalRel.equals("paragraph-content") ? VerticalAnchor.PARAGRAPH
                : switch (verticalRel) {
                    case "page" -> VerticalAnchor.PAGE;
                    case "page-content" -> VerticalAnchor.MARGIN;
                    case "line" -> VerticalAnchor.LINE;
                    default -> null;
                };
        HorizontalFloatAlignment horizontalAlignment = horizontalPos == null ? null : switch (horizontalPos) {
            case "left" -> HorizontalFloatAlignment.LEFT;
            case "center" -> HorizontalFloatAlignment.CENTER;
            case "right" -> HorizontalFloatAlignment.RIGHT;
            default -> null;
        };
        VerticalFloatAlignment verticalAlignment = verticalPos == null ? null : switch (verticalPos) {
            case "top" -> VerticalFloatAlignment.TOP;
            case "middle" -> VerticalFloatAlignment.CENTER;
            case "bottom" -> VerticalFloatAlignment.BOTTOM;
            default -> null;
        };
        if (horizontal == null || vertical == null
                || (horizontalPos != null && !horizontalPos.equals("from-left") && horizontalAlignment == null)
                || (verticalPos != null && !verticalPos.equals("from-top") && verticalAlignment == null)) {
            warn(warnings, "ODT: a frame position other than page, margin, paragraph, character or line with an offset, left, centre, right, top, middle or bottom is approximated when reading.");
        }
        return new FloatPlacement(horizontal != null ? horizontal : HorizontalAnchor.COLUMN, vertical != null ? vertical : VerticalAnchor.PARAGRAPH,
                horizontalAlignment, verticalAlignment, null, null);
    }

    private static Length readImageLength(String value, boolean positive, List<ReadWarning> warnings) {
        if (value == null) {
            return null;
        }
        try {
            String text = value.strip();
            Double number = text.length() > 2 ? NetFormat.tryParseDouble(text.substring(0, text.length() - 2)) : null;
            Length length = number != null && Double.isFinite(number) ? parseLength(text) : null;
            if (length != null && (!positive || length.points() > 0)) {
                return length;
            }
        } catch (IllegalArgumentException exception) {
            // an out-of-range length counts as invalid
        }
        warn(warnings, "ODT: an invalid image length was ignored when reading.");
        return null;
    }

    private static final Pattern CLIP = Pattern.compile("^rect\\(\\s*([^,\\s]+)[,\\s]+([^,\\s]+)[,\\s]+([^,\\s]+)[,\\s]+([^,\\s]+)\\s*\\)$");

    private static ImageCrop readImageCrop(String clip, Length width, Length height, List<ReadWarning> warnings) {
        if (clip == null || clip.isEmpty() || clip.equals("auto")) {
            return null;
        }
        Matcher match = CLIP.matcher(clip);
        if (match.matches() && width != null && width.points() > 0 && height != null && height.points() > 0) {
            Double[] values = new Double[4];
            boolean valid = true;
            for (int index = 0; index < 4; index++) {
                Length value = readImageLength(match.group(index + 1), false, warnings);
                values[index] = value != null ? value.points() : null;
                valid &= values[index] != null && values[index] >= 0 && Double.isFinite(values[index]);
            }
            if (valid) {
                double left = values[3] / width.points();
                double top = values[0] / height.points();
                double right = values[1] / width.points();
                double bottom = values[2] / height.points();
                if (left <= 0.5 && top <= 0.5 && right <= 0.5 && bottom <= 0.5 && left + right < 1 && top + bottom < 1) {
                    return new ImageCrop(left, top, right, bottom);
                }
            }
        }
        warn(warnings, "ODT: an image crop could not be mapped when reading.");
        return null;
    }

    private static ImageMediaType mediaTypeOf(String href) {
        String file = href.substring(Math.max(href.lastIndexOf('/'), href.lastIndexOf('\\')) + 1);
        int dot = file.lastIndexOf('.');
        String extension = dot >= 0 ? file.substring(dot).toLowerCase(Locale.ROOT) : "";
        return switch (extension) {
            case ".png" -> ImageMediaType.PNG;
            case ".jpg", ".jpeg" -> ImageMediaType.JPEG;
            case ".svg" -> ImageMediaType.SVG;
            default -> null;
        };
    }

    /** Whether an element of the body carries content (instead of, e.g., variable declarations). */
    private static boolean isContent(XElement element) {
        XName name = element.name();
        return name == TEXT.name("p") || name == TEXT.name("h") || name == TEXT.name("list") || name == TABLE.name("table") || name == DRAW_FRAME;
    }

    /** Outline level of a heading (1–6); missing or invalid values yield 1. */
    private static HeadingLevel outlineLevel(XElement heading) {
        Integer level = OdtComments.parseCount(attr(heading, TEXT, "outline-level"));
        return HeadingLevel.values()[(level != null ? Math.clamp(level, 1, 6) : 1) - 1];
    }

    /** Adds a warning if the same message is not already present. */
    private static void warn(List<ReadWarning> warnings, String message) {
        if (warnings.stream().noneMatch(warning -> warning.message().equals(message))) {
            warnings.add(new ReadWarning(message));
        }
    }

    private static boolean isPageBreakParagraph(XElement p) {
        // A paragraph whose style sets fo:break-before="page" and that carries no text.
        String styleName = attr(p, TEXT, "style-name");
        if (styleName == null) {
            return false;
        }
        return p.value().isEmpty() && (styleName.equals("PageBreak") || styleName.startsWith("SectBreak"));
    }

    private static ListBlock readList(ReadContext context, XElement list, String parentStyle) {
        ReaderGuard.ensureStack();
        // A nested list without a style name continues the list of its parent.
        String own = attr(list, TEXT, "style-name");
        String styleName = own != null ? own : parentStyle == null || parentStyle.isEmpty() ? "" : parentStyle;
        List<ListItem> items = new ArrayList<>();
        NumberingDefinition definition = context.listDefinitions.get(styleName);
        int start = definition != null ? definition.levels().get(0).start() : 1;
        boolean startRead = false;
        for (XElement item : list.elements(TEXT.name("list-item"))) {
            Integer parsedStart = startRead ? null : OdtComments.parseCount(attr(item, TEXT, "start-value"));
            if (parsedStart != null && parsedStart >= 1) {
                start = parsedStart;
                startRead = true;
            }
            List<Block> itemBlocks = readBlocks(context, item.elements(), styleName, null);
            if (!itemBlocks.isEmpty()) {
                items.add(new ListItem(itemBlocks));
            }
        }

        // OF-B01: lists that use the same list style share one definition; the level follows from the nesting depth.
        return new ListBlock(context.listName(styleName, start), items);
    }

    private static TableBlock readTable(ReadContext context, XElement table) {
        ReaderGuard.ensureStack();
        List<TableRow> rows = new ArrayList<>();
        for (XElement group : table.elements()) {
            if (group.name() == TABLE.name("table-header-rows")) {
                for (XElement tr : group.elements(TABLE.name("table-row"))) {
                    addRepeatedRow(context, rows, tr, true);
                }
            } else if (group.name() == TABLE.name("table-row")) {
                addRepeatedRow(context, rows, group, false);
            } else if (group.name() == TABLE.name("table-rows")) {
                for (XElement tr : group.elements(TABLE.name("table-row"))) {
                    addRepeatedRow(context, rows, tr, false);
                }
            }
        }

        // The column widths (the automatic column styles of the table).
        List<ColumnStyle> columns = new ArrayList<>();
        int columnCount = 0;
        boolean namedMissingWidth = false;
        for (XElement column : table.elements(TABLE.name("table-column"))) {
            int count = repeatCount(column, "number-columns-repeated");
            if (count > ResourceLimits.DEFAULT.maxTableCells() - columnCount) {
                throw new DocumentValidationException("ODT: expanded table columns exceed the reader resource limits.");
            }
            columnCount += count;
            String name = attr(column, TABLE, "style-name");
            ColumnStyle columnStyle = name != null ? context.columnStyles.get(name) : null;
            if (columnStyle == null) {
                namedMissingWidth |= name != null;
                columnStyle = new ColumnStyle(null, null);
            }
            for (int index = 0; index < count; index++) {
                columns.add(columnStyle);
            }
        }
        long usedColumns = 0;
        for (TableRow row : rows) {
            long sum = 0;
            for (TableCell cell : row.cells()) {
                sum += cell.columnSpan();
            }
            usedColumns = Math.max(usedColumns, sum);
        }
        if (columns.size() > usedColumns) {
            warn(context.warnings, "ODT: excess table column widths are ignored.");
            columns.subList((int) usedColumns, columns.size()).clear();
        }

        Double widthPercent = null;
        Length absoluteWidth = null;
        ParagraphBorder tableBorder = null;
        Length tablePadding = null;
        TableStyleInfo tableInfo = null;
        String tableStyle = attr(table, TABLE, "style-name");
        TableStyleInfo info = tableStyle != null ? context.tableStyles.get(tableStyle) : null;
        if (info != null) {
            absoluteWidth = info.absolute();
            tableBorder = info.border();
            tablePadding = info.padding();
            tableInfo = info;
            if (info.relative() != null) {
                String text = info.relative().strip();
                Double percent = text.endsWith("%") ? NetFormat.tryParseDouble(text.substring(0, text.length() - 1)) : null;
                if (percent != null && Double.isFinite(percent) && percent > 0 && percent <= TableBlock.MAX_WIDTH_PERCENT) {
                    widthPercent = percent;
                } else {
                    warn(context.warnings, "ODT: the table width '" + info.relative() + "' cannot be represented and is ignored.");
                }
            }
        }

        boolean missingWidth = columns.stream().anyMatch(column -> column.width() == null && column.weight() == null);
        double relativeWeight = 0;
        double fixedWidth = 0;
        for (ColumnStyle column : columns) {
            if (column.width() == null) {
                relativeWeight += column.weight() != null ? column.weight() : 0;
            }
            fixedWidth += column.width() != null ? column.width().points() : 0;
        }
        // A relative column width is a share of the table width. Without an absolute table width the model still needs
        // points: the percent width or, when absent, the text area is used.
        double tableWidth = absoluteWidth != null ? absoluteWidth.points()
                : widthPercent != null ? context.availableWidth * widthPercent / 100.0 : context.availableWidth;
        double remaining = tableWidth - fixedWidth;
        if (relativeWeight > 0 && (!Double.isFinite(remaining) || remaining <= 0)) {
            missingWidth = true;
        }
        if (missingWidth && (columns.stream().anyMatch(column -> column.width() != null || column.weight() != null) || namedMissingWidth)) {
            warn(context.warnings, "ODT: some table column widths cannot be represented; automatic widths are used.");
        }
        List<Length> widths = null;
        if (!missingWidth) {
            widths = new ArrayList<>();
            for (ColumnStyle column : columns) {
                widths.add(column.width() != null ? column.width() : Length.fromPoints(remaining * (column.weight() / relativeWeight)));
            }
        }

        TableBlock block = new TableBlock(rows)
                .withColumnWidths(widths != null && !widths.isEmpty() ? widths : null)
                .withWidthPercent(widthPercent)
                .withBorder(tableBorder)
                .withCellPadding(tablePadding)
                .withCellPaddingHorizontal(tableInfo != null ? tableInfo.paddingHorizontal() : null)
                .withCellPaddingVertical(tableInfo != null ? tableInfo.paddingVertical() : null)
                .withLeftIndent(tableInfo != null ? tableInfo.leftIndent() : null);
        if (block.rows().stream().anyMatch(row -> row.height() != null && row.heightRule() != TableRowHeightRule.EXACTLY)) {
            List<TableRow> adjusted = new ArrayList<>();
            for (int index = 0; index < block.rows().size(); index++) {
                adjusted.add(contentMinimum(block, block.rows().get(index), index == block.rows().size() - 1));
            }
            return block.withRows(adjusted);
        }
        return block;
    }

    /**
     * ODF's min-row-height covers the whole row, the model's minimum only the content (as in Word): the cells' top and
     * bottom padding, the table's grid above the row and, in the last row, the border below come off. A minimum they
     * fill completely is no minimum.
     */
    private static TableRow contentMinimum(TableBlock table, TableRow row, boolean lastRow) {
        if (row.height() == null || row.heightRule() == TableRowHeightRule.EXACTLY) {
            return row;
        }
        // Rounded so that 15 pt written as 17.9 pt (1.2 pt padding, 0.5 pt border) reads back as 15 pt.
        double content = com.maganati.reglet.internal.NetMath.round(row.height().points() - OdtTableCellStyles.rowExtra(table, row, lastRow), 6);
        return content > 1e-6 ? row.withHeight(Length.fromPoints(content)) : row.withHeight(null).withHeightRule(TableRowHeightRule.AUTO);
    }

    private static void addRepeatedRow(ReadContext context, List<TableRow> rows, XElement tr, boolean isHeader) {
        int count = repeatCount(tr, "number-rows-repeated");
        TableReadBudget budget = context.tableBudget;
        long previousRows = budget.rows;
        long previousCells = budget.cells;
        budget.add(1, 0);
        TableRow row = readTableRow(context, tr, isHeader);
        budget.add((budget.rows - previousRows) * (count - 1L), (budget.cells - previousCells) * (count - 1L));
        for (int index = 0; index < count; index++) {
            rows.add(row);
        }
    }

    private static int repeatCount(XElement element, String attribute) {
        String value = attr(element, TABLE, attribute);
        if (value == null) {
            return 1;
        }
        Integer count = OdtComments.parseCount(value);
        if (count == null || count < 1 || count > ResourceLimits.DEFAULT.maxTableCells()) {
            throw new DocumentValidationException("ODT: invalid or excessive " + attribute + ".");
        }
        return count;
    }

    private static TableRow readTableRow(ReadContext context, XElement tr, boolean isHeader) {
        List<TableCell> cells = new ArrayList<>();
        for (XElement tc : tr.elements(TABLE.name("table-cell"))) {
            int count = repeatCount(tc, "number-columns-repeated");
            Integer columnsSpanned = OdtComments.parseCount(attr(tc, TABLE, "number-columns-spanned"));
            int span = columnsSpanned != null && columnsSpanned > 1 ? Math.min(columnsSpanned, TableCell.MAX_SPAN) : 1;
            Integer rowsSpanned = OdtComments.parseCount(attr(tc, TABLE, "number-rows-spanned"));
            int rowSpan = rowsSpanned != null && rowsSpanned > 1 ? Math.min(rowsSpanned, TableCell.MAX_SPAN) : 1;
            String styleName = attr(tc, TABLE, "style-name");
            CellStyle cellStyle = styleName != null ? context.cellStyles.get(styleName) : null;

            TableReadBudget budget = context.tableBudget;
            long previousRows = budget.rows;
            long previousCells = budget.cells;
            budget.add(0, count);
            Length h = cellStyle != null ? cellStyle.paddingHorizontal() : null;
            Length v = cellStyle != null ? cellStyle.paddingVertical() : null;
            TableCell cell = new TableCell(readBlocks(context, tc.elements(), null, null))
                    .withColumnSpan(span)
                    .withRowSpan(rowSpan)
                    .withBackground(cellStyle != null ? cellStyle.background() : null)
                    .withPadding(h != null && v != null && h.equals(v) ? h : null)
                    .withPaddingHorizontal(cellStyle != null && !Objects.equals(h, v) ? h : null)
                    .withPaddingVertical(cellStyle != null && !Objects.equals(h, v) ? v : null)
                    .withBorders(cellStyle != null ? cellStyle.borders() : null)
                    .withVerticalAlignment(cellStyle != null ? cellStyle.verticalAlignment() : TableCellVerticalAlignment.TOP);
            budget.add((budget.rows - previousRows) * (count - 1L), (budget.cells - previousCells - count) * (count - 1L));
            for (int index = 0; index < count; index++) {
                cells.add(cell);
            }
        }

        String rowStyle = attr(tr, TABLE, "style-name");
        RowStyle height = rowStyle != null ? context.rowStyles.get(rowStyle) : null;
        return new TableRow(cells)
                .withHeader(isHeader)
                .withHeight(height != null ? height.height() : null)
                .withHeightRule(height != null ? height.rule() : TableRowHeightRule.AUTO)
                .withKeepTogether(height != null && height.keepTogether());
    }
    /** Reads the content of a paragraph: text, spaces, tabs, line breaks, fields, spans, links, notes and marks. */
    private static List<Inline> readInlineContent(List<XNode> nodes, TextRun paragraphFormat, ReadContext context, Length inheritedFontSize) {
        InlineReader reader = new InlineReader(context);
        reader.appendNodes(nodes, paragraphFormat, inheritedFontSize);
        reader.flush(paragraphFormat);
        return reader.inlines;
    }

    /** The state of reading one inline sequence (the C# local functions over a shared buffer). */
    private static final class InlineReader {
        private final ReadContext context;
        final List<Inline> inlines = new ArrayList<>();
        private final StringBuilder buffer = new StringBuilder();

        InlineReader(ReadContext context) {
            this.context = context;
        }

        private void append(char value, int count) {
            if ((long) buffer.length() + count > ReaderGuard.maxTextLength()) {
                throw new DocumentValidationException("ODT: a paragraph exceeds the limit of " + ReaderGuard.maxTextLength() + " characters.");
            }
            buffer.append(String.valueOf(value).repeat(count));
        }

        void flush(TextRun format) {
            if (!buffer.isEmpty()) {
                inlines.add(format(buffer.toString(), format));
                buffer.setLength(0);
            }
        }

        void appendNodes(List<XNode> children, TextRun format, Length inheritedSize) {
            ReaderGuard.ensureStack();
            for (XNode node : children) {
                if (node instanceof XText bareText) {
                    // Unformatted text stands directly in the paragraph (bare text node).
                    if ((long) buffer.length() + bareText.value().length() > ReaderGuard.maxTextLength()) {
                        throw new DocumentValidationException("ODT: a paragraph exceeds the limit of " + ReaderGuard.maxTextLength() + " characters.");
                    }
                    buffer.append(bareText.value());
                    continue;
                }
                if (node instanceof XElement element) {
                    appendElement(element, format, inheritedSize);
                }
            }
        }

        private void appendElement(XElement element, TextRun format, Length inheritedSize) {
            XName name = element.name();
            if (name == TEXT.name("s")) {
                Integer count = OdtComments.parseCount(attr(element, TEXT, "c"));
                append(' ', Math.max(1, count != null ? count : 1));
            } else if (name == TEXT.name("tab")) {
                append('\t', 1);
            } else if (name == TEXT.name("line-break")) {
                append('\n', 1);
            } else if ((name == TEXT.name("bookmark") || name == TEXT.name("bookmark-start")) && !NetChar.isNullOrWhiteSpace(attr(element, TEXT, "name"))) {
                flush(format);
                inlines.add(new Bookmark(attr(element, TEXT, "name")));
            } else if (name == TEXT.name("bookmark-end") && !NetChar.isNullOrWhiteSpace(attr(element, TEXT, "name"))) {
                // OF-C03: the end of a bookmark range; a REF field shows the text between.
                flush(format);
                inlines.add(new BookmarkEnd(attr(element, TEXT, "name")));
            } else if (name == TEXT.name("page-number")) {
                flush(format);
                inlines.add(new PageNumberField());
            } else if (name == TEXT.name("page-count")) {
                // AF-E: ODT field parity with DOCX.
                flush(format);
                inlines.add(new PageCountField());
            } else if (name == TEXT.name("date")) {
                flush(format);
                inlines.add(new DateField(OdtDates.tryParseLocal(attr(element, TEXT, "date-value"))));
            } else if (name == TEXT.name("user-defined")) {
                flush(format);
                inlines.add(new DocPropertyField(orElse(attr(element, META, "name"), "")));
            } else if (name == TEXT.name("user-field-get")) {
                flush(format);
                inlines.add(new DocVariableField(orElse(attr(element, TEXT, "name"), "")));
            } else if (OdtFields.instructionOf(element) != null) {
                // OF-C02: a general field ODF expresses (sequence, reference text, document information) with its
                // displayed text as the cached result.
                flush(format);
                inlines.add(new Field(OdtFields.instructionOf(element), element.value()));
            } else if (name == TEXT.name("bookmark-ref")) {
                flush(format);
                inlines.add(new PageRefField(orElse(attr(element, TEXT, "ref-name"), "")));
            } else if (name.namespace() == TEXT && UNMAPPED_FIELD_ELEMENTS.contains(name.localName())) {
                // An ODF field the model cannot represent: keep its displayed text.
                warn(context.warnings, "ODT: the field 'text:" + name.localName() + "' is not mapped when reading; its text is kept.");
                appendNodes(element.nodes(), format, inheritedSize);
            } else if (name == TEXT.name("span")) {
                // Spaces and tabs stand in ODT as their own elements next to the text nodes, so the children are read
                // recursively with the span formatting.
                flush(format);
                String styleName = attr(element, TEXT, "style-name");
                TextStyle spanStyle = styleName != null ? context.textStyles.get(styleName) : null;
                TextRun spanFormat = spanStyle != null ? formatOf(spanStyle, inheritedSize) : format;
                // A nested span inherits the size the outer span states, or the paragraph size.
                Length spanFontSize = parseLength(attr(spanStyle != null ? spanStyle.properties() : null, FO, "font-size"));
                if (spanFontSize == null) {
                    spanFontSize = spanStyle != null && spanStyle.namedFontSize() != null ? spanStyle.namedFontSize() : inheritedSize;
                }
                appendNodes(element.nodes(), spanFormat, spanFontSize);
                flush(spanFormat);
            } else if (name == TEXT.name("a")) {
                // AF-E: a hyperlink becomes a Hyperlink inline with its target.
                flush(format);
                List<Inline> inner = readInlineContent(element.nodes(), format, context, inheritedSize);
                String href = attr(element, XLINK, "href");
                if (href != null && !href.isEmpty() && !ReaderGuard.isAllowedLinkTarget(href)) {
                    warn(context.warnings, "ODT: a hyperlink with a disallowed target is read as text.");
                    href = null;
                }
                if (href != null && !href.isEmpty()) {
                    inlines.add(new Hyperlink(href, inner));
                } else {
                    inlines.addAll(inner);
                }
            } else if (name == DRAW_FRAME || BASIC_SHAPES.contains(name) || name == DRAW.name("control")) {
                // read as a block-level image, shape or form field by readBlock.
            } else if (name.namespace() == DRAW) {
                String drawingName = attr(element, DRAW, "name");
                warn(context.warnings, NetChar.isNullOrWhiteSpace(drawingName)
                        ? "ODT: the drawing object 'draw:" + name.localName() + "' is not mapped when reading."
                        : "ODT: the drawing object 'draw:" + name.localName() + "' ('" + drawingName + "') is not mapped when reading.");
            } else if (name == TEXT.name("note")) {
                // AF-E: a footnote/endnote becomes a Footnote inline with its body.
                flush(format);
                boolean endnote = "endnote".equals(attr(element, TEXT, "note-class"));
                List<Block> blocks = new ArrayList<>();
                XElement body = element.element(TEXT.name("note-body"));
                if (body != null) {
                    for (XElement child : body.elements()) {
                        if (child.name() == TEXT.name("p") || child.name() == TEXT.name("h")) {
                            // A note body is its own text flow: the style of the note's paragraph counts, not the style
                            // of the paragraph with the note.
                            ParagraphStyle noteStyle = withoutBreak(resolveParagraphStyle(child, context));
                            blocks.add(new Paragraph(readInlineContent(child.nodes(), EMPTY_RUN_FORMAT, context,
                                    noteStyle.fontSize() != null ? noteStyle.fontSize() : context.defaultFontSize)).withStyle(noteStyle));
                        }
                    }
                }
                inlines.add(new Footnote(blocks).withKind(endnote ? NoteKind.ENDNOTE : NoteKind.FOOTNOTE));
            } else if (name == OFFICE.name("annotation")) {
                OdtComments.Entry entry = context.comments.byElement().get(element);
                if (entry != null) {
                    if (!entry.isReply()) {
                        flush(format);
                        inlines.add(entry.comment());
                    }
                } else {
                    // An annotation outside content.xml (a master page): not mapped.
                    List<XElement> creators = element.descendants(DC.name("creator"));
                    String author = creators.isEmpty() ? null : creators.get(0).value().strip();
                    warn(context.warnings, author == null || author.isEmpty() ? "ODT: a comment is not mapped when reading."
                            : "ODT: the comment by '" + author + "' is not mapped when reading.");
                }
            } else if (name == TEXT.name("change-start") || name == TEXT.name("change-end") || name == TEXT.name("change")) {
                readTrackedChange(element, format, inheritedSize);
            } else if (name == OFFICE.name("annotation-end")) {
                // The end of a commented range; one that follows its start directly leaves a point comment.
                String endName = attr(element, OFFICE, "name");
                OdtComments.Entry ended = endName != null ? context.comments.byName().get(endName) : null;
                if (ended != null && !ended.isReply()) {
                    flush(format);
                    if (inlines.isEmpty() || !(inlines.get(inlines.size() - 1) instanceof Comment last) || last.id() != ended.comment().id()) {
                        inlines.add(new CommentEnd(ended.comment().id()));
                    }
                }
            } else {
                // other elements with their content, recursively so that text:s/text:tab within them are preserved.
                appendNodes(element.nodes(), format, inheritedSize);
            }
        }

        /** ADR-0027: an insertion is a start and an end in the text; a deletion is a point, its text lives in the region. */
        private void readTrackedChange(XElement element, TextRun format, Length size) {
            String changeId = attr(element, TEXT, "change-id");
            OdtRevisions.SourceRegion region = changeId != null ? context.revisions.regions.get(changeId) : null;
            if (region == null) {
                warn(context.warnings, "ODT: a tracked change without a region is not mapped when reading.");
                return;
            }

            if (region.kind() == null) {
                if (element.name() != TEXT.name("change-end")) {
                    warn(context.warnings, "ODT: a tracked change of the formatting is not mapped when reading.");
                }
                return;
            }

            flush(format);
            if (element.name() == TEXT.name("change-start") && region.kind() == TrackedChangeKind.INSERTION) {
                int id = context.revisions.next++;
                context.revisions.started.put(changeId, id);
                inlines.add(new TrackedChange(id, TrackedChangeKind.INSERTION, region.author()).withDate(region.date()));
            } else if (element.name() == TEXT.name("change-end") && context.revisions.started.containsKey(changeId)) {
                inlines.add(new TrackedChangeEnd(context.revisions.started.remove(changeId)));
            } else if (element.name() == TEXT.name("change") && region.kind() == TrackedChangeKind.DELETION) {
                int id = context.revisions.next++;
                inlines.add(new TrackedChange(id, TrackedChangeKind.DELETION, region.author()).withDate(region.date()));
                List<XElement> paragraphs = new ArrayList<>();
                for (XElement child : region.element().elements()) {
                    if (child.name() == TEXT.name("p") || child.name() == TEXT.name("h")) {
                        paragraphs.add(child);
                    }
                }
                for (int index = 0; index < paragraphs.size(); index++) {
                    if (index > 0) {
                        warn(context.warnings, "ODT: a deleted text across paragraphs is read as one paragraph with line breaks.");
                        inlines.add(new TextRun("\n"));
                    }
                    appendNodes(paragraphs.get(index).nodes(), format, size);
                    flush(format);
                }
                inlines.add(new TrackedChangeEnd(id));
            }
        }
    }

    /**
     * The formatting of a span: only what the span (or its automatic style) sets, ADR-0010. The paragraph style
     * provides the base; a named character style stays a reference.
     */
    private static TextRun formatOf(TextStyle style, Length inheritedFontSize) {
        // A numeric baseline shift is a percentage of the effective font size: the span's own style may inherit it
        // from a named character style or the paragraph.
        Length fontSize = parseLength(attr(style.properties(), FO, "font-size"));
        if (fontSize == null) {
            fontSize = style.namedFontSize() != null ? style.namedFontSize() : inheritedFontSize;
        }
        return runOf(readCharacterStyle("span", style.properties(), fontSize), style.namedName(), eastAsianFont(style.properties()));
    }

    private static TextRun format(String text, TextRun format) {
        return RunFormat.of(format).toRun(text, format.characterStyleName());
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

    private record SectionProps(PageSize pageSize, PageMargins margins, PageOrientation orientation, PageBorders pageBorders) {}
}
