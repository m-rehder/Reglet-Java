package com.maganati.reglet.mcp;

import com.maganati.reglet.ParagraphBuilder;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.PortableDocumentBuilder;
import com.maganati.reglet.internal.NetChar;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the Markdown an agent writes into a Reglet document. A deliberate subset: headings ({@code #} to {@code ######}),
 * paragraphs (lines joined until a blank line), {@code **bold**}, {@code *italic*} and {@code `code`} in paragraphs,
 * bullet lists ({@code -}, {@code *}, {@code +}), numbered lists ({@code 1.}), pipe tables with a header row, and
 * {@code ---} as a page break. Anything else is kept as paragraph text.
 */
public final class MarkdownDocument {
    // .NET: \s and \d are Unicode and '.' stops only at \n.
    private static final int FLAGS = Pattern.UNICODE_CHARACTER_CLASS | Pattern.UNIX_LINES;
    private static final Pattern HEADING_LINE = Pattern.compile("^(#{1,6})\\s+(.*?)\\s*#*\\s*$", FLAGS);
    private static final Pattern BULLET_LINE = Pattern.compile("^\\s*[-*+]\\s+(.*)$", FLAGS);
    private static final Pattern NUMBERED_LINE = Pattern.compile("^\\s*\\d+[.)]\\s+(.*)$", FLAGS);
    private static final Pattern TABLE_SEPARATOR = Pattern.compile("^\\s*\\|?\\s*:?-{3,}:?\\s*(\\|\\s*:?-{3,}:?\\s*)*\\|?\\s*$", FLAGS);
    // Java has no repeated group names: bold and italic each get two groups.
    private static final Pattern EMPHASIS = Pattern.compile(
            "(\\*\\*(?<b1>.+?)\\*\\*|__(?<b2>.+?)__|\\*(?<i1>[^*\\s][^*]*?)\\*|_(?<i2>[^_\\s][^_]*?)_|`(?<code>[^`]+)`)", FLAGS);

    private MarkdownDocument() {}

    /** Builds a document from Markdown. */
    public static PortableDocument parse(String markdown, String title) {
        Objects.requireNonNull(markdown, "markdown");
        PortableDocumentBuilder builder = PortableDocument.create();
        if (!NetChar.isNullOrWhiteSpace(title)) {
            builder.metadata(title, null);
        }
        String[] lines = markdown.replace("\r\n", "\n").split("\n", -1);
        List<String> paragraph = new ArrayList<>();
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index];
            if (NetChar.isNullOrWhiteSpace(line)) {
                flush(builder, paragraph);
                continue;
            }
            Matcher heading = HEADING_LINE.matcher(line);
            if (heading.find()) {
                flush(builder, paragraph);
                builder.heading(plain(heading.group(2)), heading.group(1).length());
                continue;
            }
            String trimmed = DocumentText.trim(line);
            if (trimmed.equals("---") || trimmed.equals("***") || trimmed.equals("___")) {
                flush(builder, paragraph);
                builder.pageBreak();
                continue;
            }
            boolean bullet = BULLET_LINE.matcher(line).find();
            boolean numberedLine = NUMBERED_LINE.matcher(line).find();
            if (bullet || numberedLine) {
                flush(builder, paragraph);
                boolean numbered = numberedLine && !bullet;
                Pattern pattern = numbered ? NUMBERED_LINE : BULLET_LINE;
                List<String> items = new ArrayList<>();
                Matcher item;
                while (index < lines.length && (item = pattern.matcher(lines[index])).find()) {
                    items.add(plain(item.group(1)));
                    index++;
                }
                index--;
                if (numbered) {
                    builder.numberedList(items.toArray(String[]::new));
                } else {
                    builder.bulletList(items.toArray(String[]::new));
                }
                continue;
            }
            if (trimStart(line).startsWith("|") && index + 1 < lines.length && TABLE_SEPARATOR.matcher(lines[index + 1]).find()) {
                flush(builder, paragraph);
                String[] header = cells(line);
                List<String[]> rows = new ArrayList<>();
                index += 2;
                while (index < lines.length && trimStart(lines[index]).startsWith("|")) {
                    rows.add(cells(lines[index]));
                    index++;
                }
                index--;
                int columns = Math.max(header.length, rows.stream().mapToInt(row -> row.length).max().orElse(0));
                builder.table(table -> {
                    table.header(pad(header, columns));
                    for (String[] row : rows) {
                        table.row(pad(row, columns));
                    }
                });
                continue;
            }
            paragraph.add(line);
        }
        flush(builder, paragraph);
        return builder.build();
    }

    private static void flush(PortableDocumentBuilder builder, List<String> paragraph) {
        if (!paragraph.isEmpty()) {
            String text = String.join(" ", paragraph.stream().map(DocumentText::trim).toList());
            builder.paragraph(p -> addInlines(p, text));
            paragraph.clear();
        }
    }

    private static String[] cells(String line) {
        String trimmed = DocumentText.trim(line);
        if (trimmed.startsWith("|")) {
            trimmed = trimmed.substring(1);
        }
        if (trimmed.endsWith("|")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return Arrays.stream(trimmed.split("\\|", -1)).map(cell -> plain(DocumentText.trim(cell))).toArray(String[]::new);
    }

    private static String[] pad(String[] cells, int columns) {
        if (cells.length >= columns) {
            return cells;
        }
        String[] padded = Arrays.copyOf(cells, columns);
        Arrays.fill(padded, cells.length, columns, "");
        return padded;
    }

    private static String trimStart(String text) {
        int start = 0;
        while (start < text.length() && NetChar.isWhiteSpace(text.charAt(start))) {
            start++;
        }
        return text.substring(start);
    }

    /** The text without emphasis markers (for headings, list items and table cells). */
    private static String plain(String text) {
        return EMPHASIS.matcher(text).replaceAll(match -> Matcher.quoteReplacement(inner(match)));
    }

    private static String inner(MatchResult match) {
        for (String group : new String[] {"b1", "b2", "i1", "i2", "code"}) {
            if (match.group(group) != null) {
                return match.group(group);
            }
        }
        return "";
    }

    private static void addInlines(ParagraphBuilder paragraph, String text) {
        int position = 0;
        Matcher match = EMPHASIS.matcher(text);
        while (match.find()) {
            if (match.start() > position) {
                paragraph.text(text.substring(position, match.start()));
            }
            if (match.group("b1") != null || match.group("b2") != null) {
                paragraph.bold(inner(match));
            } else if (match.group("i1") != null || match.group("i2") != null) {
                paragraph.italic(inner(match));
            } else {
                paragraph.span(match.group("code"), false, false, false, null, null, "Courier");
            }
            position = match.end();
        }
        if (position < text.length()) {
            paragraph.text(text.substring(position));
        }
    }
}
