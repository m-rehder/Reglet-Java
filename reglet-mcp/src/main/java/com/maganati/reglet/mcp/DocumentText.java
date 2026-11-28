package com.maganati.reglet.mcp;

import com.maganati.reglet.Block;
import com.maganati.reglet.ColumnBreak;
import com.maganati.reglet.Heading;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.Inline;
import com.maganati.reglet.InlineImage;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.internal.NetChar;
import java.util.ArrayList;
import java.util.List;

/**
 * A document as Markdown-like text for an agent to read: headings with {@code #}, paragraphs, lists with {@code -}, tables
 * as pipe tables, and a bracketed note for content that has no text (pictures, charts, …).
 */
public final class DocumentText {
    private DocumentText() {}

    /** The text of the document, cut at {@code maxCharacters} with a note. */
    public static String of(PortableDocument document, int maxCharacters) {
        StringBuilder text = new StringBuilder();
        for (Section section : document.sections()) {
            blocks(section.blocks(), text, 0);
        }
        String result = trimEnd(text.toString());
        return result.length() <= maxCharacters ? result
                : result.substring(0, maxCharacters) + "\n\n[… cut at " + maxCharacters + " of " + result.length() + " characters]";
    }

    private static void blocks(List<Block> blocks, StringBuilder text, int depth) {
        if (depth > 32) {
            return;
        }
        for (Block block : blocks) {
            switch (block) {
                case Heading heading -> text.append("#".repeat(heading.level().value())).append(' ').append(inlines(heading.inlines())).append("\n\n");
                case Paragraph paragraph -> {
                    String line = inlines(paragraph.inlines());
                    if (!line.isEmpty()) {
                        text.append(line).append("\n\n");
                    }
                }
                case ListBlock list -> {
                    for (ListItem item : list.items()) {
                        StringBuilder inner = new StringBuilder();
                        blocks(item.blocks(), inner, depth + 1);
                        List<String> lines = lines(inner.toString());
                        for (int index = 0; index < lines.size(); index++) {
                            text.append(" ".repeat(2 * (list.nestingLevel() - 1))).append(index == 0 ? "- " : "  ").append(lines.get(index)).append('\n');
                        }
                    }
                    text.append('\n');
                }
                case TableBlock table -> {
                    boolean first = true;
                    for (TableRow row : table.rows()) {
                        List<String> cells = new ArrayList<>();
                        for (TableCell cell : row.cells()) {
                            StringBuilder inner = new StringBuilder();
                            blocks(cell.blocks(), inner, depth + 1);
                            cells.add(String.join(" ", lines(inner.toString())).replace("|", "\\|"));
                        }
                        text.append("| ").append(String.join(" | ", cells)).append(" |\n");
                        if (first) {
                            text.append('|').append(" --- |".repeat(cells.size())).append('\n');
                            first = false;
                        }
                    }
                    text.append('\n');
                }
                case PageBreak ignored -> text.append("---\n\n");
                case ImageBlock image -> text.append("[picture").append(image.altText() == null || image.altText().isEmpty() ? "" : ": " + image.altText()).append("]\n\n");
                case ColumnBreak ignored -> { }
                default -> text.append('[').append(block.getClass().getSimpleName()).append("]\n\n");
            }
        }
    }

    private static String inlines(List<Inline> inlines) {
        StringBuilder text = new StringBuilder();
        for (Inline inline : inlines) {
            switch (inline) {
                case TextRun run -> text.append(run.text());
                case Hyperlink link -> text.append(inlines(link.inlines()));
                case InlineImage ignored -> text.append("[picture]");
                default -> { }
            }
        }
        return trim(text.toString().replace("\n", " "));
    }

    /** Split('\n', RemoveEmptyEntries | TrimEntries). */
    private static List<String> lines(String text) {
        List<String> result = new ArrayList<>();
        for (String line : text.split("\n", -1)) {
            String trimmed = trim(line);
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return result;
    }

    /** string.Trim(): char.IsWhiteSpace at both ends. */
    static String trim(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && NetChar.isWhiteSpace(text.charAt(start))) {
            start++;
        }
        while (end > start && NetChar.isWhiteSpace(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(start, end);
    }

    static String trimEnd(String text) {
        int end = text.length();
        while (end > 0 && NetChar.isWhiteSpace(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }
}
