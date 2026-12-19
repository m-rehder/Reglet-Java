package com.maganati.reglet.odt;

import com.maganati.reglet.AlignmentTab;
import com.maganati.reglet.AlphabeticalIndex;
import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.BookmarkEnd;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.Chart;
import com.maganati.reglet.Color;
import com.maganati.reglet.ColumnBreak;
import com.maganati.reglet.Comment;
import com.maganati.reglet.CommentEnd;
import com.maganati.reglet.DateField;
import com.maganati.reglet.DocPropertyField;
import com.maganati.reglet.DocVariableField;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.EmbeddedObject;
import com.maganati.reglet.Equation;
import com.maganati.reglet.Field;
import com.maganati.reglet.FieldContext;
import com.maganati.reglet.FieldEvaluator;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.FormField;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageWrap;
import com.maganati.reglet.IndexEntry;
import com.maganati.reglet.Inline;
import com.maganati.reglet.InlineImage;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.Length;
import com.maganati.reglet.LineSpacing;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.NoteKind;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageCountField;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.PageOrientation;
import com.maganati.reglet.PageRefField;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphBorders;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.PositionedArea;
import com.maganati.reglet.Section;
import com.maganati.reglet.SectionStartType;
import com.maganati.reglet.ShapeKind;
import com.maganati.reglet.TabStop;
import com.maganati.reglet.TabStopAlignment;
import com.maganati.reglet.TabStopLeader;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableOfContents;
import com.maganati.reglet.TableOfFigures;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TableStyle;
import com.maganati.reglet.TableStyleArea;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextBaseline;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.TextStrikethrough;
import com.maganati.reglet.TextUnderlineStyle;
import com.maganati.reglet.Typography;
import com.maganati.reglet.WriteProgress;
import com.maganati.reglet.internal.BookmarkScan;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.DatePicture;
import com.maganati.reglet.internal.FieldScan;
import com.maganati.reglet.internal.FigureIndexScan;
import com.maganati.reglet.internal.FloatPlacement;
import com.maganati.reglet.internal.HeadingScan;
import com.maganati.reglet.internal.ImageLayout;
import com.maganati.reglet.internal.ListIndents;
import com.maganati.reglet.internal.ListNumbers;
import com.maganati.reglet.internal.ListScan;
import com.maganati.reglet.internal.MarkScan;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NoteScan;
import com.maganati.reglet.internal.NumberingLookup;
import com.maganati.reglet.internal.ParagraphSpacing;
import com.maganati.reglet.internal.ParagraphStyleResolver;
import com.maganati.reglet.internal.PlacedShape;
import com.maganati.reglet.internal.RunFormat;
import com.maganati.reglet.internal.RunFormatResolver;
import com.maganati.reglet.internal.ShapeGroup;
import com.maganati.reglet.internal.TableConditionalStyle;
import com.maganati.reglet.internal.TableLayout;
import com.maganati.reglet.internal.TableOfContentsScan;
import com.maganati.reglet.internal.XmlText;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

/** Writes {@code content.xml} (office:document-content with automatic styles). */
final class OdtContentWriter {
    private static final DateTimeFormatter DATE_VALUE = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssxxx", Locale.ROOT);

    private OdtContentWriter() {}

    /** What the source package contributes to a regenerated {@code content.xml} (AF12/AF13). */
    record Preserved(Map<Block, XElement> blocks, int paragraphNameStart, int textNameStart, int tableNameStart, int cellStyleStart,
            int rowStyleStart, int tableStyleStart, int tableBreakStart, List<XElement> styles, Set<Block> coveredBlocks) {
        static final Preserved NONE = new Preserved(null, 0, 0, 0, 0, 0, 0, 0, List.of(), Set.of());
    }

    static void write(OdtPackageWriter packageWriter, PortableDocument document, Map<ImageBlock, OdtImageResource> images,
            InvalidXmlCharacterBehavior xmlBehavior, Consumer<WriteProgress> progress, Preserved preserved, OdtEmbeddedFonts embeddedFonts) {
        Map<Chart, String> charts = OdtCharts.collect(document);
        OdtCharts.writeParts(packageWriter, charts, xmlBehavior);
        Map<EmbeddedObject, String> objects = OdtEmbeddedObjects.collect(document, charts.size() + 1);
        OdtEmbeddedObjects.writeParts(packageWriter, objects);
        Map<Equation, String> equations = OdtMath.collect(document, charts.size() + objects.size() + 1);
        OdtMath.writeParts(packageWriter, equations);
        packageWriter.addXmlPart("content.xml", writer -> writeDocumentContent(writer, document, images, xmlBehavior, preserved, progress,
                embeddedFonts, charts, objects, equations));
    }

    private static void writeDocumentContent(XmlWriter writer, PortableDocument document, Map<ImageBlock, OdtImageResource> images,
            InvalidXmlCharacterBehavior xmlBehavior, Preserved preserved, Consumer<WriteProgress> progress, OdtEmbeddedFonts embeddedFonts,
            Map<Chart, String> charts, Map<EmbeddedObject, String> objects, Map<Equation, String> equations) {
        Map<OdtTextStyleKey, String> textStyles = OdtAutomaticStyles.collect(document, preserved.textNameStart());
        OdtParagraphStyles paragraphStyles = OdtParagraphStyles.collect(document, preserved.paragraphNameStart(), preserved.cellStyleStart(),
                preserved.rowStyleStart(), preserved.tableStyleStart(), preserved.tableBreakStart());
        paragraphStyles.characterStyles = document.characterStyles();
        paragraphStyles.bookmarkRanges = BookmarkScan.collect(document).rangeNames();
        OdtComments.prepare(paragraphStyles, MarkScan.comments(document));
        paragraphStyles.revisions = OdtRevisions.makePlan(document);
        paragraphStyles.images = images;
        List<Double> columnWidths = collectColumnWidths(document);
        NumberingLookup numbering = new NumberingLookup(document.numbering());
        // AJ02: the general fields without a cached result are calculated.
        FieldContext fields = FieldContext.fromMetadata(document.metadata());

        writer.writeStartElement("office", "document-content", OdtNamespaces.OFFICE);
        writer.writeAttributeString("office", "version", OdtNamespaces.OFFICE, "1.3");

        OdtFontFaces.write(writer, fontFamilies(textStyles.keySet()), xmlBehavior, embeddedFonts);

        writer.writeStartElement("office", "automatic-styles", OdtNamespaces.OFFICE);
        writeTextStyles(writer, textStyles, xmlBehavior);
        writeImageStyles(writer, images);
        OdtShapes.writeStyles(writer, document);
        writeParagraphStyles(writer, paragraphStyles, document.defaults().fontSize().points());
        List<ListBlock> lists = new ArrayList<>();
        for (Section section : document.sections()) {
            lists.addAll(ListScan.collect(section.blocks()));
        }
        writeListStyles(writer, lists, numbering);
        if (TableOfContentsScan.contains(document) || FigureIndexScan.hasListBlock(document)) {
            writeTocStyles(writer);
        }

        writeColumnStyles(writer, columnWidths);
        if (!columnWidths.isEmpty()) {
            writeTableCellStyles(writer);
            paragraphStyles.cellStyles.write(writer);
        }
        writePageBreakStyleIfNeeded(writer, document);
        if (!equations.isEmpty()) {
            OdtMath.writeAlignmentStyles(writer);
        }

        writeSectionBreakStyles(writer, document);
        writeTableBreakStyles(writer, document, paragraphStyles.breaks);

        // AF12/AF13: append the preserved source paragraph/text styles (ids above the generated ones), so kept blocks'
        // source style references stay valid.
        for (XElement style : preserved.styles()) {
            asOdf13(style).writeTo(writer);
        }

        writer.writeEndElement();

        writer.writeStartElement("office", "body", OdtNamespaces.OFFICE);
        writer.writeStartElement("office", "text", OdtNamespaces.OFFICE);
        Map<FormField, String> forms = OdtForms.collect(document);
        OdtForms.writeForms(writer, forms, xmlBehavior);
        OdtRevisions.writeRegions(writer, paragraphStyles.revisions,
                (target, inlines) -> writeInlines(target, inlines, textStyles, xmlBehavior, paragraphStyles, fields, null, null), xmlBehavior);

        // OF-C02: the sequences (SEQ fields) are declared, as LibreOffice does.
        Set<String> sequences = new LinkedHashSet<>();
        for (Field field : FieldScan.collect(document)) {
            OdtFields.Mapping mapping = OdtFields.map(field.instruction());
            if (mapping != null && mapping.sequence() != null) {
                sequences.add(mapping.sequence());
            }
        }
        if (!sequences.isEmpty()) {
            writer.writeStartElement("text", "sequence-decls", OdtNamespaces.TEXT);
            for (String sequence : sequences) {
                writer.writeStartElement("text", "sequence-decl", OdtNamespaces.TEXT);
                writer.writeAttributeString("text", "display-outline-level", OdtNamespaces.TEXT, "0");
                writer.writeAttributeString("text", "name", OdtNamespaces.TEXT, sequence);
                writer.writeEndElement();
            }
            writer.writeEndElement();
        }

        // Document variables are declared as user fields that text:user-field-get shows.
        Map<String, String> variables = document.metadata().variables();
        if (variables != null && !variables.isEmpty()) {
            writer.writeStartElement("text", "user-field-decls", OdtNamespaces.TEXT);
            for (Map.Entry<String, String> entry : new TreeMap<>(variables).entrySet()) {
                writer.writeStartElement("text", "user-field-decl", OdtNamespaces.TEXT);
                writer.writeAttributeString("office", "value-type", OdtNamespaces.OFFICE, "string");
                writer.writeAttributeString("office", "string-value", OdtNamespaces.OFFICE, XmlText.clean(entry.getValue(), xmlBehavior));
                writer.writeAttributeString("text", "name", OdtNamespaces.TEXT, XmlText.clean(entry.getKey(), xmlBehavior));
                writer.writeEndElement();
            }
            writer.writeEndElement();
        }

        OdtBlockState state = new OdtBlockState(preserved.tableNameStart());
        state.forms = forms;
        state.charts = charts;
        state.objects = objects;
        state.equations = equations;
        for (int sectionIndex = 0; sectionIndex < document.sections().size(); sectionIndex++) {
            Section section = document.sections().get(sectionIndex);
            int number = sectionIndex + 1;

            writer.writeStartElement("text", "section", OdtNamespaces.TEXT);
            writer.writeAttributeString("text", "name", OdtNamespaces.TEXT, "Section" + number);
            writer.writeAttributeString("text", "style-name", OdtNamespaces.TEXT, OdtSectionNames.sectionStyle(number));
            double availableWidth = contentWidth(section);
            Cancellation.check();

            // A continuous section continues on the same page: no break paragraph.
            boolean continuous = section.startType() == SectionStartType.CONTINUOUS;
            if (sectionIndex > 0 && !continuous && !paragraphStyles.breaks.isSectionMerged(number)) {
                writer.writeStartElement("text", "p", OdtNamespaces.TEXT);
                writer.writeAttributeString("text", "style-name", OdtNamespaces.TEXT, OdtSectionNames.breakStyle(number));
                writer.writeEndElement();
            }

            for (Block block : section.blocks()) {
                // A source element that produced several model blocks (a paragraph and the images hoisted from its
                // frames) is written once; the other blocks are covered by the preserved XML (AF12).
                if (preserved.coveredBlocks().contains(block)) {
                    continue;
                }

                // AF12: re-emit an unmodified, style-free source block verbatim (keeps unmodelled XML); everything else
                // is generated from the model.
                XElement sourceElement = preserved.blocks() != null ? preserved.blocks().get(block) : null;
                if (sourceElement != null) {
                    asOdf13(sourceElement).writeTo(writer);
                } else {
                    writeBlock(writer, block, textStyles, paragraphStyles, images, availableWidth, xmlBehavior, state, numbering, fields);
                }
            }

            if (progress != null) {
                progress.accept(new WriteProgress("section", sectionIndex + 1, document.sections().size()));
            }

            writer.writeEndElement();
        }

        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();
    }

    /** The font families the text styles name (Latin and East Asian), in key order. */
    static List<String> fontFamilies(Iterable<OdtTextStyleKey> keys) {
        List<String> families = new ArrayList<>();
        for (OdtTextStyleKey key : keys) {
            if (key.fontFamily() != null) {
                families.add(key.fontFamily());
            }
            if (key.eastAsianFontFamily() != null) {
                families.add(key.eastAsianFontFamily());
            }
        }
        return families;
    }

    /** Automatic styles of the headers/footers; they live in styles.xml. */
    record BandStyles(Map<OdtTextStyleKey, String> textStyles, OdtParagraphStyles paragraphStyles, List<Double> columnWidths,
            List<ListBlock> lists, NumberingLookup numbering, double defaultFontSize) {}

    private record Group(List<Block> blocks, double available) {}

    /** Collects the styles of all headers/footers. Prefixes (MT, MP) separate them from the styles in content.xml. */
    static BandStyles collectBandStyles(PortableDocument document) {
        List<Group> bands = new ArrayList<>();
        for (Section section : document.sections()) {
            for (HeaderFooter band : OdtBands.of(section)) {
                bands.add(new Group(band.blocks(), contentWidth(section)));
            }
        }

        double defaultFontSize = document.defaults().fontSize().points();
        List<List<Block>> groups = new ArrayList<>();
        List<Block> all = new ArrayList<>();
        List<ListBlock> lists = new ArrayList<>();
        for (Group band : bands) {
            groups.add(band.blocks());
            all.addAll(band.blocks());
            lists.addAll(ListScan.collect(band.blocks()));
        }
        OdtParagraphStyles paragraphStyles = OdtParagraphStyles.collect(groups, "MP", true, null, 0, 0, 0, 0, defaultFontSize,
                document.styles(), document.sourceStyles());
        paragraphStyles.characterStyles = document.characterStyles();
        paragraphStyles.bookmarkRanges = BookmarkScan.collect(document).rangeNames();
        return new BandStyles(
                OdtAutomaticStyles.collect(all, "MT", 0, document.characterStyles(), defaultFontSize),
                paragraphStyles,
                collectColumnWidths(bands),
                lists,
                new NumberingLookup(document.numbering()),
                defaultFontSize);
    }

    static void writeBandAutomaticStyles(XmlWriter writer, BandStyles styles, InvalidXmlCharacterBehavior xmlBehavior) {
        writeTextStyles(writer, styles.textStyles(), xmlBehavior);
        writeParagraphStyles(writer, styles.paragraphStyles(), styles.defaultFontSize());
        writeListStyles(writer, styles.lists(), styles.numbering());
        writeColumnStyles(writer, styles.columnWidths());
        if (!styles.columnWidths().isEmpty()) {
            writeTableCellStyles(writer);
            styles.paragraphStyles().cellStyles.write(writer);
        }
    }

    /** Writes {@code style:header} or {@code style:footer} with the same block rules as the body. */
    @SuppressWarnings("try") // the scope only restores the spacing rule on close
    static void writeBand(XmlWriter writer, String localName, HeaderFooter band, Section section, BandStyles styles,
            Map<ImageBlock, OdtImageResource> images, InvalidXmlCharacterBehavior xmlBehavior, OdtBlockState state, FieldContext fields) {
        writer.writeStartElement("style", localName, OdtNamespaces.STYLE);
        styles.paragraphStyles().images = images;
        try (ParagraphSpacing.Scope scope = styles.paragraphStyles().spacing.enterCompact()) {
            for (Block block : band.blocks()) {
                writeBlock(writer, block, styles.textStyles(), styles.paragraphStyles(), images, contentWidth(section), xmlBehavior, state,
                        styles.numbering(), fields);
            }
        }
        writer.writeEndElement();
    }

    /** Tables in the body; tables in headers/footers are numbered after them. */
    static int countBodyTables(PortableDocument document) {
        int count = 0;
        for (Section section : document.sections()) {
            count += enumerateTables(section.blocks()).size();
        }
        return count;
    }

    private static List<Map.Entry<OdtTextStyleKey, String>> byIndex(Map<OdtTextStyleKey, String> styles) {
        List<Map.Entry<OdtTextStyleKey, String>> entries = new ArrayList<>(styles.entrySet());
        entries.sort(Comparator.comparingInt(entry -> styleIndex(entry.getValue())));
        return entries;
    }

    private static void writeTextStyles(XmlWriter writer, Map<OdtTextStyleKey, String> textStyles, InvalidXmlCharacterBehavior xmlBehavior) {
        for (Map.Entry<OdtTextStyleKey, String> entry : byIndex(textStyles)) {
            OdtTextStyleKey key = entry.getKey();
            writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
            writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, entry.getValue());
            writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "text");
            if (key.styleName() != null && !key.styleName().isEmpty()) {
                // The named character style provides the base; the properties below are the direct formatting of the run.
                writer.writeAttributeString("style", "parent-style-name", OdtNamespaces.STYLE, OdtStyleNames.of(key.styleName()));
            }

            writer.writeStartElement("style", "text-properties", OdtNamespaces.STYLE);
            if (key.bold() != null) {
                writer.writeAttributeString("fo", "font-weight", OdtNamespaces.FO, key.bold() ? "bold" : "normal");
            }
            if (key.hidden() != null) {
                writer.writeAttributeString("text", "display", OdtNamespaces.TEXT, key.hidden() ? "none" : "true");
            }
            if (key.border() != null) {
                writer.writeAttributeString("fo", "border", OdtNamespaces.FO, key.border());
            }
            if (key.italic() != null) {
                writer.writeAttributeString("fo", "font-style", OdtNamespaces.FO, key.italic() ? "italic" : "normal");
            }
            if (key.allCaps() != null) {
                writer.writeAttributeString("fo", "text-transform", OdtNamespaces.FO, key.allCaps() ? "uppercase" : "none");
            }
            if (key.smallCaps() != null) {
                writer.writeAttributeString("fo", "font-variant", OdtNamespaces.FO, key.smallCaps() ? "small-caps" : "normal");
            }

            OdtStylesWriter.writeEffects(writer, key.effects());

            if (key.strikethrough() != null) {
                // The line style stays solid; single or double is the line-through type.
                TextStrikethrough strikethrough = key.strikethrough();
                writer.writeAttributeString("style", "text-line-through-style", OdtNamespaces.STYLE,
                        strikethrough == TextStrikethrough.NONE ? "none" : "solid");
                if (strikethrough != TextStrikethrough.NONE) {
                    writer.writeAttributeString("style", "text-line-through-type", OdtNamespaces.STYLE,
                            strikethrough == TextStrikethrough.DOUBLE ? "double" : "single");
                    if (key.colorHex() != null) {
                        writer.writeAttributeString("style", "text-line-through-color", OdtNamespaces.STYLE, key.colorHex());
                    }
                }
            }

            if (key.underlineStyle() != null) {
                TextUnderlineStyle underlineStyle = key.underlineStyle();
                writer.writeAttributeString("style", "text-underline-style", OdtNamespaces.STYLE,
                        underlineStyle == TextUnderlineStyle.NONE ? "none" : underlineValue(underlineStyle));
                if (underlineStyle != TextUnderlineStyle.NONE) {
                    if (underlineStyle == TextUnderlineStyle.DOUBLE) {
                        writer.writeAttributeString("style", "text-underline-type", OdtNamespaces.STYLE, "double");
                    }
                    writer.writeAttributeString("style", "text-underline-width", OdtNamespaces.STYLE, "auto");
                    writer.writeAttributeString("style", "text-underline-color", OdtNamespaces.STYLE,
                            key.underlineColorHex() != null ? key.underlineColorHex() : "font-color");
                }
            }

            if (key.backgroundHex() != null) {
                writer.writeAttributeString("fo", "background-color", OdtNamespaces.FO, key.backgroundHex());
            }
            if (key.characterSpacingPoints() != null) {
                // An explicit 0 pt switches off a spacing inherited from the paragraph style.
                writer.writeAttributeString("fo", "letter-spacing", OdtNamespaces.FO, NetFormat.fixed(key.characterSpacingPoints(), 2) + "pt");
            }
            if (key.horizontalScaling() != null) {
                // An explicit 100 % switches off a scaling inherited from the paragraph style.
                writer.writeAttributeString("style", "text-scale", OdtNamespaces.STYLE, NetFormat.fixed(key.horizontalScaling(), 2) + "%");
            }
            if (key.kerning() != null) {
                writer.writeAttributeString("style", "letter-kerning", OdtNamespaces.STYLE, key.kerning() ? "true" : "false");
            }

            if (key.positionPercent() != null) {
                // An explicit 0 % switches off a shift inherited from the paragraph style.
                writer.writeAttributeString("style", "text-position", OdtNamespaces.STYLE, NetFormat.fixed(key.positionPercent(), 2) + "%");
            } else if (key.baseline() == TextBaseline.SUPERSCRIPT) {
                writer.writeAttributeString("style", "text-position", OdtNamespaces.STYLE, "super 58%");
            } else if (key.baseline() == TextBaseline.SUBSCRIPT) {
                writer.writeAttributeString("style", "text-position", OdtNamespaces.STYLE, "sub 58%");
            } else if (key.baseline() == TextBaseline.NORMAL) {
                writer.writeAttributeString("style", "text-position", OdtNamespaces.STYLE, "0% 0%");
            }

            if (key.fontFamily() != null) {
                writer.writeAttributeString("style", "font-name", OdtNamespaces.STYLE, OdtFontFaces.name(key.fontFamily(), xmlBehavior));
            }
            if (key.eastAsianFontFamily() != null) {
                writer.writeAttributeString("style", "font-name-asian", OdtNamespaces.STYLE, OdtFontFaces.name(key.eastAsianFontFamily(), xmlBehavior));
            }
            if (key.fontSizePoints() != null) {
                writer.writeAttributeString("fo", "font-size", OdtNamespaces.FO, NetFormat.fixed(key.fontSizePoints(), 2) + "pt");
            }
            if (key.colorHex() != null) {
                writer.writeAttributeString("fo", "color", OdtNamespaces.FO, key.colorHex());
            }

            writer.writeEndElement();
            writer.writeEndElement();
        }
    }

    static String underlineValue(TextUnderlineStyle style) {
        return switch (style) {
            case DOTTED -> "dotted";
            case DASHED -> "dash";
            case WAVE -> "wave";
            default -> "solid";
        };
    }

    /** Counter at the end of a style name (T3, MP12, ...) for a stable order. */
    static int styleIndex(String styleName) {
        int start = styleName.length();
        while (start > 0 && styleName.charAt(start - 1) >= '0' && styleName.charAt(start - 1) <= '9') {
            start--;
        }
        if (start >= styleName.length()) {
            return 0;
        }
        Integer index = NetFormat.tryParseInt(styleName.substring(start));
        return index != null ? index : 0;
    }

    private static void writeParagraphStyles(XmlWriter writer, OdtParagraphStyles paragraphStyles, double defaultFontSize) {
        List<Map.Entry<OdtParagraphKey, String>> entries = new ArrayList<>(paragraphStyles.entries().entrySet());
        entries.sort(Comparator.comparingInt(entry -> styleIndex(entry.getValue())));
        for (Map.Entry<OdtParagraphKey, String> entry : entries) {
            OdtParagraphKey key = entry.getKey();
            ParagraphStyle style = key.style();
            ParagraphStyle parent = namedStyle(paragraphStyles.styles, style.styleName());
            writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
            writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, entry.getValue());
            writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "paragraph");
            if (style.styleName() != null && !style.styleName().isEmpty()) {
                writer.writeAttributeString("style", "parent-style-name", OdtNamespaces.STYLE, OdtStyleNames.of(style.styleName()));
            }

            if (key.pageBreak() != null && key.pageBreak().masterPage() != null) {
                writer.writeAttributeString("style", "master-page-name", OdtNamespaces.STYLE, key.pageBreak().masterPage());
            }

            writer.writeStartElement("style", "paragraph-properties", OdtNamespaces.STYLE);
            if (key.pageBreak() != null && !key.pageBreak().pageNumberOnly()) {
                writer.writeAttributeString("fo", "break-before", OdtNamespaces.FO, "page");
            }

            if (key.pageBreak() != null && key.pageBreak().pageNumberStart() != null) {
                writer.writeAttributeString("style", "page-number", OdtNamespaces.STYLE, Integer.toString(key.pageBreak().pageNumberStart()));
            }

            // As in Word (compatibility mode 15), the space before stays after a page break and a section break.
            writeNullableLengthIfDifferent(writer, "margin-top", style.spaceBefore(), parent != null ? parent.spaceBefore() : null);
            writeSpaceAfter(writer, style, key.compact(), parent);
            writeParagraphFormat(writer, style, key.pageBreak() != null, parent);
            writer.writeEndElement();

            // ADR-0010: the run formatting of the paragraph style, so the spans only state deviations.
            RunFormat format = RunFormat.hasFormatting(style) ? RunFormat.of(style) : RunFormat.EMPTY;
            if (!format.isEmpty()) {
                writer.writeStartElement("style", "text-properties", OdtNamespaces.STYLE);
                OdtStylesWriter.writeTextProperties(writer, format, defaultFontSize);
                writer.writeEndElement();
            }

            writer.writeEndElement();
        }
    }

    static void writeParagraphFormat(XmlWriter writer, ParagraphStyle style) {
        writeParagraphFormat(writer, style, false, null);
    }

    /**
     * Writes the content of {@code style:paragraph-properties} that the automatic styles of the body and the named
     * styles share: all attributes, then the tab stops. A child of a named style must state a value that differs from
     * the parent, including the built-in default (ADR-0011).
     */
    static void writeParagraphFormat(XmlWriter writer, ParagraphStyle style, boolean breakWritten, ParagraphStyle parent) {
        if (style.alignment() != null && (parent == null || style.alignment() != parent.alignment())) {
            writer.writeAttributeString("fo", "text-align", OdtNamespaces.FO, switch (style.alignment()) {
                case CENTER -> "center";
                case RIGHT -> "end";
                case JUSTIFY -> "justify";
                default -> "start";
            });
        }

        writeNullableLengthIfDifferent(writer, "margin-left", style.leftIndent(), parent != null ? parent.leftIndent() : null);
        writeNullableLengthIfDifferent(writer, "margin-right", style.rightIndent(), parent != null ? parent.rightIndent() : null);
        writeNullableLengthIfDifferent(writer, "text-indent", style.firstLineIndent(), parent != null ? parent.firstLineIndent() : null);

        if (style.keepWithNext() != null && (parent == null || !style.keepWithNext().equals(parent.keepWithNext()))) {
            writer.writeAttributeString("fo", "keep-with-next", OdtNamespaces.FO, style.keepWithNext() ? "always" : "auto");
        }

        if (style.keepTogether() != null && (parent == null || !style.keepTogether().equals(parent.keepTogether()))) {
            writer.writeAttributeString("fo", "keep-together", OdtNamespaces.FO, style.keepTogether() ? "always" : "auto");
        }

        if (style.widowControl() != null
                && (parent == null || (parent.widowControl() != null ? parent.widowControl() : true) != style.widowControl())) {
            writeWidowControl(writer, style.widowControl());
        }

        // ODF has one switch for both: off when both are off, on when both are set on.
        Boolean latin = style.eastAsianLatinSpacing();
        Boolean digit = style.eastAsianDigitSpacing();
        String autoSpace = Boolean.FALSE.equals(latin) && Boolean.FALSE.equals(digit) ? "none"
                : Boolean.TRUE.equals(latin) && Boolean.TRUE.equals(digit) ? "ideograph-alpha" : null;
        String parentAutoSpace = parent != null && Boolean.FALSE.equals(parent.eastAsianLatinSpacing())
                && Boolean.FALSE.equals(parent.eastAsianDigitSpacing()) ? "none" : "ideograph-alpha";
        if (autoSpace != null && (parent == null || !autoSpace.equals(parentAutoSpace))) {
            writer.writeAttributeString("style", "text-autospace", OdtNamespaces.STYLE, autoSpace);
        }

        if (style.pageBreakBefore() != null && !breakWritten
                && (parent == null || !style.pageBreakBefore().equals(parent.pageBreakBefore()))) {
            writer.writeAttributeString("fo", "break-before", OdtNamespaces.FO, style.pageBreakBefore() ? "page" : "auto");
        }

        if (style.background() != null && (parent == null || !Objects.equals(parent.background(), style.background()))) {
            writer.writeAttributeString("fo", "background-color", OdtNamespaces.FO, style.background().toString());
        }

        if (style.borders() != null && (parent == null || !Objects.equals(parent.borders(), style.borders()))) {
            writeParagraphBorders(writer, style.borders());
        }

        LineSpacing lineSpacing = style.lineSpacing();
        if (lineSpacing != null && (parent == null || !Objects.equals(parent.lineSpacing(), lineSpacing))) {
            switch (lineSpacing.rule()) {
                case MULTIPLE -> writer.writeAttributeString("fo", "line-height", OdtNamespaces.FO,
                        NetFormat.fixed(Math.max(0.01, lineSpacing.factor() * 100), 2) + "%");
                case AT_LEAST -> writer.writeAttributeString("style", "line-height-at-least", OdtNamespaces.STYLE, positivePointsText(lineSpacing.height()));
                default -> writer.writeAttributeString("fo", "line-height", OdtNamespaces.FO, positivePointsText(lineSpacing.height()));
            }
        }

        if (style.rightToLeft() != null && (parent == null || !style.rightToLeft().equals(parent.rightToLeft()))) {
            writer.writeAttributeString("style", "writing-mode", OdtNamespaces.STYLE, style.rightToLeft() ? "rl-tb" : "lr-tb");
        }

        List<TabStop> tabStops = style.tabStops();
        if (tabStops != null && (parent == null || !ParagraphStyleResolver.sameTabStops(tabStops, parent.tabStops()))) {
            writer.writeStartElement("style", "tab-stops", OdtNamespaces.STYLE);
            for (TabStop tab : tabStops) {
                writer.writeStartElement("style", "tab-stop", OdtNamespaces.STYLE);
                // ODF counts from the paragraph indent, the model from the margin.
                // shortcut: a stop left of the indent moves to the indent, because the reader's TabStop cannot be negative.
                Length position = Length.fromPoints(Math.max(0, tab.position().points() - (style.leftIndent() != null ? style.leftIndent().points() : 0)));
                writer.writeAttributeString("style", "position", OdtNamespaces.STYLE, pointsText(position));
                writer.writeAttributeString("style", "type", OdtNamespaces.STYLE, tabTypeValue(tab.alignment()));
                if (tab.alignment() == TabStopAlignment.DECIMAL) {
                    writer.writeAttributeString("style", "char", OdtNamespaces.STYLE, ".");
                }
                String leader = leaderText(tab.leader());
                if (leader != null) {
                    writer.writeAttributeString("style", "leader-text", OdtNamespaces.STYLE, leader);
                }
                writer.writeEndElement();
            }
            writer.writeEndElement();
        }
    }

    /** The model style with the given name (the parent of an automatic style). */
    private static ParagraphStyle namedStyle(List<ParagraphStyle> styles, String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        for (ParagraphStyle style : styles) {
            if (name.equals(style.styleName())) {
                return style;
            }
        }
        return null;
    }

    private static void writeParagraphBorders(XmlWriter writer, ParagraphBorders borders) {
        // An empty set is an explicit "no borders": every side is cleared, including sides that the inherited style
        // may have (ADR-0016).
        boolean clearAll = !visible(borders.top()) && !visible(borders.right()) && !visible(borders.bottom()) && !visible(borders.left());
        writeParagraphBorder(writer, "border-top", borders.top(), clearAll);
        writeParagraphBorder(writer, "border-right", borders.right(), clearAll);
        writeParagraphBorder(writer, "border-bottom", borders.bottom(), clearAll);
        writeParagraphBorder(writer, "border-left", borders.left(), clearAll);
    }

    private static boolean visible(ParagraphBorder border) {
        return border != null && border.style() != BorderStyle.NONE;
    }

    private static void writeParagraphBorder(XmlWriter writer, String name, ParagraphBorder border, boolean clearAll) {
        if (!visible(border)) {
            if (clearAll) {
                writer.writeAttributeString("fo", name, OdtNamespaces.FO, "none");
            }
            return;
        }
        writer.writeAttributeString("fo", name, OdtNamespaces.FO,
                pointsText(border.width()) + " " + OdtTableCellStyles.borderStyleValue(border.style()) + " " + border.color());
    }

    private static String tabTypeValue(TabStopAlignment alignment) {
        return switch (alignment) {
            case CENTER -> "center";
            case RIGHT -> "right";
            case DECIMAL -> "char";
            default -> "left";
        };
    }

    private static String leaderText(TabStopLeader leader) {
        if (leader == null) {
            return null;
        }
        return switch (leader) {
            case DOT -> ".";
            case HYPHEN -> "-";
            case UNDERSCORE -> "_";
            default -> null;
        };
    }

    static String pointsText(Length length) {
        return NetFormat.fixed(length.points(), 2) + "pt";
    }

    /** A length that must stay above zero after rounding to two decimals. */
    private static String positivePointsText(Length length) {
        return NetFormat.fixed(Math.max(0.01, length.points()), 2) + "pt";
    }

    private static void writeLengthIfNonZero(XmlWriter writer, String name, Length length) {
        if (!length.equals(Length.ZERO)) {
            writer.writeAttributeString("fo", name, OdtNamespaces.FO, NetFormat.fixed(length.points(), 2) + "pt");
        }
    }

    /** Widow and orphan control as ODF states it: two lines, or none. */
    static void writeWidowControl(XmlWriter writer, boolean on) {
        writer.writeAttributeString("fo", "widows", OdtNamespaces.FO, on ? "2" : "0");
        writer.writeAttributeString("fo", "orphans", OdtNamespaces.FO, on ? "2" : "0");
    }

    static void writeNullableLengthIfDifferent(XmlWriter writer, String name, Length length, Length parent) {
        if (length == null || (parent != null && parent.equals(length))) {
            return;
        }
        writer.writeAttributeString("fo", name, OdtNamespaces.FO, NetFormat.fixed(length.points(), 2) + "pt");
    }

    /**
     * Writes the spacing after a paragraph. An unset spacing inherits; compact paragraphs state an explicit 0 so they
     * do not fall back to the document default on a read.
     */
    static void writeSpaceAfter(XmlWriter writer, ParagraphStyle style, boolean compact, ParagraphStyle parent) {
        if (parent != null && !compact && Objects.equals(style.spaceAfter(), parent.spaceAfter())) {
            return;
        }

        if (style.spaceAfter() != null) {
            if (style.spaceAfter().equals(Length.ZERO)) {
                writer.writeAttributeString("fo", "margin-bottom", OdtNamespaces.FO, "0pt");
            } else {
                writeLengthIfNonZero(writer, "margin-bottom", style.spaceAfter());
            }
            return;
        }

        if (compact) {
            writer.writeAttributeString("fo", "margin-bottom", OdtNamespaces.FO, "0pt");
        }
    }
    private static void writeBlock(XmlWriter writer, Block block, Map<OdtTextStyleKey, String> textStyles, OdtParagraphStyles paragraphStyles,
            Map<ImageBlock, OdtImageResource> images, double availableWidth, InvalidXmlCharacterBehavior xmlBehavior, OdtBlockState state,
            NumberingLookup numbering, FieldContext fields) {
        if (block instanceof Paragraph paragraph) {
            OdtParagraphStyles.Resolved resolved = OdtParagraphStyles.resolve(paragraph, paragraphStyles.styles, paragraphStyles.sourceStyles);
            writeParagraph(writer, resolved.style(), paragraph.inlines(), textStyles, paragraphStyles, xmlBehavior,
                    paragraphStyles.spacing.isCompact(paragraph), paragraphStyles.breaks.breakBefore(paragraph), fields,
                    resolved.referenceOnly(), resolved.forceStyle());
        } else if (block instanceof Heading heading) {
            writeHeading(writer, heading, heading.style(), textStyles, paragraphStyles, xmlBehavior, fields);
        } else if (block instanceof ListBlock list && OdtListTables.hasTable(list)) {
            for (Block part : OdtListTables.split(list)) {
                writeBlock(writer, part, textStyles, paragraphStyles, images, availableWidth, xmlBehavior, state, numbering, fields);
            }
        } else if (block instanceof ListBlock list) {
            writeListBlock(writer, list, textStyles, paragraphStyles, images, availableWidth, xmlBehavior, state, numbering, fields);
        } else if (block instanceof TableBlock table) {
            writeTableBlock(writer, table, textStyles, paragraphStyles, images, availableWidth, xmlBehavior, state, numbering, fields);
        } else if (block instanceof TableOfContents toc) {
            writeTableOfContents(writer, toc, paragraphStyles, xmlBehavior,
                    entry -> writeBlock(writer, entry, textStyles, paragraphStyles, images, availableWidth, xmlBehavior, state, numbering, fields));
        } else if (block instanceof TableOfFigures figures) {
            writeTableOfFigures(writer, figures, paragraphStyles, xmlBehavior);
        } else if (block instanceof AlphabeticalIndex index) {
            writeAlphabeticalIndex(writer, index, paragraphStyles, xmlBehavior);
        } else if (block instanceof ImageBlock image) {
            writeImageBlock(writer, image, images, paragraphStyles, xmlBehavior);
        } else if (block instanceof DrawingShape shape) {
            writeDrawingShape(writer, shape, textStyles, paragraphStyles, images, xmlBehavior, state, numbering, fields);
        } else if (block instanceof ShapeGroup diagram) {
            writeDiagram(writer, diagram, textStyles, paragraphStyles, images, xmlBehavior, state, numbering, fields);
        } else if (block instanceof FormField field) {
            String controlId = state.forms.get(field);
            if (controlId != null) {
                OdtForms.writePlacement(writer, field, controlId, null);
            }
        } else if (block instanceof Equation equation) {
            String equationName = state.equations.get(equation);
            if (equationName != null) {
                OdtMath.writePlacement(writer, equation, equationName);
            }
        } else if (block instanceof Chart chart) {
            String objectName = state.charts.get(chart);
            if (objectName != null) {
                OdtCharts.writePlacement(writer, chart, objectName, xmlBehavior);
            }
        } else if (block instanceof EmbeddedObject embedded) {
            String embeddedName = state.objects.get(embedded);
            if (embeddedName != null) {
                OdtEmbeddedObjects.writePlacement(writer, embedded, embeddedName);
            }
        } else if (block instanceof ColumnBreak) {
            if (!paragraphStyles.suppressPageBreaks) {
                writeColumnBreak(writer);
            }
        } else if (block instanceof PageBreak pageBreak) {
            // An absorbed break is carried by the following block itself.
            if (!paragraphStyles.suppressPageBreaks && !paragraphStyles.breaks.isAbsorbed(pageBreak)) {
                writePageBreak(writer);
            }
        }
    }

    private static void writePageBreak(XmlWriter writer) {
        writer.writeStartElement("text", "p", OdtNamespaces.TEXT);
        writer.writeAttributeString("text", "style-name", OdtNamespaces.TEXT, "PageBreak");
        writer.writeEndElement();
    }

    private static void writeColumnBreak(XmlWriter writer) {
        writer.writeStartElement("text", "p", OdtNamespaces.TEXT);
        writer.writeAttributeString("text", "style-name", OdtNamespaces.TEXT, "ColumnBreak");
        writer.writeEndElement();
    }

    private static void writeSectionBreakStyles(XmlWriter writer, PortableDocument document) {
        for (int index = 2; index <= document.sections().size(); index++) {
            writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
            writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, OdtSectionNames.breakStyle(index));
            writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "paragraph");
            writer.writeAttributeString("style", "master-page-name", OdtNamespaces.STYLE, OdtSectionNames.masterPage(index));
            writer.writeStartElement("style", "paragraph-properties", OdtNamespaces.STYLE);
            writer.writeAttributeString("fo", "break-before", OdtNamespaces.FO, "page");
            Integer pageNumberStart = document.sections().get(index - 1).pageNumberStart();
            if (pageNumberStart != null) {
                writer.writeAttributeString("style", "page-number", OdtNamespaces.STYLE, Integer.toString(pageNumberStart));
            }
            writer.writeEndElement();
            writer.writeEndElement();
        }
    }

    /** Table styles for tables that carry a page or section break. */
    private static void writeTableBreakStyles(XmlWriter writer, PortableDocument document, OdtBreakPlan breaks) {
        for (Section section : document.sections()) {
            double available = contentWidth(section);
            for (TableBlock table : enumerateTables(section.blocks())) {
                String name = breaks.tableStyleName(table);
                OdtBreak tableBreak = breaks.breakBefore(table);
                if (name == null || tableBreak == null) {
                    continue;
                }

                int columns = TableLayout.logicalColumns(table);
                double width = 0;
                for (double column : TableLayout.resolveColumnWidthsWithPercent(table, columns, available)) {
                    width += column;
                }

                writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
                writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, name);
                writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "table");
                if (tableBreak.masterPage() != null) {
                    writer.writeAttributeString("style", "master-page-name", OdtNamespaces.STYLE, tableBreak.masterPage());
                }

                // width and alignment as for a table without a style (sum of columns, left).
                writer.writeStartElement("style", "table-properties", OdtNamespaces.STYLE);
                writer.writeAttributeString("style", "width", OdtNamespaces.STYLE, centimetersText(width));
                writer.writeAttributeString("table", "align", OdtNamespaces.TABLE, "left");
                if (!tableBreak.pageNumberOnly()) {
                    writer.writeAttributeString("fo", "break-before", OdtNamespaces.FO, "page");
                }
                if (tableBreak.pageNumberStart() != null) {
                    writer.writeAttributeString("style", "page-number", OdtNamespaces.STYLE, Integer.toString(tableBreak.pageNumberStart()));
                }
                writer.writeEndElement();
                writer.writeEndElement();
            }
        }
    }

    private static void writePageBreakStyleIfNeeded(XmlWriter writer, PortableDocument document) {
        if (document.sections().stream().anyMatch(section -> containsPageBreak(section.blocks()))) {
            writeBreakStyle(writer, "PageBreak", "page");
        }
        if (document.sections().stream().anyMatch(section -> containsBreak(ColumnBreak.class, section.blocks()))) {
            writeBreakStyle(writer, "ColumnBreak", "column");
        }
    }

    private static void writeBreakStyle(XmlWriter writer, String name, String value) {
        writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
        writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, name);
        writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "paragraph");
        writer.writeStartElement("style", "paragraph-properties", OdtNamespaces.STYLE);
        writer.writeAttributeString("fo", "break-before", OdtNamespaces.FO, value);
        writer.writeEndElement();
        writer.writeEndElement();
    }

    static boolean containsPageBreak(List<Block> blocks) {
        return containsBreak(PageBreak.class, blocks);
    }

    private static boolean containsBreak(Class<? extends Block> type, List<Block> blocks) {
        for (Block block : blocks) {
            if (type.isInstance(block)) {
                return true;
            }
            if (block instanceof ListBlock list && list.items().stream().anyMatch(item -> containsBreak(type, item.blocks()))) {
                return true;
            }
            if (block instanceof TableBlock table
                    && table.rows().stream().anyMatch(row -> row.cells().stream().anyMatch(cell -> containsBreak(type, cell.blocks())))) {
                return true;
            }
        }
        return false;
    }

    private static void writeImageBlock(XmlWriter writer, ImageBlock image, Map<ImageBlock, OdtImageResource> images,
            OdtParagraphStyles paragraphStyles, InvalidXmlCharacterBehavior xmlBehavior) {
        OdtImageResource resource = images.get(image);
        if (resource == null) {
            // All images are registered in advance; if one is missing, that is an error in the writer and must not
            // lead to silent data loss (as in the DOCX writer).
            throw new IllegalStateException("ODT: image without a registered resource.");
        }

        writer.writeStartElement("text", "p", OdtNamespaces.TEXT);
        OdtBreak imageBreak = paragraphStyles.breaks.breakBefore(image);
        String breakStyle = imageBreak != null ? paragraphStyles.name(ParagraphStyle.DEFAULT, false, imageBreak) : null;
        if (breakStyle != null) {
            writer.writeAttributeString("text", "style-name", OdtNamespaces.TEXT, breakStyle);
        }

        writeImageFrame(writer, image, resource, xmlBehavior, false);
        writer.writeEndElement();
    }

    /** The {@code draw:frame} of an image; an inline image (or one without wrap) is anchored as a character. */
    private static void writeImageFrame(XmlWriter writer, ImageBlock image, OdtImageResource resource, InvalidXmlCharacterBehavior xmlBehavior,
            boolean inLine) {
        ImageLayout.Size size = ImageLayout.resolve(image);
        boolean floating = !inLine && image.wrap() != ImageWrap.NONE;
        writer.writeStartElement("draw", "frame", OdtNamespaces.DRAW);
        writer.writeAttributeString("draw", "name", OdtNamespaces.DRAW, "Image " + resource.partName());
        if (needsImageStyle(image)) {
            writer.writeAttributeString("draw", "style-name", OdtNamespaces.DRAW, resource.styleName);
        }
        writer.writeAttributeString("text", "anchor-type", OdtNamespaces.TEXT, floating ? "paragraph" : "as-char");
        writer.writeAttributeString("svg", "width", OdtNamespaces.SVG, centimetersText(size.width()));
        writer.writeAttributeString("svg", "height", OdtNamespaces.SVG, centimetersText(size.height()));

        if (floating) {
            if (image.offsetX() != null) {
                writer.writeAttributeString("svg", "x", OdtNamespaces.SVG, centimetersText(image.offsetX()));
            }
            if (image.offsetY() != null) {
                writer.writeAttributeString("svg", "y", OdtNamespaces.SVG, centimetersText(image.offsetY()));
            }
        }

        writer.writeStartElement("draw", "image", OdtNamespaces.DRAW);
        writer.writeAttributeString("xlink", "href", OdtNamespaces.XLINK, resource.partName());
        writer.writeAttributeString("xlink", "type", OdtNamespaces.XLINK, "simple");
        writer.writeAttributeString("xlink", "show", OdtNamespaces.XLINK, "embed");
        writer.writeAttributeString("xlink", "actuate", OdtNamespaces.XLINK, "onLoad");
        writer.writeEndElement();

        // Alternative text for accessibility; svg:title supplies the accessible name, svg:desc the description (order
        // per ODF schema after draw:image).
        writeAltText(writer, image.altText(), xmlBehavior);
        writer.writeEndElement();
    }

    private static void writeAltText(XmlWriter writer, String text, InvalidXmlCharacterBehavior xmlBehavior) {
        if (text != null && !text.isEmpty()) {
            String altText = XmlText.clean(text, xmlBehavior);
            writer.writeElementString("svg", "title", OdtNamespaces.SVG, altText);
            writer.writeElementString("svg", "desc", OdtNamespaces.SVG, altText);
        }
    }

    /**
     * A shape or text box (ADR-0022) in a paragraph of its own: the basic draw elements for lines, rectangles, ellipses
     * and freeforms, a frame with a text box for text.
     */
    private static void writeDrawingShape(XmlWriter writer, DrawingShape shape, Map<OdtTextStyleKey, String> textStyles,
            OdtParagraphStyles paragraphStyles, Map<ImageBlock, OdtImageResource> images, InvalidXmlCharacterBehavior xmlBehavior,
            OdtBlockState state, NumberingLookup numbering, FieldContext fields) {
        writer.writeStartElement("text", "p", OdtNamespaces.TEXT);
        OdtBreak shapeBreak = paragraphStyles.breaks.breakBefore(shape);
        String breakStyle = shapeBreak != null ? paragraphStyles.name(ParagraphStyle.DEFAULT, false, shapeBreak) : null;
        if (breakStyle != null) {
            writer.writeAttributeString("text", "style-name", OdtNamespaces.TEXT, breakStyle);
        }
        writeShapeElement(writer, shape, textStyles, paragraphStyles, images, xmlBehavior, state, numbering, fields, null, false);
        writer.writeEndElement();
    }

    /** A diagram (ADR-0030) or a positioned area (ADR-0048): a group, anchored as a character, of its shapes. */
    private static void writeDiagram(XmlWriter writer, ShapeGroup diagram, Map<OdtTextStyleKey, String> textStyles, OdtParagraphStyles paragraphStyles,
            Map<ImageBlock, OdtImageResource> images, InvalidXmlCharacterBehavior xmlBehavior, OdtBlockState state, NumberingLookup numbering,
            FieldContext fields) {
        writer.writeStartElement("text", "p", OdtNamespaces.TEXT);
        writer.writeStartElement("draw", "g", OdtNamespaces.DRAW);
        boolean floating = diagram.wrap() != ImageWrap.NONE;
        if (floating) {
            writer.writeAttributeString("draw", "style-name", OdtNamespaces.DRAW, OdtShapes.groupStyleName(diagram));
        }
        writer.writeAttributeString("text", "anchor-type", OdtNamespaces.TEXT, floating ? "paragraph" : "as-char");
        writeAltText(writer, diagram.altText(), xmlBehavior);
        // A draw:g has no position of its own: its members carry the offset of a floating group.
        double offsetX = floating && diagram.placement().offsetX() != null ? diagram.placement().offsetX().points() : 0;
        double offsetY = floating && diagram.placement().offsetY() != null ? diagram.placement().offsetY().points() : 0;
        for (PlacedShape member : OdtDiagrams.shapes(diagram)) {
            PlacedShape placed = floating ? new PlacedShape(member.shape(), Length.fromPoints(member.x().points() + offsetX),
                    Length.fromPoints(member.y().points() + offsetY)) : member;
            // A box that holds only a field is the control itself (ADR-0051): LibreOffice drops a control inside a text
            // box of a group, but takes a draw:control as a member of the group.
            DrawingShape shape = placed.shape();
            if (shape.kind() == ShapeKind.TEXT_BOX && shape.content().size() == 1 && shape.content().get(0) instanceof FormField field
                    && state.forms.get(field) instanceof String controlId) {
                OdtForms.writeGroupMember(writer, controlId, placed.x().points(), placed.y().points(), shape.width().points(), shape.height().points());
                continue;
            }

            writeShapeElement(writer, placed.shape(), textStyles, paragraphStyles, images, xmlBehavior, state, numbering, fields, placed, diagram.isFigure());
        }
        writer.writeEndElement();
        writer.writeEndElement();
    }

    @SuppressWarnings("try") // the scope only restores the spacing rule on close
    private static void writeShapeElement(XmlWriter writer, DrawingShape shape, Map<OdtTextStyleKey, String> textStyles,
            OdtParagraphStyles paragraphStyles, Map<ImageBlock, OdtImageResource> images, InvalidXmlCharacterBehavior xmlBehavior,
            OdtBlockState state, NumberingLookup numbering, FieldContext fields, PlacedShape placed, boolean figure) {
        String element = switch (shape.kind()) {
            case LINE -> "line";
            case ELLIPSE -> "ellipse";
            case FREEFORM -> "path";
            case TEXT_BOX -> "frame";
            default -> "rect";
        };
        writer.writeStartElement("draw", element, OdtNamespaces.DRAW);
        writer.writeAttributeString("draw", "style-name", OdtNamespaces.DRAW, OdtShapes.styleName(shape, figure && shape.kind() == ShapeKind.TEXT_BOX));
        if (placed == null) {
            writer.writeAttributeString("text", "anchor-type", OdtNamespaces.TEXT, shape.wrap() == ImageWrap.NONE ? "as-char" : "paragraph");
        }

        OdtShapes.writePlacement(writer, shape, placed != null ? placed.x() : null, placed != null ? placed.y() : null);
        if (shape.kind() == ShapeKind.ROUND_RECTANGLE) {
            writer.writeAttributeString("draw", "corner-radius", OdtNamespaces.DRAW,
                    centimetersText(Math.min(shape.width().points(), shape.height().points()) / 6));
        }

        if (shape.kind() == ShapeKind.FREEFORM) {
            String[] path = OdtShapes.path(shape);
            writer.writeAttributeString("svg", "viewBox", OdtNamespaces.SVG, path[0]);
            writer.writeAttributeString("svg", "d", OdtNamespaces.SVG, path[1]);
        }

        Runnable writeContent = () -> {
            int listDepth = state.listDepth;
            state.listDepth = 0; // the lists of a box are its own
            try (ParagraphSpacing.Scope scope = paragraphStyles.spacing.enterCompact()) {
                for (Block block : shape.content()) {
                    writeBlock(writer, block, textStyles, paragraphStyles, images, shape.width().points(), xmlBehavior, state, numbering, fields);
                }
            }
            state.listDepth = listDepth;
        };
        if (shape.kind() == ShapeKind.TEXT_BOX) {
            writer.writeStartElement("draw", "text-box", OdtNamespaces.DRAW);
            if (shape.growsWithText()) {
                writer.writeAttributeString("fo", "min-height", OdtNamespaces.FO, centimetersText(shape.height().points()));
            }
            writeContent.run();
            writer.writeEndElement();
        }

        writeAltText(writer, shape.altText(), xmlBehavior);
        // The label of a line or path is its own text, after the title (ODF 10.3.1).
        if (shape.kind() != ShapeKind.TEXT_BOX && shape.content() != null) {
            writeContent.run();
        }
        writer.writeEndElement();
    }

    /** The position attributes of an anchored frame's graphic style (ODF 20.290, 20.291, 20.387, 20.388). */
    static void writeFramePosition(XmlWriter writer, FloatPlacement placement) {
        writer.writeAttributeString("style", "horizontal-pos", OdtNamespaces.STYLE, placement.horizontalAlignment() == null ? "from-left"
                : switch (placement.horizontalAlignment()) {
                    case LEFT -> "left";
                    case CENTER -> "center";
                    case RIGHT -> "right";
                });
        writer.writeAttributeString("style", "horizontal-rel", OdtNamespaces.STYLE, placement.horizontalRelativeTo() == null ? "paragraph-content"
                : switch (placement.horizontalRelativeTo()) {
                    case PAGE -> "page";
                    case MARGIN -> "page-content";
                    case CHARACTER -> "char";
                    default -> "paragraph-content";
                });
        writer.writeAttributeString("style", "vertical-pos", OdtNamespaces.STYLE, placement.verticalAlignment() == null ? "from-top"
                : switch (placement.verticalAlignment()) {
                    case TOP -> "top";
                    case CENTER -> "middle";
                    case BOTTOM -> "bottom";
                });
        writer.writeAttributeString("style", "vertical-rel", OdtNamespaces.STYLE, placement.verticalRelativeTo() == null ? "paragraph"
                : switch (placement.verticalRelativeTo()) {
                    case PAGE -> "page";
                    case MARGIN -> "page-content";
                    case LINE -> "line";
                    default -> "paragraph";
                });
    }

    private static boolean needsImageStyle(ImageBlock image) {
        return image.wrap() != ImageWrap.NONE || (image.crop() != null && !image.crop().isEmpty());
    }

    static void writeImageStyles(XmlWriter writer, Map<ImageBlock, OdtImageResource> images) {
        images.forEach((image, resource) -> {
            if (!needsImageStyle(image)) {
                return;
            }
            writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
            writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, resource.styleName);
            writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "graphic");
            writer.writeStartElement("style", "graphic-properties", OdtNamespaces.STYLE);
            if (image.wrap() != ImageWrap.NONE) {
                // OF-B06: ODF has no top-and-bottom wrap, so an anchored image without wrap does that; behind and in
                // front use run-through with a layer.
                writer.writeAttributeString("style", "wrap", OdtNamespaces.STYLE, OdtShapes.wrapValue(image.wrap()));
                if (OdtShapes.runsThrough(image.wrap())) {
                    writer.writeAttributeString("style", "run-through", OdtNamespaces.STYLE, image.wrap() == ImageWrap.IN_FRONT ? "foreground" : "background");
                }
                writeFramePosition(writer, FloatPlacement.of(image));
            }
            if (image.crop() != null && !image.crop().isEmpty()) {
                ImageLayout.Size size = ImageLayout.resolve(image);
                double width = size.width().points();
                double height = size.height().points();
                writer.writeAttributeString("fo", "clip", OdtNamespaces.FO,
                        "rect(" + pointsText(Length.fromPoints(image.crop().top() * height)) + ", "
                                + pointsText(Length.fromPoints(image.crop().right() * width)) + ", "
                                + pointsText(Length.fromPoints(image.crop().bottom() * height)) + ", "
                                + pointsText(Length.fromPoints(image.crop().left() * width)) + ")");
            }
            writer.writeEndElement();
            writer.writeEndElement();
        });
    }

    /**
     * Writes one {@code text:list-style} per numbering definition a list uses (OF-B01); the level styles carry kind,
     * number format, start value, color and weight, so every level of the definition is in the file.
     */
    private static void writeListStyles(XmlWriter writer, List<ListBlock> lists, NumberingLookup numbering) {
        Set<String> written = new HashSet<>();
        for (ListBlock list : lists) {
            NumberingDefinition definition = numbering.definition(list);
            if (written.add(definition.name())) {
                writeListStyle(writer, definition);
            }
        }
    }

    private static void writeListStyle(XmlWriter writer, NumberingDefinition definition) {
        writer.writeStartElement("text", "list-style", OdtNamespaces.TEXT);
        writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, OdtListStyles.styleName(definition));

        for (int level = 1; level <= NumberingDefinition.MAX_LEVELS; level++) {
            NumberingLevel properties = definition.levels().get(level - 1);
            if (properties.kind() == ListKind.BULLET) {
                writer.writeStartElement("text", "list-level-style-bullet", OdtNamespaces.TEXT);
                writer.writeAttributeString("text", "level", OdtNamespaces.TEXT, OdtListStyles.number(level));
                writer.writeAttributeString("text", "bullet-char", OdtNamespaces.TEXT, properties.label() != null && !properties.label().isEmpty()
                        ? properties.label().substring(0, Character.charCount(properties.label().codePointAt(0))) : OdtListStyles.bulletChar(level));
            } else {
                writer.writeStartElement("text", "list-level-style-number", OdtNamespaces.TEXT);
                writer.writeAttributeString("text", "level", OdtNamespaces.TEXT, OdtListStyles.number(level));
                // ODF has no free label pattern: the text before the first number, the text after the last, and how many
                // levels' numbers are shown (joined by dots) keep most of one ("Section %1.%2", "(%3)", "%1.%2.%3"); the rest
                // ("%1/%2", "%1)" on level 2) goes into LibreOffice's num-list-format.
                String pattern = properties.label() != null ? properties.label() : ListNumbers.defaultPattern(level - 1);
                OdtListStyles.Label label = OdtListStyles.label(pattern);
                writer.writeAttributeString("style", "num-format", OdtNamespaces.STYLE, label.levels() == 0 ? "" : OdtListStyles.numberedFormat(properties.format()));
                if (!label.prefix().isEmpty()) {
                    writer.writeAttributeString("style", "num-prefix", OdtNamespaces.STYLE, label.prefix());
                }
                if (!label.suffix().isEmpty()) {
                    writer.writeAttributeString("style", "num-suffix", OdtNamespaces.STYLE, label.suffix());
                }
                if (label.levels() > 1) {
                    writer.writeAttributeString("text", "display-levels", OdtNamespaces.TEXT, OdtListStyles.number(label.levels()));
                }
                String listFormat = OdtListStyles.listFormat(pattern, level);
                if (listFormat != null) {
                    writer.writeAttributeString("loext", "num-list-format", OdtComments.LIBRE_OFFICE_EXTENSION, listFormat);
                }
                if (properties.legalNumbering()) {
                    writer.writeAttributeString("loext", "is-legal", OdtComments.LIBRE_OFFICE_EXTENSION, "true");
                }
                if (properties.start() != 1) {
                    writer.writeAttributeString("text", "start-value", OdtNamespaces.TEXT, OdtListStyles.number(properties.start()));
                }
            }

            // Same geometry as DOCX and PDF (ListIndents): by default the text is indented 36 pt per level, the label hangs
            // 18 pt before it and a tab leads to the text. label-alignment is the mode LibreOffice writes itself; it also
            // mirrors right to left.
            String textIndent = pointsText(Length.fromPoints(ListIndents.left(properties, level - 1)));
            writer.writeStartElement("style", "list-level-properties", OdtNamespaces.STYLE);
            writer.writeAttributeString("text", "list-level-position-and-space-mode", OdtNamespaces.TEXT, "label-alignment");
            writer.writeStartElement("style", "list-level-label-alignment", OdtNamespaces.STYLE);
            writer.writeAttributeString("text", "label-followed-by", OdtNamespaces.TEXT, switch (properties.suffix()) {
                case SPACE -> "space";
                case NOTHING -> "nothing";
                default -> "listtab";
            });
            writer.writeAttributeString("text", "list-tab-stop-position", OdtNamespaces.TEXT, textIndent);
            writer.writeAttributeString("fo", "text-indent", OdtNamespaces.FO, pointsText(Length.fromPoints(ListIndents.firstLine(properties))));
            writer.writeAttributeString("fo", "margin-left", OdtNamespaces.FO, textIndent);
            writer.writeEndElement();
            writer.writeEndElement();

            // AJ04: the color and the weight of the number (schema order: list-level-properties before
            // text-properties).
            if (properties.numberColor() != null || properties.numberBold()) {
                writer.writeStartElement("style", "text-properties", OdtNamespaces.STYLE);
                if (properties.numberColor() != null) {
                    writer.writeAttributeString("fo", "color", OdtNamespaces.FO, properties.numberColor().toString());
                }
                if (properties.numberBold()) {
                    writer.writeAttributeString("fo", "font-weight", OdtNamespaces.FO, "bold");
                }
                writer.writeEndElement();
            }

            writer.writeEndElement();
        }

        writer.writeEndElement();
    }

    @SuppressWarnings("try") // the scope only restores the spacing rule on close
    private static void writeListBlock(XmlWriter writer, ListBlock list, Map<OdtTextStyleKey, String> textStyles, OdtParagraphStyles paragraphStyles,
            Map<ImageBlock, OdtImageResource> images, double availableWidth, InvalidXmlCharacterBehavior xmlBehavior, OdtBlockState state,
            NumberingLookup numbering, FieldContext fields) {
        try (ParagraphSpacing.Scope scope = paragraphStyles.spacing.enterList(list)) {
            // The level follows the actual nesting; NestingLevel can increase it, as in the other writers. ODF only knows
            // nesting, so a list that starts deeper stands in lists with one item each, as LibreOffice writes it.
            int depth = state.listDepth;
            int target = Math.clamp(Math.max(list.nestingLevel(), depth + 1), 1, Math.max(ListBlock.MAX_NESTING_LEVEL, depth + 1));
            NumberingLevel level = numbering.level(list, target);
            String definitionName = numbering.definition(list).name();
            String listId = state.nextListId();
            String previousId = depth == 0 ? state.lastListId(definitionName) : null;
            writer.writeStartElement("text", "list", OdtNamespaces.TEXT);
            writer.writeAttributeString("text", "style-name", OdtNamespaces.TEXT, OdtListStyles.styleName(numbering.definition(list)));
            writer.writeAttributeString("xml", "id", "http://www.w3.org/XML/1998/namespace", listId);
            if (depth == 0) {
                state.setLastListId(definitionName, listId);
            }

            // OF-B02: lists that share a definition continue each other. ODF starts a list at the start value of its
            // style unless text:continue-list names the list that is continued. The attribute is meant for top-level
            // lists, so a nested list never continues a sibling.
            boolean continues = previousId != null;
            if (continues) {
                writer.writeAttributeString("text", "continue-list", OdtNamespaces.TEXT, previousId);
            }

            for (int outer = depth + 1; outer < target; outer++) {
                writer.writeStartElement("text", "list-item", OdtNamespaces.TEXT);
                writer.writeStartElement("text", "list", OdtNamespaces.TEXT);
            }

            state.listDepth = target;
            boolean firstItem = true;
            for (ListItem item : list.items()) {
                writer.writeStartElement("text", "list-item", OdtNamespaces.TEXT);
                if (firstItem && !continues && level.kind() == ListKind.NUMBER && level.start() != 1) {
                    writer.writeAttributeString("text", "start-value", OdtNamespaces.TEXT, Integer.toString(level.start()));
                }
                firstItem = false;
                for (Block block : item.blocks()) {
                    writeBlock(writer, block, textStyles, paragraphStyles, images, availableWidth, xmlBehavior, state, numbering, fields);
                }
                writer.writeEndElement();
            }

            state.listDepth = depth;
            for (int outer = depth + 1; outer < target; outer++) {
                writer.writeEndElement();
                writer.writeEndElement();
            }

            writer.writeEndElement();
        }
    }

    private static void writeTableOfContents(XmlWriter writer, TableOfContents toc, OdtParagraphStyles paragraphStyles, InvalidXmlCharacterBehavior xmlBehavior,
            java.util.function.Consumer<Block> writeEntry) {
        writer.writeStartElement("text", "table-of-content", OdtNamespaces.TEXT);
        writer.writeAttributeString("text", "name", OdtNamespaces.TEXT, "TOC");
        writer.writeStartElement("text", "table-of-content-source", OdtNamespaces.TEXT);
        writer.writeAttributeString("text", "outline-level", OdtNamespaces.TEXT, Integer.toString(toc.maxLevel()));
        writer.writeEndElement();
        writer.writeStartElement("text", "index-body", OdtNamespaces.TEXT);
        if (toc.title() != null && !toc.title().isEmpty()) {
            writeTocParagraph(writer, "TOCHeading", toc.title(), xmlBehavior);
        }
        if (toc.entries() != null && !toc.entries().isEmpty()) {
            // The entries the source showed, with their numbers, page numbers and links, as DOCX and RTF write them.
            for (Paragraph entry : toc.entries()) {
                writeEntry.accept(entry);
            }
        } else {
            for (HeadingScan.Entry heading : paragraphStyles.headings) {
                if (heading.level() > toc.maxLevel()) {
                    continue;
                }
                writeTocParagraph(writer, "TOC" + Math.min(heading.level(), 6), heading.text(), xmlBehavior);
            }
        }
        writer.writeEndElement();
        writer.writeEndElement();
    }

    /**
     * A table of figures: an illustration index (a table index for the label "Table") over the captions of the label;
     * the cached entries are the caption texts and the application fills in the page numbers when it updates the index.
     */
    private static void writeTableOfFigures(XmlWriter writer, TableOfFigures figures, OdtParagraphStyles paragraphStyles, InvalidXmlCharacterBehavior xmlBehavior) {
        boolean isTable = figures.label().equalsIgnoreCase("Table");
        String kind = isTable ? "table-index" : "illustration-index";
        writer.writeStartElement("text", kind, OdtNamespaces.TEXT);
        writer.writeAttributeString("text", "name", OdtNamespaces.TEXT, isTable ? "TableIndex" : "IllustrationIndex");
        writer.writeStartElement("text", kind + "-source", OdtNamespaces.TEXT);
        writer.writeAttributeString("text", "use-caption", OdtNamespaces.TEXT, "true");
        writer.writeAttributeString("text", "caption-sequence-name", OdtNamespaces.TEXT, XmlText.clean(figures.label(), xmlBehavior));
        writer.writeAttributeString("text", "caption-sequence-format", OdtNamespaces.TEXT, "text");
        writer.writeEndElement();
        writer.writeStartElement("text", "index-body", OdtNamespaces.TEXT);
        if (figures.title() != null && !figures.title().isEmpty()) {
            writeTocParagraph(writer, "TOCHeading", figures.title(), xmlBehavior);
        }
        for (FigureIndexScan.Caption caption : FigureIndexScan.captions(paragraphStyles.groups, figures.label())) {
            writeTocParagraph(writer, "TOC1", caption.text(), xmlBehavior);
        }
        writer.writeEndElement();
        writer.writeEndElement();
    }

    /**
     * An alphabetical index over the index marks; the cached entries are the sorted entries (a main entry once, its sub
     * entries below it) and the application fills in the page numbers.
     */
    private static void writeAlphabeticalIndex(XmlWriter writer, AlphabeticalIndex index, OdtParagraphStyles paragraphStyles, InvalidXmlCharacterBehavior xmlBehavior) {
        writer.writeStartElement("text", "alphabetical-index", OdtNamespaces.TEXT);
        writer.writeAttributeString("text", "name", OdtNamespaces.TEXT, "AlphabeticalIndex");
        writer.writeStartElement("text", "alphabetical-index-source", OdtNamespaces.TEXT);
        writer.writeAttributeString("text", "index-scope", OdtNamespaces.TEXT, "document");
        writer.writeAttributeString("text", "alphabetical-separators", OdtNamespaces.TEXT, "true");
        writer.writeEndElement();
        writer.writeStartElement("text", "index-body", OdtNamespaces.TEXT);
        if (index.title() != null && !index.title().isEmpty()) {
            writeTocParagraph(writer, "TOCHeading", index.title(), xmlBehavior);
        }
        String previous = null;
        for (FigureIndexScan.Entry entry : FigureIndexScan.entries(paragraphStyles.groups)) {
            if (!entry.text().equals(previous)) {
                writeTocParagraph(writer, "TOC1", entry.text(), xmlBehavior);
                previous = entry.text();
            }
            if (entry.subText() != null) {
                writeTocParagraph(writer, "TOC2", entry.subText(), xmlBehavior);
            }
        }
        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static void writeTocParagraph(XmlWriter writer, String styleName, String text, InvalidXmlCharacterBehavior xmlBehavior) {
        writer.writeStartElement("text", "p", OdtNamespaces.TEXT);
        writer.writeAttributeString("text", "style-name", OdtNamespaces.TEXT, styleName);
        writer.writeString(XmlText.clean(text, xmlBehavior));
        writer.writeEndElement();
    }

    private static void writeTocStyles(XmlWriter writer) {
        writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
        writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, "TOCHeading");
        writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "paragraph");
        writer.writeStartElement("style", "paragraph-properties", OdtNamespaces.STYLE);
        writer.writeAttributeString("fo", "margin-bottom", OdtNamespaces.FO, pointsText(Typography.PARAGRAPH_SPACE_AFTER));
        writer.writeEndElement();
        writer.writeEndElement();

        for (int level = 1; level <= 6; level++) {
            writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
            writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, "TOC" + level);
            writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "paragraph");
            writer.writeStartElement("style", "paragraph-properties", OdtNamespaces.STYLE);
            writer.writeAttributeString("fo", "margin-left", OdtNamespaces.FO, pointsText(Length.fromPoints((level - 1) * 18)));
            writer.writeEndElement();
            writer.writeEndElement();
        }
    }
    private static void writeTableBlock(XmlWriter writer, TableBlock table, Map<OdtTextStyleKey, String> textStyles, OdtParagraphStyles paragraphStyles,
            Map<ImageBlock, OdtImageResource> images, double availableWidth, InvalidXmlCharacterBehavior xmlBehavior, OdtBlockState state,
            NumberingLookup numbering, FieldContext fields) {
        int columns = TableLayout.logicalColumns(table);
        if (columns == 0) {
            return;
        }

        double[] widths = TableLayout.resolveColumnWidthsWithPercent(table, columns, availableWidth);
        double tableWidth = 0;
        for (double width : widths) {
            tableWidth += width;
        }
        int[] remaining = new int[columns];

        writer.writeStartElement("table", "table", OdtNamespaces.TABLE);
        writer.writeAttributeString("table", "name", OdtNamespaces.TABLE, "Table" + state.nextTableIndex());
        String breakStyle = paragraphStyles.breaks.tableStyleName(table);
        String tableStyle = paragraphStyles.cellStyles.tableStyleName(table, breakStyle);
        if (tableStyle == null) {
            tableStyle = breakStyle;
        }
        if (tableStyle != null) {
            writer.writeAttributeString("table", "style-name", OdtNamespaces.TABLE, tableStyle);
        }

        for (int column = 0; column < columns; column++) {
            writer.writeStartElement("table", "table-column", OdtNamespaces.TABLE);
            writer.writeAttributeString("table", "style-name", OdtNamespaces.TABLE, columnStyleName(widths[column]));
            writer.writeEndElement();
        }

        TableStyle style = table.style();
        int index = 0;
        List<TableRow> rows = table.rows();
        while (index < rows.size()) {
            if (rows.get(index).isHeader()) {
                writer.writeStartElement("table", "table-header-rows", OdtNamespaces.TABLE);
                while (index < rows.size() && rows.get(index).isHeader()) {
                    writeTableRow(writer, table, index, rows.get(index), index == rows.size() - 1, style != null ? style.headerBackground() : null, style,
                            remaining, columns, textStyles, paragraphStyles, images, tableWidth, xmlBehavior, state, numbering, fields);
                    index++;
                }
                writer.writeEndElement();
            } else {
                Color conditional = TableConditionalStyle.isBanded(table, index) && style != null ? style.bandBackground() : null;
                if (index == rows.size() - 1 && style != null && style.lastRowBackground() != null) {
                    conditional = style.lastRowBackground();
                }
                writeTableRow(writer, table, index, rows.get(index), index == rows.size() - 1, conditional, style, remaining, columns, textStyles,
                        paragraphStyles, images, tableWidth, xmlBehavior, state, numbering, fields);
                index++;
            }
        }

        writer.writeEndElement();
    }

    @SuppressWarnings("try") // the scope only restores the spacing rule on close
    private static void writeTableRow(XmlWriter writer, TableBlock table, int rowIndex, TableRow row, boolean lastRow, Color conditionalBackground,
            TableStyle style, int[] remaining, int columns, Map<OdtTextStyleKey, String> textStyles, OdtParagraphStyles paragraphStyles,
            Map<ImageBlock, OdtImageResource> images, double availableWidth, InvalidXmlCharacterBehavior xmlBehavior, OdtBlockState state,
            NumberingLookup numbering, FieldContext fields) {
        writer.writeStartElement("table", "table-row", OdtNamespaces.TABLE);
        String rowStyle = paragraphStyles.cellStyles.rowStyleName(table, row, lastRow);
        if (rowStyle != null) {
            writer.writeAttributeString("table", "style-name", OdtNamespaces.TABLE, rowStyle);
        }

        int cellIndex = 0;
        int column = 0;
        while (column < columns) {
            if (remaining[column] > 0) {
                remaining[column]--;
                writer.writeStartElement("table", "covered-table-cell", OdtNamespaces.TABLE);
                writer.writeEndElement();
                column++;
                continue;
            }

            if (cellIndex >= row.cells().size()) {
                column++;
                continue;
            }

            TableCell cell = row.cells().get(cellIndex++);
            int span = Math.clamp(cell.columnSpan(), 1, Math.max(1, columns - column));
            if (cell.rowSpan() > 1) {
                for (int offset = 0; offset < span && column + offset < columns; offset++) {
                    remaining[column + offset] = cell.rowSpan() - 1;
                }
            }

            Color styleBackground = conditionalBackground;
            if (!row.isHeader() && column == 0 && style != null && style.firstColumnBackground() != null) {
                styleBackground = style.firstColumnBackground();
            } else if (!row.isHeader() && column + span - 1 == columns - 1 && style != null && style.lastColumnBackground() != null) {
                styleBackground = style.lastColumnBackground();
            }

            boolean lastColumn = cellIndex == row.cells().size() || column + span - 1 == columns - 1;
            TableStyleArea area = TableConditionalStyle.areaOf(table, style, row, rowIndex, column, columns);
            writer.writeStartElement("table", "table-cell", OdtNamespaces.TABLE);
            writer.writeAttributeString("table", "style-name", OdtNamespaces.TABLE, paragraphStyles.cellStyles.cellStyleName(
                    table, cell, lastColumn, lastRow, cell.background() != null ? cell.background() : styleBackground, area));
            if (span > 1) {
                writer.writeAttributeString("table", "number-columns-spanned", OdtNamespaces.TABLE, Integer.toString(span));
            }
            if (cell.rowSpan() > 1) {
                writer.writeAttributeString("table", "number-rows-spanned", OdtNamespaces.TABLE, Integer.toString(cell.rowSpan()));
            }

            writer.writeAttributeString("office", "value-type", OdtNamespaces.OFFICE, "string");
            try (ParagraphSpacing.Scope scope = paragraphStyles.spacing.enterCompact()) {
                if (cell.blocks().isEmpty()) {
                    writer.writeStartElement("text", "p", OdtNamespaces.TEXT);
                    writer.writeEndElement();
                } else {
                    for (Block block : cell.blocks()) {
                        if (block instanceof Paragraph paragraph) {
                            OdtParagraphStyles.Resolved resolved = OdtParagraphStyles.resolve(paragraph, paragraphStyles.styles, paragraphStyles.sourceStyles);
                            ParagraphStyle cellStyle = TableLayout.cellParagraphStyle(resolved.style(), cell);
                            boolean same = Objects.equals(cellStyle, resolved.style());
                            writeParagraph(writer, cellStyle, paragraph.inlines(), textStyles, paragraphStyles, xmlBehavior, true,
                                    paragraphStyles.breaks.breakBefore(paragraph), fields, resolved.referenceOnly() && same, resolved.forceStyle() || !same);
                        } else if (block instanceof Heading heading) {
                            writeHeading(writer, heading, TableLayout.cellParagraphStyle(heading.style(), cell), textStyles, paragraphStyles, xmlBehavior, fields);
                        } else {
                            writeBlock(writer, block, textStyles, paragraphStyles, images, availableWidth, xmlBehavior, state, numbering, fields);
                        }
                    }
                }

                writer.writeEndElement();
                for (int extra = 1; extra < span; extra++) {
                    writer.writeStartElement("table", "covered-table-cell", OdtNamespaces.TABLE);
                    writer.writeEndElement();
                }
            }

            column += span;
        }

        writer.writeEndElement();
    }

    /**
     * Cell styles with borders and padding as in DOCX. Each cell draws its border left and top, the last cell of a row
     * additionally right and the last row additionally bottom; this way no double lines arise inside.
     */
    private static void writeTableCellStyles(XmlWriter writer) {
        String border = NetFormat.fixed(Typography.TABLE_BORDER_WIDTH.points(), 2) + "pt solid #000000";
        String horizontal = NetFormat.fixed(Typography.TABLE_CELL_PADDING_HORIZONTAL.points(), 2) + "pt";
        String vertical = NetFormat.fixed(Typography.TABLE_CELL_PADDING_VERTICAL.points(), 2) + "pt";

        for (boolean lastColumn : new boolean[] {false, true}) {
            for (boolean lastRow : new boolean[] {false, true}) {
                writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
                writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, "Cell" + (lastColumn ? "R" : "") + (lastRow ? "U" : ""));
                writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "table-cell");
                writer.writeStartElement("style", "table-cell-properties", OdtNamespaces.STYLE);
                writer.writeAttributeString("fo", "padding-left", OdtNamespaces.FO, horizontal);
                writer.writeAttributeString("fo", "padding-right", OdtNamespaces.FO, horizontal);
                writer.writeAttributeString("fo", "padding-top", OdtNamespaces.FO, vertical);
                writer.writeAttributeString("fo", "padding-bottom", OdtNamespaces.FO, vertical);
                writer.writeAttributeString("fo", "border-left", OdtNamespaces.FO, border);
                writer.writeAttributeString("fo", "border-top", OdtNamespaces.FO, border);
                writer.writeAttributeString("fo", "border-right", OdtNamespaces.FO, lastColumn ? border : "none");
                writer.writeAttributeString("fo", "border-bottom", OdtNamespaces.FO, lastRow ? border : "none");
                writer.writeEndElement();
                writer.writeEndElement();
            }
        }
    }

    private static void writeColumnStyles(XmlWriter writer, List<Double> widths) {
        for (double width : widths) {
            writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
            writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, columnStyleName(width));
            writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "table-column");
            writer.writeStartElement("style", "table-column-properties", OdtNamespaces.STYLE);
            writer.writeAttributeString("style", "column-width", OdtNamespaces.STYLE, centimetersText(width));
            writer.writeEndElement();
            writer.writeEndElement();
        }
    }

    private static List<Double> collectColumnWidths(PortableDocument document) {
        List<Group> groups = new ArrayList<>();
        for (Section section : document.sections()) {
            groups.add(new Group(section.blocks(), contentWidth(section)));
        }
        return collectColumnWidths(groups);
    }

    private static List<Double> collectColumnWidths(List<Group> groups) {
        List<Double> widths = new ArrayList<>();
        Set<String> styleNames = new HashSet<>();
        // The tables of a text box are laid out across the box, as the content writer writes them.
        List<Group> all = new ArrayList<>(groups);
        for (Group group : groups) {
            for (DrawingShape box : textBoxes(group.blocks())) {
                all.add(new Group(box.content(), box.width().points()));
            }
        }
        for (Group group : all) {
            for (TableBlock table : enumerateTables(group.blocks(), false)) {
                int columns = TableLayout.logicalColumns(table);
                for (double width : TableLayout.resolveColumnWidthsWithPercent(table, columns, group.available())) {
                    if (styleNames.add(columnStyleName(width))) {
                        widths.add(width);
                    }
                }
            }
        }
        return widths;
    }

    static double contentWidth(Section section) {
        boolean landscape = section.orientation() == PageOrientation.LANDSCAPE;
        double width = landscape ? section.pageSize().height().points() : section.pageSize().width().points();
        return width - section.margins().left().points() - section.margins().right().points();
    }

    /** The text boxes among the blocks, at any depth, boxes in boxes included. */
    private static List<DrawingShape> textBoxes(List<? extends Block> blocks) {
        List<DrawingShape> result = new ArrayList<>();
        for (Block block : blocks) {
            if (block instanceof DrawingShape box && box.content() != null) {
                result.add(box);
            }
            List<Block> inner = new ArrayList<>();
            switch (block) {
                case DrawingShape shape when shape.content() != null -> inner.addAll(shape.content());
                case PositionedArea area -> inner.addAll(area.items());
                case ShapeGroup group -> group.shapes().forEach(placed -> inner.add(placed.shape()));
                case TableBlock table -> table.rows().forEach(row -> row.cells().forEach(cell -> inner.addAll(cell.blocks())));
                case ListBlock list -> list.items().forEach(item -> inner.addAll(item.blocks()));
                default -> { }
            }
            result.addAll(textBoxes(inner));
        }
        return result;
    }

    static List<TableBlock> enumerateTables(List<Block> blocks) {
        return enumerateTables(blocks, true);
    }

    private static List<TableBlock> enumerateTables(List<Block> blocks, boolean intoShapes) {
        List<TableBlock> result = new ArrayList<>();
        collectTables(blocks, result, intoShapes);
        return result;
    }

    private static void collectTables(List<Block> blocks, List<TableBlock> result, boolean intoShapes) {
        for (Block block : blocks) {
            if (block instanceof TableBlock table) {
                result.add(table);
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        collectTables(cell.blocks(), result, intoShapes);
                    }
                }
            } else if (block instanceof ListBlock list) {
                for (ListItem item : list.items()) {
                    collectTables(item.blocks(), result, intoShapes);
                }
            } else if (!intoShapes) {
                continue;
            } else if (block instanceof DrawingShape shape && shape.content() != null) {
                // A text box holds tables and lists of its own (ADR-0022).
                collectTables(shape.content(), result, true);
            } else if (block instanceof PositionedArea area) {
                for (DrawingShape item : area.items()) {
                    if (item.content() != null) {
                        collectTables(item.content(), result, true);
                    }
                }
            } else if (block instanceof ShapeGroup group) {
                for (PlacedShape placed : group.shapes()) {
                    if (placed.shape().content() != null) {
                        collectTables(placed.shape().content(), result, true);
                    }
                }
            }
        }
    }

    private static String columnStyleName(double points) {
        return "co" + centimetersText(points).replace('.', '_');
    }

    /**
     * Kept source XML in the ODF 1.3 this writer declares: draw:decorative (ODF 1.4, Word writes it) becomes LibreOffice's
     * loext:decorative, so the mark stays and the package stays valid. The source element is not changed.
     */
    private static XElement asOdf13(XElement source) {
        com.maganati.reglet.internal.xml.XName decorative = com.maganati.reglet.internal.xml.XName.of(OdtNamespaces.DRAW, "decorative");
        if (source.descendantsAndSelf().stream().noneMatch(element -> element.attribute(decorative) != null)) {
            return source;
        }
        XElement copy = new XElement(source);
        for (XElement element : copy.descendantsAndSelf()) {
            if (element.attribute(decorative) != null) {
                String value = element.attribute(decorative).value();
                element.setAttributeValue(decorative, null);
                element.setAttributeValue(com.maganati.reglet.internal.xml.XName.of(OdtComments.LIBRE_OFFICE_EXTENSION, "decorative"), value);
            }
        }
        return copy;
    }

    private static String centimetersText(Length length) {
        return centimetersText(length.points());
    }

    private static String centimetersText(double points) {
        return NetFormat.fixed(points / (72.0 / 2.54), 3) + "cm";
    }

    /** Writes the automatic styles for bound template content. */
    static void writeTemplateAutomaticStyles(XmlWriter writer, Map<OdtTextStyleKey, String> textStyles, OdtParagraphStyles paragraphStyles,
            List<Double> columnWidths, boolean needsPageBreakStyle, InvalidXmlCharacterBehavior xmlBehavior, List<NumberingDefinition> numbering,
            Map<ImageBlock, OdtImageResource> images, List<ListBlock> lists) {
        writeTextStyles(writer, textStyles, xmlBehavior);
        writeImageStyles(writer, images);
        writeParagraphStyles(writer, paragraphStyles, paragraphStyles.defaultFontSize);
        writeListStyles(writer, lists != null ? lists : List.of(), new NumberingLookup(numbering));
        writeColumnStyles(writer, columnWidths);
        if (!columnWidths.isEmpty()) {
            writeTableCellStyles(writer);
            paragraphStyles.cellStyles.write(writer);
        }
        if (needsPageBreakStyle) {
            writeBreakStyle(writer, "PageBreak", "page");
            writeBreakStyle(writer, "ColumnBreak", "column");
        }
    }

    /** Writes bound blocks with the pre-collected styles (for templates). */
    static void writeTemplateBlocks(XmlWriter writer, List<Block> blocks, Map<OdtTextStyleKey, String> textStyles, OdtParagraphStyles paragraphStyles,
            Map<ImageBlock, OdtImageResource> images, double availableWidth, InvalidXmlCharacterBehavior xmlBehavior, OdtBlockState state,
            NumberingLookup numbering, FieldContext fields) {
        for (Block block : blocks) {
            writeBlock(writer, block, textStyles, paragraphStyles, images, availableWidth, xmlBehavior, state, numbering, fields);
        }
    }

    /** Collects the column widths of the tables of bound template content. */
    static List<Double> collectTemplateColumnWidths(List<Block> blocks, double availableWidth) {
        return collectColumnWidths(List.of(new Group(blocks, availableWidth)));
    }

    private static void writeParagraph(XmlWriter writer, ParagraphStyle style, List<Inline> inlines, Map<OdtTextStyleKey, String> textStyles,
            OdtParagraphStyles paragraphStyles, InvalidXmlCharacterBehavior xmlBehavior, boolean compact, OdtBreak pageBreak, FieldContext fields,
            boolean referenceOnly, boolean forceStyle) {
        writer.writeStartElement("text", "p", OdtNamespaces.TEXT);
        String name = paragraphStyles.name(style, compact, pageBreak, referenceOnly, forceStyle);
        if (name != null) {
            writer.writeAttributeString("text", "style-name", OdtNamespaces.TEXT, name);
        } else if (style.styleName() != null && !style.styleName().isEmpty()) {
            writer.writeAttributeString("text", "style-name", OdtNamespaces.TEXT, OdtStyleNames.of(style.styleName()));
        }

        // The paragraph style (automatic or named) carries the run formatting; the spans state the deviations only.
        writeInlines(writer, inlines, textStyles, xmlBehavior, paragraphStyles, fields, style,
                RunFormat.hasFormatting(style) ? RunFormat.of(style) : RunFormat.EMPTY);
        writer.writeEndElement();
    }

    private static void writeHeading(XmlWriter writer, Heading heading, ParagraphStyle style, Map<OdtTextStyleKey, String> textStyles,
            OdtParagraphStyles paragraphStyles, InvalidXmlCharacterBehavior xmlBehavior, FieldContext fields) {
        writer.writeStartElement("text", "h", OdtNamespaces.TEXT);
        writer.writeAttributeString("text", "outline-level", OdtNamespaces.TEXT, Integer.toString(heading.level().value()));
        String name = paragraphStyles.name(style, false, paragraphStyles.breaks.breakBefore(heading));
        writer.writeAttributeString("text", "style-name", OdtNamespaces.TEXT, name != null ? name : Heading.styleNameFor(heading.level()));
        writeInlines(writer, heading.inlines(), textStyles, xmlBehavior, paragraphStyles, fields, style, null);
        writer.writeEndElement();
    }

    private static void writeNote(XmlWriter writer, Footnote footnote, Map<OdtTextStyleKey, String> textStyles, InvalidXmlCharacterBehavior xmlBehavior,
            OdtParagraphStyles paragraphStyles) {
        if (paragraphStyles.inBand) {
            // A band carries no note: LibreOffice drops a text:note there (so does Word for DOCX), so the text stays
            // visible at the reference (see NoteScan.text).
            String bandText = NoteScan.text(footnote);
            if (!bandText.isEmpty()) {
                writeTextRun(writer, new TextRun(bandText), textStyles, xmlBehavior, null);
            }
            return;
        }

        boolean isEndnote = footnote.kind() == NoteKind.ENDNOTE;
        int number = isEndnote ? paragraphStyles.nextEndnoteIndex() : paragraphStyles.nextFootnoteIndex();
        String id = (isEndnote ? "end" : "ftn") + number;

        writer.writeStartElement("text", "note", OdtNamespaces.TEXT);
        writer.writeAttributeString("text", "id", OdtNamespaces.TEXT, id);
        writer.writeAttributeString("text", "note-class", OdtNamespaces.TEXT, isEndnote ? "endnote" : "footnote");
        writer.writeStartElement("text", "note-citation", OdtNamespaces.TEXT);
        writer.writeString(Integer.toString(number));
        writer.writeEndElement();
        writer.writeStartElement("text", "note-body", OdtNamespaces.TEXT);
        for (Block block : footnote.blocks()) {
            if (block instanceof Paragraph paragraph) {
                writeParagraph(writer, paragraph.style(), paragraph.inlines(), textStyles, paragraphStyles, xmlBehavior, true, null, null, false, false);
            } else if (block instanceof Heading heading) {
                writeHeading(writer, heading, heading.style(), textStyles, paragraphStyles, xmlBehavior, null);
            }
        }
        writer.writeEndElement();
        writer.writeEndElement();
    }

    /** A resolved run with the font size its baseline shift is measured against. */
    private record ResolvedRun(TextRun run, double fontSizeForPosition) {}

    /**
     * The run as it is written: the paragraph style provides the base, the character style overrides it and the own
     * formatting wins (ADR-0010). ODF has no style mechanism for the layout of a run inside a paragraph's own style,
     * so the span carries the resolved formatting.
     */
    private static ResolvedRun resolve(TextRun run, ParagraphStyle paragraphStyle, OdtParagraphStyles paragraphStyles, RunFormat baseFormat) {
        double defaultFontSize = paragraphStyles != null ? paragraphStyles.defaultFontSize : 11.0;

        // The common case: nothing to resolve, so no temporary objects.
        if (run.characterStyleName() == null && (paragraphStyle == null || !RunFormat.hasFormatting(paragraphStyle))) {
            double size = run.fontSize() != null ? run.fontSize().points()
                    : paragraphStyle != null && paragraphStyle.fontSize() != null ? paragraphStyle.fontSize().points() : defaultFontSize;
            return new ResolvedRun(run, size);
        }

        var characterStyle = paragraphStyles == null ? null : RunFormatResolver.find(paragraphStyles.characterStyles, run.characterStyleName());
        TextRun resolved = RunFormatResolver.resolve(run, paragraphStyle, characterStyle);
        double size = resolved.fontSize() != null ? resolved.fontSize().points() : defaultFontSize;
        return new ResolvedRun(RunFormat.of(resolved).difference(baseFormat).toRun(run.text(), run.characterStyleName()), size);
    }

    static void writeInlines(XmlWriter writer, List<Inline> inlines, Map<OdtTextStyleKey, String> textStyles, InvalidXmlCharacterBehavior xmlBehavior,
            OdtParagraphStyles paragraphStyles, FieldContext fields, ParagraphStyle paragraphStyle, RunFormat baseFormat) {
        // A paragraph with tracked changes (or inside a deletion) is written along its plan (ADR-0027).
        if (paragraphStyles != null && paragraphStyles.revisions != null) {
            List<OdtRevisions.Op> ops = paragraphStyles.revisions.paragraphs.get(inlines);
            if (ops != null) {
                for (OdtRevisions.Op op : ops) {
                    if (op instanceof OdtRevisions.Content content) {
                        writeInlines(writer, List.of(content.inline()), textStyles, xmlBehavior, paragraphStyles, fields, paragraphStyle, baseFormat);
                    } else {
                        OdtRevisions.writeMarker(writer, op);
                    }
                }
                return;
            }
        }

        for (Inline inline : inlines) {
            if (inline instanceof TextRun textRun) {
                ResolvedRun resolved = resolve(textRun, paragraphStyle, paragraphStyles, baseFormat != null ? baseFormat : RunFormat.EMPTY);
                writeTextRun(writer, resolved.run(), textStyles, xmlBehavior, resolved.fontSizeForPosition());
            } else if (inline instanceof Hyperlink hyperlink) {
                writer.writeStartElement("text", "a", OdtNamespaces.TEXT);
                writer.writeAttributeString("xlink", "href", OdtNamespaces.XLINK, XmlText.clean(hyperlink.target(), xmlBehavior));
                writer.writeAttributeString("xlink", "type", OdtNamespaces.XLINK, "simple");
                writeInlines(writer, hyperlink.inlines(), textStyles, xmlBehavior, paragraphStyles, fields, paragraphStyle, baseFormat);
                writer.writeEndElement();
            } else if (inline instanceof Bookmark bookmark) {
                // A bookmark with an explicit end is a range (OF-C03).
                writer.writeStartElement("text",
                        paragraphStyles != null && paragraphStyles.bookmarkRanges.contains(bookmark.name()) ? "bookmark-start" : "bookmark",
                        OdtNamespaces.TEXT);
                writer.writeAttributeString("text", "name", OdtNamespaces.TEXT, bookmark.name());
                writer.writeEndElement();
            } else if (inline instanceof AlignmentTab) {
                // Only left in a table cell or a text box (see AlignmentTabs): a plain tab there.
                writer.writeStartElement("text", "tab", OdtNamespaces.TEXT);
                writer.writeEndElement();
            } else if (inline instanceof IndexEntry indexEntry) {
                // A sub entry is stated as the entry with the main entry as its first key.
                writer.writeStartElement("text", "alphabetical-index-mark", OdtNamespaces.TEXT);
                writer.writeAttributeString("text", "string-value", OdtNamespaces.TEXT,
                        XmlText.clean(indexEntry.subText() != null ? indexEntry.subText() : indexEntry.text(), xmlBehavior));
                if (indexEntry.subText() != null) {
                    writer.writeAttributeString("text", "key1", OdtNamespaces.TEXT, XmlText.clean(indexEntry.text(), xmlBehavior));
                }
                writer.writeEndElement();
            } else if (inline instanceof BookmarkEnd bookmarkEnd) {
                writer.writeStartElement("text", "bookmark-end", OdtNamespaces.TEXT);
                writer.writeAttributeString("text", "name", OdtNamespaces.TEXT, bookmarkEnd.name());
                writer.writeEndElement();
            } else if (inline instanceof Comment comment) {
                if (paragraphStyles != null) {
                    OdtComments.writeStart(writer, comment, paragraphStyles, xmlBehavior);
                }
            } else if (inline instanceof CommentEnd commentEnd) {
                if (paragraphStyles != null) {
                    OdtComments.writeEnd(writer, commentEnd, paragraphStyles, null);
                }
            } else if (inline instanceof Footnote footnote) {
                if (paragraphStyles != null) {
                    writeNote(writer, footnote, textStyles, xmlBehavior, paragraphStyles);
                }
            } else if (inline instanceof InlineImage inlineImage) {
                // All images are registered in advance (see writeImageBlock).
                OdtImageResource inlineResource = paragraphStyles != null && paragraphStyles.images != null
                        ? paragraphStyles.images.get(inlineImage.image()) : null;
                if (inlineResource == null) {
                    throw new IllegalStateException("ODT: inline image without a registered resource.");
                }
                writeImageFrame(writer, inlineImage.image(), inlineResource, xmlBehavior, true);
            } else if (inline instanceof PageNumberField) {
                // The text is only a placeholder; the application inserts the current page.
                writer.writeStartElement("text", "page-number", OdtNamespaces.TEXT);
                writer.writeAttributeString("text", "select-page", OdtNamespaces.TEXT, "current");
                writer.writeString("1");
                writer.writeEndElement();
            } else if (inline instanceof PageCountField) {
                writer.writeStartElement("text", "page-count", OdtNamespaces.TEXT);
                writer.writeString("1");
                writer.writeEndElement();
            } else if (inline instanceof DateField dateField) {
                OffsetDateTime dateValue = dateField.value() != null ? dateField.value() : OffsetDateTime.now();
                writer.writeStartElement("text", "date", OdtNamespaces.TEXT);
                writer.writeAttributeString("text", "date-value", OdtNamespaces.TEXT, dateValue.format(DATE_VALUE));
                writer.writeString(DatePicture.format(dateValue, dateField.format()));
                writer.writeEndElement();
            } else if (inline instanceof DocPropertyField docProperty) {
                // The built-in properties live in dc:/meta: elements, not in meta:user-defined; LibreOffice shows them
                // only through their own fields.
                String info = OdtFields.infoElementOf(docProperty.name());
                if (info != null) {
                    writer.writeStartElement("text", info, OdtNamespaces.TEXT);
                    if (info.equals("initial-creator")) {
                        // As for AUTHOR (OdtFields.map): without fixed LibreOffice shows nothing.
                        writer.writeAttributeString("text", "fixed", OdtNamespaces.TEXT, "true");
                    }
                } else {
                    writer.writeStartElement("text", "user-defined", OdtNamespaces.TEXT);
                    writer.writeAttributeString("text", "name", OdtNamespaces.TEXT, docProperty.name());
                }

                String property = fields != null ? fields.properties().get(docProperty.name()) : null;
                if (property != null) {
                    writer.writeString(XmlText.clean(property, xmlBehavior));
                }
                writer.writeEndElement();
            } else if (inline instanceof DocVariableField docVariable) {
                writer.writeStartElement("text", "user-field-get", OdtNamespaces.TEXT);
                writer.writeAttributeString("text", "name", OdtNamespaces.TEXT, docVariable.name());
                String variable = fields != null ? fields.variables().get(docVariable.name()) : null;
                if (variable != null) {
                    writer.writeString(XmlText.clean(variable, xmlBehavior));
                }
                writer.writeEndElement();
            } else if (inline instanceof PageRefField pageRef) {
                writer.writeStartElement("text", "bookmark-ref", OdtNamespaces.TEXT);
                writer.writeAttributeString("text", "ref-name", OdtNamespaces.TEXT, pageRef.bookmarkName());
                writer.writeAttributeString("text", "reference-format", OdtNamespaces.TEXT, "page");
                if (pageRef.result() != null) {
                    writer.writeString(XmlText.clean(pageRef.result(), xmlBehavior));
                }
                writer.writeEndElement();
            } else if (inline instanceof Field field) {
                // A field without a result is calculated (AJ02).
                String result = field.result();
                if (result == null && fields != null) {
                    result = FieldEvaluator.evaluate(field, fields);
                }

                // OF-C02: a field ODF can express is written as its element with the result as the displayed text;
                // any other field keeps only its result as text.
                OdtFields.Mapping mapped = OdtFields.map(field.instruction());
                if (mapped != null) {
                    writer.writeStartElement("text", mapped.localName(), OdtNamespaces.TEXT);
                    for (OdtFields.FieldAttribute attribute : mapped.attributes()) {
                        writer.writeAttributeString(attribute.prefix(), attribute.name(), attribute.namespace(), XmlText.clean(attribute.value(), xmlBehavior));
                    }
                    if (result != null) {
                        // Only text is allowed in a field element, no text:s or text:tab.
                        writer.writeString(XmlText.clean(result, xmlBehavior));
                    }
                    writer.writeEndElement();
                } else if (result != null) {
                    writeTextRun(writer, new TextRun(result), textStyles, xmlBehavior, null);
                }
            }
        }
    }

    private static void writeTextRun(XmlWriter writer, TextRun textRun, Map<OdtTextStyleKey, String> textStyles, InvalidXmlCharacterBehavior xmlBehavior,
            Double fontSizeForPosition) {
        OdtTextStyleKey key = OdtAutomaticStyles.keyOf(textRun, fontSizeForPosition);
        String styleName = key != null ? textStyles.get(key) : null;
        if (styleName != null) {
            writer.writeStartElement("text", "span", OdtNamespaces.TEXT);
            writer.writeAttributeString("text", "style-name", OdtNamespaces.TEXT, styleName);
            writeText(writer, textRun.text(), xmlBehavior);
            writer.writeEndElement();
        } else {
            writeText(writer, textRun.text(), xmlBehavior);
        }
    }

    static void writeText(XmlWriter writer, String value, InvalidXmlCharacterBehavior xmlBehavior) {
        String text = XmlText.clean(value, xmlBehavior);
        int index = 0;
        while (index < text.length()) {
            char character = text.charAt(index);
            if (character == ' ') {
                int start = index;
                while (index < text.length() && text.charAt(index) == ' ') {
                    index++;
                }
                int count = index - start;
                writer.writeStartElement("text", "s", OdtNamespaces.TEXT);
                if (count > 1) {
                    writer.writeAttributeString("text", "c", OdtNamespaces.TEXT, Integer.toString(count));
                }
                writer.writeEndElement();
            } else if (character == '\t') {
                writer.writeStartElement("text", "tab", OdtNamespaces.TEXT);
                writer.writeEndElement();
                index++;
            } else if (character == '\n' || character == '\r') {
                writer.writeStartElement("text", "line-break", OdtNamespaces.TEXT);
                writer.writeEndElement();
                index += character == '\r' && index + 1 < text.length() && text.charAt(index + 1) == '\n' ? 2 : 1;
            } else {
                int start = index;
                while (index < text.length() && " \t\n\r".indexOf(text.charAt(index)) < 0) {
                    index++;
                }
                writer.writeString(text.substring(start, index));
            }
        }
    }
}
