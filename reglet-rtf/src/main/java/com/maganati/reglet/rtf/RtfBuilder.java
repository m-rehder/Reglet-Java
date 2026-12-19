package com.maganati.reglet.rtf;

import com.maganati.reglet.AlignmentTab;
import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.BookmarkEnd;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.CharacterStyle;
import com.maganati.reglet.Color;
import com.maganati.reglet.ColumnBreak;
import com.maganati.reglet.Comment;
import com.maganati.reglet.CommentEnd;
import com.maganati.reglet.DateField;
import com.maganati.reglet.DocPropertyField;
import com.maganati.reglet.DocVariableField;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Field;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ImageWrap;
import com.maganati.reglet.IndexEntry;
import com.maganati.reglet.Inline;
import com.maganati.reglet.InlineImage;
import com.maganati.reglet.Length;
import com.maganati.reglet.LineNumbering;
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
import com.maganati.reglet.Section;
import com.maganati.reglet.TabStop;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableOfContents;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TableRowHeightRule;
import com.maganati.reglet.TextBaseline;
import com.maganati.reglet.TextEffects;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.TextStrikethrough;
import com.maganati.reglet.TextUnderlineStyle;
import com.maganati.reglet.TrackedChange;
import com.maganati.reglet.TrackedChangeEnd;
import com.maganati.reglet.TrackedChangeKind;
import com.maganati.reglet.Typography;
import com.maganati.reglet.internal.BookmarkScan;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.DatePicture;
import com.maganati.reglet.internal.ImageGuard;
import com.maganati.reglet.internal.ImageLayout;
import com.maganati.reglet.internal.ImageMetadata;
import com.maganati.reglet.internal.ImageMetadataReader;
import com.maganati.reglet.internal.Lcids;
import com.maganati.reglet.internal.ListCounters;
import com.maganati.reglet.internal.ListIndents;
import com.maganati.reglet.internal.ListNumbers;
import com.maganati.reglet.internal.MarkScan;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetMath;
import com.maganati.reglet.internal.NetText;
import com.maganati.reglet.internal.NumberingLookup;
import com.maganati.reglet.internal.ParagraphSpacing;
import com.maganati.reglet.internal.ParagraphStyleResolver;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.RunFormatResolver;
import com.maganati.reglet.internal.TableLayout;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds the RTF text of a document. The body is written first, so the font, colour, list and author tables of the
 * header hold what the body used. Paragraphs and runs state their formatting in full after {@code \pard\plain}: an RTF
 * reader does not take it from the style sheet, which names the styles only (with their formatting for Word's list).
 */
final class RtfBuilder {
    private static final int FIRST_NAMED_STYLE = 7;

    // A paragraph of no list, to ask the spacing whether a block outside a paragraph is compact (in a table or band).
    private static final Paragraph PROBE = new Paragraph(List.<Inline>of());
    private static final HeaderFooter EMPTY_BAND = new HeaderFooter(List.<Block>of());

    /** The list (its number in the list table, the level) and the marker text of an item's first paragraph. */
    private record Marker(int list, int level, String text, NumberingLevel spec) {}

    /** A cell of a row in grid order; no cell for the continuation of one above. */
    private record PlacedCell(TableCell cell, double width) {}

    private final PortableDocument document;
    private final RtfWriteOptions options;
    private final UnsupportedFeatureHandler handler;
    private final StringBuilder out = new StringBuilder();
    private final Map<String, Integer> fonts = new LinkedHashMap<>();
    private final Map<Color, Integer> colors = new LinkedHashMap<>();
    private final List<String> authors = new ArrayList<>(List.of("Unknown"));
    private final Map<String, Integer> styleIndex = new HashMap<>();
    private final Map<String, Integer> characterStyleIndex = new LinkedHashMap<>();
    private final List<NumberingDefinition> lists = new ArrayList<>();
    private final Map<String, Integer> listIndex = new HashMap<>();
    private final ListCounters counters = new ListCounters();
    private final NumberingLookup numbering;
    private final ParagraphSpacing spacing = new ParagraphSpacing();
    private final Set<String> bookmarkRanges;
    private final MarkScan.MarkInfo<Comment> comments;
    private final MarkScan.MarkInfo<TrackedChange> revisions;
    private final Set<Inline> bodyMarks = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<Integer, Comment> openComments = new HashMap<>();
    private final List<TrackedChange> openRevisions = new ArrayList<>();
    private final boolean applyDefaults;
    private final boolean evenAndOdd;
    private boolean headerSeen;
    private boolean footerSeen;

    // Two tables in a row would join in RTF: the second one gets an empty paragraph before it, as Word does.
    private boolean afterTable;
    private int tableDepth;
    private int listLevel;
    private boolean inBody = true;
    private String pendingBreak;
    // Text boxes wait for the next paragraph, which anchors them as in Word.
    private final List<PendingShape> pendingShapes = new ArrayList<>();

    private record PendingShape(com.maganati.reglet.DrawingShape shape, com.maganati.reglet.PositionedArea area) {
    }

    // Where the last paragraph's \par ends, so a cell's last paragraph can end with \cell instead.
    private int lastParagraphEnd = -1;

    RtfBuilder(PortableDocument document, RtfWriteOptions options, UnsupportedFeatureHandler handler) {
        this.document = document;
        this.options = options;
        this.handler = handler;
        numbering = new NumberingLookup(document.numbering());
        bookmarkRanges = BookmarkScan.collect(document).rangeNames();
        comments = MarkScan.comments(document);
        revisions = MarkScan.revisions(document);
        bodyMarks.addAll(comments.body());
        bodyMarks.addAll(revisions.body());
        applyDefaults = document.sourcePackage() == null;
        evenAndOdd = document.sections().stream().anyMatch(section -> section.evenHeader() != null || section.evenFooter() != null);
    }

    String build() {
        fonts.put(document.defaults().fontFamily(), 0);
        for (HeadingLevel level : HeadingLevel.values()) {
            styleIndex.put(Heading.styleNameFor(level), level.value());
        }
        for (ParagraphStyle style : document.styles()) {
            if (style.styleName() != null && !style.styleName().isEmpty()) {
                styleIndex.putIfAbsent(style.styleName(), FIRST_NAMED_STYLE + styleIndex.size() - 6);
            }
        }

        // Character styles are numbered after the paragraph styles (one number space in RTF).
        int nextStyle = Collections.max(styleIndex.values()) + 1;
        for (CharacterStyle style : document.characterStyles()) {
            characterStyleIndex.putIfAbsent(style.name(), nextStyle + characterStyleIndex.size());
        }
        body();
        String styles = styleSheet();
        String listTables = listTables();

        StringBuilder rtf = new StringBuilder(out.length() + 4096).append("{\\rtf1\\ansi\\ansicpg1252\\deff0\\uc1\n{\\fonttbl");
        fonts.forEach((family, index) -> rtf.append("{\\f").append(index).append("\\fnil\\fcharset0 ").append(name(family)).append(";}"));
        rtf.append("}\n{\\colortbl;");
        for (Color color : colors.keySet()) {
            rtf.append("\\red").append(color.red()).append("\\green").append(color.green()).append("\\blue").append(color.blue()).append(';');
        }

        // The default character formatting, so a reader knows the size the runs are written against.
        rtf.append("}\n{\\*\\defchp\\f0\\fs").append(halfPoints(document.defaults().fontSize())).append("}\n").append(styles).append(listTables);
        if (authors.size() > 1) {
            rtf.append("{\\*\\revtbl");
            authors.forEach(author -> rtf.append('{').append(name(author)).append(";}"));
            rtf.append("}\n");
        }
        rtf.append(info());
        Section first = document.sections().get(0);
        rtf.append("\\paperw").append(pageWidth(first)).append("\\paperh").append(pageHeight(first))
                .append("\\margl").append(twips(first.margins().left())).append("\\margr").append(twips(first.margins().right()))
                .append("\\margt").append(twips(first.margins().top())).append("\\margb").append(twips(first.margins().bottom()))
                .append("\\deftab720\\widowctrl\\ftnbj\\aenddoc\\fet2");
        if (!document.defaults().addParagraphSpacing()) {
            // The gap between two paragraphs is the larger of their spaces, as Word lays out a DOCX without
            // w:doNotUseHTMLParagraphAutoSpacing (and writes this word for it); without it Word adds them up.
            rtf.append("\\htmautsp");
        }

        // The tab after a list number goes to the item's hanging indent, as Word lays out a DOCX (and writes this word
        // for it); without it Word takes the next tab stop, a right-aligned one at the end of a contents line included.
        rtf.append("\\noindnmbrts");
        if (evenAndOdd) {
            rtf.append("\\facingp");
        }
        String language = document.metadata().language();
        Integer lcid = language != null && !language.isEmpty() ? Lcids.number(language) : null;
        if (lcid != null) {
            rtf.append("\\deflang").append(lcid);
        }
        return rtf.append('\n').append(out).append("}\n").toString();
    }

    // ---- header tables ----

    private String info() {
        DocumentMetadata metadata = document.metadata();
        StringBuilder info = new StringBuilder("{\\info");
        info(info, "title", metadata.title());
        info(info, "subject", metadata.subject());
        info(info, "author", metadata.author());
        info(info, "keywords", metadata.keywords() != null ? String.join(", ", metadata.keywords()) : null);
        if (metadata.created() != null) {
            OffsetDateTime utc = metadata.created().withOffsetSameInstant(ZoneOffset.UTC);
            info.append("{\\creatim\\yr").append(utc.getYear()).append("\\mo").append(utc.getMonthValue()).append("\\dy").append(utc.getDayOfMonth())
                    .append("\\hr").append(utc.getHour()).append("\\min").append(utc.getMinute()).append('}');
        }
        info.append("}\n");
        if (metadata.customProperties() != null && !metadata.customProperties().isEmpty()) {
            info.append("{\\*\\userprops");
            metadata.customProperties().forEach((name, value) -> info.append("{\\propname ").append(escape(name)).append("}\\proptype30{\\staticval ").append(escape(value)).append('}'));
            info.append("}\n");
        }
        if (metadata.variables() != null) {
            metadata.variables().forEach((name, value) -> info.append("{\\*\\docvar {").append(escape(name)).append("}{").append(escape(value)).append("}}\n"));
        }
        return info.toString();
    }

    private static void info(StringBuilder info, String keyword, String value) {
        if (value != null && !value.isEmpty()) {
            info.append("{\\").append(keyword).append(' ').append(escape(value)).append('}');
        }
    }

    private String styleSheet() {
        StringBuilder sheet = new StringBuilder("{\\stylesheet{\\s0\\snext0 Normal;}\n");
        for (HeadingLevel level : HeadingLevel.values()) {
            String name = Heading.styleNameFor(level);
            ParagraphStyle own = document.styles().stream().filter(each -> name.equals(each.styleName())).findFirst().orElse(ParagraphStyle.DEFAULT);
            sheet.append("{\\s").append(level.value()).append("\\outlinelevel").append(level.value() - 1);
            styleProperties(sheet, headingStyle(own, level));
            sheet.append("\\sbasedon0\\snext0 heading ").append(level.value()).append(";}\n");
        }
        for (ParagraphStyle style : document.styles()) {
            String name = style.styleName();
            if (name == null || name.isEmpty() || styleIndex.get(name) < FIRST_NAMED_STYLE) {
                continue;
            }
            sheet.append("{\\s").append(styleIndex.get(name));
            styleProperties(sheet, style);
            sheet.append("\\sbasedon0\\snext0 ").append(name(name)).append(";}\n");
        }
        characterStyleIndex.forEach((name, number) -> {
            CharacterStyle style = RunFormatResolver.find(document.characterStyles(), name);
            if (style != null) {
                sheet.append("{\\*\\cs").append(number).append("\\additive").append(characterStyleProperties(style)).append(' ').append(name(style.name())).append(";}\n");
            }
        });
        return sheet.append("}\n").toString();
    }

    private void styleProperties(StringBuilder sheet, ParagraphStyle style) {
        paragraphProperties(sheet, style, false);
        runProperties(sheet, resolved(style));
    }

    /** The run formatting a paragraph style gives. */
    private static TextRun resolved(ParagraphStyle style) {
        return RunFormatResolver.resolve(new TextRun(""), style, null);
    }

    private String listTables() {
        if (lists.isEmpty()) {
            return "";
        }
        StringBuilder table = new StringBuilder("{\\*\\listtable");
        for (int index = 0; index < lists.size(); index++) {
            table.append("\n{\\list\\listtemplateid").append(index + 1);
            for (int level = 0; level < NumberingDefinition.MAX_LEVELS; level++) {
                NumberingLevel spec = lists.get(index).levels().get(level);
                boolean bullet = spec.kind() == ListKind.BULLET;
                int format = bullet ? 23 : switch (spec.format()) {
                    case UPPER_ROMAN -> 1;
                    case LOWER_ROMAN -> 2;
                    case UPPER_LETTER -> 3;
                    case LOWER_LETTER -> 4;
                    case DECIMAL_ZERO -> 22;
                    default -> 0;
                };
                table.append("{\\listlevel\\levelnfc").append(format).append("\\levelnfcn").append(format).append("\\leveljc0\\leveljcn0\\levelfollow").append(spec.suffix().ordinal())
                        .append("\\levelstartat").append(bullet ? 1 : spec.start());
                if (!bullet && spec.legalNumbering()) {
                    table.append("\\levellegal1");
                }
                table.append(bullet ? "{\\leveltext\\'01" + escape(spec.label() != null ? spec.label() : bulletText(level)) + ";}{\\levelnumbers;}"
                        : levelText(spec.label() != null ? spec.label() : ListNumbers.defaultPattern(level)));
                if (spec.numberBold()) {
                    table.append("\\b");
                }
                if (spec.numberColor() != null) {
                    table.append("\\cf").append(colorIndex(spec.numberColor()));
                }
                table.append("\\fi").append(twips(ListIndents.firstLine(spec))).append("\\li").append(twips(ListIndents.left(spec, level))).append('}');
            }
            table.append("\\listid").append(index + 1).append('}');
        }
        table.append("}\n{\\*\\listoverridetable");
        for (int index = 1; index <= lists.size(); index++) {
            table.append("{\\listoverride\\listid").append(index).append("\\listoverridecount0\\ls").append(index).append('}');
        }
        return table.append("}\n").toString();
    }

    // ---- body ----

    private void body() {
        boolean first = true;
        for (Section section : document.sections()) {
            if (!first) {
                flushBreak();
                out.append("\\sect\n");
            }
            first = false;
            sectionProperties(section);
            blocks(section.blocks(), available(section));
        }
        flushBreak();
    }

    private void sectionProperties(Section section) {
        out.append("\\sectd").append(switch (section.startType()) {
            case CONTINUOUS -> "\\sbknone";
            case ODD_PAGE -> "\\sbkodd";
            case EVEN_PAGE -> "\\sbkeven";
            case NEXT_PAGE -> "\\sbkpage";
        });
        out.append("\\pgwsxn").append(pageWidth(section)).append("\\pghsxn").append(pageHeight(section))
                .append("\\marglsxn").append(twips(section.margins().left())).append("\\margrsxn").append(twips(section.margins().right()))
                .append("\\margtsxn").append(twips(section.margins().top())).append("\\margbsxn").append(twips(section.margins().bottom()))
                .append("\\headery").append(twips(section.headerDistance() != null ? section.headerDistance() : Typography.HEADER_FOOTER_DISTANCE))
                .append("\\footery").append(twips(section.footerDistance() != null ? section.footerDistance() : Typography.HEADER_FOOTER_DISTANCE));
        if (section.orientation() == PageOrientation.LANDSCAPE) {
            out.append("\\lndscpsxn");
        }
        if (section.pageNumberStart() != null) {
            out.append("\\pgnrestart\\pgnstarts").append(section.pageNumberStart());
        }
        if (section.pageNumberFormat() != null) {
            out.append(switch (section.pageNumberFormat()) {
                case LOWER_ROMAN -> "\\pgnlcrm";
                case UPPER_ROMAN -> "\\pgnucrm";
                case LOWER_LETTER -> "\\pgnlcltr";
                case UPPER_LETTER -> "\\pgnucltr";
                default -> "";
            });
        }
        if (section.textColumns() != null && section.textColumns() > 1) {
            out.append("\\cols").append(section.textColumns());
        }
        LineNumbering lines = section.lineNumbering();
        if (lines != null) {
            out.append("\\linemod").append(lines.countBy()).append("\\linex").append(twips(lines.distance())).append("\\linestarts").append(lines.start()).append(switch (lines.restart()) {
                case CONTINUOUS -> "\\linecont";
                case NEW_SECTION -> "\\linerestart";
                case NEW_PAGE -> "\\lineppage";
            });
        }
        if (section.firstHeader() != null || section.firstFooter() != null) {
            out.append("\\titlepg");
        }
        if (section.pageBorders() != null) {
            report("page borders");
        }
        out.append('\n');

        // A section without a band inherits the previous section's, so it gets an empty one once an earlier section had
        // one; and even pages are a setting of the whole document, so a section without even bands repeats its default.
        double available = available(section);
        HeaderFooter header = section.header() != null ? section.header() : headerSeen ? EMPTY_BAND : null;
        HeaderFooter footer = section.footer() != null ? section.footer() : footerSeen ? EMPTY_BAND : null;
        headerSeen |= section.header() != null;
        footerSeen |= section.footer() != null;
        band(evenAndOdd ? "headerr" : "header", header, available);
        band(evenAndOdd ? "footerr" : "footer", footer, available);
        if (evenAndOdd) {
            band("headerl", section.evenHeader() != null ? section.evenHeader() : header, available);
            band("footerl", section.evenFooter() != null ? section.evenFooter() : footer, available);
        }
        band("headerf", section.firstHeader(), available);
        band("footerf", section.firstFooter(), available);
    }

    @SuppressWarnings("try") // the scope only marks the blocks as compact
    private void band(String keyword, HeaderFooter band, double available) {
        if (band == null) {
            return;
        }
        out.append("{\\").append(keyword).append('\n');
        boolean outer = inBody;
        inBody = false;
        try (ParagraphSpacing.Scope compact = spacing.enterCompact()) {
            blocks(band.blocks(), available);
        }
        flushBreak();
        inBody = outer;
        out.append("}\n");
    }

    private static double available(Section section) {
        return Math.max(1, (pageWidth(section) - twips(section.margins().left()) - twips(section.margins().right())) / 20.0);
    }

    private static int pageWidth(Section section) {
        return twips(section.orientation() == PageOrientation.LANDSCAPE ? section.pageSize().height() : section.pageSize().width());
    }

    private static int pageHeight(Section section) {
        return twips(section.orientation() == PageOrientation.LANDSCAPE ? section.pageSize().width() : section.pageSize().height());
    }

    private void blocks(List<Block> blocks, double available) {
        Cancellation.check();
        for (Block block : blocks) {
            block(block, available);
        }
    }

    private void block(Block block, double available) {
        switch (block) {
            case Paragraph paragraph -> paragraph(styleOf(paragraph), paragraph.inlines(), spacing.isCompact(paragraph), null);
            case Heading heading -> paragraph(headingStyle(heading.style(), heading.level()), heading.inlines(), false, null, heading.level().value() - 1, null, null);
            case ListBlock list -> list(list, available);
            case TableBlock table -> {
                flushBreak();
                if (afterTable) {
                    emptyLine();
                }
                table(table, available);
                afterTable = true;
            }
            case ImageBlock image -> paragraph(ParagraphStyle.DEFAULT, List.of(new InlineImage(image)), spacing.isCompact(PROBE), null);
            case TableOfContents contents -> contents(contents);
            case com.maganati.reglet.DrawingShape shape when shape.content() != null && !shape.content().isEmpty() -> {
                if (shape.kind() != com.maganati.reglet.ShapeKind.TEXT_BOX) {
                    notice("a shape with text is written as a text box.");
                }
                pendingShapes.add(new PendingShape(shape, null));
            }
            case com.maganati.reglet.PositionedArea area -> {
                // RTF has no groups: each text box of the area floats on its own at its place in the area.
                notice("a positioned area is written as separate text boxes.");
                for (com.maganati.reglet.DrawingShape item : area.items()) {
                    if (item.content() != null && !item.content().isEmpty()) {
                        pendingShapes.add(new PendingShape(item, area));
                    } else {
                        report("a shape without text in a positioned area");
                    }
                }
            }
            case com.maganati.reglet.FormField field when (field.kind() == com.maganati.reglet.FormFieldKind.TEXT
                    || field.kind() == com.maganati.reglet.FormFieldKind.DROP_DOWN) && field.value() != null && !field.value().isEmpty() -> {
                // RTF form fields are not written: the value a text or choice field shows stays as text, as in plain text.
                notice("a text or choice form field is written as the text of its value.");
                paragraph(ParagraphStyle.DEFAULT, List.of(new TextRun(field.value())), spacing.isCompact(PROBE), null);
            }
            case PageBreak pageBreak -> {
                flushBreak();
                pendingBreak = "\\page";
            }
            case ColumnBreak columnBreak -> {
                flushBreak();
                pendingBreak = "\\column";
            }
            default -> report(block.getClass().getSimpleName());
        }
    }

    private void contents(TableOfContents contents) {
        if (contents.title() != null && !contents.title().isEmpty()) {
            paragraph(ParagraphStyle.DEFAULT.withBold(true).withFontSize(Typography.headingSize(HeadingLevel.LEVEL1)), List.of(new TextRun(contents.title())), false, null);
        }
        String code = "TOC \\o \"1-" + contents.maxLevel() + "\" \\h \\z \\u";
        List<Paragraph> entries = contents.entries();
        if (entries == null || entries.isEmpty()) {
            paragraph(ParagraphStyle.DEFAULT, List.of(new Field(code, "")), false, null);
            notice("a table of contents is written as a field without entries; Word fills it when the fields are updated.");
            return;
        }

        // The entries the source showed are the field's result, as Word writes it: the field opens in the
        // first entry and closes after the last.
        for (int index = 0; index < entries.size(); index++) {
            Paragraph entry = entries.get(index);
            paragraph(styleOf(entry), entry.inlines(), spacing.isCompact(entry), null, null,
                    index == 0 ? "{\\field{\\*\\fldinst " + escape(code) + "}{\\fldrslt " : null, index == entries.size() - 1 ? "}}" : null);
        }
    }

    private void emptyLine() {
        paragraph(ParagraphStyle.DEFAULT.withSpaceAfter(Length.ZERO), List.of(), true, null);
    }

    /** A break the model holds as a block is written at the start of the next paragraph, as Word does. */
    private void flushBreak() {
        if (pendingBreak != null || !pendingShapes.isEmpty()) {
            emptyLine();
        }
    }

    private ParagraphStyle styleOf(Paragraph paragraph) {
        ParagraphStyleResolver.Resolution resolution = ParagraphStyleResolver.tryResolve(paragraph.style(), paragraph.sourceStyleBase(), document.styles(), document.sourceStyles());
        if (resolution != null) {
            return resolution.effective();
        }
        return applyDefaults || paragraph.style().styleName() == null
                ? ParagraphStyleResolver.applyDefaults(paragraph.style(), document.defaults().paragraphStyle()) : paragraph.style();
    }

    private static ParagraphStyle headingStyle(ParagraphStyle style, HeadingLevel level) {
        return style.withBold(style.bold() != null ? style.bold() : Boolean.TRUE)
                .withFontSize(style.fontSize() != null ? style.fontSize() : Typography.headingSize(level))
                .withSpaceBefore(style.spaceBefore() != null ? style.spaceBefore() : Typography.HEADING_SPACE_BEFORE)
                .withSpaceAfter(style.spaceAfter() != null ? style.spaceAfter() : Typography.HEADING_SPACE_AFTER)
                .withKeepWithNext(style.keepWithNext() != null ? style.keepWithNext() : Boolean.TRUE);
    }

    private void paragraph(ParagraphStyle style, List<? extends Inline> inlines, boolean compact, Marker marker) {
        paragraph(style, inlines, compact, marker, null, null, null);
    }

    /** A paragraph; {@code before} and {@code after} are the start and end of a field whose result runs over several paragraphs. */
    private void paragraph(ParagraphStyle style, List<? extends Inline> inlines, boolean compact, Marker marker, Integer outline, String before, String after) {
        afterTable = false;
        int start = out.length();
        out.append("\\pard\\plain");
        inTable();
        Integer index = style.styleName() != null ? styleIndex.get(style.styleName()) : null;
        if (index != null) {
            out.append("\\s").append(index);
        }
        if (outline != null) {
            out.append("\\outlinelevel").append(outline);
        }
        paragraphProperties(out, style, compact);
        if (marker != null) {
            // A list paragraph states even a zero indent, as Word does: without it a reader may take the level's.
            if (style.leftIndent() == null || style.leftIndent().points() == 0) {
                out.append("\\li0");
            }
            if (style.firstLineIndent() == null || style.firstLineIndent().points() == 0) {
                out.append("\\fi0");
            }
            out.append("\\ls").append(marker.list()).append("\\ilvl").append(marker.level());
        }

        // The paragraph mark takes the paragraph's run formatting under its own font (its size sets the height of an
        // empty line); a list's number has the mark's formatting, as in Word.
        TextRun mark = RunFormatResolver.resolve(new TextRun("").withFontFamily(style.markFontFamily()).withFontSize(style.markFontSize()).withBold(style.markBold()), style, null);
        runProperties(out, mark);
        out.append(' ');
        String properties = out.substring(start);
        if (marker != null) {
            // The marker as text for readers without list tables; RTF readers that know them skip \listtext.
            out.append("{\\listtext\\pard\\plain");
            runProperties(out, new TextRun("").withFontFamily(mark.fontFamily()).withFontSize(mark.fontSize()).withBold(marker.spec().numberBold() || Boolean.TRUE.equals(mark.bold()))
                    .withColor(marker.spec().numberColor() != null ? marker.spec().numberColor() : mark.color()));
            out.append(' ').append(escape(marker.text())).append(switch (marker.spec().suffix()) {
                case SPACE -> " ";
                case NOTHING -> "";
                case TAB -> "\\tab";
            }).append('}');
        }
        if (pendingBreak != null) {
            out.append(pendingBreak).append(' ');
            pendingBreak = null;
        }
        if (!pendingShapes.isEmpty()) {
            List<PendingShape> shapes = List.copyOf(pendingShapes);
            pendingShapes.clear();
            for (PendingShape pending : shapes) {
                shape(pending.shape(), pending.area());
            }
        }
        if (before != null) {
            out.append(before);
        }
        inlines(inlines, style);
        if (after != null) {
            // The field's group began in an earlier paragraph: closing it restores that paragraph's formatting, so
            // this one's is stated again before its mark, as Word writes it.
            out.append(after).append(properties);
        }

        // A tracked change without an end ends with its paragraph.
        openRevisions.removeIf(open -> !revisions.endedIds().contains(open.id()));
        out.append("\\par\n");
        lastParagraphEnd = out.length();
    }

    private void inTable() {
        if (tableDepth > 0) {
            out.append("\\intbl");
            if (tableDepth > 1) {
                out.append("\\itap").append(tableDepth);
            }
        }
    }

    private void paragraphProperties(StringBuilder output, ParagraphStyle style, boolean compact) {
        output.append(style.alignment() == null ? "\\ql" : switch (style.alignment()) {
            case CENTER -> "\\qc";
            case RIGHT -> "\\qr";
            case JUSTIFY -> "\\qj";
            case LEFT -> "\\ql";
        });
        if (isSet(style.rightToLeft())) {
            output.append("\\rtlpar");
        }
        twip(output, "\\li", style.leftIndent());
        twip(output, "\\ri", style.rightIndent());
        twip(output, "\\fi", style.firstLineIndent());
        twip(output, "\\sb", style.spaceBefore());
        output.append("\\sa").append(twips(ParagraphSpacing.spaceAfter(style, compact)));
        if (style.lineSpacing() != null) {
            switch (style.lineSpacing().rule()) {
                case MULTIPLE -> output.append("\\sl").append((int) NetMath.round(style.lineSpacing().factor() * 240)).append("\\slmult1");
                case AT_LEAST -> output.append("\\sl").append(twips(style.lineSpacing().height())).append("\\slmult0");
                case EXACTLY -> output.append("\\sl-").append(twips(style.lineSpacing().height())).append("\\slmult0");
            }
        }
        if (isSet(style.keepWithNext())) {
            output.append("\\keepn");
        }
        if (isSet(style.keepTogether())) {
            output.append("\\keep");
        }
        if (isSet(style.pageBreakBefore())) {
            output.append("\\pagebb");
        }
        if (style.widowControl() != null) {
            output.append(style.widowControl() ? "\\widctlpar" : "\\nowidctlpar");
        }
        if (style.tabStops() != null) {
            for (TabStop tab : style.tabStops()) {
                output.append(switch (tab.alignment()) {
                    case CENTER -> "\\tqc";
                    case RIGHT -> "\\tqr";
                    case DECIMAL -> "\\tqdec";
                    default -> "";
                }).append(switch (tab.leader()) {
                    case DOT -> "\\tldot";
                    case HYPHEN -> "\\tlhyph";
                    case UNDERSCORE -> "\\tlul";
                    default -> "";
                }).append("\\tx").append(twips(tab.position()));
            }
        }
        if (style.borders() != null) {
            border(output, "\\brdrt", style.borders().top());
            border(output, "\\brdrl", style.borders().left());
            border(output, "\\brdrb", style.borders().bottom());
            border(output, "\\brdrr", style.borders().right());
        }
        if (style.background() != null) {
            output.append("\\cbpat").append(colorIndex(style.background()));
        }
    }

    private void border(StringBuilder output, String side, ParagraphBorder border) {
        if (border == null || border.style() == BorderStyle.NONE) {
            return;
        }
        output.append(side).append(switch (border.style()) {
            case DOUBLE -> "\\brdrdb";
            case DOTTED -> "\\brdrdot";
            case DASHED -> "\\brdrdash";
            default -> "\\brdrs";
        });

        // RTF limits a border to 75 twips (3.75 pt).
        output.append("\\brdrw").append(Math.clamp(twips(border.width()), 1, 75)).append("\\brdrcf").append(colorIndex(border.color()));
    }

    /** The formatting a character style sets (font and size only when it sets them). */
    private String characterStyleProperties(CharacterStyle style) {
        StringBuilder properties = new StringBuilder();
        runProperties(properties, RunFormatResolver.resolve(new TextRun(""), null, style));

        // The properties begin with \fN\fsN: a style that sets neither leaves them to the run.
        int fontEnd = properties.indexOf("\\fs");
        int sizeEnd = fontEnd + 3;
        while (sizeEnd < properties.length() && properties.charAt(sizeEnd) >= '0' && properties.charAt(sizeEnd) <= '9') {
            sizeEnd++;
        }
        return (RunFormatResolver.fontName(style.fontFamily()) == null ? "" : properties.substring(0, fontEnd))
                + (style.fontSize() == null ? "" : properties.substring(fontEnd, sizeEnd)) + properties.substring(sizeEnd);
    }

    private void runProperties(StringBuilder output, TextRun run) {
        output.append("\\f").append(fontIndex(run.fontFamily() != null ? run.fontFamily() : document.defaults().fontFamily()));
        output.append("\\fs").append(halfPoints(run.fontSize() != null ? run.fontSize() : document.defaults().fontSize()));
        Color color = run.color() != null ? run.color() : document.defaults().textColor();
        if (!color.equals(Color.BLACK)) {
            output.append("\\cf").append(colorIndex(color));
        }
        if (isSet(run.bold())) {
            output.append("\\b");
        }
        if (isSet(run.italic())) {
            output.append("\\i");
        }
        if (run.underlineStyle() != null && run.underlineStyle() != TextUnderlineStyle.NONE) {
            output.append(switch (run.underlineStyle()) {
                case DOUBLE -> "\\uldb";
                case DOTTED -> "\\uld";
                case DASHED -> "\\uldash";
                case WAVE -> "\\ulwave";
                default -> "\\ul";
            });
            if (run.underlineColor() != null) {
                output.append("\\ulc").append(colorIndex(run.underlineColor()));
            }
        }
        output.append(run.strikethrough() == TextStrikethrough.SINGLE ? "\\strike" : run.strikethrough() == TextStrikethrough.DOUBLE ? "\\striked1" : "");
        output.append(run.baseline() == TextBaseline.SUPERSCRIPT ? "\\super" : run.baseline() == TextBaseline.SUBSCRIPT ? "\\sub" : "");
        if (isSet(run.allCaps())) {
            output.append("\\caps");
        }
        if (isSet(run.smallCaps())) {
            output.append("\\scaps");
        }
        if (isSet(run.hidden())) {
            output.append("\\v");
        }
        if (run.effects() != null) {
            output.append(run.effects().has(TextEffects.OUTLINE) ? "\\outl" : "").append(run.effects().has(TextEffects.SHADOW) ? "\\shad" : "")
                    .append(run.effects().has(TextEffects.EMBOSS) ? "\\embo" : "").append(run.effects().has(TextEffects.ENGRAVE) ? "\\impr" : "");
        }
        if (run.background() != null) {
            output.append("\\chcbpat").append(colorIndex(run.background()));
        }
        if (run.highlight() != null) {
            output.append("\\highlight").append(colorIndex(run.highlight()));
        }
        if (run.characterSpacing() != null) {
            output.append("\\expndtw").append(twips(run.characterSpacing()));
        }
        if (run.horizontalScaling() != null) {
            output.append("\\charscalex").append((int) NetMath.round(run.horizontalScaling()));
        }
        if (run.position() != null && run.position().points() != 0) {
            output.append(run.position().points() > 0 ? "\\up" : "\\dn").append((int) NetMath.round(Math.abs(run.position().points()) * 2));
        }
        if (run.kerning() != null) {
            output.append("\\kerning").append((int) NetMath.round(run.kerning().points() * 2));
        }
        if (run.border() != null) {
            output.append("\\chbrdr");
            border(output, "", run.border());
        }
    }

    private static boolean isSet(Boolean value) {
        return Boolean.TRUE.equals(value);
    }

    // ---- inline content ----

    private void inlines(List<? extends Inline> inlines, ParagraphStyle style) {
        for (Inline inline : inlines) {
            inline(inline, style);
        }
    }

    private void inline(Inline inline, ParagraphStyle style) {
        switch (inline) {
            case TextRun run -> run(run, style);
            case Hyperlink link -> link(link, style);
            case Bookmark bookmark -> {
                out.append("{\\*\\bkmkstart ").append(escape(bookmark.name())).append('}');
                if (!bookmarkRanges.contains(bookmark.name())) {
                    out.append("{\\*\\bkmkend ").append(escape(bookmark.name())).append('}');
                }
            }
            case BookmarkEnd end -> out.append("{\\*\\bkmkend ").append(escape(end.name())).append('}');
            case InlineImage image -> picture(image.image());
            case Footnote note -> note(note, style);
            case PageNumberField field -> field("PAGE", "1", style);
            case PageCountField field -> field("NUMPAGES", "1", style);
            case DateField date -> field(DatePicture.instruction(date), DatePicture.format(date.value() != null ? date.value() : OffsetDateTime.now(), date.format()), style);
            case DocPropertyField property -> field("DOCPROPERTY " + fieldArgument(property.name(), false), valueOf(document.metadata().customProperties(), property.name()), style);
            case DocVariableField variable -> field("DOCVARIABLE " + fieldArgument(variable.name(), false), valueOf(document.metadata().variables(), variable.name()), style);
            case PageRefField pageRef -> field("PAGEREF " + fieldArgument(pageRef.bookmarkName(), false) + " \\h", pageRef.result() != null ? pageRef.result() : "1", style);
            case Field field -> field(NetText.trim(field.instruction()), field.result(), style);
            case IndexEntry entry -> out.append("{\\field{\\*\\fldinst ")
                    .append(escape("XE " + fieldArgument(entry.subText() != null ? entry.text() + ":" + entry.subText() : entry.text(), true))).append("}{\\fldrslt }}");
            case AlignmentTab tab -> {
                notice("an alignment tab is written as a tab.");
                out.append("\\tab ");
            }
            case Comment comment -> commentStart(comment, style);
            case CommentEnd end -> {
                Comment open = openComments.remove(end.id());
                if (open != null) {
                    annotation(open, style);
                }
            }
            case TrackedChange change -> {
                if (inBody && bodyMarks.contains(change)) {
                    openRevisions.add(change);
                } else {
                    report("a tracked change outside the body text");
                }
            }
            case TrackedChangeEnd end -> openRevisions.removeIf(open -> open.id() == end.id());
            default -> report(inline.getClass().getSimpleName());
        }
    }

    private static String valueOf(Map<String, String> values, String name) {
        return values != null ? values.get(name) : null;
    }

    private void link(Hyperlink link, ParagraphStyle style) {
        String target = link.target();
        if (!ReaderGuard.isAllowedLinkTarget(target)) {
            report("a link with a disallowed target (kept as text)");
            inlines(link.inlines(), style);
            return;
        }
        boolean internal = target.startsWith("#");

        // A link to a bookmark carries an empty data field, as Word writes it: without one, Word rebuilds
        // the field while it reads the file, and a page reference inside it (a table of contents entry)
        // is calculated before there are pages and shows 1.
        out.append("{\\field{\\*\\fldinst ").append(escape(internal ? "HYPERLINK \\l \"" + fieldText(target.substring(1)) + "\"" : "HYPERLINK \"" + fieldText(target) + "\""))
                .append(internal ? "{\\*\\datafield }" : "").append("}{\\fldrslt ");
        inlines(link.inlines(), style);
        out.append("}}");
    }

    private void run(TextRun raw, ParagraphStyle style) {
        if (raw.text().isEmpty()) {
            return;
        }
        TextRun run = RunFormatResolver.resolve(raw, style, RunFormatResolver.find(document.characterStyles(), raw.characterStyleName()));

        // \plain: a run states its own formatting and inherits nothing switched on at the paragraph mark. Its
        // character style is named as well (Word, for one, does not show the Hyperlink style of a table of
        // contents entry, but does show the same formatting given directly).
        out.append("{\\plain");
        Integer number = raw.characterStyleName() != null ? characterStyleIndex.get(raw.characterStyleName()) : null;
        if (number != null) {
            out.append("\\cs").append(number);
        }
        runProperties(out, run);
        revision();
        out.append(' ').append(escape(run.text())).append('}');
    }

    /** The run belongs to the innermost open tracked change: inserted or deleted text by its author. */
    private void revision() {
        if (openRevisions.isEmpty()) {
            return;
        }
        TrackedChange change = openRevisions.getLast();
        boolean deletion = change.kind() == TrackedChangeKind.DELETION;
        int author = authors.indexOf(change.author());
        if (author < 0) {
            author = authors.size();
            authors.add(change.author());
        }
        out.append(deletion ? "\\deleted\\revauthdel" : "\\revised\\revauth").append(author);
        if (change.date() != null) {
            out.append(deletion ? "\\revdttmdel" : "\\revdttm").append(dttm(change.date()));
        }
    }

    private void field(String instruction, String result, ParagraphStyle style) {
        out.append("{\\field{\\*\\fldinst ").append(escape(instruction)).append("}{\\fldrslt ");
        if (result != null && !result.isEmpty()) {
            run(new TextRun(result), style);
        }
        out.append("}}");
    }

    /** A link target inside the quotes of a field: a backslash is the field's escape character, so it is doubled. */
    private static String fieldText(String text) {
        return text.replace("\\", "\\\\").replace("\"", "%22");
    }

    /** A field argument; a name with spaces or quotes is quoted to stay one argument. */
    private static String fieldArgument(String name, boolean always) {
        return always || name.chars().anyMatch(c -> NetChar.isWhiteSpace((char) c) || c == '"' || c == '\\')
                ? "\"" + name.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" : name;
    }

    @SuppressWarnings("try") // the scope only marks the blocks as compact
    private void note(Footnote note, ParagraphStyle style) {
        out.append('{');
        runProperties(out, resolved(style));
        out.append("\\super\\chftn}{\\footnote").append(note.kind() == NoteKind.ENDNOTE ? "\\ftnalt\n" : "\n");

        // A note's paragraphs are not in the table or list around its reference.
        int outerDepth = tableDepth;
        boolean outerBody = inBody;
        int outerEnd = lastParagraphEnd;
        tableDepth = 0;
        inBody = false;
        pendingBreak = null;
        boolean marked = false;
        try (ParagraphSpacing.Scope compact = spacing.enterCompact()) {
            for (Block block : note.blocks()) {
                if (!marked && block instanceof Paragraph paragraph) {
                    // The note's own number starts its first paragraph.
                    noteParagraph(styleOf(paragraph), paragraph.inlines());
                    marked = true;
                } else {
                    block(block, available(document.sections().get(0)));
                }
            }
            if (!marked) {
                noteParagraph(ParagraphStyle.DEFAULT, List.of());
            }
        }

        // A break left at the end of the note has no paragraph after it in the note; it must not move into the text.
        tableDepth = outerDepth;
        inBody = outerBody;
        lastParagraphEnd = outerEnd;
        pendingBreak = null;
        if (!pendingShapes.isEmpty()) {
            report("a text box at the end of a note");
            pendingShapes.clear();
        }
        out.append('}');
    }

    /**
     * A text box as Word writes it: a shape group with its position, wrap, fill and outline, and its blocks in \shptxt.
     * The RTF reader reads it back as a floating text box.
     */
    private void shape(com.maganati.reglet.DrawingShape shape, com.maganati.reglet.PositionedArea area) {
        // An item of a positioned area is placed in the area, and the area by its own anchors and wrap.
        int left = twips(shape.offsetX() != null ? shape.offsetX() : Length.ZERO)
                + (area == null || area.offsetX() == null ? 0 : twips(area.offsetX()));
        int top = twips(shape.offsetY() != null ? shape.offsetY() : Length.ZERO)
                + (area == null || area.offsetY() == null ? 0 : twips(area.offsetY()));
        com.maganati.reglet.HorizontalAnchor horizontal = area != null ? area.horizontalRelativeTo() : shape.horizontalRelativeTo();
        com.maganati.reglet.VerticalAnchor vertical = area != null ? area.verticalRelativeTo() : shape.verticalRelativeTo();
        ImageWrap wrap = area == null ? shape.wrap() : area.wrap() == ImageWrap.NONE ? ImageWrap.TOP_AND_BOTTOM : area.wrap();
        out.append("{\\shp{\\*\\shpinst\\shpleft").append(left).append("\\shptop").append(top)
                .append("\\shpright").append(left + twips(shape.width())).append("\\shpbottom").append(top + twips(shape.height()))
                .append(switch (horizontal) {
                    case PAGE -> "\\shpbxpage";
                    case MARGIN -> "\\shpbxmargin";
                    case null, default -> "\\shpbxcolumn";
                })
                .append(switch (vertical) {
                    case PAGE -> "\\shpbypage";
                    case MARGIN -> "\\shpbymargin";
                    case null, default -> "\\shpbypara";
                })
                .append("\\shpwr").append(switch (wrap) {
                    case TOP_AND_BOTTOM -> 1;
                    case THROUGH -> 4;
                    case BEHIND, IN_FRONT -> 3;
                    case null, default -> 2;
                })
                .append("\\shpfblwtxt").append(wrap == ImageWrap.BEHIND ? 1 : 0);
        boolean aligned = area == null
                ? shape.horizontalAlignment() != null || shape.verticalAlignment() != null
                : area.horizontalAlignment() != null || area.verticalAlignment() != null;
        if (aligned) {
            notice("the alignment of a text box is written as its offset.");
        }
        shapeProperty("shapeType", 202);
        shapeProperty("fFilled", shape.fill() == null ? 0 : 1);
        if (shape.fill() != null) {
            shapeProperty("fillColor", bgr(shape.fill()));
        }
        shapeProperty("fLine", shape.outline() == null ? 0 : 1);
        if (shape.outline() != null) {
            shapeProperty("lineColor", bgr(shape.outline()));
            shapeProperty("lineWidth", Math.round(shape.outlineWidth().points() * 12700));
        }
        if (shape.textInsets() != null) {
            shapeProperty("dxTextLeft", Math.round(shape.textInsets().left().points() * 12700));
            shapeProperty("dyTextTop", Math.round(shape.textInsets().top().points() * 12700));
            shapeProperty("dxTextRight", Math.round(shape.textInsets().right().points() * 12700));
            shapeProperty("dyTextBottom", Math.round(shape.textInsets().bottom().points() * 12700));
        }
        if (shape.growsWithText()) {
            shapeProperty("fFitShapeToText", 1);
        }
        out.append("{\\shptxt ");

        // The box's paragraphs are not in the table or list around its anchor; a list in it starts at the top level.
        int outerDepth = tableDepth;
        boolean outerBody = inBody;
        int outerEnd = lastParagraphEnd;
        String outerBreak = pendingBreak;
        int outerListLevel = listLevel;
        tableDepth = 0;
        pendingBreak = null;
        listLevel = 0;
        blocks(shape.content(), shape.width().points());
        flushBreak();
        listLevel = outerListLevel;
        tableDepth = outerDepth;
        inBody = outerBody;
        lastParagraphEnd = outerEnd;
        pendingBreak = outerBreak;
        out.append("}}}");
    }

    /** Colours are 0x00BBGGRR. */
    private static int bgr(Color color) {
        return color.red() | (color.green() << 8) | (color.blue() << 16);
    }

    private void shapeProperty(String name, long value) {
        out.append("{\\sp{\\sn ").append(name).append("}{\\sv ").append(value).append("}}");
    }

    private void noteParagraph(ParagraphStyle style, List<Inline> inlines) {
        TextRun mark = resolved(style);
        out.append("\\pard\\plain");
        paragraphProperties(out, style, true);
        out.append('{');
        runProperties(out, mark);
        out.append("\\super\\chftn}{");
        runProperties(out, mark);
        out.append(" }");
        inlines(inlines, style);
        out.append("\\par\n");
    }

    private void commentStart(Comment comment, ParagraphStyle style) {
        if (!inBody || !bodyMarks.contains(comment)) {
            report("a comment outside the body text");
            return;
        }
        out.append("{\\*\\atrfstart ").append(comment.id()).append('}');
        if (comments.endedIds().contains(comment.id())) {
            openComments.put(comment.id(), comment);
        } else {
            annotation(comment, style);
        }
    }

    /** The end of a commented range and the annotation with its replies, each one in its own group. */
    private void annotation(Comment comment, ParagraphStyle style) {
        out.append("{\\*\\atrfend ").append(comment.id()).append('}');
        TextRun mark = resolved(style);
        List<Comment> thread = new ArrayList<>(List.of(comment));
        thread.addAll(comment.replies());
        for (Comment each : thread) {
            out.append("{\\*\\atnid ").append(escape(each.initials() != null ? each.initials() : initials(each.author()))).append('}');
            out.append("{\\*\\atnauthor ").append(escape(each.author())).append("}{");
            runProperties(out, mark);
            out.append("\\chatn}{\\*\\annotation");
            if (each == comment) {
                out.append("{\\*\\atnref ").append(comment.id()).append('}');
            }
            if (each.date() != null) {
                out.append("{\\*\\atndate ").append(dttm(each.date())).append('}');
            }
            for (String text : each.paragraphs()) {
                out.append("\\pard\\plain{\\chatn}").append(escape(text)).append("\\par");
            }
            out.append('}');
        }
        if (!comment.replies().isEmpty() || comment.resolved()) {
            notice("comment replies are written as comments of their own, a resolved state is not kept.");
        }
    }

    private static String initials(String author) {
        StringBuilder initials = new StringBuilder();
        for (String part : author.split(" ")) {
            if (!part.isEmpty()) {
                int first = part.codePointAt(0);
                initials.appendCodePoint(first >= 0xD800 && first <= 0xDFFF ? 0xFFFD : first);
            }
        }
        return initials.toString();
    }

    /** The packed date and time of Word's binary format (DTTM), which RTF uses for revisions and comments. */
    private static long dttm(OffsetDateTime value) {
        OffsetDateTime date = value.withOffsetSameInstant(ZoneOffset.UTC);
        return date.getMinute() | (long) date.getHour() << 6 | (long) date.getDayOfMonth() << 11 | (long) date.getMonthValue() << 16 | (long) (date.getYear() - 1900) << 20
                | (long) (date.getDayOfWeek().getValue() % 7) << 29;
    }

    // ---- pictures ----

    private void picture(ImageBlock given) {
        ImageGuard.check(given, options.limits());
        ImageBlock image = given;
        if (image.mediaType() == ImageMediaType.SVG) {
            image = image.rasterFallback();
            if (image == null) {
                report("an SVG image without a raster fallback");
                return;
            }
        }
        if (image.wrap() != ImageWrap.NONE) {
            notice("a floating image is written in line.");
        }
        if (image.crop() != null) {
            report("image cropping");
        }
        ImageLayout.Size size = ImageLayout.resolve(image);
        byte[] data = image.rawData();
        ImageMetadata pixels = ImageMetadataReader.read(data, image.mediaType());
        out.append("{\\pict").append(image.mediaType() == ImageMediaType.JPEG ? "\\jpegblip" : "\\pngblip").append("\\picw").append(pixels.pixelWidth()).append("\\pich").append(pixels.pixelHeight())
                .append("\\picwgoal").append(twips(size.width())).append("\\pichgoal").append(twips(size.height())).append('\n');
        HexFormat hex = HexFormat.of().withUpperCase();
        for (int offset = 0; offset < data.length; offset += 64) {
            out.append(hex.formatHex(data, offset, Math.min(offset + 64, data.length))).append('\n');
        }
        out.append('}');
    }

    // ---- lists ----

    @SuppressWarnings("try") // the scope only marks the list's paragraphs as compact
    private void list(ListBlock list, double available) {
        NumberingDefinition definition = numbering.definition(list);
        Integer known = listIndex.get(definition.name());
        if (known == null) {
            lists.add(definition);
            listIndex.put(definition.name(), lists.size());
        }
        int index = known != null ? known : lists.size();
        int level = Math.max(list.nestingLevel(), listLevel + 1);
        int ilvl = Math.clamp(level - 1, 0, NumberingDefinition.MAX_LEVELS - 1);
        NumberingLevel spec = definition.levels().get(ilvl);
        int parent = listLevel;
        listLevel = level;
        try (ParagraphSpacing.Scope scope = spacing.enterList(list)) {
            for (ListItem item : list.items()) {
                boolean marked = false;
                for (Block block : item.blocks()) {
                    if (!marked && block instanceof Paragraph paragraph) {
                        ParagraphStyle style = listStyle(styleOf(paragraph), spec, ilvl, true);
                        paragraph(style, paragraph.inlines(), spacing.isCompact(paragraph), marker(definition, index, ilvl));
                        marked = true;
                    } else if (!marked && block instanceof Heading heading) {
                        paragraph(listStyle(headingStyle(heading.style(), heading.level()), spec, ilvl, true), heading.inlines(), false, marker(definition, index, ilvl),
                                heading.level().value() - 1, null, null);
                        marked = true;
                    } else if (block instanceof Paragraph continuation) {
                        // Further paragraphs of the item line up with its text.
                        paragraph(listStyle(styleOf(continuation), spec, ilvl, false), continuation.inlines(), spacing.isCompact(continuation), null);
                    } else {
                        block(block, available);
                    }
                }

                // An item that only holds nested lists (as Word writes deeper ODT levels) has no number of its own, as in
                // DOCX and PDF: an empty numbered paragraph would count and shift the later numbers.
                if (!marked && !(!item.blocks().isEmpty() && item.blocks().stream().allMatch(ListBlock.class::isInstance))) {
                    paragraph(listStyle(ParagraphStyle.DEFAULT, spec, ilvl, true), List.of(), true, marker(definition, index, ilvl));
                }
            }
        }
        listLevel = parent;
    }

    private Marker marker(NumberingDefinition definition, int index, int level) {
        return new Marker(index, level, counters.next(definition, level, bulletText(level)), definition.levels().get(level));
    }

    /**
     * The indents of an item's paragraph at its level ({@link ListIndents}): the numbered one takes the level's
     * first-line indent unless it has its own; further paragraphs line up with the item's text.
     */
    private static ParagraphStyle listStyle(ParagraphStyle style, NumberingLevel spec, int level, boolean hanging) {
        return style.withLeftIndent(Length.fromPoints(ListIndents.itemLeft(spec, level, style)))
                .withFirstLineIndent(hanging ? Length.fromPoints(ListIndents.itemFirstLine(spec, style)) : style.firstLineIndent());
    }

    /**
     * A numbered level's \leveltext and \levelnumbers: the pattern's %1 to %9 become the characters 0 to 8, and
     * \levelnumbers gives where each stands (the length character being 0).
     */
    private static String levelText(String pattern) {
        StringBuilder text = new StringBuilder();
        StringBuilder numbers = new StringBuilder();
        int length = 0;
        for (int index = 0; index < pattern.length() && length < 255; index++) {
            char character = pattern.charAt(index);
            length++;
            if (character == '%' && index + 1 < pattern.length() && pattern.charAt(index + 1) >= '1' && pattern.charAt(index + 1) <= '9') {
                text.append("\\'0").append((char) (pattern.charAt(++index) - 1));
                numbers.append(hex(length));
            } else {
                text.append(escape(String.valueOf(character)));
            }
        }
        return "{\\leveltext" + hex(length) + text + ";}{\\levelnumbers" + numbers + ";}";
    }

    private static String hex(int value) {
        return "\\'" + HexFormat.of().toHexDigits((byte) value);
    }

    private static String bulletText(int level) {
        return level % 3 == 0 ? "•" : level % 3 == 1 ? "◦" : "▪";
    }

    // ---- tables ----

    @SuppressWarnings("try") // the scope only marks the cells' blocks as compact
    private void table(TableBlock table, double available) {
        int columns = TableLayout.logicalColumns(table);
        if (columns == 0) {
            return;
        }
        if (table.cornerRadius() != null && table.cornerRadius().points() > 0) {
            report("rounded table corners");
        }
        double left = table.leftIndent() != null ? table.leftIndent().points() : 0;
        double[] widths = TableLayout.resolveColumnWidthsWithPercent(table, columns, Math.max(1, available - left));
        int[] edges = new int[columns + 1];
        edges[0] = twips(left);
        for (int column = 0; column < columns; column++) {
            edges[column + 1] = edges[column] + Math.max(1, twips(widths[column]));
        }
        int[] remaining = new int[columns];
        int[] coveredSpans = new int[columns];

        // A list in a cell starts at the top level again, as in DOCX.
        int outerLevel = listLevel;
        listLevel = 0;
        tableDepth++;
        try (ParagraphSpacing.Scope compact = spacing.enterCompact()) {
            for (TableRow row : table.rows()) {
                Cancellation.check();
                row(table, row, edges, remaining, coveredSpans);
            }
        }
        tableDepth--;
        listLevel = outerLevel;
    }

    private void row(TableBlock table, TableRow row, int[] edges, int[] remaining, int[] coveredSpans) {
        int columns = edges.length - 1;
        TableLayout.Padding padding = TableLayout.cellPadding(table, null);
        int horizontal = twips(padding.horizontal());
        int vertical = twips(padding.vertical());
        StringBuilder definition = new StringBuilder("\\trowd\\trgaph").append(horizontal).append("\\trleft").append(edges[0]).append("\\trpaddl").append(horizontal).append("\\trpaddr").append(horizontal)
                .append("\\trpaddt").append(vertical).append("\\trpaddb").append(vertical).append("\\trpaddfl3\\trpaddfr3\\trpaddft3\\trpaddfb3");
        if (row.isHeader()) {
            definition.append("\\trhdr");
        }
        if (row.keepTogether()) {
            definition.append("\\trkeep");
        }
        if (row.height() != null) {
            definition.append("\\trrh").append(row.heightRule() == TableRowHeightRule.EXACTLY ? -twips(row.height()) : twips(row.height()));
        }
        if (table.autoFit()) {
            definition.append("\\trautofit1");
        }

        // The cells in grid order: a cell of the row, or the continuation of a cell above that spans rows.
        List<PlacedCell> cells = new ArrayList<>();
        int cellIndex = 0;
        int column = 0;
        while (column < columns) {
            TableCell cell = null;
            boolean continuation = remaining[column] > 0;
            int span;
            if (continuation) {
                span = Math.clamp(coveredSpans[column], 1, columns - column);
                for (int offset = 0; offset < span; offset++) {
                    remaining[column + offset] = Math.max(0, remaining[column + offset] - 1);
                }
                cellDefinition(definition, table, null, false, true);
            } else if (cellIndex >= row.cells().size()) {
                // A short row is filled with empty cells, as the other writers do.
                span = 1;
                cellDefinition(definition, table, null, false, false);
                cell = new TableCell("");
            } else {
                cell = row.cells().get(cellIndex++);
                span = Math.min(cell.columnSpan(), columns - column);
                if (cell.rowSpan() > 1) {
                    coveredSpans[column] = span;
                    for (int offset = 0; offset < span; offset++) {
                        remaining[column + offset] = cell.rowSpan() - 1;
                    }
                }
                cellDefinition(definition, table, cell, cell.rowSpan() > 1, false);
            }
            definition.append("\\cellx").append(edges[column + span]);
            cells.add(new PlacedCell(cell, (edges[column + span] - edges[column]) / 20.0));
            column += span;
        }
        if (tableDepth == 1) {
            out.append(definition).append('\n');
        }
        for (PlacedCell placed : cells) {
            TableCell cell = placed.cell();
            if (cell != null) {
                // A nested table fits the cell inside its padding.
                double inner = Math.max(1, placed.width() - 2 * TableLayout.cellPadding(table, cell).horizontal().points());
                for (Block block : cell.blocks()) {
                    block(block instanceof Paragraph paragraph ? new Paragraph(paragraph.inlines()).withStyle(TableLayout.cellParagraphStyle(styleOf(paragraph), cell)) : block, inner);
                }
            }
            endCell();
        }
        if (tableDepth == 1) {
            out.append("\\row\n");
        } else {
            out.append("{\\*\\nesttableprops").append(definition).append("\\nestrow}{\\nonesttables\\par}\n");
        }
    }

    /** Ends a cell: its last paragraph ends with the cell mark, or an empty paragraph does after a nested table. */
    private void endCell() {
        flushBreak();
        String end = "\\par\n";
        if (lastParagraphEnd == out.length() && out.length() >= end.length() && out.substring(out.length() - end.length()).equals(end)) {
            out.setLength(out.length() - end.length());
        } else {
            out.append("\\pard\\plain");
            inTable();
        }
        out.append(tableDepth > 1 ? "\\nestcell\n" : "\\cell\n");
        lastParagraphEnd = -1;
        afterTable = false;
    }

    private void cellDefinition(StringBuilder definition, TableBlock table, TableCell cell, boolean restart, boolean continuation) {
        definition.append(restart ? "\\clvmgf" : continuation ? "\\clvmrg" : "");
        if (cell != null) {
            definition.append(switch (cell.verticalAlignment()) {
                case CENTER -> "\\clvertalc";
                case BOTTOM -> "\\clvertalb";
                case TOP -> "\\clvertalt";
            });
        }
        ParagraphBorder own = table.border() != null ? table.border() : table.style() != null ? table.style().border() : null;
        ParagraphBorder grid = own != null ? own : new ParagraphBorder(BorderStyle.SINGLE, Typography.TABLE_BORDER_WIDTH, Color.BLACK);
        ParagraphBorders borders = cell != null && cell.borders() != null ? cell.borders() : ParagraphBorders.NONE;
        border(definition, "\\clbrdrt", borders.top() != null ? borders.top() : grid);
        border(definition, "\\clbrdrl", borders.left() != null ? borders.left() : grid);
        border(definition, "\\clbrdrb", borders.bottom() != null ? borders.bottom() : grid);
        border(definition, "\\clbrdrr", borders.right() != null ? borders.right() : grid);
        if (cell == null) {
            return;
        }
        if (cell.background() != null) {
            definition.append("\\clcbpat").append(colorIndex(cell.background()));
        }
        if (cell.padding() != null || cell.paddingHorizontal() != null || cell.paddingVertical() != null) {
            // Word reads \clpadl as the top and \clpadt as the left padding (and so does every reader that follows it).
            TableLayout.Padding padding = TableLayout.cellPadding(table, cell);
            int horizontal = twips(padding.horizontal());
            int vertical = twips(padding.vertical());
            definition.append("\\clpadt").append(horizontal).append("\\clpadft3\\clpadr").append(horizontal).append("\\clpadfr3")
                    .append("\\clpadl").append(vertical).append("\\clpadfl3\\clpadb").append(vertical).append("\\clpadfb3");
        }
    }

    // ---- shared ----

    private int fontIndex(String family) {
        Integer index = fonts.putIfAbsent(family, fonts.size());
        return index != null ? index : fonts.size() - 1;
    }

    private int colorIndex(Color color) {
        Integer index = colors.putIfAbsent(color, colors.size() + 1);
        return index != null ? index : colors.size();
    }

    private static void twip(StringBuilder output, String keyword, Length length) {
        if (length != null && length.points() != 0) {
            output.append(keyword).append(twips(length));
        }
    }

    private static int twips(Length length) {
        return twips(length.points());
    }

    private static int twips(double points) {
        return (int) Math.clamp(NetMath.round(points * 20), -31680, 31680);
    }

    private static int halfPoints(Length size) {
        return Math.max(1, (int) NetMath.round(size.points() * 2));
    }

    private void report(String what) {
        handler.reportOnce("RTF: " + what + " is not written.");
    }

    private void notice(String text) {
        handler.reportOnce("RTF: " + text);
    }

    /** A name in a font, style or author table, where a semicolon would end the entry. */
    private static String name(String name) {
        return escape(name.replace(';', ','));
    }

    /**
     * Text as RTF: the control characters escaped, tabs and line breaks as control words, everything outside ASCII as a
     * UTF-16 unit with {@code ?} for readers without Unicode.
     */
    static String escape(String text) {
        StringBuilder output = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            switch (character) {
                case '\\', '{', '}' -> output.append('\\').append(character);
                case '\t' -> output.append("\\tab ");
                case '\n', '\u2028' -> output.append("\\line ");
                case '\r' -> output.append(i + 1 < text.length() && text.charAt(i + 1) == '\n' ? "" : "\\line ");
                case '\u00A0' -> output.append("\\~");
                case '\u00AD' -> output.append("\\-");
                case '\u2011' -> output.append("\\_");
                default -> {
                    if (character >= 0x80) {
                        output.append("\\u").append((short) character).append('?');
                    } else if (character >= ' ') {
                        output.append(character);
                    }
                }
            }
        }
        return output.toString();
    }
}
