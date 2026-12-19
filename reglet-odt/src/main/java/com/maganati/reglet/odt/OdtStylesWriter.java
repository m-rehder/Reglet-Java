package com.maganati.reglet.odt;

import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.CharacterStyle;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentDefaults;
import com.maganati.reglet.FieldContext;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.Length;
import com.maganati.reglet.LineNumberRestart;
import com.maganati.reglet.LineNumbering;
import com.maganati.reglet.PageBorders;
import com.maganati.reglet.PageOrientation;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextBaseline;
import com.maganati.reglet.TextEffects;
import com.maganati.reglet.TextStrikethrough;
import com.maganati.reglet.TextUnderlineStyle;
import com.maganati.reglet.Typography;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.RunFormat;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Writes {@code styles.xml}: document styles (office:styles), one page layout per section (automatic styles) and a
 * master page as well as section styles that assign a master page. Content styles remain in content.xml.
 */
final class OdtStylesWriter {
    private OdtStylesWriter() {}

    static void write(OdtPackageWriter packageWriter, PortableDocument document, Map<ImageBlock, OdtImageResource> images,
            InvalidXmlCharacterBehavior xmlBehavior, boolean autoHyphenation, OdtEmbeddedFonts embeddedFonts) {
        packageWriter.addXmlPart("styles.xml", writer -> writeDocumentStyles(writer, document, images, xmlBehavior, autoHyphenation, embeddedFonts));
    }

    private static void writeDocumentStyles(XmlWriter writer, PortableDocument document, Map<ImageBlock, OdtImageResource> images,
            InvalidXmlCharacterBehavior xmlBehavior, boolean autoHyphenation, OdtEmbeddedFonts embeddedFonts) {
        OdtContentWriter.BandStyles bandStyles = OdtContentWriter.collectBandStyles(document);
        // AJ02: the general fields in the headers and footers are calculated.
        FieldContext fields = FieldContext.fromMetadata(document.metadata());
        DocumentDefaults defaults = document.defaults();

        writer.writeStartElement("office", "document-styles", OdtNamespaces.OFFICE);
        writer.writeAttributeString("office", "version", OdtNamespaces.OFFICE, "1.3");

        List<String> families = new ArrayList<>();
        families.add(defaults.fontFamily());
        if (defaults.eastAsianFontFamily() != null) {
            families.add(defaults.eastAsianFontFamily());
        }
        families.addAll(OdtContentWriter.fontFamilies(bandStyles.textStyles().keySet()));
        OdtFontFaces.write(writer, families, xmlBehavior, embeddedFonts);

        writer.writeStartElement("office", "styles", OdtNamespaces.OFFICE);
        writer.writeStartElement("style", "default-style", OdtNamespaces.STYLE);
        writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "paragraph");
        writer.writeStartElement("style", "paragraph-properties", OdtNamespaces.STYLE);
        ParagraphStyle paragraphDefaults = defaults.paragraphStyle();
        Length spaceAfter = paragraphDefaults.spaceAfter() != null ? paragraphDefaults.spaceAfter() : Typography.PARAGRAPH_SPACE_AFTER;
        writer.writeAttributeString("fo", "margin-bottom", OdtNamespaces.FO, pointsText(spaceAfter));
        if (paragraphDefaults.spaceBefore() != null) {
            writer.writeAttributeString("fo", "margin-top", OdtNamespaces.FO, pointsText(paragraphDefaults.spaceBefore()));
        }

        if (paragraphDefaults.widowControl() == null) {
            // On unless switched off, as in Word; LibreOffice takes missing fo:widows/fo:orphans as none.
            OdtContentWriter.writeWidowControl(writer, true);
        }
        if (autoHyphenation) {
            writer.writeAttributeString("fo", "hyphenate", OdtNamespaces.FO, "true");
        }
        // (last: it may write child elements, after which no attribute can follow)
        OdtContentWriter.writeParagraphFormat(writer, paragraphDefaults);

        writer.writeEndElement();
        writer.writeStartElement("style", "text-properties", OdtNamespaces.STYLE);
        writer.writeAttributeString("style", "font-name", OdtNamespaces.STYLE, OdtFontFaces.name(defaults.fontFamily(), xmlBehavior));
        if (defaults.eastAsianFontFamily() != null) {
            writer.writeAttributeString("style", "font-name-asian", OdtNamespaces.STYLE, OdtFontFaces.name(defaults.eastAsianFontFamily(), xmlBehavior));
        }
        writer.writeAttributeString("fo", "font-size", OdtNamespaces.FO, pointsText(defaults.fontSize()));
        if (!defaults.textColor().equals(Color.BLACK)) {
            writer.writeAttributeString("fo", "color", OdtNamespaces.FO, defaults.textColor().toString());
        }

        String language = document.metadata().language();
        if (language != null && !language.isEmpty()) {
            // Q04: language markup at the document level.
            String[] parts = language.split("-", 2);
            writer.writeAttributeString("fo", "language", OdtNamespaces.FO, parts[0]);
            if (parts.length == 2 && parts[1].length() == 2) {
                writer.writeAttributeString("fo", "country", OdtNamespaces.FO, parts[1].toUpperCase(Locale.ROOT));
            }
        }

        writer.writeEndElement();
        writer.writeEndElement();

        OdtShapes.writeDashStyles(writer);
        OdtShapes.writeMarkerStyles(writer, document);
        OdtShapes.writeFrameStyle(writer, document);
        writeHeadingStyles(writer);
        writeNamedStyles(writer, document.styles(), defaults.fontSize().points());
        writeNamedCharacterStyles(writer, document.characterStyles(), defaults.fontSize().points());
        writeLineNumbering(writer, document);

        for (int index = 1; index <= document.sections().size(); index++) {
            writeSectionStyle(writer, index, document.sections().get(index - 1));
        }

        writer.writeEndElement();

        writer.writeStartElement("office", "automatic-styles", OdtNamespaces.OFFICE);
        OdtContentWriter.writeImageStyles(writer, images);
        OdtShapes.writeStyles(writer, document);
        for (int index = 1; index <= document.sections().size(); index++) {
            writePageLayout(writer, index, document.sections().get(index - 1), defaults);
        }

        if (document.sections().stream().anyMatch(section -> !OdtBands.of(section).isEmpty())) {
            OdtContentWriter.writeBandAutomaticStyles(writer, bandStyles, xmlBehavior);
        }

        writer.writeEndElement();

        writer.writeStartElement("office", "master-styles", OdtNamespaces.OFFICE);
        OdtBlockState state = new OdtBlockState(OdtContentWriter.countBodyTables(document));
        for (int index = 1; index <= document.sections().size(); index++) {
            writeMasterPage(writer, index, document.sections().get(index - 1), bandStyles, images, xmlBehavior, state, fields);
        }
        writer.writeEndElement();

        writer.writeEndElement();
    }

    /**
     * Writes the line numbering configuration (phase D). ODF defines it document-wide in {@code office:styles}; the
     * settings of the first section with line numbering are used.
     */
    private static void writeLineNumbering(XmlWriter writer, PortableDocument document) {
        LineNumbering numbering = null;
        for (Section section : document.sections()) {
            if (section.lineNumbering() != null) {
                numbering = section.lineNumbering();
                break;
            }
        }
        if (numbering == null) {
            return;
        }

        writer.writeStartElement("text", "linenumbering-configuration", OdtNamespaces.TEXT);
        writer.writeAttributeString("text", "number-lines", OdtNamespaces.TEXT, "true");
        writer.writeAttributeString("text", "increment", OdtNamespaces.TEXT, Integer.toString(numbering.countBy()));
        writer.writeAttributeString("text", "offset", OdtNamespaces.TEXT, pointsText(numbering.distance()));
        writer.writeAttributeString("text", "number-position", OdtNamespaces.TEXT, "left");
        writer.writeAttributeString("text", "restart-on-page", OdtNamespaces.TEXT, numbering.restart() != LineNumberRestart.CONTINUOUS ? "true" : "false");
        writer.writeEndElement();
    }

    /**
     * Writes the document's named character styles, so the text style references of the runs resolve. The properties
     * are tri-state (ADR-0010): an unset property stays absent, an explicit off is written as {@code normal}/{@code none}.
     */
    static void writeNamedCharacterStyles(XmlWriter writer, List<CharacterStyle> styles, double defaultFontSize) {
        for (CharacterStyle style : styles) {
            writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
            OdtStyleNames.write(writer, style.name());
            writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "text");
            writer.writeStartElement("style", "text-properties", OdtNamespaces.STYLE);
            writeTextProperties(writer, RunFormat.of(style), defaultFontSize);
            writer.writeEndElement();
            writer.writeEndElement();
        }
    }

    /** Writes the text effects as outline, shadow and relief attributes. */
    static void writeEffects(XmlWriter writer, TextEffects effects) {
        if (effects == null) {
            return;
        }
        writer.writeAttributeString("style", "text-outline", OdtNamespaces.STYLE, effects.has(TextEffects.OUTLINE) ? "true" : "false");
        writer.writeAttributeString("fo", "text-shadow", OdtNamespaces.FO, effects.has(TextEffects.SHADOW) ? "1pt 1pt" : "none");
        writer.writeAttributeString("style", "font-relief", OdtNamespaces.STYLE,
                effects.has(TextEffects.EMBOSS) ? "embossed" : effects.has(TextEffects.ENGRAVE) ? "engraved" : "none");
    }

    /**
     * Writes the run formatting of a style as {@code style:text-properties} (ADR-0010). A property the style does not
     * set stays absent so the inherited value applies; an explicit off is written as {@code normal} or {@code none}.
     */
    static void writeTextProperties(XmlWriter writer, RunFormat format, Double defaultFontSize) {
        if (format.bold() != null) {
            writer.writeAttributeString("fo", "font-weight", OdtNamespaces.FO, format.bold() ? "bold" : "normal");
        }
        if (format.italic() != null) {
            writer.writeAttributeString("fo", "font-style", OdtNamespaces.FO, format.italic() ? "italic" : "normal");
        }
        if (format.allCaps() != null) {
            writer.writeAttributeString("fo", "text-transform", OdtNamespaces.FO, format.allCaps() ? "uppercase" : "none");
        }
        if (format.smallCaps() != null) {
            writer.writeAttributeString("fo", "font-variant", OdtNamespaces.FO, format.smallCaps() ? "small-caps" : "normal");
        }

        writeEffects(writer, format.effects());

        if (format.strikethrough() != null) {
            // The line style stays solid; single or double is the line-through type.
            TextStrikethrough strikethrough = format.strikethrough();
            writer.writeAttributeString("style", "text-line-through-style", OdtNamespaces.STYLE, strikethrough == TextStrikethrough.NONE ? "none" : "solid");
            if (strikethrough != TextStrikethrough.NONE) {
                writer.writeAttributeString("style", "text-line-through-type", OdtNamespaces.STYLE, strikethrough == TextStrikethrough.DOUBLE ? "double" : "single");
            }
        }

        TextUnderlineStyle underline = format.effectiveUnderline();
        if (underline != null) {
            writer.writeAttributeString("style", "text-underline-style", OdtNamespaces.STYLE,
                    underline == TextUnderlineStyle.NONE ? "none" : OdtContentWriter.underlineValue(underline));
            if (underline != TextUnderlineStyle.NONE) {
                if (underline == TextUnderlineStyle.DOUBLE) {
                    writer.writeAttributeString("style", "text-underline-type", OdtNamespaces.STYLE, "double");
                }
                writer.writeAttributeString("style", "text-underline-width", OdtNamespaces.STYLE, "auto");
                if (format.underlineColor() != null) {
                    writer.writeAttributeString("style", "text-underline-color", OdtNamespaces.STYLE, format.underlineColor().toString());
                }
            }
        }

        if (format.characterSpacing() != null) {
            writer.writeAttributeString("fo", "letter-spacing", OdtNamespaces.FO, pointsText(format.characterSpacing()));
        }
        if (format.horizontalScaling() != null) {
            writer.writeAttributeString("style", "text-scale", OdtNamespaces.STYLE, NetFormat.fixed(format.horizontalScaling(), 2) + "%");
        }
        String border = OdtAutomaticStyles.borderText(format.border());
        if (border != null) {
            writer.writeAttributeString("fo", "border", OdtNamespaces.FO, border);
        }
        if (format.kerning() != null) {
            writer.writeAttributeString("style", "letter-kerning", OdtNamespaces.STYLE, "true");
        }

        Double sizeForPosition = format.fontSize() != null ? (Double) format.fontSize().points() : defaultFontSize;
        if (format.position() != null && sizeForPosition != null && sizeForPosition > 0) {
            // The style may inherit the font size from its parent or the document defaults; ODF needs the size to turn
            // the absolute shift into a percentage.
            double percent = format.position().points() / sizeForPosition * 100.0;
            writer.writeAttributeString("style", "text-position", OdtNamespaces.STYLE, NetFormat.fixed(percent, 2) + "%");
        } else if (format.baseline() != null) {
            writer.writeAttributeString("style", "text-position", OdtNamespaces.STYLE, switch (format.baseline()) {
                case SUPERSCRIPT -> "super";
                case SUBSCRIPT -> "sub";
                default -> "0% 0%";
            });
        }

        if (format.hidden() != null) {
            writer.writeAttributeString("text", "display", OdtNamespaces.TEXT, format.hidden() ? "none" : "true");
        }
        if (format.fontFamily() != null) {
            writer.writeAttributeString("style", "font-name", OdtNamespaces.STYLE, format.fontFamily());
        }
        if (format.fontSize() != null) {
            writer.writeAttributeString("fo", "font-size", OdtNamespaces.FO, pointsText(format.fontSize()));
        }
        if (format.color() != null) {
            writer.writeAttributeString("fo", "color", OdtNamespaces.FO, format.color().toString());
        }

        // ODF has one background color; a highlight wins when both are set.
        Color background = format.highlight() != null ? format.highlight() : format.background();
        if (background != null) {
            writer.writeAttributeString("fo", "background-color", OdtNamespaces.FO, background.toString());
        }
    }

    /** Writes the document's named paragraph styles (phase AC), so ODT parent-style references resolve. */
    private static void writeNamedStyles(XmlWriter writer, List<ParagraphStyle> styles, double defaultFontSize) {
        for (ParagraphStyle style : styles) {
            if (style.styleName() == null || style.styleName().isEmpty()) {
                continue;
            }

            writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
            OdtStyleNames.write(writer, style.styleName());
            writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "paragraph");
            writer.writeStartElement("style", "paragraph-properties", OdtNamespaces.STYLE);
            OdtContentWriter.writeNullableLengthIfDifferent(writer, "margin-top", style.spaceBefore(), null);
            OdtContentWriter.writeSpaceAfter(writer, style, false, null);
            OdtContentWriter.writeParagraphFormat(writer, style);
            writer.writeEndElement();

            // ADR-0010: the run formatting of the paragraph style; the runs inherit it.
            RunFormat format = RunFormat.of(style);
            if (!format.isEmpty()) {
                writer.writeStartElement("style", "text-properties", OdtNamespaces.STYLE);
                writeTextProperties(writer, format, defaultFontSize);
                writer.writeEndElement();
            }

            writer.writeEndElement();
        }
    }

    private static void writeHeadingStyles(XmlWriter writer) {
        for (int level = 1; level <= 6; level++) {
            writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
            writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, "Heading" + level);
            writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "paragraph");

            // The schema orders the paragraph properties before the text properties.
            writer.writeStartElement("style", "paragraph-properties", OdtNamespaces.STYLE);
            writer.writeAttributeString("fo", "margin-top", OdtNamespaces.FO, pointsText(Typography.HEADING_SPACE_BEFORE));
            writer.writeAttributeString("fo", "margin-bottom", OdtNamespaces.FO, pointsText(Typography.HEADING_SPACE_AFTER));
            // Like keepNext in DOCX: a heading never stands alone at the end of a page.
            writer.writeAttributeString("fo", "keep-with-next", OdtNamespaces.FO, "always");
            writer.writeEndElement();
            writer.writeStartElement("style", "text-properties", OdtNamespaces.STYLE);
            writer.writeAttributeString("fo", "font-weight", OdtNamespaces.FO, "bold");
            writer.writeAttributeString("fo", "font-size", OdtNamespaces.FO, pointsText(Typography.headingSize(HeadingLevel.values()[level - 1])));
            writer.writeEndElement();
            writer.writeEndElement();
        }
    }

    private static void writeSectionStyle(XmlWriter writer, int index, Section section) {
        writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
        writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, OdtSectionNames.sectionStyle(index));
        writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "section");
        writer.writeStartElement("style", "section-properties", OdtNamespaces.STYLE);
        if (section.textColumns() != null && section.textColumns() > 1) {
            writer.writeStartElement("style", "columns", OdtNamespaces.STYLE);
            writer.writeAttributeString("fo", "column-count", OdtNamespaces.FO, Integer.toString(section.textColumns()));
            writer.writeAttributeString("fo", "column-gap", OdtNamespaces.FO, "0.5cm");
            writer.writeEndElement();
        }
        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static void writePageLayout(XmlWriter writer, int index, Section section, DocumentDefaults defaults) {
        boolean landscape = section.orientation() == PageOrientation.LANDSCAPE;
        Length width = landscape ? section.pageSize().height() : section.pageSize().width();
        Length height = landscape ? section.pageSize().width() : section.pageSize().height();

        writer.writeStartElement("style", "page-layout", OdtNamespaces.STYLE);
        writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, OdtSectionNames.pageLayout(index));
        writer.writeStartElement("style", "page-layout-properties", OdtNamespaces.STYLE);
        writer.writeAttributeString("fo", "page-width", OdtNamespaces.FO, pointsText(width));
        writer.writeAttributeString("fo", "page-height", OdtNamespaces.FO, pointsText(height));
        // As in DOCX, a header/footer lies within the page margin, at the distance Typography.HEADER_FOOTER_DISTANCE
        // from the sheet edge. In ODT it counts towards the type area; the page margin is therefore reduced to this
        // distance and the rest is added to the area so that the body still begins at the page margin.
        BandMetrics header = bandLayout(first(section.header(), section.firstHeader(), section.evenHeader()), section.margins().top(),
                section.headerDistance(), defaults, false);
        BandMetrics footer = bandLayout(first(section.footer(), section.firstFooter(), section.evenFooter()), section.margins().bottom(),
                section.footerDistance(), defaults, true);
        writer.writeAttributeString("fo", "margin-top", OdtNamespaces.FO, pointsText(header != null ? header.pageMargin() : section.margins().top()));
        writer.writeAttributeString("fo", "margin-bottom", OdtNamespaces.FO, pointsText(footer != null ? footer.pageMargin() : section.margins().bottom()));
        writer.writeAttributeString("fo", "margin-left", OdtNamespaces.FO, pointsText(section.margins().left()));
        writer.writeAttributeString("fo", "margin-right", OdtNamespaces.FO, pointsText(section.margins().right()));

        // The page border of the section (AJ05): ODF 1.3 knows the border properties of the page layout.
        PageBorders borders = section.pageBorders();
        if (borders != null && !borders.isEmpty()) {
            writePageBorder(writer, "border-top", borders.top());
            writePageBorder(writer, "border-bottom", borders.bottom());
            writePageBorder(writer, "border-left", borders.left());
            writePageBorder(writer, "border-right", borders.right());
        }

        writer.writeEndElement();

        if (header != null) {
            writeBandStyle(writer, "header-style", header, "margin-bottom");
        }
        if (footer != null) {
            writeBandStyle(writer, "footer-style", footer, "margin-top");
        }

        writer.writeEndElement();
    }

    private static HeaderFooter first(HeaderFooter a, HeaderFooter b, HeaderFooter c) {
        return a != null ? a : b != null ? b : c;
    }

    /** Writes one side of the page border as a border string (width, style and color, as in the XSL border properties). */
    private static void writePageBorder(XmlWriter writer, String name, ParagraphBorder border) {
        if (border == null || border.style() == BorderStyle.NONE) {
            return;
        }
        writer.writeAttributeString("fo", name, OdtNamespaces.FO,
                NetFormat.fixed(border.width().points(), 2) + "pt " + OdtTableCellStyles.borderStyleValue(border.style()) + " " + border.color());
    }

    /** Page margin, minimum height and body spacing of an area. */
    private record BandMetrics(Length pageMargin, Length minHeight, Length spacing) {}

    /**
     * Reproduces Word's rule: the body begins at max(page margin, distance + height of the area). The header fills the
     * whole rest of the page margin as a minimum height; the footer has one line of minimum height and the rest as
     * fixed spacing, because ODF aligns content at the top as well.
     */
    private static BandMetrics bandLayout(HeaderFooter band, Length margin, Length distance, DocumentDefaults defaults, boolean isFooter) {
        if (band == null) {
            return null;
        }
        double pageMargin = Math.min((distance != null ? distance : Typography.HEADER_FOOTER_DISTANCE).points(), margin.points());
        double available = margin.points() - pageMargin;
        double minHeight = isFooter ? Math.min(defaults.fontSize().points() * Typography.LINE_HEIGHT_FACTOR, available) : available;
        return new BandMetrics(Length.fromPoints(pageMargin), Length.fromPoints(minHeight), Length.fromPoints(available - minHeight));
    }

    private static void writeBandStyle(XmlWriter writer, String localName, BandMetrics metrics, String spacingAttribute) {
        writer.writeStartElement("style", localName, OdtNamespaces.STYLE);
        writer.writeStartElement("style", "header-footer-properties", OdtNamespaces.STYLE);
        writer.writeAttributeString("fo", "min-height", OdtNamespaces.FO, pointsText(metrics.minHeight()));
        writer.writeAttributeString("fo", spacingAttribute, OdtNamespaces.FO, pointsText(metrics.spacing()));
        // Without explicit spacing, LibreOffice actually reserves the spacing.
        writer.writeAttributeString("style", "dynamic-spacing", OdtNamespaces.STYLE, "false");
        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static void writeMasterPage(XmlWriter writer, int index, Section section, OdtContentWriter.BandStyles bandStyles,
            Map<ImageBlock, OdtImageResource> images, InvalidXmlCharacterBehavior xmlBehavior, OdtBlockState state, FieldContext fields) {
        writer.writeStartElement("style", "master-page", OdtNamespaces.STYLE);
        writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, OdtSectionNames.masterPage(index));
        writer.writeAttributeString("style", "page-layout-name", OdtNamespaces.STYLE, OdtSectionNames.pageLayout(index));
        // The bands of the first and the left pages are only allowed after the general one; LibreOffice drops them without it.
        if (section.header() == null && (section.evenHeader() != null || section.firstHeader() != null)) {
            writeHiddenBand(writer, "header");
        }
        writeBand(writer, "header", section.header(), section, bandStyles, images, xmlBehavior, state, fields);
        writeBand(writer, "header-left", section.evenHeader(), section, bandStyles, images, xmlBehavior, state, fields);
        writeBand(writer, "header-first", section.firstHeader(), section, bandStyles, images, xmlBehavior, state, fields);
        if (section.footer() == null && (section.evenFooter() != null || section.firstFooter() != null)) {
            writeHiddenBand(writer, "footer");
        }
        writeBand(writer, "footer", section.footer(), section, bandStyles, images, xmlBehavior, state, fields);
        writeBand(writer, "footer-left", section.evenFooter(), section, bandStyles, images, xmlBehavior, state, fields);
        writeBand(writer, "footer-first", section.firstFooter(), section, bandStyles, images, xmlBehavior, state, fields);
        writer.writeEndElement();
    }

    /** The general header or footer of a section that has none: hidden, with the paragraph LibreOffice needs to keep the others. */
    private static void writeHiddenBand(XmlWriter writer, String localName) {
        writer.writeStartElement("style", localName, OdtNamespaces.STYLE);
        writer.writeAttributeString("style", "display", OdtNamespaces.STYLE, "false");
        writer.writeStartElement("text", "p", OdtNamespaces.TEXT);
        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static void writeBand(XmlWriter writer, String localName, HeaderFooter band, Section section, OdtContentWriter.BandStyles bandStyles,
            Map<ImageBlock, OdtImageResource> images, InvalidXmlCharacterBehavior xmlBehavior, OdtBlockState state, FieldContext fields) {
        if (band != null) {
            OdtContentWriter.writeBand(writer, localName, band, section, bandStyles, images, xmlBehavior, state, fields);
        }
    }

    /**
     * Adds {@code fo:hyphenate="true"} to the paragraph default style of an adopted {@code styles.xml}. A missing
     * default style is created so the option also reaches a template or a source package with a minimal styles part.
     */
    static void ensureHyphenation(XDocument styles) {
        XElement root = styles.root();
        if (root == null) {
            return;
        }

        XNamespace style = XNamespace.get(OdtNamespaces.STYLE);
        XNamespace fo = XNamespace.get(OdtNamespaces.FO);
        XNamespace office = XNamespace.get(OdtNamespaces.OFFICE);
        XElement defaultStyle = null;
        for (XElement element : root.descendants(style.name("default-style"))) {
            if ("paragraph".equals(element.attributeValue(style.name("family")))) {
                defaultStyle = element;
                break;
            }
        }
        if (defaultStyle == null) {
            defaultStyle = new XElement(style.name("default-style"), new XAttribute(style.name("family"), "paragraph"));
            List<XElement> containers = root.descendants(office.name("styles"));
            (containers.isEmpty() ? root : containers.get(0)).addFirst(defaultStyle);
        }

        XElement properties = defaultStyle.element(style.name("paragraph-properties"));
        if (properties == null) {
            properties = new XElement(style.name("paragraph-properties"));
            defaultStyle.addFirst(properties);
        }
        properties.setAttributeValue(fo.name("hyphenate"), "true");
    }

    private static String pointsText(Length length) {
        return NetFormat.fixed(length.points(), 2) + "pt";
    }
}
