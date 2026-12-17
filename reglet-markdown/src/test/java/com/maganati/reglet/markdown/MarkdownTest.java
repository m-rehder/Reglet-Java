package com.maganati.reglet.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentFormatReader;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Inline;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.ListNumberFormat;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.TextStrikethrough;
import com.maganati.reglet.WriteResult;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Port of MarkdownChecks (ADR-0053): the CommonMark spec examples, GFM extensions, reading, writing, round trip, plain text. */
class MarkdownTest {
    private static final byte[] PNG = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg==");

    private static final String SAMPLE = """
            # Release *notes*

            Intro with **bold**, *italic*, ~~gone~~, `code`, a [link](https://example.com "T") and www.example.org.
            Second line with a hard break\\
            after it, and 5 * 3 = 15.

            > A quote
            > over two lines.

            1. first
            2. second
               - nested a
               - nested b
            3. third

            - [ ] open task
            - [x] done task

            ```csharp
            var x = 1; // **not bold**
            ```

            | Left | Center | Right |
            |:-----|:------:|------:|
            | a \\| b | `c` | **d** |

            ---

            After the page break.
            """;

    private static ReadResult read(String markdown) {
        return read(new MarkdownDocumentReader(), markdown.getBytes(StandardCharsets.UTF_8));
    }

    private static ReadResult read(DocumentFormatReader reader, byte[] bytes) {
        try {
            return reader.read(new ByteArrayInputStream(bytes));
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static List<Block> blocks(String markdown) {
        return read(markdown).document().sections().get(0).blocks();
    }

    private static String text(List<Inline> inlines) {
        return inlines.stream().map(inline -> inline instanceof TextRun run ? run.text() : inline instanceof Hyperlink link ? text(link.inlines()) : "").collect(Collectors.joining());
    }

    private static List<Inline> inlines(Block block) {
        return ((Paragraph) block).inlines();
    }

    private static List<String> links(List<Block> blocks) {
        return blocks.stream().filter(Paragraph.class::isInstance).flatMap(block -> inlines(block).stream()).filter(Hyperlink.class::isInstance).map(link -> ((Hyperlink) link).target()).toList();
    }

    private static PortableDocument document(Block... blocks) {
        return new PortableDocument(new DocumentMetadata(), new Section(List.of(blocks)));
    }

    private static String write(PortableDocument document) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try {
            new MarkdownDocumentWriter().write(document, output);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return output.toString(StandardCharsets.UTF_8);
    }

    private static boolean bold(TextRun run) {
        return Boolean.TRUE.equals(run.bold());
    }

    private static boolean italic(TextRun run) {
        return Boolean.TRUE.equals(run.italic());
    }

    /** The block structure and texts of a document, for comparing round trips. */
    private static String shape(List<Block> blocks, String indent) {
        StringBuilder output = new StringBuilder();
        for (Block block : blocks) {
            output.append(indent).append(block.getClass().getSimpleName());
            switch (block) {
                case Paragraph paragraph -> {
                    output.append(": ").append(text(paragraph.inlines()));
                    paragraph.inlines().stream().filter(TextRun.class::isInstance).map(TextRun.class::cast)
                            .forEach(run -> output.append(bold(run) ? "B" : "").append(italic(run) ? "I" : "").append(run.fontFamily() == null ? "" : "M"));
                }
                case Heading heading -> output.append(heading.level().value()).append(": ").append(text(heading.inlines()));
                case ListBlock list -> {
                    output.append('\n');
                    list.items().forEach(item -> output.append(shape(item.blocks(), indent + "  ")));
                }
                case TableBlock table -> {
                    output.append('\n');
                    table.rows().forEach(row -> row.cells().forEach(cell -> output.append(shape(cell.blocks(), indent + (row.isHeader() ? "  th " : "  td ") + cell.alignment() + " "))));
                }
                default -> { }
            }
            output.append('\n');
        }
        return output.toString();
    }

    private static String shape(PortableDocument document) {
        return shape(document.sections().get(0).blocks(), "");
    }

    private static String json(String literal) {
        return Pattern.compile("\\\\(u[0-9a-fA-F]{4}|.)").matcher(literal).replaceAll(match -> {
            String escape = match.group(1);
            return Matcher.quoteReplacement(switch (escape.charAt(0)) {
                case 'n' -> "\n";
                case 't' -> "\t";
                case 'r' -> "\r";
                case 'u' -> String.valueOf((char) Integer.parseInt(escape.substring(1), 16));
                default -> escape;
            });
        });
    }

    @Test
    void passesCommonMarkSpec() throws IOException {
        String spec;
        try (InputStream input = MarkdownTest.class.getResourceAsStream("/commonmark/spec-0.31.2.json")) {
            spec = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        String string = "\"((?:[^\"\\\\]|\\\\.)*+)\"";
        Matcher example = Pattern.compile("\"markdown\": " + string + ",\\s*\"html\": " + string + ",\\s*\"example\": ([0-9]+)").matcher(spec);
        int count = 0;
        while (example.find()) {
            count++;
            // Example 25 names character references that only HTML5 knows; they stay as written (ADR-0053).
            if (!example.group(3).equals("25")) {
                assertEquals(json(example.group(2)), MarkdownDocumentReader.toHtml(json(example.group(1)), false), "example " + example.group(3));
            }
        }
        assertEquals(652, count);
    }

    @Test
    void readsGfmExtensions() {
        // Tables: alignment, an escaped pipe (also in code), missing and surplus cells; a table needs as many header cells as delimiters.
        String table = MarkdownDocumentReader.toHtml("| a | b |\n|:-|-:|\n| `x\\|y` |\n| 1 | 2 | 3 |\n", false);
        assertTrue(table.contains("<th style=\"text-align:left\">a</th>") && table.contains("<td style=\"text-align:left\"><code>x|y</code></td>\n<td style=\"text-align:right\"></td>")
                && !table.contains("3"), table);
        assertFalse(MarkdownDocumentReader.toHtml("| a | b |\n| - |\n", false).contains("<table>"));
        assertTrue(MarkdownDocumentReader.toHtml("Intro\n| a |\n| - |\n| 1 |\n> next\n", false).contains("<p>Intro</p>\n<table>"));

        // Strikethrough with one or two tildes, not three.
        assertEquals("<p><del>a</del> <del>b</del> ~~~c~~~</p>\n", MarkdownDocumentReader.toHtml("~~a~~ ~b~ ~~~c~~~\n", false));

        // Extended autolinks with their trailing punctuation rules.
        assertEquals(List.of("http://www.commonmark.org/help", "https://a.example/x_(y)", "mailto:foo.bar@example.com"),
                links(blocks("See www.commonmark.org/help, https://a.example/x_(y)). Mail foo.bar@example.com. Not http://x or a@b.\n")));

        // Task list items.
        assertEquals(List.of("☐ open", "☑ done", "[x]not a task"),
                ((ListBlock) blocks("- [ ] open\n- [X] done\n- [x]not a task\n").get(0)).items().stream().map(item -> text(inlines(item.blocks().get(0)))).toList());
        assertEquals("[x] done", text(inlines(((ListBlock) blocks("- \\[x\\] done\n").get(0)).items().get(0).blocks().get(0))));

        // Only ASCII digits number a list.
        assertInstanceOf(Paragraph.class, blocks("1٢. x\n").get(0));
    }

    @Test
    void readsIntoTheModel() {
        ReadResult read = read(SAMPLE);
        List<Block> blocks = read.document().sections().get(0).blocks();
        assertEquals(9, blocks.size());
        assertTrue(read.warnings().isEmpty(), read.warnings().toString());
        Heading heading = (Heading) blocks.get(0);
        assertTrue(heading.level() == HeadingLevel.LEVEL1 && text(heading.inlines()).equals("Release notes") && heading.style().styleName().equals("Heading1"));

        List<TextRun> runs = inlines(blocks.get(1)).stream().filter(TextRun.class::isInstance).map(TextRun.class::cast).toList();
        assertTrue(runs.stream().anyMatch(run -> run.text().equals("bold") && bold(run)) && runs.stream().anyMatch(run -> run.text().equals("italic") && italic(run))
                && runs.stream().anyMatch(run -> run.text().equals("gone") && run.strikethrough() == TextStrikethrough.SINGLE)
                && runs.stream().anyMatch(run -> run.text().equals("code") && run.fontFamily().equals("Courier New")));
        assertEquals(List.of("https://example.com", "http://www.example.org"), links(blocks.subList(1, 2)));
        assertTrue(text(inlines(blocks.get(1))).contains("hard break\nafter it") && text(inlines(blocks.get(1))).contains("www.example.org. Second line"));

        Paragraph quote = (Paragraph) blocks.get(2);
        assertTrue(text(quote.inlines()).equals("A quote over two lines.") && quote.style().leftIndent().points() > 0);
        ListBlock numbered = (ListBlock) blocks.get(3);
        assertEquals(3, numbered.items().size());
        assertEquals(2, ((ListBlock) numbered.items().get(1).blocks().get(1)).items().size());
        assertEquals(ListKind.NUMBER, read.document().numbering().stream().filter(each -> each.name().equals(numbered.numberingName())).findFirst().orElseThrow().levels().get(0).kind());
        assertEquals("var x = 1; // **not bold**", text(inlines(blocks.get(5))));
        TableBlock table = (TableBlock) blocks.get(6);
        assertTrue(table.rows().size() == 2 && table.rows().get(0).isHeader() && table.rows().get(0).cells().get(1).alignment() == TextAlignment.CENTER
                && table.rows().get(1).cells().get(2).alignment() == TextAlignment.RIGHT);
        assertEquals("a | b", text(inlines(table.rows().get(1).cells().get(0).blocks().get(0))));
        assertInstanceOf(PageBreak.class, blocks.get(7));
    }

    @Test
    void isSafe() {
        List<Block> blocks = blocks("[x](javascript:alert(1)) <script>alert(2)</script> <a href=\"vbscript:x\">y</a>\n\n<script>\nalert(3)\n</script>\n\n![p](data:image/png;base64,"
                + Base64.getEncoder().encodeToString(PNG) + ")\n");
        assertEquals(List.of(), links(blocks));
        assertFalse(shape(blocks, "").contains("alert(2)") || shape(blocks, "").contains("alert(3)"), shape(blocks, ""));
        assertEquals(1, blocks.stream().filter(ImageBlock.class::isInstance).count());
    }

    @Test
    void writesAndRoundTrips() throws IOException {
        PortableDocument first = read(SAMPLE).document();
        String markdown = write(first);
        ReadResult second = read(markdown);
        assertTrue(second.warnings().isEmpty(), second.warnings().toString());
        assertEquals(markdown, write(second.document()));
        assertEquals(shape(first), shape(second.document()));
        for (String part : List.of("> A quote over two lines.", "- [x] done task", "| --- | :---: | ---: |", "```\nvar x = 1;", "\n---\n", "2. second\n   - nested a\n")) {
            assertTrue(markdown.contains(part), markdown);
        }

        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.of(
                new Paragraph(List.of(new TextRun("See"), new Footnote(new Paragraph(new TextRun("the note"))), new TextRun(" "), new TextRun("bold.").withBold(true), new TextRun("end"))),
                new ImageBlock(PNG, ImageMediaType.PNG).withAltText("dot"), new Paragraph(new TextRun("p").withBold(true).withItalic(true))))
                .withHeader(new HeaderFooter(new Paragraph(new TextRun("head")))));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        WriteResult result = new MarkdownDocumentWriter().write(document, output);
        String text = output.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("See[^1] <strong>bold.</strong>end") && text.contains("[^1]: the note") && text.contains("![dot](data:image/png;base64,") && text.contains("***p***"), text);
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("headers and footers")));
        output.reset();
        new MarkdownDocumentWriter().write(document, output, MarkdownWriteOptions.DEFAULT.withEmbedImages(false));
        assertFalse(output.toString(StandardCharsets.UTF_8).contains("data:"));
    }

    @Test
    void escapesText() {
        // Text that looks like Markdown stays text through writing and reading.
        for (String line : List.of("*not* _emphasis_ `code` [link](x) <b>tag</b> &copy; ~~no~~ \\ back", "# not a heading", "> not a quote", "- not a list", "1. not a list", "2) neither",
                "+ plus", "=== not a heading underline", "a|b", "    indented", "see www.example.com and a.b@example.com now")) {
            List<Block> read = blocks(write(document(new Paragraph(new TextRun(line)))));
            assertEquals("Paragraph: " + line.stripLeading() + "\n", shape(read, ""));
        }
        assertEquals("one\n# two\nthree", text(inlines(blocks(write(document(new Paragraph(new TextRun("one\n# two\nthree\n"))))).get(0))));

        // A lone carriage return ends a line: the text after it became a heading and a list.
        String breaks = write(document(new Paragraph(new TextRun("a\r# b\r- c")), new Heading(HeadingLevel.LEVEL2, new TextRun("d\r\re"))));
        assertEquals("Paragraph: a\n# b\n- c\nHeading2: d e\n", shape(blocks(breaks), "").replace("  ", " "));
        assertEquals(List.of("http://x/a%0Db"), links(blocks(write(document(new Paragraph(new Hyperlink("http://x/a\rb", "t")))))));
    }

    @Test
    void keepsAuditCases() {
        for (String markdown : List.of("- a\n  - b\n  1. c\n", "- a\n  - b\n    - c\n    1. d\n", "- a\n- b\n+ c\n", "1. x\n2. y\n3) z\n", "Look\\![link](http://x.com)\n", "# Issue \\#\n",
                "a \\| b\\\n\\|-\\|-\\|\n", "| h |\n| - |\n| `a\\\\|b` |\n", "[x](http://x/?a=1&amp;amp;b=2)\n", "a `   ` b\n", "- \\[x\\] not a task\n", "| a<br>b |\n|---|\n| c |\n",
                "x<strong><del>a</del></strong>y\n", "see www.example.com and a.b@example.com now\n")) {
            PortableDocument first = read(markdown).document();
            assertEquals(shape(first), shape(read(write(first)).document()), markdown);
        }
        assertEquals(2, blocks(write(read("- a\n- b\n+ c\n").document())).size());
        assertEquals(List.of("http://x.com"), links(blocks(write(read("Look\\![link](http://x.com)\n").document()))));
        assertEquals(List.of("http://x/?a=1&amp;b=2"), links(blocks(write(read("[x](http://x/?a=1&amp;amp;b=2)\n").document()))));
        assertTrue(shape(read("- a\n\n  ---\n\n  b\n").document()).contains("  PageBreak\n"), "a thematic break in an item is a page break in it");
        assertEquals("<p>aBI| bB| *c", "<p>" + inlines(blocks("***a* b** *c").get(0)).stream().map(inline -> (TextRun) inline).map(run -> run.text() + (bold(run) ? "B" : "") + (italic(run) ? "I" : "")).collect(Collectors.joining("|")));
        assertEquals("a _b c", text(inlines(blocks("*a __b_ c*").get(0))));
    }

    @Test
    void keepsTablesInCells() {
        TableBlock inner = new TableBlock(List.of(new TableRow(new TableCell("i1"), new TableCell("i2")), new TableRow(new TableCell("i3"), new TableCell("i4"))));
        TableBlock outer = new TableBlock(List.of(new TableRow(new TableCell("h1"), new TableCell("h2")).withHeader(true),
                new TableRow(new TableCell(List.of(new Paragraph(new TextRun("before|x")), inner, new Paragraph(new TextRun("after|y")))), new TableCell("last"))));
        TableBlock nested = (TableBlock) blocks(write(document(outer))).get(0);
        assertEquals(2, nested.rows().size());
        assertEquals(List.of("before|x i1 i2 i3 i4 after|y", "last"), nested.rows().get(1).cells().stream()
                .map(cell -> cell.blocks().stream().map(block -> text(inlines(block)).replace('\n', ' ')).collect(Collectors.joining(" "))).toList());

        // Code with a pipe in a cell is written as <code>, where Markdown still applies: a backslash escaped the tag.
        for (String code : List.of("x|y\\", "a|*b*", "ls | grep \\.txt", "a|<b>&amp;")) {
            TableBlock table = new TableBlock(List.of(new TableRow(new TableCell("h")).withHeader(true), new TableRow(new TableCell(new Paragraph(new TextRun(code).withFontFamily("Courier New"))))));
            List<Inline> back = inlines(((TableBlock) blocks(write(document(table))).get(0)).rows().get(1).cells().get(0).blocks().get(0));
            assertTrue(back.size() == 1 && ((TextRun) back.get(0)).text().equals(code) && ((TextRun) back.get(0)).fontFamily() != null, code);
        }
    }

    @Test
    void keepsAdjacentEmphasis() {
        // Italic, bold and both side by side: the markers of neighbours merged into runs that read as something else.
        for (int length = 2; length <= 4; length++) {
            for (int combination = 0; combination < 1 << (2 * length); combination++) {
                int bits = combination;
                int[] formats = IntStream.range(0, length).map(index -> bits >> (2 * index) & 3).toArray();
                if (IntStream.range(1, length).anyMatch(index -> formats[index] == formats[index - 1])) {
                    continue;
                }
                List<Inline> runs = new ArrayList<>();
                for (int index = 0; index < length; index++) {
                    runs.add(new TextRun(String.valueOf((char) ('a' + index))).withBold((formats[index] & 1) != 0).withItalic((formats[index] & 2) != 0));
                }
                String markdown = write(document(new Paragraph(runs)));
                List<Inline> read = inlines(blocks(markdown).get(0));
                assertEquals("abcd".substring(0, length), text(read), markdown);
                assertEquals(Arrays.toString(formats), Arrays.toString(read.stream().map(TextRun.class::cast)
                        .flatMapToInt(run -> run.text().chars().map(c -> (bold(run) ? 1 : 0) + (italic(run) ? 2 : 0))).toArray()), markdown);
            }
        }
    }

    private static String writeText(PortableDocument document) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        new TextDocumentWriter().write(document, output);
        return output.toString(StandardCharsets.UTF_8);
    }

    @Test
    void readsAndWritesPlainText() throws IOException {
        List<Block> blocks = read(new TextDocumentReader(), "first line\r\n\r\nthird\tline\fafter break\nlast".getBytes(StandardCharsets.UTF_8)).document().sections().get(0).blocks();
        assertEquals("Paragraph: first line\nParagraph: \nParagraph: third\tline\nPageBreak\nParagraph: after break\nParagraph: last\n", shape(blocks, ""));

        // Character sets: UTF-16 with a byte order mark, Windows-1252 without one (reported).
        ReadResult utf16 = read(new TextDocumentReader(), "\uFEFFGrüße".getBytes(StandardCharsets.UTF_16LE));
        assertTrue(shape(utf16.document()).equals("Paragraph: Grüße\n") && utf16.warnings().isEmpty());
        ReadResult ansi = read(new TextDocumentReader(), new byte[] {0x47, 0x72, (byte) 0xFC, (byte) 0xDF, 0x65, 0x20, (byte) 0x80, (byte) 0x81});
        assertTrue(shape(ansi.document()).equals("Paragraph: Grüße €\u0081\n") && ansi.warnings().size() == 1);

        // Writing: a line per paragraph, list markers, tab-separated cells, form feed.
        PortableDocument document = PortableDocument.create().heading("Title").paragraph("Body").bulletList("a", "b").numberedList("one")
                .table(table -> {
                    table.header("H1", "H2");
                    table.row("x", "y");
                }).pageBreak().paragraph("End").build();
        assertEquals("Title\nBody\n•\ta\n•\tb\n1.\tone\nH1\tH2\nx\ty\n\fEnd\n", writeText(document));

        // A list number follows its level's format and start, a nested list its own level, and a later list of the same definition continues.
        NumberingLevel number = new NumberingLevel().withKind(ListKind.NUMBER);
        NumberingDefinition steps = new NumberingDefinition("steps", List.of(number.withStart(5), number.withFormat(ListNumberFormat.LOWER_LETTER)));
        NumberingDefinition roman = new NumberingDefinition("roman", List.of(number.withFormat(ListNumberFormat.UPPER_ROMAN)));
        assertEquals("5.\ta\n\ta.\tsub\n6.\tb\nI.\tx\nII.\ty\n", writeText(document(
                new ListBlock("steps", List.of(new ListItem(List.of(new Paragraph(new TextRun("a")), new ListBlock("steps", List.of(new ListItem(new Paragraph(new TextRun("sub"))))))))),
                new ListBlock("steps", List.of(new ListItem(new Paragraph(new TextRun("b"))))),
                new ListBlock("roman", List.of(new ListItem(new Paragraph(new TextRun("x"))), new ListItem(new Paragraph(new TextRun("y")))))).withNumbering(List.of(steps, roman))));
    }

    @Test
    void keepsTheLimits() {
        // A wide header over many short rows would be filled up cell by cell, and so would many tables of an allowed size.
        String wide = "|" + "a|".repeat(5000) + "\n|" + "-|".repeat(5000) + "\n" + "x\n".repeat(100_000);
        String many = ("|" + "a|".repeat(1000) + "\n|" + "-|".repeat(1000) + "\n" + "x\n".repeat(98) + "\n").repeat(12);
        for (String tables : List.of(wide, many)) {
            assertTrue(assertThrows(DocumentValidationException.class, () -> read(tables)).getMessage().contains("too many cells"));
        }
        assertThrows(DocumentValidationException.class, () -> read(new TextDocumentReader(), new byte[12_000_000]));
    }

    @Test
    void staysFastOnHostileInput() {
        // Inputs that make naive Markdown parsers quadratic or deep (cmark's pathological tests).
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("nested brackets", "[".repeat(200_000) + "a" + "]".repeat(200_000));
        cases.put("unclosed brackets", "[a](".repeat(180_000));
        cases.put("emphasis openers", "*a _b ".repeat(180_000));
        cases.put("backtick runs", IntStream.rangeClosed(1, 2_000).mapToObj(n -> "`".repeat(n % 300 + 1) + "x").collect(Collectors.joining()));
        cases.put("link reference chain", "[a]: /b\n".repeat(80_000) + "[a] ".repeat(80_000));
        cases.put("nested quotes", ">".repeat(200) + " deep");
        cases.put("nested lists", IntStream.range(0, 200).mapToObj(n -> " ".repeat(n * 2) + "- x\n").collect(Collectors.joining()));
        cases.put("html tags", "<a b=\"c\" ".repeat(80_000));
        cases.put("one tag of many attributes", "<a" + " b=\"c\"".repeat(80_000) + ">");
        cases.put("long title", "[a](b \"" + "c".repeat(400_000) + "\")");
        cases.put("tildes", "~a ~~b ".repeat(180_000));
        cases.put("autolinks", "www.a.b_c( ".repeat(80_000));
        cases.put("deep emphasis", "*a ".repeat(180_000) + "a* ".repeat(180_000));
        cases.put("long delimiter run", "*".repeat(60_000) + "a* ".repeat(60_000));
        cases.put("deep links", "[".repeat(180_000) + "a" + "](b)".repeat(180_000));
        cases.put("autolinks with underscores", "www.a.com__________".repeat(40_000));
        cases.put("autolink closing parentheses", "www.a.com/" + ")".repeat(400_000));
        cases.put("many [ before links", "[".repeat(80_000) + "[a](b)".repeat(80_000));
        cases.put("delimiter-like lines", "a\n" + ":-\n".repeat(80_000));
        cases.put("unclosed declarations", "x" + "<!A ".repeat(80_000));
        cases.put("unclosed comments", "x" + "<!-- ".repeat(80_000) + ">");
        cases.put("tags before one >", "<a ".repeat(80_000) + ">");
        cases.put("blank lines in an html block", "<!--\n" + "\n".repeat(60_000) + "x\n");
        cases.put("table rows", "| a | b |\n| - | - |\n" + "| 1 | 2 |\n".repeat(80_000));
        cases.forEach((name, markdown) -> assertTimeout(Duration.ofSeconds(8), () -> {
            try {
                read(markdown);
            } catch (DocumentValidationException limit) {
                // A limit is a clean answer too.
            }
        }, name));
    }

    @Test
    void rejectsMalformedInputCleanly() {
        Random random = new Random(53);
        byte[] seed = SAMPLE.getBytes(StandardCharsets.UTF_8);
        for (int round = 0; round < 300; round++) {
            byte[] bytes = seed.clone();
            for (int change = random.nextInt(20); change >= 0; change--) {
                bytes[random.nextInt(bytes.length)] = (byte) random.nextInt(256);
            }
            for (DocumentFormatReader reader : List.of(new MarkdownDocumentReader(), new TextDocumentReader())) {
                try {
                    write(read(reader, bytes).document());
                } catch (DocumentValidationException refused) {
                    // The only exception a damaged file may give.
                }
            }
        }
    }
}
