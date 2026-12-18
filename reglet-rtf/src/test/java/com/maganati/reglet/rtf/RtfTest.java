package com.maganati.reglet.rtf;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.*;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * Port of RtfChecks and RtfReadChecks (the parts with LibreOffice and TextEdit stay in C#); the whole of both classes is
 * compared with .NET on RTF, DOCX and ODT files, see PORTING.md.
 */
class RtfTest {
    private static final String UNICODE = "Grüße – Ελληνικά 日本語 😀";
    private static final byte[] PNG = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==");
    private static final String HEX = HexFormat.of().withUpperCase().formatHex(PNG);

    private static Length pt(double points) {
        return Length.fromPoints(points);
    }

    private static Paragraph p(String text) {
        return new Paragraph(new TextRun(text));
    }

    private static PortableDocument document(Block... blocks) {
        return new PortableDocument(new DocumentMetadata(), new Section(List.of(blocks)));
    }

    private static ReadResult read(byte[] rtf) {
        try {
            return new RtfDocumentReader().read(new ByteArrayInputStream(rtf));
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static ReadResult read(String rtf) {
        return read(rtf.getBytes(StandardCharsets.ISO_8859_1));
    }

    private static List<Block> blocks(String rtf) {
        return read(rtf).document().sections().get(0).blocks();
    }

    private static List<Inline> inlines(String rtf) {
        return ((Paragraph) blocks(rtf).get(0)).inlines();
    }

    private static String write(PortableDocument document) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        new RtfDocumentWriter().write(document, output);
        return output.toString(StandardCharsets.ISO_8859_1);
    }

    private static <T> List<T> of(List<?> values, Class<T> type) {
        return values.stream().filter(type::isInstance).map(type::cast).toList();
    }

    private static <T> T one(List<?> values, Class<T> type) {
        List<T> found = of(values, type);
        assertEquals(1, found.size(), type.getSimpleName() + " in " + values);
        return found.get(0);
    }

    private static String text(List<Inline> inlines) {
        return inlines.stream().map(inline -> inline instanceof TextRun run ? run.text() : inline instanceof Hyperlink link ? text(link.inlines()) : "").collect(Collectors.joining());
    }

    private static String text(Block block) {
        return block instanceof Paragraph paragraph ? text(paragraph.inlines()) : block instanceof Heading heading ? text(heading.inlines()) : "";
    }

    private static List<String> kinds(List<?> values) {
        return values.stream().map(value -> value.getClass().getSimpleName()).toList();
    }

    private static boolean warned(List<String> warnings, String part) {
        return warnings.stream().anyMatch(warning -> warning.contains(part));
    }

    /** A document with every kind of content the writer maps. */
    private static PortableDocument sample() {
        TableBlock nested = new TableBlock(List.of(new TableRow(new TableCell("inner 1"), new TableCell("inner 2"))));
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell("Head A"), new TableCell("Head B"), new TableCell("Head C")).withHeader(true),
                new TableRow(new TableCell("wide").withColumnSpan(2).withBackground(Color.fromHex("#FFEE88")), new TableCell("tall").withRowSpan(2)),
                new TableRow(new TableCell("c1"), new TableCell(List.of(p("with nested"), nested)))));
        Section first = new Section(List.of(new Heading(HeadingLevel.LEVEL1, new TextRun("Report title")),
                new Paragraph(List.of(new TextRun("Plain, "), new TextRun("bold").withBold(true), new TextRun(", "), new TextRun("italic").withItalic(true), new TextRun(", "),
                        new TextRun("red 14pt").withColor(Color.fromHex("#CC0000")).withFontSize(pt(14)), new TextRun(", "), new TextRun("mono").withFontFamily("Courier New"),
                        new TextRun(" x"), new TextRun("2").withBaseline(TextBaseline.SUPERSCRIPT), new TextRun(" " + UNICODE + "\tafter tab\nnext line")))
                        .withStyle(ParagraphStyle.DEFAULT.withAlignment(TextAlignment.JUSTIFY).withLeftIndent(pt(18))),
                new Paragraph(List.of(new TextRun("See "), new Hyperlink("https://example.com/a?b=1", "the site"), new TextRun(" and the note"), new Footnote(p("The footnote text.")),
                        new TextRun(". "), new Bookmark("target"), new TextRun("Marked"), new BookmarkEnd("target"), new TextRun(" on page "), new PageRefField("target"), new TextRun("."))),
                new ListBlock("Numbers", List.of(new ListItem(p("first")), new ListItem(List.of(p("second"), new ListBlock("Bullets", List.of(new ListItem(p("sub bullet")))))),
                        new ListItem(p("third")))),
                table,
                new ImageBlock(PNG, ImageMediaType.PNG).withWidth(pt(80)).withHeight(pt(40)),
                new Paragraph(List.of(new TextRun("Reviewed "), new Comment(1, "Ann Example", "Check this."), new TextRun("text"), new CommentEnd(1), new TextRun(" "),
                        new TrackedChange(2, TrackedChangeKind.INSERTION, "Bob").withDate(OffsetDateTime.of(2026, 12, 6, 10, 30, 0, 0, ZoneOffset.UTC)), new TextRun("added"),
                        new TrackedChangeEnd(2), new TrackedChange(3, TrackedChangeKind.DELETION, "Bob"), new TextRun("removed"), new TrackedChangeEnd(3))),
                new PageBreak(), p("After the page break")))
                .withPageSize(PageSize.A4).withMargins(new PageMargins(Length.fromCentimeters(2)))
                .withHeader(new HeaderFooter(new Paragraph(List.of(new TextRun("Header page "), new PageNumberField())))).withFooter(new HeaderFooter(p("Footer text")));
        Section second = new Section(p("Landscape section")).withPageSize(PageSize.A4).withOrientation(PageOrientation.LANDSCAPE);
        return new PortableDocument(new DocumentMetadata().withTitle("RTF sample").withAuthor("Reglet"), List.of(first, second)).withNumbering(List.of(
                new NumberingDefinition("Numbers", List.of(new NumberingLevel().withKind(ListKind.NUMBER), new NumberingLevel().withKind(ListKind.BULLET))),
                new NumberingDefinition("Bullets", List.of(new NumberingLevel().withKind(ListKind.BULLET)))));
    }

    @Test
    void escapesText() {
        assertEquals("a\\\\b\\{c\\}", RtfBuilder.escape("a\\b{c}"));
        assertEquals("\\u252?", RtfBuilder.escape("ü"));
        assertEquals("\\u-10179?\\u-8704?", RtfBuilder.escape("😀"), "a surrogate pair as two signed units");
        assertEquals("a\\tab b\\line c\\line d", RtfBuilder.escape("a\tb\r\nc\nd"));
        assertEquals("\\~\\-\\_", RtfBuilder.escape("\u00A0\u00AD\u2011\u0001"));
    }

    @Test
    void writesWellFormedRtf() throws IOException {
        String rtf = write(sample());
        assertTrue(rtf.startsWith("{\\rtf1\\ansi\\ansicpg1252\\deff0\\uc1"));
        assertTrue(rtf.chars().allMatch(character -> character < 0x80), "ASCII only");
        int depth = 0;
        for (int i = 0; i < rtf.length(); i++) {
            char character = rtf.charAt(i);
            if (character == '\\') {
                i++;
                continue;
            }
            depth += character == '{' ? 1 : character == '}' ? -1 : 0;
            assertTrue(depth > 0 || i >= rtf.length() - 2, "the groups close only at the end: " + i);
        }
        assertEquals(0, depth);
        for (String keyword : List.of("{\\fonttbl{\\f0", "\\f1\\fnil\\fcharset0 Courier New;", "{\\colortbl;", "{\\stylesheet", "heading 1;", "{\\*\\listtable", "\\ls1\\ilvl0", "{\\listtext",
                "\\ilvl1", "\\trowd", "\\clvmgf", "\\clvmrg", "\\trhdr", "\\nestcell", "\\nestrow", "\\row", "{\\pict\\pngblip",
                "{\\field{\\*\\fldinst HYPERLINK \"https://example.com/a?b=1\"}", "{\\*\\bkmkstart target}", "PAGEREF target \\\\h", "{\\footnote", "{\\*\\atrfstart 1}", "{\\*\\annotation",
                "\\revised", "\\deleted", "{\\*\\revtbl{Unknown;}{Bob;}}", "\\page ", "\\sect", "\\lndscpsxn", "{\\header", "{\\footer", "{\\*\\fldinst PAGE}", "{\\title RTF sample}", "\\qj",
                "\\li360", "\\super", "\\u26085?")) {
            assertTrue(rtf.contains(keyword), "missing " + keyword);
        }
        assertFalse(rtf.contains("\\par\n\\cell"), "a cell's last paragraph ends with \\cell");
    }

    @Test
    void reportsWhatItCannotWrite() throws IOException {
        byte[] svg = "<svg xmlns='http://www.w3.org/2000/svg' width='10' height='10'/>".getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        WriteResult result = new RtfDocumentWriter().write(document(p("before"), new ImageBlock(svg, ImageMediaType.SVG), new TableOfContents()), output);
        List<String> warnings = result.warnings().stream().map(WriteWarning::message).toList();
        assertTrue(warned(warnings, "SVG") && warned(warnings, "table of contents"), warnings.toString());
        assertTrue(output.toString(StandardCharsets.US_ASCII).contains("TOC \\\\o \"1-3\""));
    }

    @Test
    void readsItsOwnSample() throws IOException {
        ReadResult result = read(write(sample()));
        PortableDocument document = result.document();
        assertEquals(List.of(), result.warnings());
        assertEquals(2, document.sections().size());
        assertEquals(PageOrientation.LANDSCAPE, document.sections().get(1).orientation());
        assertEquals("RTF sample", document.metadata().title());
        assertEquals(11, document.defaults().fontSize().points());
        assertEquals("Calibri", document.defaults().fontFamily());
        Section section = document.sections().get(0);
        assertEquals(Length.fromCentimeters(2).points(), section.margins().left().points(), 0.5);
        one(((Paragraph) section.header().blocks().get(0)).inlines(), PageNumberField.class);
        List<Block> blocks = section.blocks();
        assertEquals("Report title", text(assertInstanceOf(Heading.class, blocks.get(0))));

        Paragraph styled = (Paragraph) blocks.get(1);
        List<TextRun> runs = of(styled.inlines(), TextRun.class);
        assertNull(runs.get(0).fontSize(), "a run in the default size states no size");
        assertTrue(text(styled).contains(UNICODE), text(styled));
        assertTrue(runs.stream().anyMatch(run -> run.text().equals("bold") && run.bold()));
        assertTrue(runs.stream().anyMatch(run -> run.text().equals("italic") && run.italic()));
        assertTrue(runs.stream().anyMatch(run -> run.text().equals("red 14pt") && run.color().equals(Color.fromHex("#CC0000")) && run.fontSize().equals(pt(14))));
        assertTrue(runs.stream().anyMatch(run -> run.text().equals("mono") && run.fontFamily().equals("Courier New")));
        assertTrue(runs.stream().anyMatch(run -> run.text().equals("2") && run.baseline() == TextBaseline.SUPERSCRIPT));
        assertEquals(TextAlignment.JUSTIFY, styled.style().alignment());
        assertEquals(pt(18), styled.style().leftIndent());

        List<Inline> links = ((Paragraph) blocks.get(2)).inlines();
        assertEquals("https://example.com/a?b=1", one(links, Hyperlink.class).target());
        assertTrue(text(one(links, Footnote.class).blocks().get(0)).contains("The footnote text."));
        assertEquals("target", one(links, Bookmark.class).name());
        assertEquals("target", one(links, BookmarkEnd.class).name());

        ListBlock list = of(blocks, ListBlock.class).get(0);
        assertEquals(3, list.items().size());
        assertEquals(ListKind.NUMBER, document.numbering().stream().filter(each -> each.name().equals(list.numberingName())).findFirst().orElseThrow().levels().get(0).kind());
        TableBlock table = one(blocks, TableBlock.class);
        assertTrue(table.rows().size() == 3 && table.rows().get(0).isHeader());
        assertEquals(2, table.rows().get(1).cells().get(0).columnSpan());
        assertEquals(2, table.rows().get(1).cells().get(1).rowSpan());
        assertEquals(Color.fromHex("#FFEE88"), table.rows().get(1).cells().get(0).background());
        assertTrue(table.rows().get(2).cells().stream().anyMatch(cell -> !of(cell.blocks(), TableBlock.class).isEmpty()), "the nested table");
        assertTrue(of(blocks, Paragraph.class).stream().anyMatch(paragraph -> !of(paragraph.inlines(), InlineImage.class).isEmpty()), "the picture");

        List<Inline> review = of(blocks, Paragraph.class).stream().filter(paragraph -> text(paragraph).startsWith("Reviewed")).findFirst().orElseThrow().inlines();
        Comment comment = one(review, Comment.class);
        assertEquals("Ann Example", comment.author());
        assertEquals(List.of("Check this."), comment.paragraphs());
        one(review, CommentEnd.class);
        List<TrackedChange> changes = of(review, TrackedChange.class);
        assertEquals(List.of(TrackedChangeKind.INSERTION, TrackedChangeKind.DELETION), changes.stream().map(TrackedChange::kind).toList());
        assertEquals("Bob", changes.get(0).author());
        assertEquals(OffsetDateTime.of(2026, 12, 6, 10, 30, 0, 0, ZoneOffset.UTC), changes.get(0).date());
    }

    /** The findings of the phase audits, each with its case. */
    @Test
    void writerKeepsAuditCases() throws IOException {
        String marked = write(document(new Paragraph(List.of(new TextRun("on"), new TextRun("off").withBold(false).withHidden(false)))
                .withStyle(ParagraphStyle.DEFAULT.withBold(true).withHidden(true))));
        assertTrue(marked.contains("{\\plain\\f0\\fs22 off}") && marked.contains("{\\plain\\f0\\fs22\\b\\v on}"), "runs start plain: " + marked);

        String fields = write(document(new Paragraph(List.of(new TextRun("x").withFontFamily("Foo;Bar"), new IndexEntry("Term"), new DocPropertyField("a\\b")))));
        assertTrue(fields.contains("{\\field{\\*\\fldinst XE \"Term\"}{\\fldrslt }}"));
        assertTrue(fields.contains("DOCPROPERTY \"a\\\\\\\\b\""), "quoted backslash: " + fields);
        assertTrue(fields.contains("\\fcharset0 Foo,Bar;}"));

        String changes = write(document(new Paragraph(List.of(new TrackedChange(1, TrackedChangeKind.INSERTION, "A"), new TrackedChange(2, TrackedChangeKind.INSERTION, "B"),
                new TrackedChangeEnd(1), new TrackedChange(3, TrackedChangeKind.INSERTION, "C"), new TextRun("text"), new TrackedChangeEnd(3), new TrackedChangeEnd(2)))));
        assertTrue(changes.contains("\\revised\\revauth1 text") && changes.contains("{\\*\\revtbl{Unknown;}{C;}}"), "the innermost change: " + changes);

        TableBlock nested = new TableBlock(List.of(new TableRow(new TableCell("n1"), new TableCell("n2"))));
        String cells = write(document(new TableBlock(List.of(new TableRow(new TableCell(List.of(p("o"), nested)), new TableCell("right"))))));
        assertTrue(edge(cells, cells.lastIndexOf("\\cellx", cells.lastIndexOf("\\nestrow"))) <= edge(cells, cells.indexOf("\\cellx")), "a nested table fits its cell");

        String bands = write(new PortableDocument(new DocumentMetadata(), List.of(new Section(p("one")).withHeader(new HeaderFooter(p("HDR1"))),
                new Section(p("two")).withHeader(new HeaderFooter(p("HDR2"))).withEvenHeader(new HeaderFooter(p("EVEN2"))))));
        assertEquals(3, bands.split("\\{\\\\headerl").length, "an even band for each section");
        assertEquals(3, bands.split("HDR1").length, "the first section repeats its default band");

        for (String target : List.of("dir\\", "a\\\\b", "http://x/{}\\", "dir\\file.docx", "#mark")) {
            assertEquals(target, one(inlines(write(document(new Paragraph(new Hyperlink(target, "t"))))), Hyperlink.class).target(), "a link target with backslashes");
        }
        assertTrue(write(document(new Paragraph(new Hyperlink("dir\\file.docx", "t")))).contains("HYPERLINK \"dir\\\\\\\\file.docx\""));
        PortableDocument keywords = new PortableDocument(new DocumentMetadata().withKeywords(List.of("machine learning", "AI")), new Section(p("x")));
        assertEquals(List.of("machine learning", "AI"), read(write(keywords)).document().metadata().keywords());
        String noted = write(document(new Paragraph(List.of(new TextRun("x"), new Comment(1, "\uD835\uDC9Clice Bob", "c")))));
        assertEquals("\uD835\uDC9CB", one(inlines(noted), Comment.class).initials(), "initials of a name outside the BMP");

        PortableDocument german = new PortableDocument(new DocumentMetadata().withLanguage("de-AT"), new Section(p("x")));
        assertTrue(write(german).contains("\\deflang3079\n"), "the language as a number");
        assertEquals("de-AT", read(write(german)).document().metadata().language());
        assertEquals("de-DE", read("{\\rtf1\\deflang66567 x}").document().metadata().language(), "the number of another sort order");
    }

    private static int edge(String rtf, int at) {
        int end = at + 6;
        while (Character.isDigit(rtf.charAt(end))) {
            end++;
        }
        return Integer.parseInt(rtf.substring(at + 6, end));
    }

    @Test
    void readsTextInEveryEncoding() {
        assertEquals("Grüße При 日", text(blocks("{\\rtf1\\ansi\\ansicpg1252\\deff0{\\fonttbl{\\f0 Arial;}{\\f1\\fcharset204 Arial Cyr;}{\\f2\\fcharset128 MS Mincho;}}"
                + "\\f0 Gr\\'fc\\'dfe {\\f1 \\'cf\\'f0\\'e8} {\\f2 \\'93\\'fa}\\par}").get(0)));
        assertEquals("aüb€cλd😀", text(blocks("{\\rtf1\\uc1 a\\u252?b\\uc0\\u8364 c{\\uc2\\u955 xy}d{\\uc1\\u-10179?\\u-8704?}\\par}").get(0)));
        assertEquals("a\u00A0b\u00ADc\u2011d\u2014e\tf\ng{}\\", text(blocks("{\\rtf1 a\\~b\\-c\\_d\\emdash e\\tab f\\line g\\{\\}\\\\\\par}").get(0)));
        assertEquals("λ hidden", text(blocks("{\\rtf1{\\upr{ansi}{\\*\\ud{\\u955?}}} {\\v hidden}\\par}").get(0)));
        assertTrue(one(inlines("{\\rtf1{\\v hidden}\\par}"), TextRun.class).hidden());
        assertEquals("ä", text(blocks("{\\rtf1\\mac \\'8a\\par}").get(0)));
        // A lead byte takes the next one along; Windows shows an unknown pair as one mark.
        assertEquals("日・a", text(blocks("{\\rtf1\\ansicpg932 \\'93\\'fa\\'e0\\'20a\\par}").get(0)));
        ReadResult unknown = read("{\\rtf1\\ansicpg4711 \\'e4\\par}");
        assertEquals("ä", text(unknown.document().sections().get(0).blocks().get(0)));
        assertTrue(unknown.warnings().get(0).message().contains("4711"));
    }

    @Test
    void readsParagraphFormatting() {
        List<Block> blocks = blocks("{\\rtf1{\\colortbl;\\red0\\green0\\blue255;\\red255\\green255\\blue0;}\\pard\\qc\\li720\\ri360\\fi-360\\sb120\\sa240\\sl360\\slmult1\\keepn\\tqr\\tldot\\tx5000"
                + "\\brdrb\\brdrs\\brdrw15\\brdrcf1\\cbpat2 centred\\par\\pard\\sl-300\\slmult0 exact\\par}");
        ParagraphStyle style = ((Paragraph) blocks.get(0)).style();
        assertEquals(TextAlignment.CENTER, style.alignment());
        assertEquals(List.of(pt(36), pt(18), pt(-18), pt(6), pt(12)), List.of(style.leftIndent(), style.rightIndent(), style.firstLineIndent(), style.spaceBefore(), style.spaceAfter()));
        assertTrue(style.keepWithNext());
        assertEquals(LineSpacing.multiple(1.5), style.lineSpacing());
        assertEquals(List.of(new TabStop(pt(250), TabStopAlignment.RIGHT, TabStopLeader.DOT)), style.tabStops());
        assertEquals(new ParagraphBorder(BorderStyle.SINGLE, pt(0.75), Color.fromHex("#0000FF")), style.borders().bottom());
        assertEquals(Color.fromHex("#FFFF00"), style.background());
        assertEquals(LineSpacing.exactly(pt(15)), ((Paragraph) blocks.get(1)).style().lineSpacing());
        assertEquals(HeadingLevel.LEVEL2, ((Heading) blocks("{\\rtf1{\\stylesheet{\\s0 Normal;}{\\s2 heading 2;}}\\pard\\s2 Named\\par}").get(0)).level());
    }

    @Test
    void readsWordTables() {
        // Word's layout: the row's definition before its cells, the first edge left of the margin by the gap.
        String borders = "\\clbrdrt\\brdrs\\brdrw4\\clbrdrl\\brdrs\\brdrw4\\clbrdrb\\brdrs\\brdrw4\\clbrdrr\\brdrs\\brdrw4";
        List<Block> blocks = blocks("{\\rtf1 \\trowd\\trgaph108\\trleft-108\\trhdr" + borders + "\\cellx3000" + borders + "\\cellx6000\\pard\\intbl A\\cell B\\cell\\row"
                + "\\trowd\\trgaph108\\trleft-108\\clmgf" + borders + "\\cellx3000\\clmrg" + borders + "\\cellx6000\\pard\\intbl AB\\cell\\cell\\row\\pard after\\par}");
        assertEquals(List.of("TableBlock", "Paragraph"), kinds(blocks));
        TableBlock table = (TableBlock) blocks.get(0);
        assertTrue(table.rows().size() == 2 && table.rows().get(0).isHeader() && table.rows().get(0).cells().size() == 2);
        assertEquals(1, table.rows().get(1).cells().size());
        assertEquals(2, table.rows().get(1).cells().get(0).columnSpan());
        assertNull(table.leftIndent(), "Word's default position is no indent");
        assertEquals(BorderStyle.SINGLE, table.border().style());
        assertNull(table.rows().get(0).cells().get(0).borders(), "one border for the table");
        assertEquals(155.4, table.columnWidths().get(0).points(), 0.1);
        assertEquals(BorderStyle.NONE, ((TableBlock) blocks("{\\rtf1\\trowd\\cellx2000\\pard\\intbl x\\cell\\row}").get(0)).border().style());
    }

    @Test
    void readsOlderLists() {
        // WordPad's lists: \pn in the first item, the marker text in \pntext.
        List<Block> blocks = blocks("{\\rtf1{\\fonttbl{\\f0 Arial;}{\\f1\\fcharset2 Symbol;}}\\pard{\\pntext\\f1\\'b7\\tab}{\\*\\pn\\pnlvlblt\\pnf1\\pnindent0{\\pntxtb\\'b7}}\\fi-360\\li720 one\\par"
                + "{\\pntext\\f1\\'b7\\tab}two\\par\\pard{\\pntext 1.\\tab}{\\*\\pn\\pnlvlbody\\pndec\\pnstart1\\pnindent0{\\pntxta.}}\\fi-360\\li720 first\\par\\pard plain\\par}");
        assertEquals(List.of("ListBlock", "ListBlock", "Paragraph"), kinds(blocks));
        assertEquals(2, ((ListBlock) blocks.get(0)).items().size());
        PortableDocument document = read("{\\rtf1{\\*\\listtable{\\list{\\listlevel\\levelnfc0\\levelstartat3{\\leveltext\\'02\\'00.;}{\\levelnumbers\\'01;}}\\listid7}}"
                + "{\\*\\listoverridetable{\\listoverride\\listid7\\ls1}}\\pard\\ls1\\li720\\fi-360 item\\par\\pard\\li720 more\\par\\pard after\\par}").document();
        assertEquals(3, document.numbering().get(0).levels().get(0).start());
        List<Block> content = document.sections().get(0).blocks();
        assertEquals(List.of("ListBlock", "Paragraph"), kinds(content));
        assertEquals(2, ((ListBlock) content.get(0)).items().get(0).blocks().size(), "a further paragraph of the item lines up with its text");
    }

    @Test
    void readsFields() {
        ReadResult result = read("{\\rtf1 {\\field{\\*\\fldinst PAGE}{\\fldrslt 3}} {\\field{\\*\\fldinst NUMPAGES}{\\fldrslt 9}} {\\field{\\*\\fldinst HYPERLINK \\\\l \"intro\"}{\\fldrslt go}}"
                + " {\\field{\\*\\fldinst {\\b DATE \\\\@ \"d.M.yyyy\"}}{\\fldrslt 1.2.2026}} {\\field{\\*\\fldinst HYPERLINK \"javascript:alert(1)\"}{\\fldrslt bad}}\\par}");
        List<Inline> inlines = ((Paragraph) result.document().sections().get(0).blocks().get(0)).inlines();
        one(inlines, PageNumberField.class);
        one(inlines, PageCountField.class);
        assertEquals("#intro", one(inlines, Hyperlink.class).target());
        Field field = one(inlines, Field.class);
        assertEquals("DATE \\@ \"d.M.yyyy\"", field.instruction());
        assertEquals("1.2.2026", field.result());
        assertTrue(text(inlines).endsWith("bad") && result.warnings().get(0).message().contains("disallowed"), "a script link is its text");
        assertEquals(List.of("DateField", "TextRun", "Field", "TrackedChange", "TrackedChangeEnd", "TextRun"),
                kinds(inlines("{\\rtf1{\\field{\\*\\fldinst DATE}{\\fldrslt 1.2.2026}} {\\field{\\*\\fldinst SEQ x}{\\fldrslt {\\revised\\revauth1 2}}} y\\par}")));
        assertEquals(2, ((TableOfContents) blocks("{\\rtf1\\pard{\\field{\\*\\fldinst TOC \\\\o \"1-2\" \\\\h}{\\fldrslt }}\\par}").get(0)).maxLevel());
        ReadResult contents = read("{\\rtf1\\pard{\\field{\\*\\fldinst TOC \\\\o \"1-3\"}{\\fldrslt entry one\\par entry two}}\\par}");
        TableOfContents entries = one(contents.document().sections().get(0).blocks(), TableOfContents.class);
        assertEquals(List.of("entry one", "entry two"), entries.entries().stream().map(entry -> text(entry).trim()).toList());
        assertEquals(List.of(), contents.warnings());
    }

    @Test
    void readsCommentsAtAPoint() {
        List<Inline> inlines = inlines("{\\rtf1 here{\\*\\atnid AE}{\\*\\atnauthor Ann Example}\\chatn{\\*\\annotation\\pard first\\par second}after\\par}");
        Comment comment = one(inlines, Comment.class);
        assertEquals("Ann Example AE [first, second]", comment.author() + " " + comment.initials() + " " + comment.paragraphs());
        assertEquals("hereafter", text(inlines));
    }

    @Test
    void readsSectionsAndBands() {
        List<Section> sections = read("{\\rtf1\\sectd\\titlepg{\\header Main\\par}{\\headerf First\\par}\\pard one\\par\\sect\\sectd\\pard two\\par\\sect\\sectd\\lndscpsxn\\pgwsxn16838\\pghsxn11906"
                + "{\\header \\par}\\pard three\\par}").document().sections();
        assertEquals(3, sections.size());
        assertEquals("Main", text(sections.get(0).header().blocks().get(0)));
        assertEquals("First", text(sections.get(0).firstHeader().blocks().get(0)));
        assertEquals("Main", text(sections.get(1).header().blocks().get(0)));
        assertNull(sections.get(1).firstHeader());
        assertNull(sections.get(2).header(), "an empty header ends it");
        assertEquals(PageOrientation.LANDSCAPE, sections.get(2).orientation());
        assertEquals(595.3, sections.get(2).pageSize().width().points(), 0.1);
    }

    @Test
    void readsPictures() throws IOException {
        ImageBlock image = one(inlines("{\\rtf1{\\*\\shppict{\\pict\\pngblip\\picw2\\pich2\\picwgoal400\\pichgoal200\\picscalex50 " + HEX + "}}{\\nonshppict{\\pict\\wmetafile8 0102}}\\par}"), InlineImage.class).image();
        assertArrayEquals(PNG, image.rawData());
        assertEquals(List.of(pt(10), pt(10)), List.of(image.width(), image.height()));
        ByteArrayOutputStream binary = new ByteArrayOutputStream();
        binary.write(("{\\rtf1{\\pict\\pngblip\\bin" + PNG.length + " ").getBytes(StandardCharsets.US_ASCII));
        binary.write(PNG);
        binary.write("}\\par}".getBytes(StandardCharsets.US_ASCII));
        one(((Paragraph) read(binary.toByteArray()).document().sections().get(0).blocks().get(0)).inlines(), InlineImage.class);
        assertTrue(read("{\\rtf1{\\pict\\wmetafile8 0102}\\par}").warnings().get(0).message().contains("damaged picture"));
        one(inlines("{\\rtf1{\\field{\\*\\fldinst INCLUDEPICTURE \"x.png\" \\\\* MERGEFORMAT}{\\fldrslt {\\pict\\pngblip " + HEX + "}}}\\par}"), InlineImage.class);
    }

    /** A text box ({@code \\shp} with {@code \\shptxt}, as Word writes it): a floating DrawingShape before its paragraph (.NET f6154d6). */
    @Test
    void readsTextBoxes() {
        ReadResult boxed = read("{\\rtf1\\ansi\\pard Before{\\shp{\\*\\shpinst\\shpleft1440\\shptop720\\shpright4320\\shpbottom2160\\shpbxpage\\shpbypara\\shpwr1"
                + "{\\sp{\\sn shapeType}{\\sv 202}}{\\sp{\\sn fillColor}{\\sv 255}}{\\sp{\\sn lineWidth}{\\sv 25400}}{\\sp{\\sn fLine}{\\sv 1}}"
                + "{\\shptxt \\pard In the {\\b box}\\par Second}}{\\shprslt fallback text}} After\\par}");
        List<Block> blocks = boxed.document().sections().get(0).blocks();
        DrawingShape box = assertInstanceOf(DrawingShape.class, blocks.get(0), "the box before its paragraph");
        assertEquals(ShapeKind.TEXT_BOX, box.kind());
        assertEquals(List.of(144.0, 72.0, 72.0, 36.0), List.of(box.width().points(), box.height().points(), box.offsetX().points(), box.offsetY().points()));
        assertEquals(List.of(HorizontalAnchor.PAGE, VerticalAnchor.PARAGRAPH, ImageWrap.TOP_AND_BOTTOM), List.of(box.horizontalRelativeTo(), box.verticalRelativeTo(), box.wrap()));
        assertEquals(List.of(Color.fromRgb(255, 0, 0), Color.fromRgb(0, 0, 0)), List.of(box.fill(), box.outline()));
        assertEquals(2.0, box.outlineWidth().points());
        assertEquals(List.of("In the box", "Second"), box.content().stream().map(block -> ((Paragraph) block).inlines().stream()
                .filter(TextRun.class::isInstance).map(inline -> ((TextRun) inline).text()).collect(Collectors.joining())).toList());
        Paragraph anchor = assertInstanceOf(Paragraph.class, blocks.get(1));
        assertEquals("Before After", anchor.inlines().stream().filter(TextRun.class::isInstance).map(inline -> ((TextRun) inline).text()).collect(Collectors.joining()));
        assertTrue(boxed.warnings().isEmpty(), boxed.warnings().toString());
    }

    /** The writer writes a text box the same way (it was left out and reported; .NET 6164c66). */
    @Test
    void writesTextBoxes() throws IOException {
        DrawingShape shape = new DrawingShape(ShapeKind.TEXT_BOX, Length.fromPoints(144), Length.fromPoints(72),
                List.of(new Paragraph(new TextRun("Boxed")), new Paragraph(new TextRun("Twice"))), null)
                .withFill(Color.fromRgb(255, 0, 0)).withOutline(Color.fromRgb(0, 0, 255)).withOutlineWidth(Length.fromPoints(2))
                .withWrap(ImageWrap.TOP_AND_BOTTOM).withOffsetX(Length.fromPoints(72)).withOffsetY(Length.fromPoints(36))
                .withHorizontalRelativeTo(HorizontalAnchor.PAGE);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        WriteResult result = new RtfDocumentWriter().write(new PortableDocument(new DocumentMetadata(), new Section(List.of(shape, new Paragraph(new TextRun("Anchor"))))), output);
        assertTrue(result.warnings().isEmpty(), result.warnings().toString());
        List<Block> blocks = read(output.toByteArray()).document().sections().get(0).blocks();
        assertEquals(2, blocks.size(), "the box and its anchor paragraph, no empty paragraph");
        DrawingShape again = assertInstanceOf(DrawingShape.class, blocks.get(0));
        assertEquals(List.of(144.0, 72.0, 72.0, 36.0), List.of(again.width().points(), again.height().points(), again.offsetX().points(), again.offsetY().points()));
        assertEquals(List.of(HorizontalAnchor.PAGE, ImageWrap.TOP_AND_BOTTOM), List.of(again.horizontalRelativeTo(), again.wrap()));
        assertEquals(List.of(Color.fromRgb(255, 0, 0), Color.fromRgb(0, 0, 255)), List.of(again.fill(), again.outline()));
        assertEquals(2.0, again.outlineWidth().points());
        assertEquals(List.of("Boxed", "Twice"), again.content().stream().map(block -> ((Paragraph) block).inlines().stream()
                .filter(TextRun.class::isInstance).map(inline -> ((TextRun) inline).text()).collect(Collectors.joining())).toList());
        Paragraph anchor = assertInstanceOf(Paragraph.class, blocks.get(1));
        assertEquals("Anchor", anchor.inlines().stream().filter(TextRun.class::isInstance).map(inline -> ((TextRun) inline).text()).collect(Collectors.joining()));

        // A positioned area (a shape group) has no RTF form: its text boxes are written one by one at their place in it (.NET cc12610).
        PositionedArea area = new PositionedArea(Length.fromPoints(200), Length.fromPoints(100), List.of(
                new DrawingShape(ShapeKind.TEXT_BOX, Length.fromPoints(80), Length.fromPoints(40), List.of(new Paragraph(new TextRun("Left"))), null)
                        .withOffsetX(Length.fromPoints(0)).withOffsetY(Length.fromPoints(10)),
                new DrawingShape(ShapeKind.TEXT_BOX, Length.fromPoints(80), Length.fromPoints(40), List.of(new Paragraph(new TextRun("Right"))), null)
                        .withOffsetX(Length.fromPoints(100)).withOffsetY(Length.fromPoints(10))))
                .withOffsetX(Length.fromPoints(20)).withWrap(ImageWrap.SQUARE);
        ByteArrayOutputStream grouped = new ByteArrayOutputStream();
        new RtfDocumentWriter().write(new PortableDocument(new DocumentMetadata(), new Section(List.of(area, new Paragraph(new TextRun("Below"))))), grouped);
        List<DrawingShape> boxes = read(grouped.toByteArray()).document().sections().get(0).blocks().stream()
                .filter(DrawingShape.class::isInstance).map(DrawingShape.class::cast).toList();
        assertEquals(List.of("Left", "Right"), boxes.stream().map(box -> box.content().stream().map(block -> ((Paragraph) block).inlines().stream()
                .filter(TextRun.class::isInstance).map(inline -> ((TextRun) inline).text()).collect(Collectors.joining())).collect(Collectors.joining())).toList());
        assertEquals(List.of(120.0, 10.0), List.of(boxes.get(1).offsetX().points(), boxes.get(1).offsetY().points()), "the text boxes of a positioned area, at their place");

        // RTF form fields are not written; the value of a text field stays as text (it was dropped; .NET 75c87c9).
        ByteArrayOutputStream fields = new ByteArrayOutputStream();
        new RtfDocumentWriter().write(document(new FormField(FormFieldKind.TEXT, "name").withValue("Filled in"), new FormField(FormFieldKind.CHECK_BOX, "agree")), fields);
        List<String> fieldText = read(fields.toByteArray()).document().sections().get(0).blocks().stream().filter(Paragraph.class::isInstance)
                .map(block -> ((Paragraph) block).inlines().stream().filter(TextRun.class::isInstance).map(inline -> ((TextRun) inline).text()).collect(Collectors.joining())).toList();
        assertTrue(fieldText.contains("Filled in"), "the value of a text form field: " + fieldText);
    }

    @Test
    void refusesWhatIsNotRtf() {
        for (String bad : List.of("hello", "", "{\\rt", "{{", "{\\rtf1" + "{".repeat(5000))) {
            assertThrows(DocumentValidationException.class, () -> read(bad));
        }
        assertEquals(1, blocks("{\\rtf1}").size(), "an empty document has one empty paragraph");
        assertEquals("cut off", text(blocks("{\\rtf1 cut off").get(0)));
    }

    /** Damaged copies of a real file: read, or refused with a {@link DocumentValidationException}. */
    @Test
    void survivesDamagedFiles() throws IOException {
        String source = write(sample());
        String[] pieces = {"{", "}", "\\", "\\bin999999 ", "\\u-1", "\\'", "\\par", "\\cell", "\\row", "\\nestrow", "\\itap9 ", "\\sect", "{\\*\\", "\\field", "\\pict", "{\\footnote ", "\\ls99 ",
            "\\trowd", "\\cellx-5", "\\yr99999999999", "\\fs-2147483648 ", "{\\*\\atndate 99999999999999999999}"};
        for (int seed = 0; seed < 1500; seed++) {
            Random random = new Random(seed);
            StringBuilder text = new StringBuilder(source);
            for (int change = random.nextInt(1, 8); change > 0 && !text.isEmpty(); change--) {
                int at = random.nextInt(text.length());
                switch (random.nextInt(4)) {
                    case 0 -> text.setCharAt(at, (char) random.nextInt(256));
                    case 1 -> text.delete(at, Math.min(at + random.nextInt(1, 200), text.length()));
                    case 2 -> text.insert(at, pieces[random.nextInt(pieces.length)]);
                    default -> text.setLength(at);
                }
            }
            String damaged = text.toString();
            assertTimeout(Duration.ofSeconds(5), () -> {
                try {
                    read(damaged);
                } catch (DocumentValidationException refused) {
                    // That is the other allowed outcome.
                }
            }, "damaged file, seed " + seed);
        }
    }

    @Test
    void readsLargeDocuments() throws IOException {
        List<Block> paragraphs = IntStream.range(0, 200_000).mapToObj(index -> (Block) p("Paragraph " + index)).toList();
        List<TableRow> rows = IntStream.range(0, 20_000).mapToObj(index -> new TableRow(new TableCell("a" + index), new TableCell("b" + index))).toList();
        for (List<Block> content : List.of(paragraphs, List.<Block>of(new TableBlock(rows)))) {
            String rtf = write(new PortableDocument(new DocumentMetadata(), new Section(content)));
            assertTimeout(Duration.ofSeconds(20), () -> assertEquals(content.size(), blocks(rtf).size()));
        }
    }

    @Test
    void readerKeepsAuditCases() {
        for (String hostile : List.of("{\\rtf1\\trowd" + "\\cellx1".repeat(8000) + "\\pard\\intbl a\\cell\\row".repeat(1100) + "}",
                "{\\rtf1" + "\\pard\\intbl\\itap64 a\\nestcell\\nestrow\\pard\\par".repeat(20000) + "}", "{\\rtf1" + "\\page".repeat(1_100_000) + "}")) {
            assertTimeout(Duration.ofSeconds(10), () -> assertThrows(DocumentValidationException.class, () -> read(hostile)));
        }
        assertTimeout(Duration.ofSeconds(5), () -> assertEquals(64, ((Paragraph) blocks("{\\rtf1\\pard" + "\\tx1".repeat(40000) + " x\\par}").get(0)).style().tabStops().size()));

        // A group inside a style or font entry (Word's \keycode, \panose) started a new entry.
        assertEquals(List.of("Paragraph", "Heading"), kinds(blocks("{\\rtf1{\\stylesheet{\\ql Normal;}{\\s1\\outlinelevel0\\sbasedon0{\\*\\keycode \\shift\\ctrl 1}heading 1;}}"
                + "\\pard\\plain\\ql Normal body text\\par\\pard\\s1 Title\\par}")));
        TextRun run = one(inlines("{\\rtf1{\\fonttbl{\\f0 Arial;}{\\f35\\fnil\\fcharset128{\\*\\panose 02020609040205080304}\\'82\\'6c\\'82\\'72 \\'96\\'be\\'92\\'a9;}}\\pard\\f35 \\'82\\'a0\\par}"), TextRun.class);
        assertEquals("あ ＭＳ 明朝", run.text() + " " + run.fontFamily());

        // One value the model refuses rejected the whole document.
        Section odd = read("{\\rtf1\\sectd\\cols16 {\\xe {\\v :sub}}{\\xe a\\tab b}\\pard\\sb-120 x\\par}").document().sections().get(0);
        assertEquals(12, odd.textColumns());
        assertNull(((Paragraph) odd.blocks().get(0)).style().spaceBefore());
    }
}
