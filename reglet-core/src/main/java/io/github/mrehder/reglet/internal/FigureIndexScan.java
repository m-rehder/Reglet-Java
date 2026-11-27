package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.AlphabeticalIndex;
import io.github.mrehder.reglet.Block;
import io.github.mrehder.reglet.Field;
import io.github.mrehder.reglet.Heading;
import io.github.mrehder.reglet.Hyperlink;
import io.github.mrehder.reglet.IndexEntry;
import io.github.mrehder.reglet.Inline;
import io.github.mrehder.reglet.InvalidXmlCharacterBehavior;
import io.github.mrehder.reglet.ListBlock;
import io.github.mrehder.reglet.ListItem;
import io.github.mrehder.reglet.Paragraph;
import io.github.mrehder.reglet.PortableDocument;
import io.github.mrehder.reglet.Section;
import io.github.mrehder.reglet.TableBlock;
import io.github.mrehder.reglet.TableCell;
import io.github.mrehder.reglet.TableOfFigures;
import io.github.mrehder.reglet.TableRow;
import io.github.mrehder.reglet.TextRun;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Finds the captions of a {@link TableOfFigures} and the marks of an {@link AlphabeticalIndex}. Internal API. */
public final class FigureIndexScan {
    /** A caption paragraph: its label, its text, the paragraph itself and its {@code SEQ} field. */
    public record Caption(String label, String text, Paragraph paragraph, Field sequence) {}

    /** A {@code SEQ} field with its label. */
    public record Sequence(Field field, String label) {}

    /** An index entry: main entry and optional sub entry. */
    public record Entry(String text, String subText) {}

    private FigureIndexScan() {}

    /** The label of the first {@code SEQ} field of a paragraph, or null for another paragraph. */
    public static String labelOf(Paragraph paragraph) {
        Sequence sequence = sequenceOf(paragraph);
        return sequence == null ? null : sequence.label();
    }

    /** The first {@code SEQ} field of a paragraph with its label, or null. */
    public static Sequence sequenceOf(Paragraph paragraph) {
        for (Inline inline : paragraph.inlines()) {
            if (inline instanceof Field field) {
                List<String> parts = NetText.splitWhitespace(field.instruction());
                if (parts.size() >= 2 && parts.get(0).equalsIgnoreCase("SEQ") && !parts.get(1).startsWith("\\")) {
                    return new Sequence(field, NetText.trim(parts.get(1), '"'));
                }
            }
        }
        return null;
    }

    /** The text of a caption: the runs and the results of its fields. */
    public static String captionText(Paragraph paragraph) {
        StringBuilder text = new StringBuilder();
        append(text, paragraph.inlines());
        return NetText.trim(text.toString());
    }

    /** The captions of one label in document order, also inside lists and table cells. */
    public static List<Caption> captions(PortableDocument document, String label) {
        return captions(document.sections().stream().map(Section::blocks).toList(), label);
    }

    /** The captions of one label in several block groups. */
    public static List<Caption> captions(List<List<Block>> groups, String label) {
        List<Caption> result = new ArrayList<>();
        for (List<Block> blocks : groups) {
            walk(blocks, paragraph -> {
                Sequence found = sequenceOf(paragraph);
                if (found != null && found.label().equalsIgnoreCase(label)) {
                    String text = captionText(paragraph);
                    if (!text.isEmpty()) {
                        result.add(new Caption(found.label(), text, paragraph, found.field()));
                    }
                }
            }, null);
        }
        return result;
    }

    /** The distinct index entries (main entry and sub entry) in index order. */
    public static List<Entry> entries(PortableDocument document) {
        return entries(document.sections().stream().map(Section::blocks).toList());
    }

    /** The distinct index entries of several block groups in index order. */
    public static List<Entry> entries(List<List<Block>> groups) {
        Set<Entry> entries = new HashSet<>();
        for (List<Block> blocks : groups) {
            walk(blocks, paragraph -> collectEntries(paragraph.inlines(), entries), heading -> collectEntries(heading.inlines(), entries));
        }
        Comparator<String> ordinalNullsFirst = Comparator.nullsFirst(Comparator.naturalOrder());
        return entries.stream()
            .sorted(Comparator.comparing((Entry entry) -> sortKey(entry.text()))
                .thenComparing(entry -> entry.subText() == null ? "" : sortKey(entry.subText()))
                .thenComparing(Entry::text)
                .thenComparing(Entry::subText, ordinalNullsFirst))
            .toList();
    }

    /** The labels of all captions in the blocks. */
    public static List<String> captionLabels(List<Block> blocks) {
        List<String> labels = new ArrayList<>();
        walk(blocks, paragraph -> {
            String label = labelOf(paragraph);
            if (label != null) {
                labels.add(label);
            }
        }, null);
        return labels;
    }

    /** All index marks of the body in document order (a repeated entry appears each time). */
    public static List<IndexEntry> marks(PortableDocument document) {
        List<IndexEntry> marks = new ArrayList<>();
        for (Section section : document.sections()) {
            walk(section.blocks(), paragraph -> collectMarks(paragraph.inlines(), marks), heading -> collectMarks(heading.inlines(), marks));
        }
        return marks;
    }

    private static void collectMarks(List<Inline> inlines, List<IndexEntry> marks) {
        for (Inline inline : inlines) {
            if (inline instanceof IndexEntry entry) {
                marks.add(entry);
            } else if (inline instanceof Hyperlink hyperlink) {
                collectMarks(hyperlink.inlines(), marks);
            }
        }
    }

    /** Whether the document has a block that needs the scan (a table of figures or an index). */
    public static boolean hasListBlock(PortableDocument document) {
        boolean[] found = {false};
        for (Section section : document.sections()) {
            walkBlocks(section.blocks(), block -> found[0] |= block instanceof TableOfFigures || block instanceof AlphabeticalIndex);
        }
        return found[0];
    }

    /** The sort key of an entry: without accents and case, so "Ångström" sorts with "A". */
    public static String sortKey(String text) {
        // An unpaired surrogate would break the normalization; it sorts as U+FFFD.
        String decomposed = Normalizer.normalize(XmlText.clean(text, InvalidXmlCharacterBehavior.REPLACE), Normalizer.Form.NFD);
        StringBuilder key = new StringBuilder(decomposed.length());
        for (int i = 0; i < decomposed.length(); i++) {
            char character = decomposed.charAt(i);
            if (Character.getType(character) != Character.NON_SPACING_MARK) {
                key.append(Character.toUpperCase(character));
            }
        }
        return key.toString();
    }

    /** The letter under which an entry is listed ("#" for a digit or a symbol). */
    public static String groupOf(String text) {
        String key = sortKey(text);
        return !key.isEmpty() && Character.isLetter(key.charAt(0)) ? key.substring(0, 1) : "#";
    }

    private static void collectEntries(List<Inline> inlines, Set<Entry> entries) {
        for (Inline inline : inlines) {
            if (inline instanceof IndexEntry entry) {
                entries.add(new Entry(entry.text(), entry.subText()));
            } else if (inline instanceof Hyperlink hyperlink) {
                collectEntries(hyperlink.inlines(), entries);
            }
        }
    }

    private static void append(StringBuilder text, List<Inline> inlines) {
        for (Inline inline : inlines) {
            if (inline instanceof TextRun run && !Boolean.TRUE.equals(run.hidden())) {
                text.append(run.text());
            } else if (inline instanceof Field field) {
                if (field.result() != null) {
                    text.append(field.result());
                }
            } else if (inline instanceof Hyperlink hyperlink) {
                append(text, hyperlink.inlines());
            }
        }
    }

    private static void walk(List<Block> blocks, Consumer<Paragraph> paragraph, Consumer<Heading> heading) {
        walkBlocks(blocks, block -> {
            if (block instanceof Paragraph item) {
                paragraph.accept(item);
            } else if (block instanceof Heading title && heading != null) {
                heading.accept(title);
            }
        });
    }

    private static void walkBlocks(List<Block> blocks, Consumer<Block> visit) {
        for (Block block : blocks) {
            visit.accept(block);
            if (block instanceof ListBlock list) {
                for (ListItem item : list.items()) {
                    walkBlocks(item.blocks(), visit);
                }
            } else if (block instanceof TableBlock table) {
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        walkBlocks(cell.blocks(), visit);
                    }
                }
            }
        }
    }
}
