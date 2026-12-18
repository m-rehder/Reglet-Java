package com.maganati.reglet.odt;

import com.maganati.reglet.Block;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.CharacterStyle;
import com.maganati.reglet.Color;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Inline;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableOfContents;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.TextUnderlineStyle;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.RunFormat;
import com.maganati.reglet.internal.RunFormatResolver;
import com.maganati.reglet.internal.ShapeGroup;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Collects and deduplicates the automatic text styles of a document. */
final class OdtAutomaticStyles {
    private OdtAutomaticStyles() {}

    /** A run with the paragraph style it lives in and the run formatting that style already gives. */
    private record RunEntry(TextRun run, ParagraphStyle style, RunFormat baseFormat) {}

    static Map<OdtTextStyleKey, String> collect(PortableDocument document, int nameStart) {
        List<Block> blocks = new ArrayList<>();
        for (Section section : document.sections()) {
            blocks.addAll(section.blocks());
        }
        return collect(blocks, "T", nameStart, document.characterStyles(), document.defaults().fontSize().points());
    }

    /**
     * Collects the text styles of the blocks; names are {@code prefix} plus a counter. The runs are resolved like the
     * writer does (ADR-0010), so span styles and text agree.
     */
    static Map<OdtTextStyleKey, String> collect(List<Block> blocks, String prefix, int nameStart, List<CharacterStyle> characterStyles,
            double defaultFontSize) {
        Map<OdtTextStyleKey, String> styles = new LinkedHashMap<>();
        for (RunEntry entry : enumerateTextRuns(blocks)) {
            TextRun run = entry.run();
            ParagraphStyle style = entry.style();
            boolean plain = run.characterStyleName() == null && (style == null || !RunFormat.hasFormatting(style));
            TextRun resolved = plain ? run
                    : RunFormatResolver.resolve(run, style, RunFormatResolver.find(characterStyles != null ? characterStyles : List.of(), run.characterStyleName()));
            TextRun effective = plain ? run
                    : RunFormat.of(resolved).difference(entry.baseFormat()).toRun(run.text(), run.characterStyleName());
            // ODF states the baseline shift as a percentage of the font size. The run itself may inherit the size from
            // its paragraph style or the document defaults, so the resolved size is used instead of assuming 11 pt.
            double fontSize = resolved.fontSize() != null ? resolved.fontSize().points() : defaultFontSize;
            OdtTextStyleKey key = keyOf(effective, fontSize);
            if (key != null && !styles.containsKey(key)) {
                styles.put(key, prefix + (nameStart + styles.size() + 1));
            }
        }
        return styles;
    }

    /**
     * Whether the document sets a text highlight and a text background with different colors on the same text. ODF
     * has one {@code fo:background-color}, so the writer can only keep one of them.
     */
    static boolean hasDistinctHighlightAndBackground(PortableDocument document) {
        for (ParagraphStyle style : document.styles()) {
            if (distinct(style.highlight(), style.textBackground())) {
                return true;
            }
        }

        for (CharacterStyle style : document.characterStyles()) {
            if (distinct(style.highlight(), style.background())) {
                return true;
            }
        }

        for (List<Block> blocks : blockGroups(document)) {
            for (RunEntry entry : enumerateTextRuns(blocks)) {
                TextRun resolved = RunFormatResolver.resolve(entry.run(), entry.style(),
                        RunFormatResolver.find(document.characterStyles(), entry.run().characterStyleName()));
                if (distinct(resolved.highlight(), resolved.background())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean distinct(Color highlight, Color background) {
        return highlight != null && background != null && !highlight.equals(background);
    }

    private static List<List<Block>> blockGroups(PortableDocument document) {
        List<List<Block>> groups = new ArrayList<>();
        for (Section section : document.sections()) {
            groups.add(section.blocks());
            for (HeaderFooter band : OdtBands.of(section)) {
                groups.add(band.blocks());
            }
        }
        return groups;
    }

    /**
     * The automatic text style of a run: its direct formatting (ADR-0010). A property the run does not set is not part
     * of the style, so the paragraph style or the named character style applies.
     */
    static OdtTextStyleKey keyOf(TextRun run, Double effectiveFontSize) {
        TextUnderlineStyle underline = run.underlineStyle() != null ? run.underlineStyle()
                : run.underline() == null ? null : run.underline() ? TextUnderlineStyle.SINGLE : TextUnderlineStyle.NONE;

        if (run.bold() == null && run.italic() == null && underline == null
                && run.strikethrough() == null && run.baseline() == null
                && run.position() == null && run.allCaps() == null && run.smallCaps() == null && run.effects() == null
                && run.background() == null && run.highlight() == null && run.kerning() == null
                && run.characterSpacing() == null && run.horizontalScaling() == null
                && run.underlineColor() == null
                && run.hidden() == null && run.border() == null
                && run.fontFamily() == null && run.eastAsianFontFamily() == null && run.fontSize() == null && run.color() == null
                && run.characterStyleName() == null) {
            return null;
        }

        Double position = null;
        if (run.position() != null) {
            // ODT specifies the baseline shift in percent of the font size, the model absolute.
            double size = run.fontSize() != null ? run.fontSize().points() : effectiveFontSize != null ? effectiveFontSize : 11.0;
            position = run.position().points() / size * 100.0;
        }
        Color background = run.highlight() != null ? run.highlight() : run.background();
        return new OdtTextStyleKey(
                run.bold(),
                run.italic(),
                underline,
                run.underlineColor() != null ? run.underlineColor().toString() : null,
                run.strikethrough(),
                run.baseline(),
                position,
                run.allCaps(),
                run.smallCaps(),
                run.effects(),
                background != null ? background.toString() : null,
                run.kerning() == null ? null : Boolean.TRUE,
                run.characterSpacing() != null ? run.characterSpacing().points() : null,
                run.horizontalScaling(),
                run.fontFamily(),
                run.eastAsianFontFamily(),
                run.fontSize() != null ? run.fontSize().points() : null,
                run.color() != null ? run.color().toString() : null,
                run.hidden(),
                borderText(run.border()),
                run.characterStyleName());
    }

    static String borderText(ParagraphBorder border) {
        if (border == null || border.style() == BorderStyle.NONE) {
            return null;
        }
        return NetFormat.fixed(border.width().points(), 2) + "pt " + OdtTableCellStyles.borderStyleValue(border.style()) + " " + border.color();
    }

    private static List<RunEntry> enumerateTextRuns(List<Block> blocks) {
        List<RunEntry> result = new ArrayList<>();
        collectRuns(blocks, result);
        return result;
    }

    private static void collectRuns(List<Block> blocks, List<RunEntry> result) {
        for (Block block : blocks) {
            if (block instanceof Paragraph paragraph) {
                RunFormat base = RunFormat.hasFormatting(paragraph.style()) ? RunFormat.of(paragraph.style()) : RunFormat.EMPTY;
                for (Inline inline : paragraph.inlines()) {
                    if (inline instanceof TextRun run) {
                        result.add(new RunEntry(run, paragraph.style(), base));
                    }
                }
            } else if (block instanceof Heading heading) {
                for (Inline inline : heading.inlines()) {
                    if (inline instanceof TextRun run) {
                        result.add(new RunEntry(run, heading.style(), RunFormat.EMPTY));
                    }
                }
            } else if (block instanceof ListBlock list) {
                for (ListItem item : list.items()) {
                    collectRuns(item.blocks(), result);
                }
            } else if (block instanceof DrawingShape shape) {
                if (shape.content() != null) {
                    collectRuns(shape.content(), result);
                }
            } else if (block instanceof ShapeGroup diagram) {
                collectRuns(OdtDiagrams.content(diagram), result);
            } else if (block instanceof TableOfContents toc && toc.entries() != null) {
                collectRuns(List.copyOf(toc.entries()), result);
            } else if (block instanceof TableBlock table) {
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        collectRuns(cell.blocks(), result);
                    }
                }
            }
        }
    }
}
