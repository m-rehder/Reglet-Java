package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.Block;
import io.github.mrehder.reglet.DocumentStatistics;
import io.github.mrehder.reglet.Footnote;
import io.github.mrehder.reglet.HeaderFooter;
import io.github.mrehder.reglet.Heading;
import io.github.mrehder.reglet.Hyperlink;
import io.github.mrehder.reglet.ImageBlock;
import io.github.mrehder.reglet.Inline;
import io.github.mrehder.reglet.ListBlock;
import io.github.mrehder.reglet.ListItem;
import io.github.mrehder.reglet.Paragraph;
import io.github.mrehder.reglet.PortableDocument;
import io.github.mrehder.reglet.Section;
import io.github.mrehder.reglet.TableBlock;
import io.github.mrehder.reglet.TableCell;
import io.github.mrehder.reglet.TableRow;
import io.github.mrehder.reglet.TextRun;
import java.util.Arrays;
import java.util.List;

/** Computes the content statistics of a document (phase AE, AE02). Internal API. */
public final class DocumentMetrics {
    private DocumentMetrics() {}

    private static final class Counts {
        int sections;
        int blocks;
        int paragraphs;
        int headings;
        int lists;
        int listItems;
        int tables;
        int tableRows;
        int tableCells;
        int images;
        int words;
        int characters;
    }

    public static DocumentStatistics collect(PortableDocument document) {
        Counts counts = new Counts();
        for (Section section : document.sections()) {
            counts.sections++;
            walk(section.blocks(), counts);
            for (HeaderFooter band : Arrays.asList(section.header(), section.footer(), section.firstHeader(),
                section.firstFooter(), section.evenHeader(), section.evenFooter())) {
                if (band != null) {
                    walk(band.blocks(), counts);
                }
            }
        }
        return new DocumentStatistics(counts.sections, counts.blocks, counts.paragraphs, counts.headings, counts.lists,
            counts.listItems, counts.tables, counts.tableRows, counts.tableCells, counts.images, counts.words, counts.characters);
    }

    private static void walk(List<Block> blocks, Counts counts) {
        for (Block block : blocks) {
            counts.blocks++;
            if (block instanceof Paragraph paragraph) {
                counts.paragraphs++;
                inlines(paragraph.inlines(), counts);
            } else if (block instanceof Heading heading) {
                counts.headings++;
                inlines(heading.inlines(), counts);
            } else if (block instanceof ListBlock list) {
                counts.lists++;
                for (ListItem item : list.items()) {
                    counts.listItems++;
                    walk(item.blocks(), counts);
                }
            } else if (block instanceof TableBlock table) {
                counts.tables++;
                for (TableRow row : table.rows()) {
                    counts.tableRows++;
                    for (TableCell cell : row.cells()) {
                        counts.tableCells++;
                        walk(cell.blocks(), counts);
                    }
                }
            } else if (block instanceof ImageBlock) {
                counts.images++;
            }
        }
    }

    private static void inlines(List<Inline> inlines, Counts counts) {
        for (Inline inline : inlines) {
            if (inline instanceof TextRun run) {
                countText(run.text(), counts);
            } else if (inline instanceof Hyperlink hyperlink) {
                inlines(hyperlink.inlines(), counts);
            } else if (inline instanceof Footnote note) {
                walk(note.blocks(), counts);
            }
        }
    }

    private static void countText(String text, Counts counts) {
        counts.characters += text.length();
        boolean inWord = false;
        for (int i = 0; i < text.length(); i++) {
            if (NetChar.isWhiteSpace(text.charAt(i))) {
                inWord = false;
            } else if (!inWord) {
                counts.words++;
                inWord = true;
            }
        }
    }
}
