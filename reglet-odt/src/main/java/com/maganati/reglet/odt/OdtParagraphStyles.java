package com.maganati.reglet.odt;

import com.maganati.reglet.Block;
import com.maganati.reglet.CharacterStyle;
import com.maganati.reglet.Comment;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.Heading;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableOfContents;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.internal.HeadingScan;
import com.maganati.reglet.internal.ParagraphSpacing;
import com.maganati.reglet.internal.ParagraphStyleResolver;
import com.maganati.reglet.internal.ShapeGroup;
import com.maganati.reglet.internal.TableLayout;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Automatic ODT paragraph styles. The same {@link ParagraphSpacing} state is used when collecting and when writing so
 * that both passes recognize compact paragraphs (lists, table cells).
 */
final class OdtParagraphStyles {
    private final Map<OdtParagraphKey, String> names;

    /** Planned page and section breaks. */
    final OdtBreakPlan breaks;
    /** Automatic cell, row and table styles (table features Y01–Y04). */
    final OdtTableCellStyles cellStyles;
    /** The headings of the document (for a table of contents). */
    final List<HeadingScan.Entry> headings;
    /** The document font size used when a style states a baseline shift but no font size of its own. */
    final double defaultFontSize;
    /** The block groups of the document, for the captions and index entries of a list block. */
    List<List<Block>> groups = List.of();
    /** The named paragraph styles of the document (ADR-0011). */
    List<ParagraphStyle> styles = List.of();
    /** The named paragraph styles as they were read (ADR-0011). */
    List<ParagraphStyle> sourceStyles = List.of();
    /** State for the write pass. */
    final ParagraphSpacing spacing = new ParagraphSpacing();
    /** In headers/footers, page breaks cannot be represented; they are reported in advance and skipped. */
    boolean suppressPageBreaks;
    /** Whether the styles belong to headers and footers; a band carries no note (LibreOffice drops one there). */
    boolean inBand;
    /** The named character styles of the document (ADR-0010). */
    List<CharacterStyle> characterStyles = List.of();
    /** The names of the bookmarks that have an explicit end (a range, OF-C03). */
    Set<String> bookmarkRanges = Set.of();
    /** The comments of the body (ADR-0026) with their annotation names. */
    final Map<Comment, String> commentNames = new IdentityHashMap<>();
    /** The model ids of the comments that have an explicit end; the others are points. */
    Set<Integer> commentEnded = Set.of();
    /** The comments whose range is open: model id → comment. */
    final Map<Integer, Comment> openComments = new HashMap<>();
    /** The plan for the tracked changes of the body (ADR-0027); null in a band, where there are none. */
    OdtRevisions.Plan revisions;
    /** The registered images, for the inline images a paragraph writes. */
    Map<ImageBlock, OdtImageResource> images;

    private int footnoteIndex;
    private int endnoteIndex;

    private OdtParagraphStyles(Map<OdtParagraphKey, String> names, OdtBreakPlan breaks, OdtTableCellStyles cellStyles,
            List<HeadingScan.Entry> headings, double defaultFontSize) {
        this.names = names;
        this.breaks = breaks;
        this.cellStyles = cellStyles;
        this.headings = headings;
        this.defaultFontSize = defaultFontSize;
    }

    /** Returns the next footnote citation number. */
    int nextFootnoteIndex() {
        return ++footnoteIndex;
    }

    /** Returns the next endnote citation number. */
    int nextEndnoteIndex() {
        return ++endnoteIndex;
    }

    Map<OdtParagraphKey, String> entries() {
        return names;
    }

    String name(ParagraphStyle style, boolean compact, OdtBreak pageBreak) {
        return name(style, compact, pageBreak, false, false);
    }

    /** The automatic style name, or null. */
    String name(ParagraphStyle style, boolean compact, OdtBreak pageBreak, boolean referenceOnly, boolean forceStyle) {
        return referenceOnly ? null : names.get(new OdtParagraphKey(style, compact, pageBreak, false, forceStyle));
    }

    /** The style a paragraph is written with, whether it only references its named style and whether it needs its own style. */
    record Resolved(ParagraphStyle style, boolean referenceOnly, boolean forceStyle) {}

    /**
     * The style a paragraph is written with and whether it only references its named style (ADR-0011). A
     * reference-only paragraph keeps the named style; a direct formatting change gets an automatic style built from the
     * resolved formatting.
     */
    static Resolved resolve(Paragraph paragraph, List<ParagraphStyle> styles, List<ParagraphStyle> sourceStyles) {
        ParagraphStyleResolver.Resolution resolution = ParagraphStyleResolver.tryResolve(paragraph.style(), paragraph.sourceStyleBase(), styles, sourceStyles);
        if (resolution == null) {
            return new Resolved(paragraph.style(), false, false);
        }
        boolean referenceOnly = !ParagraphStyleResolver.hasDirectFormatting(resolution.effective(), resolution.inheritedBase());
        return new Resolved(resolution.effective(), referenceOnly, !referenceOnly);
    }

    static OdtParagraphStyles collect(PortableDocument document, int nameStart, int cellStart, int rowStart, int tableStart, int tableBreakStart) {
        List<List<Block>> groups = new ArrayList<>();
        for (Section section : document.sections()) {
            groups.add(section.blocks());
        }
        return collect(groups, "P", false, OdtBreakPlan.create(document, tableBreakStart), nameStart, cellStart, rowStart, tableStart,
                document.defaults().fontSize().points(), document.styles(), document.sourceStyles());
    }

    /**
     * Collects the paragraph styles of several block groups. Headers/footers ({@code bands}) are compact and suppress
     * page breaks.
     */
    static OdtParagraphStyles collect(List<List<Block>> groups, String prefix, boolean bands, OdtBreakPlan breaks, int nameStart, int cellStart,
            int rowStart, int tableStart, double defaultFontSize, List<ParagraphStyle> styles, List<ParagraphStyle> sourceStyles) {
        OdtBreakPlan plan = breaks != null ? breaks : OdtBreakPlan.EMPTY;
        Map<OdtParagraphKey, String> names = new LinkedHashMap<>();
        ParagraphSpacing spacing = new ParagraphSpacing();
        for (List<Block> blocks : groups) {
            ParagraphSpacing.Scope compact = bands ? spacing.enterCompact() : null;
            List<OdtParagraphKey> keys = new ArrayList<>();
            enumerate(blocks, spacing, plan, styles, sourceStyles, keys);
            for (OdtParagraphKey key : keys) {
                if (!key.referenceOnly() && (key.forceStyle() || hasDirectFormatting(key)) && !names.containsKey(key)) {
                    names.put(key, prefix + (nameStart + names.size() + 1));
                }
            }
            if (compact != null) {
                compact.close();
            }
        }

        OdtTableCellStyles cellStyles = OdtTableCellStyles.collect(groups, plan, cellStart, rowStart, tableStart);
        List<HeadingScan.Entry> headings = HeadingScan.collect(groups, 6);
        OdtParagraphStyles result = new OdtParagraphStyles(names, plan, cellStyles, headings, defaultFontSize);
        result.suppressPageBreaks = bands;
        result.inBand = bands;
        result.groups = List.copyOf(groups);
        result.styles = styles != null ? styles : List.of();
        result.sourceStyles = sourceStyles != null ? sourceStyles : List.of();
        return result;
    }

    private static boolean hasDirectFormatting(OdtParagraphKey key) {
        ParagraphStyle style = key.style();
        return !key.referenceOnly()
                && (style.alignment() != null
                || style.spaceBefore() != null
                || style.spaceAfter() != null
                || style.leftIndent() != null
                || style.rightIndent() != null
                || style.firstLineIndent() != null
                || style.lineSpacing() != null
                || style.borders() != null
                || style.background() != null
                || style.keepWithNext() != null
                || style.keepTogether() != null
                || style.widowControl() != null
                || style.eastAsianLatinSpacing() != null
                || style.eastAsianDigitSpacing() != null
                || style.pageBreakBefore() != null
                || style.tabStops() != null
                || style.rightToLeft() != null
                || key.compact()
                || key.pageBreak() != null);
    }

    @SuppressWarnings("try") // the scope only restores the spacing rule on close
    private static void enumerate(List<Block> blocks, ParagraphSpacing spacing, OdtBreakPlan breaks, List<ParagraphStyle> styles,
            List<ParagraphStyle> sourceStyles, List<OdtParagraphKey> keys) {
        for (Block block : blocks) {
            if (block instanceof Paragraph paragraph) {
                Resolved resolved = resolve(paragraph, styles, sourceStyles);
                keys.add(new OdtParagraphKey(resolved.style(), spacing.isCompact(paragraph), breaks.breakBefore(paragraph),
                        resolved.referenceOnly(), resolved.forceStyle()));
            } else if (block instanceof Heading heading) {
                keys.add(new OdtParagraphKey(heading.style(), false, breaks.breakBefore(heading)));
            } else if (block instanceof ImageBlock image) {
                OdtBreak imageBreak = breaks.breakBefore(image);
                if (imageBreak != null) {
                    keys.add(new OdtParagraphKey(ParagraphStyle.DEFAULT, false, imageBreak));
                }
            } else if (block instanceof ListBlock list) {
                try (ParagraphSpacing.Scope scope = spacing.enterList(list)) {
                    for (ListItem item : list.items()) {
                        enumerate(item.blocks(), spacing, breaks, styles, sourceStyles, keys);
                    }
                }
            } else if (block instanceof DrawingShape shape) {
                if (shape.content() != null) {
                    try (ParagraphSpacing.Scope scope = spacing.enterCompact()) {
                        enumerate(shape.content(), spacing, breaks, styles, sourceStyles, keys);
                    }
                }
            } else if (block instanceof ShapeGroup diagram) {
                try (ParagraphSpacing.Scope scope = spacing.enterCompact()) {
                    enumerate(OdtDiagrams.content(diagram), spacing, breaks, styles, sourceStyles, keys);
                }
            } else if (block instanceof TableOfContents toc && toc.entries() != null) {
                enumerate(List.copyOf(toc.entries()), spacing, breaks, styles, sourceStyles, keys);
            } else if (block instanceof TableBlock table) {
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        try (ParagraphSpacing.Scope scope = spacing.enterCompact()) {
                            for (Block cellBlock : cell.blocks()) {
                                if (cellBlock instanceof Paragraph paragraph) {
                                    // As in the writer: the cell alignment applies to direct paragraphs.
                                    Resolved resolved = resolve(paragraph, styles, sourceStyles);
                                    ParagraphStyle cellStyle = TableLayout.cellParagraphStyle(resolved.style(), cell);
                                    boolean same = Objects.equals(cellStyle, resolved.style());
                                    keys.add(new OdtParagraphKey(cellStyle, true, breaks.breakBefore(paragraph),
                                            resolved.referenceOnly() && same, resolved.forceStyle() || !same));
                                } else if (cellBlock instanceof Heading heading) {
                                    keys.add(new OdtParagraphKey(TableLayout.cellParagraphStyle(heading.style(), cell), false, breaks.breakBefore(heading)));
                                } else {
                                    enumerate(List.of(cellBlock), spacing, breaks, styles, sourceStyles, keys);
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
