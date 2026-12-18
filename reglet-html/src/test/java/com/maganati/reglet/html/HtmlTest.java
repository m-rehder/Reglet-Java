package com.maganati.reglet.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.BookmarkEnd;
import com.maganati.reglet.Color;
import com.maganati.reglet.ColumnBreak;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Equation;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.FormField;
import com.maganati.reglet.FormFieldKind;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Inline;
import com.maganati.reglet.InlineImage;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.MathText;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageCountField;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.ReadWarning;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextBaseline;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.TextStrikethrough;
import com.maganati.reglet.Typography;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;

/** Ported from HtmlChecks (without the facade conversion) and the HTML parts of MalformedInputChecks. */
class HtmlTest {
    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");

    private static ReadResult read(String html) throws IOException {
        return read(html, StandardCharsets.UTF_8);
    }

    private static ReadResult read(String html, Charset charset) throws IOException {
        return new HtmlDocumentReader().read(new ByteArrayInputStream(html.getBytes(charset)));
    }

    private static List<Block> blocks(ReadResult result) {
        return result.document().sections().get(0).blocks();
    }

    private static String text(Block block) {
        StringBuilder builder = new StringBuilder();
        for (Inline inline : ((Paragraph) block).inlines()) {
            if (inline instanceof TextRun run) {
                builder.append(run.text());
            }
        }
        return builder.toString();
    }

    private static String write(PortableDocument document, List<WriteWarning> warnings) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        WriteResult result = new HtmlDocumentWriter().write(document, output);
        if (warnings != null) {
            warnings.addAll(result.warnings());
        }
        return output.toString(StandardCharsets.UTF_8);
    }

    /** Each case read and written again, with the warnings, as the .NET reference has it. */
    @Test
    void readsAndWritesAsDotNet() throws IOException {
        String cases;
        String expected;
        try (InputStream input = HtmlTest.class.getResourceAsStream("/parity/html-cases.txt")) {
            cases = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (InputStream input = HtmlTest.class.getResourceAsStream("/parity/html-cases.net.txt")) {
            expected = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }

        StringBuilder actual = new StringBuilder();
        String[] items = cases.split("\n#####\n", -1);
        for (int index = 0; index < items.length; index++) {
            actual.append("### case ").append(index).append('\n');
            ReadResult result = read(items[index]);
            for (ReadWarning warning : result.warnings()) {
                actual.append("read: ").append(warning.message()).append('\n');
            }
            ByteArrayOutputStream stream = new ByteArrayOutputStream();
            WriteResult written = new HtmlDocumentWriter().write(result.document(), stream);
            for (WriteWarning warning : written.warnings()) {
                actual.append("write: ").append(warning.message()).append('\n');
            }
            actual.append(stream.toString(StandardCharsets.UTF_8));
        }

        actual.append("### sample\n");
        List<WriteWarning> warnings = new java.util.ArrayList<>();
        String html = write(sample(), warnings);
        for (WriteWarning warning : warnings) {
            actual.append("write: ").append(warning.message()).append('\n');
        }
        actual.append(html);

        String[] expectedCases = expected.split("(?=### )");
        String[] actualCases = actual.toString().split("(?=### )");
        assertEquals(expectedCases.length, actualCases.length);
        for (int index = 0; index < expectedCases.length; index++) {
            assertEquals(expectedCases[index], actualCases[index]);
        }
    }

    private static PortableDocument sample() {
        return new PortableDocument(new DocumentMetadata().withTitle("A & B").withLanguage("de-DE"), new Section(List.<Block>of(
            new Heading(HeadingLevel.LEVEL2, new TextRun("Head <1> 'q' é")),
            new Paragraph(List.of(new TextRun("Bold").withBold(true), new TextRun(" and "), new Hyperlink("https://example.org/?a=1&b=2", "Link"), new Hyperlink("ftp://host/f", "ftp"))),
            new Paragraph(List.of(
                new TextRun("all\tcaps\r\nnext").withAllCaps(true).withSmallCaps(true).withHighlight(Color.fromHex("FFFF00")).withFontFamily("Noto Sans")
                    .withEastAsianFontFamily("MS Gothic\"x").withFontSize(Length.fromPoints(10.555)).withStrikethrough(TextStrikethrough.DOUBLE)
                    .withBaseline(TextBaseline.SUBSCRIPT).withUnderline(true).withItalic(true),
                new Bookmark("mark"), new Footnote(new Paragraph(new TextRun("note"))), new BookmarkEnd("mark"),
                new InlineImage(PNG, ImageMediaType.PNG, Length.fromPoints(7.5), Length.fromPoints(3))))
                .withStyle(new ParagraphStyle().withAlignment(TextAlignment.JUSTIFY).withLeftIndent(Length.fromPoints(12.345))),
            new TableBlock(List.of(
                new TableRow(new TableCell("x").withBackground(Color.fromHex("00FF00")).withAlignment(TextAlignment.CENTER).withColumnSpan(2)).withHeader(true).withKeepTogether(true),
                new TableRow(new TableCell("y"), new TableCell("z")))),
            new ImageBlock(PNG, ImageMediaType.PNG).withAltText("Pixel").withWidth(Length.fromPoints(30)).withHeight(Length.fromPoints(0.4)),
            new PageBreak(),
            new ColumnBreak(),
            new Equation(new MathText("x")))));
    }

    @Test
    void writerKeepsCssClosed() throws IOException {
        // ' and ; were removed from a font name, but browsers decode &#39 and &#59 in the attribute: the name could add
        // any declaration (position:fixed, url() of a foreign server).
        String family = "x&#39&#59background-image:url(https://attacker.example/t)&#59position:fixed&#59x:&#39";
        String html = write(new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("hello").withFontFamily(family)))), null);
        String style = html.substring(html.indexOf("style=\"") + 7);
        style = style.substring(0, style.indexOf('"')).replace("&#39;", "'");
        assertTrue(Pattern.matches("^font-family:'[A-Za-z0-9 ._-]*';$", style), style);
        assertFalse(html.contains("&#39&") || html.contains("&#59"), html);
    }

    @Test
    void readsStructure() throws IOException {
        ReadResult result = read("<html><head><title>Title</title><style>p{color:red}</style></head><body><h1>Head</h1><p>One <b>bold</b> and <i>slanted</i><br>Line<p>Two <a href=\"https://example.org\">Link</a>"
                + "<ul><li>a<ul><li>b</li></ul></li><li>c</ol></body></html>");
        List<Block> blocks = blocks(result);
        assertEquals("Title", result.document().metadata().title());
        assertEquals(HeadingLevel.LEVEL1, assertInstanceOf(Heading.class, blocks.get(0)).level());
        assertEquals("One bold and slanted\nLine", text(blocks.get(1)));
        assertTrue(((Paragraph) blocks.get(1)).inlines().stream().anyMatch(inline -> inline instanceof TextRun run && Boolean.TRUE.equals(run.bold()) && run.text().equals("bold")));
        assertEquals("https://example.org", ((Paragraph) blocks.get(2)).inlines().stream().filter(Hyperlink.class::isInstance).map(Hyperlink.class::cast).findFirst().orElseThrow().target());
        ListBlock list = assertInstanceOf(ListBlock.class, blocks.get(3));
        assertEquals(2, list.items().size());
        assertEquals(1, list.items().get(0).blocks().stream().filter(ListBlock.class::isInstance).count());

        List<Block> styled = blocks(read("<p style=\"text-align:center\"><span style=\"color:#ff0000;font-size:14pt\">Rot</span></p>"));
        TextRun run = (TextRun) ((Paragraph) styled.get(0)).inlines().get(0);
        assertEquals(TextAlignment.CENTER, ((Paragraph) styled.get(0)).style().alignment());
        assertEquals(255, run.color().red());
        assertEquals(14, run.fontSize().points());
    }

    @Test
    void readsEntitiesAndEncodings() throws IOException {
        assertEquals("a & b < AB ä € &bogus;", text(blocks(read("<p>a &amp; b &lt; &#65;&#x42; &auml; &euro; &bogus;</p>")).get(0)));
        assertEquals("Crème brûlée", text(blocks(read("<meta charset=\"iso-8859-1\"><p>Crème brûlée</p>", StandardCharsets.ISO_8859_1)).get(0)));
        assertEquals("Ü", text(blocks(read("﻿<p>Ü</p>")).get(0)));
        assertEquals("a b c", text(blocks(read("<p>a\n   b\t c</p>")).get(0)));
        assertEquals("Grüße", text(blocks(new HtmlDocumentReader().read(new ByteArrayInputStream(
                concat(new byte[] {(byte) 0xFF, (byte) 0xFE}, "<p>Grüße</p>".getBytes(StandardCharsets.UTF_16LE))))).get(0)));
    }

    private static byte[] concat(byte[] first, byte[] second) {
        byte[] result = java.util.Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, result, first.length, second.length);
        return result;
    }

    @Test
    void isSafe() throws IOException {
        ReadResult result = read("<p onclick=\"x()\">T<script>alert(1)</script><a href=\"javascript:alert(1)\">bad</a><img src=\"http://example.org/a.png\" alt=\"Picture\"><iframe src=\"x\"></iframe></p>");
        Paragraph paragraph = (Paragraph) blocks(result).get(0);
        assertTrue(paragraph.inlines().stream().noneMatch(Hyperlink.class::isInstance), "javascript link dropped");
        assertTrue(text(paragraph).contains("bad") && text(paragraph).contains("Picture"));
        assertFalse(text(paragraph).contains("alert"));
        assertTrue(result.warnings().size() >= 2);
        assertFalse(blocks(read("<div>".repeat(5000) + "deep")).isEmpty(), "deep nesting survives");
        assertEquals(1, blocks(read("<img src=\"data:image/png;base64," + Base64.getEncoder().encodeToString(PNG) + "\" alt=\"x\">"))
                .stream().filter(ImageBlock.class::isInstance).count());
    }

    @Test
    void readsTables() throws IOException {
        TableBlock table = assertInstanceOf(TableBlock.class, blocks(read("<table border=1><tr><th>A<th>B<tr><td colspan=2>x</table>")).get(0));
        assertTrue(table.rows().size() == 2 && table.rows().get(0).isHeader() && table.rows().get(1).cells().get(0).columnSpan() == 2);
        assertTrue(table.border().style() != BorderStyle.NONE && table.autoFit() && table.columnWidthPercents() == null, "border=1 draws a grid, columns by content");

        // As in a browser: no border attribute, no grid; percent widths from the first row, the rest shared.
        List<Block> plain = blocks(read("<table width=\"100%\"><tr><td style=\"width:50%\">a<td>b<td>c</table><p>after</p>"));
        TableBlock widths = (TableBlock) plain.get(0);
        assertTrue(widths.border().style() == BorderStyle.NONE && !widths.autoFit() && widths.widthPercent() == 100.0);
        assertEquals(List.of(50.0, 25.0, 25.0), widths.columnWidthPercents());
        assertEquals(Typography.PARAGRAPH_SPACE_AFTER, ((Paragraph) plain.get(1)).style().spaceBefore(), "a paragraph after a table gets space before");

        // A width below 0.1 % is none (a browser keeps the content's width), so the column shares the rest.
        TableBlock tiny = (TableBlock) blocks(read("<table width=\"100%\"><tr><td width=\"1e-300%\">a<td width=\"50%\">b</table>")).get(0);
        assertEquals(List.of(50.0, 50.0), tiny.columnWidthPercents());

        // col elements win over the cells; a col span repeats its width, a colspan shares it; widths that do not fit are reported and ignored.
        TableBlock cols = (TableBlock) blocks(read("<table><colgroup><col width=\"20%\"><col span=\"2\" width=\"40%\"></colgroup><tr><td width=\"90%\">a<td>b<td>c</table>")).get(0);
        assertEquals(List.of(20.0, 40.0, 40.0), cols.columnWidthPercents());
        TableBlock shared = (TableBlock) blocks(read("<table><tr><td colspan=\"2\" width=\"60%\">a<td>b<tr><td>c<td>d<td>e</table>")).get(0);
        assertEquals(List.of(30.0, 30.0, 40.0), shared.columnWidthPercents());
        ReadResult tooWide = read("<table><tr><td width=\"80%\">a<td width=\"40%\">b<tr><td colspan=\"2\" width=\"10%\">c</table>");
        assertTrue(((TableBlock) blocks(tooWide).get(0)).columnWidthPercents() == null && tooWide.warnings().size() == 1, "widths over 100 % are ignored and reported");
    }

    @Test
    void readsStylesheets() throws IOException {
        // A function the reader does not know leaves the value before it, also one of another rule; !important is no part of a value.
        Paragraph kept = (Paragraph) blocks(read("<style>p{color:#ff0000;color:color-mix(in srgb,red,blue)} .a{font-size:20pt} p.a{font-size:calc(1pt + 1vw)}</style>"
            + "<p class=a style='text-align:right !important'>x")).get(0);
        TextRun keptRun = (TextRun) kept.inlines().get(0);
        assertTrue(new Color(255, 0, 0).equals(keptRun.color()) && keptRun.fontSize().points() == 20 && kept.style().alignment() == TextAlignment.RIGHT,
            "values before an unknown function");

        // ADR-0049: rules of <style> by type, class, id, compound and descendant; specificity, then order; the style attribute wins.
        String html = """
            <html><head><style type="text/css">
            /* comment */
            html { font-size: 10px }
            @media screen { td { font-size: 30px } }
            @media print { td.name { font-weight: bold } }
            h1 { margin: 0; font-size: 1.7em }
            .wide { width: 60% }
            table.data td.wide { color: #ff0000 }
            #x { font-style: italic }
            td { color: #0000ff }
            p:hover, p { text-align: right }
            div > p { text-decoration: underline }
            @page { margin: 1cm }
            </style></head><body>
            <h1>Title</h1>
            <table class="data"><tr><td class="name wide">Label<td id="x" style="color:#00ff00">Value</table>
            <div><p>child</p><section><p>grandchild</p></section></div>
            </body></html>
            """;
        ReadResult result = read(html);
        List<Block> blocks = blocks(result);
        TextRun title = (TextRun) ((Heading) blocks.get(0)).inlines().get(0);
        assertEquals(12.75, title.fontSize().points(), "h1 1.7em of html 10px");
        TableBlock table = (TableBlock) blocks.get(1);
        assertEquals(List.of(60.0, 40.0), table.columnWidthPercents(), "a class gives the width");
        TextRun label = (TextRun) ((Paragraph) table.rows().get(0).cells().get(0).blocks().get(0)).inlines().get(0);
        assertTrue(Boolean.TRUE.equals(label.bold()) && label.fontSize().points() == 7.5,
                "td.name in @media print is bold, @media screen is left out: " + label.bold() + " " + label.fontSize());
        assertEquals(new Color(255, 0, 0), label.color(), "the more specific rule wins over the later one");
        TextRun value = (TextRun) ((Paragraph) table.rows().get(0).cells().get(1).blocks().get(0)).inlines().get(0);
        assertTrue(Boolean.TRUE.equals(value.italic()) && new Color(0, 255, 0).equals(value.color()), "an id matches; the style attribute wins: " + value.color());
        Paragraph child = (Paragraph) blocks.get(2);
        Paragraph grandchild = (Paragraph) blocks.get(3);
        assertEquals(TextAlignment.RIGHT, child.style().alignment(), "a selector list with an unsupported selector keeps the others");
        assertTrue(Boolean.TRUE.equals(((TextRun) child.inlines().get(0)).underline()) && !Boolean.TRUE.equals(((TextRun) grandchild.inlines().get(0)).underline()),
                "> matches a child, not a grandchild");
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("pseudo-classes")), "an unsupported selector is reported");
        Block pre = blocks(read("<pre>a<style>p{color:red}</style>b</pre>")).get(0);
        assertEquals("ab", text(pre), "a stylesheet in pre is not its text");

        // A stray ";" between rules does not swallow the next one; a <style media="screen"> is left out.
        TextRun stray = (TextRun) ((Paragraph) blocks(read("<style>p{color:#ff0000}; p{font-weight:bold}</style><style media=\"screen\">p{font-style:italic}</style><p>x")).get(0)).inlines().get(0);
        assertTrue(Boolean.TRUE.equals(stray.bold()) && !Boolean.TRUE.equals(stray.italic()), "stray semicolon, screen-only style element");

        // Review: each ancestor search is remembered, so a long descendant selector on a deep tree that never matches is quick.
        String deep = "<style>z * * * * * * * * * * * {color:#ff0000}</style>" + "<div>".repeat(250) + "x";
        long start = System.nanoTime();
        read(deep);
        assertTrue(System.nanoTime() - start < 2_000_000_000L, "a long selector on a deep tree");
        ReadResult huge = read("<style>" + "p{color:#ff0000}".repeat(20_000) + "</style>" + "<p>x</p>".repeat(2_000));
        assertTrue(huge.warnings().stream().anyMatch(warning -> warning.message().contains("too large")), "rules times elements past the limit leave the stylesheet out");
    }

    @Test
    void readsManyRulesQuickly() throws IOException {
        // Review: this and the next two were quadratic or unbounded; the input is small, the work must stay so.
        long start = System.nanoTime();
        read("<style>" + "a{}".repeat(400_000) + "</style><p>x</p>"); // the search for ";" ran to the end for every rule
        assertTrue(System.nanoTime() - start < 2_000_000_000L, "many rules without a semicolon");
    }

    @Test
    void readsClassRulesOnALongClassQuickly() throws IOException {
        long start = System.nanoTime();
        read("<style>" + ".y{}".repeat(16_000) + "</style><p class=\"" + "z ".repeat(24_000) + "\">x</p>"); // the class was split per rule
        assertTrue(System.nanoTime() - start < 2_000_000_000L, "many class rules on a long class attribute");
    }

    @Test
    void boundsCopiedDeclarations() throws IOException {
        StringBuilder wide = new StringBuilder("<style>*{");
        for (int index = 0; index < 100_000; index++) {
            wide.append('x').append(index).append(":1;");
        }
        long start = System.nanoTime();
        ReadResult copies = read(wide.append("}</style>").append("<p>x</p>".repeat(2_000)).toString()); // every element got all declarations
        assertTrue(System.nanoTime() - start < 2_000_000_000L, "one rule with many declarations on many elements");
        assertTrue(copies.warnings().stream().anyMatch(warning -> warning.message().contains("too large")), "too many copied declarations leave the stylesheet out");
    }

    /** Parses XHTML with the XML parser; its doctype is cut first, as the parser refuses any DTD. */
    private static XElement parseXhtml(String xhtml) {
        assertTrue(xhtml.startsWith("<!DOCTYPE html>\n"), xhtml);
        return XDocument.parse(xhtml.substring("<!DOCTYPE html>\n".length())).root();
    }

    @Test
    void writesXhtml() throws IOException {
        // ADR-0050: HTML 4 as a program writes it becomes XML an XML parser reads, with the same text and style sheet.
        String html = """
            <!DOCTYPE HTML PUBLIC "-//W3C//DTD HTML 4.01 Transitional//EN">
            <HTML><head><meta http-equiv="content-type" content="text/html; charset=UTF-8">
            <style type="text/css">div > p { color: red } /* a & b */</style><title>A &amp; B</title>
            <script>alert(1)</script></head>
            <body><!-- note --><p class=lead>One<br>two &nbsp;<o:p>kept</o:p><p title='say "hi"'>A < B
            <table><tr><td>x<td colspan=2>y</table><img src="data:image/png;base64,AA" alt=pic></body></HTML>
            """;
        String xhtml = HtmlDocumentReader.toXhtml(html);
        XElement root = parseXhtml(xhtml);
        assertTrue(root.name().localName().equals("html") && root.name().namespaceName().isEmpty(), "html root without a namespace: " + root.name());
        assertTrue(!xhtml.contains("<script") && !xhtml.contains("note"), "doctype, no script, no comment: " + xhtml);
        assertTrue(xhtml.contains("<meta http-equiv=\"content-type\" content=\"text/html; charset=UTF-8\" />"), "a void element closes itself: " + xhtml);
        assertTrue(xhtml.contains("div > p { color: red } /* a &amp; b */"), "the style sheet keeps its child combinator: " + xhtml);
        List<XElement> paragraphs = root.descendants(XName.of("p"));
        assertTrue(paragraphs.size() == 2 && paragraphs.get(0).attribute(XName.of("class")).value().equals("lead")
                && paragraphs.get(1).attribute(XName.of("title")).value().equals("say \"hi\""), "implied end tags, attributes");
        assertTrue(paragraphs.get(0).value().contains("kept") && !xhtml.contains("o:p"), "a tag XML cannot take keeps its content");
        List<XElement> cells = root.descendants(XName.of("td"));
        assertTrue(cells.size() == 2 && cells.get(1).attribute(XName.of("colspan")).value().equals("2"), "implied cell ends");
        assertTrue(paragraphs.get(1).value().startsWith("A < B"), "a lone < is text");

        // One root: a fragment and text after </html> go into the body.
        XElement fragment = parseXhtml(HtmlDocumentReader.toXhtml("<p>a<p>b"));
        assertTrue(fragment.name().localName().equals("html") && fragment.element(XName.of("body")).elements(XName.of("p")).size() == 2, "a fragment is wrapped: " + fragment);
        XElement trailing = parseXhtml(HtmlDocumentReader.toXhtml("<html><body><p>x</p></body></html>tail"));
        assertEquals("xtail", trailing.element(XName.of("body")).value(), "text after </html> goes into the body");

        // "]]>" is not allowed in XML text, not even in a style sheet.
        String cdataEnd = HtmlDocumentReader.toXhtml("<style>a[title=\"]]>\"]{color:red} div > p{}</style><p>x</p>");
        assertTrue(cdataEnd.contains("]]&gt;") && cdataEnd.contains("div > p"), cdataEnd);
        parseXhtml(cdataEnd);

        // Bytes in their character set: Windows-1252 read as the meta tag says, the XHTML names UTF-8.
        String latin = HtmlDocumentReader.toXhtml(("<html><head><meta http-equiv=\"content-type\" content=\"text/html; charset=windows-1252\"><meta charset=\"ISO-8859-1\">"
                + "</head><body><p>Grüße</p></body></html>").getBytes(StandardCharsets.ISO_8859_1));
        assertTrue(latin.contains("Grüße") && latin.contains("content=\"text/html; charset=utf-8\"") && latin.contains("<meta charset=\"utf-8\" />"),
                "a Windows-1252 file as XHTML in UTF-8: " + latin);

        // The XHTML reads as the HTML did.
        assertEquals(texts(read(html)), texts(read(xhtml)), "the same document");
    }

    @Test
    void readsAndWritesFormFields() throws IOException {
        // ADR-0051: form controls are form fields; a field in a paragraph ends it, as DOCX and ODT place a field.
        ReadResult result = read("""
            <p>Name: <input name="name" value="Ada" maxlength="20" required title="Your name" style="width:60mm;font-size:9pt"> rest</p>
            <p><input type="checkbox" name="news" checked> <input type="radio" name="size" value="s"><input type="radio" name="size" value="l" checked></p>
            <select name="country"><option>DE</option><optgroup label="x"><option selected>CH</option></optgroup></select>
            <textarea name="note" readonly>Line 1
            Line 2</textarea>
            <table><tr><td>City</td><td><input name="a.b"></td></tr></table>
            <input type="submit" value="Send"><select name="empty"></select><input>
            """);
        List<Block> blocks = blocks(result);
        assertTrue(blocks.get(0) instanceof Paragraph && text(blocks.get(0)).stripTrailing().equals("Name:")
                && blocks.get(2) instanceof Paragraph && text(blocks.get(2)).strip().equals("rest"),
                "a field ends the paragraph: " + blocks.stream().map(block -> block.getClass().getSimpleName()).toList());
        FormField name = (FormField) blocks.get(1);
        assertTrue(name.kind() == FormFieldKind.TEXT && name.name().equals("name") && "Ada".equals(name.value()) && Integer.valueOf(20).equals(name.maxLength())
                && name.required() && "Your name".equals(name.toolTip()) && Math.abs(name.width().points() - 60 * 72 / 25.4) < 0.01
                && name.fontSize() != null && name.fontSize().points() == 9, "text field");
        List<FormField> fields = blocks.stream().filter(FormField.class::isInstance).map(FormField.class::cast).toList();
        FormField news = field(fields, "news");
        assertTrue(news.kind() == FormFieldKind.CHECK_BOX && news.checked(), "check box");
        List<FormField> sizes = fields.stream().filter(field -> field.name().equals("size")).toList();
        assertTrue(sizes.size() == 2 && sizes.get(0).kind() == FormFieldKind.RADIO_BUTTON && "s".equals(sizes.get(0).exportValue()) && !sizes.get(0).checked()
                && "l".equals(sizes.get(1).exportValue()) && sizes.get(1).checked(), "radio group");
        FormField country = field(fields, "country");
        assertTrue(List.of("DE", "CH").equals(country.options()) && "CH".equals(country.value()), "drop-down with an option group");
        FormField note = field(fields, "note");
        assertTrue(note.multiline() && note.readOnly() && note.value().startsWith("Line 1"), "text area: " + note.value());
        FormField breaks = (FormField) blocks(read("<textarea name=\"t\">\n\nkeep</textarea>")).stream().filter(FormField.class::isInstance).findFirst().orElseThrow();
        assertEquals("\nkeep", breaks.value(), "a text area drops one line break after its tag");
        TableBlock table = (TableBlock) blocks.stream().filter(TableBlock.class::isInstance).findFirst().orElseThrow();
        FormField cell = (FormField) table.rows().get(0).cells().get(1).blocks().stream().filter(FormField.class::isInstance).findFirst().orElseThrow();
        assertEquals("a_b", cell.name(), "a field in a cell, its name without a period");
        assertTrue(fields.stream().anyMatch(field -> field.name().equals("Field1")), "a nameless field is numbered");
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("type=\"submit\""))
                && result.warnings().stream().anyMatch(warning -> warning.message().contains("without options")), "buttons and empty lists are reported");

        // Written as controls and read back the same.
        List<WriteWarning> warnings = new java.util.ArrayList<>();
        String html = write(result.document(), warnings);
        List<String> again = blocks(read(html)).stream().filter(FormField.class::isInstance).map(field -> describe((FormField) field)).toList();
        assertTrue(warnings.isEmpty(), "no warnings: " + warnings);
        assertEquals(fields.stream().map(HtmlTest::describe).toList(), again, "round trip");

        // A box of a positioned area that holds only a field is the field's frame: the field takes its size.
        PortableDocument area = read("<div style=\"position:relative;width:100mm;height:20mm\"><p style=\"position:absolute;left:0mm;top:0mm;width:20mm;height:6mm\">City:</p>"
                + "<div style=\"position:absolute;left:22mm;top:2mm;width:50mm;height:6mm\"><input name=\"city\" value=\"Hamburg\"></div></div>").document();
        FormField boxed = (FormField) ((com.maganati.reglet.PositionedArea) area.sections().get(0).blocks().get(0)).items().get(1).content().get(0);
        assertTrue(Math.abs(boxed.width().points() - 50 * 72 / 25.4) < 0.01 && Math.abs(boxed.height().points() - 6 * 72 / 25.4) < 0.01, "the field takes the box's size");
    }

    private static FormField field(List<FormField> fields, String name) {
        return fields.stream().filter(field -> field.name().equals(name)).reduce((a, b) -> { throw new AssertionError("two fields " + name); }).orElseThrow();
    }

    private static String describe(FormField field) {
        return field.kind() + " " + field.name() + " " + field.value() + " " + field.checked() + " " + field.exportValue() + " " + field.multiline() + " "
                + field.maxLength() + " " + field.readOnly() + " " + field.required() + " " + field.toolTip() + " "
                + com.maganati.reglet.internal.NetFormat.fixed(field.width().points(), 2) + " " + (field.fontSize() != null ? field.fontSize().points() : null)
                + " " + (field.options() != null ? String.join(",", field.options()) : "");
    }

    private static String texts(ReadResult result) {
        List<String> parts = new java.util.ArrayList<>();
        for (Block block : blocks(result)) {
            if (block instanceof Paragraph) {
                parts.add(text(block));
            } else if (block instanceof TableBlock table) {
                parts.add(String.join(",", table.rows().stream().flatMap(row -> row.cells().stream()).map(cell -> text(cell.blocks().get(0))).toList()));
            } else {
                parts.add(block.getClass().getSimpleName());
            }
        }
        return String.join("|", parts);
    }

    @Test
    void readsMarginsAndTableLayout() throws IOException {
        // margin on a paragraph or heading is its space before and after; a heading with one margin keeps the other default.
        List<Block> blocks = blocks(read("<h1 style=\"margin:0\">A</h1><h2 style=\"margin-top:0\">B</h2><p style=\"margin:2pt 0 4pt\">c</p><p style=\"margin:1em 0 0 18pt;font-size:10pt\">d</p><h3>E</h3>"));
        ParagraphStyle none = ((Heading) blocks.get(0)).style();
        assertTrue(Length.ZERO.equals(none.spaceBefore()) && Length.ZERO.equals(none.spaceAfter()), "h1 margin:0: " + none.spaceBefore() + " " + none.spaceAfter());
        ParagraphStyle top = ((Heading) blocks.get(1)).style();
        assertTrue(Length.ZERO.equals(top.spaceBefore()) && Typography.HEADING_SPACE_AFTER.equals(top.spaceAfter()), "h2 margin-top:0 keeps the space after");
        ParagraphStyle paragraph = ((Paragraph) blocks.get(2)).style();
        assertTrue(paragraph.spaceBefore().points() == 2 && paragraph.spaceAfter().points() == 4, "p margin 2pt 0 4pt: " + paragraph.spaceBefore() + " " + paragraph.spaceAfter());
        ParagraphStyle four = ((Paragraph) blocks.get(3)).style();
        assertTrue(four.spaceBefore().points() == 10 && four.leftIndent().points() == 18, "em against the font size; the fourth value is the left margin: " + four.spaceBefore() + " " + four.leftIndent());
        assertEquals(null, ((Heading) blocks.get(4)).style().spaceBefore(), "a heading without margin keeps the defaults of the writers");

        // table-layout:fixed keeps the given (or equal) widths whatever the content; an absolute table width is a share of the text width.
        List<Block> tables = blocks(read("<table style=\"table-layout:fixed;width:21cm\"><tr><td>a<td>b</table><table style=\"width:8cm\"><tr><td>a</table><table width=\"50%\"><tr><td>a</table>"));
        TableBlock fixedTable = (TableBlock) tables.get(0);
        assertTrue(fixedTable.fixedColumnWidths() && !fixedTable.autoFit() && fixedTable.widthPercent() == 100, "fixed layout, wider than the text: " + fixedTable.widthPercent());
        TableBlock narrow = (TableBlock) tables.get(1);
        assertTrue(narrow.autoFit() && Math.abs(narrow.widthPercent() - (80 / 159.2 * 100)) < 0.01, "8cm of the A4 text width: " + narrow.widthPercent());
        assertEquals(50.0, ((TableBlock) tables.get(2)).widthPercent(), "percent width as before");
    }

    @Test
    void readsPageFields() throws IOException {
        // <span data-field="page|pages"> become page fields; the paragraph takes the font around the first field.
        String html = "<p><span style=\"font-size:8pt\">Seite <span data-field=\"page\">9</span> von <span data-field=\"pages\">9</span></span></p>";
        Paragraph paragraph = (Paragraph) blocks(read(html)).get(0);
        List<Inline> inlines = paragraph.inlines();
        assertTrue(inlines.size() == 4 && ((TextRun) inlines.get(0)).text().equals("Seite ") && inlines.get(1) instanceof PageNumberField
                && ((TextRun) inlines.get(2)).text().equals(" von ") && inlines.get(3) instanceof PageCountField, "page fields: " + inlines);
        assertEquals(Length.fromPoints(8), paragraph.style().fontSize(), "the field's font size reaches the paragraph");
        Paragraph other = (Paragraph) blocks(read("<p><span data-field=\"other\">x</span></p>")).get(0);
        assertTrue(other.inlines().size() == 1 && ((TextRun) other.inlines().get(0)).text().equals("x"), "an unknown field stays text");

        // Text around the field keeps its own size; only the field takes the paragraph's.
        Paragraph big = (Paragraph) blocks(read("<p>Seite <span data-field=\"page\" style=\"font-size:30pt\">1</span> von <a href=\"https://example.org\">x</a></p>")).get(0);
        assertEquals(Length.fromPoints(30), big.style().fontSize());
        assertEquals(11.0, ((TextRun) big.inlines().get(0)).fontSize().points());
        assertEquals(11.0, ((TextRun) big.inlines().get(2)).fontSize().points());
        assertEquals(11.0, ((TextRun) ((Hyperlink) big.inlines().get(3)).inlines().get(0)).fontSize().points());
        Paragraph small = (Paragraph) blocks(read("<p><span style=\"font-size:8pt\">Seite <span data-field=\"page\">1</span></span> and more text</p>")).get(0);
        TextRun tail = (TextRun) small.inlines().get(small.inlines().size() - 1);
        assertTrue(small.style().fontSize().equals(Length.fromPoints(8)) && ((TextRun) small.inlines().get(0)).fontSize().points() == 8
                && tail.text().equals(" and more text") && tail.fontSize().points() == 11, "text outside the 8 pt span keeps the default size");
    }

    @Test
    void writesAndRoundTrips() throws IOException {
        List<WriteWarning> warnings = new java.util.ArrayList<>();
        String html = write(sample(), warnings);
        assertTrue(html.contains("<title>A &amp; B</title>") && html.contains("Head &lt;1&gt;"));
        assertTrue(html.contains("data:image/png;base64,") && html.contains("<b>Bold</b>"));
        assertTrue(warnings.stream().anyMatch(warning -> warning.message().contains("Equation")));
        List<Block> back = blocks(new HtmlDocumentReader().read(new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8))));
        assertInstanceOf(Heading.class, back.get(0));
        assertEquals(1, back.stream().filter(TableBlock.class::isInstance).count());
        assertEquals("https://example.org/?a=1&b=2", ((Paragraph) back.get(1)).inlines().stream().filter(Hyperlink.class::isInstance)
                .map(Hyperlink.class::cast).findFirst().orElseThrow().target());
    }

    @Test
    void writerAppliesTheLimits() {
        Block block = new Paragraph(new TextRun("x"));
        for (int level = 0; level < 20_000; level++) {
            block = new TableBlock(List.of(new TableRow(new TableCell(List.of(block)))));
        }
        PortableDocument deep = new PortableDocument(new DocumentMetadata(), new Section(block));
        DocumentValidationException exception = assertThrows(DocumentValidationException.class, () -> write(deep, null));
        assertTrue(exception.getMessage().contains("nested deeper"), exception.getMessage());

        PortableDocument image = new PortableDocument(new DocumentMetadata(), new Section(new ImageBlock(PNG, ImageMediaType.PNG)));
        assertThrows(ImageException.class, () -> new HtmlDocumentWriter().write(image, new ByteArrayOutputStream(),
                new HtmlWriteOptions().withLimits(ResourceLimits.DEFAULT.withMaxImageBytes(10))));
    }

    @Test
    void readsABlockInsideALink() throws IOException {
        for (String source : new String[] {"<div>x<a href=\"https://example.com\"><div>in</div></a></div>", "<div>x<a href=\"https://example.com\"><h1>in</h1>after</a></div>"}) {
            assertTrue(blocks(read(source)).size() >= 2, source);
        }
    }

    private static boolean isBold(String html) throws IOException {
        return Boolean.TRUE.equals(((TextRun) ((Paragraph) blocks(read(html)).get(0)).inlines().get(0)).bold());
    }

    /** What the audit of the whole .NET repository found (KeepsAuditCases). */
    @Test
    void keepsAuditCases() throws IOException {
        assertTrue(org.junit.jupiter.api.Assertions.assertTimeout(java.time.Duration.ofSeconds(5),
                () -> isBold("<style>" + "@a;".repeat(200_000) + "p{font-weight:bold}</style><p>x")), "the rule after at-rules without a block applies");
        assertTrue(isBold("<style>;@import url(x); ; @charset \"a\";p{font-weight:bold}</style><p>x"), "stray semicolons are skipped");

        String classes = "<style>" + (".a".repeat(2_500) + ".zz{color:red}\n").repeat(100) + "</style>" + "<p class=a>x".repeat(100);
        assertTrue(read(classes).warnings().stream().anyMatch(warning -> warning.message().contains("stylesheet is too large")), "long class compounds count");

        assertEquals("x", text(blocks(read("<p><a href=' '>x</a></p>")).get(0)), "a link to a space stays text");
        assertTrue(read("<div style='position:relative;height:100pt'><div style='position:absolute;left:1e308pt;width:1e308pt;height:10pt;border:1pt solid red'>x</div></div>")
                .warnings().stream().anyMatch(warning -> warning.message().contains("positioned area")), "an area of no finite width is left out");

        List<String> fields = read("<input type=t1><input type=t2><img src='data:image/x-a,x'><img src='data:image/x-b,x'><meta charset=x-c>")
                .warnings().stream().map(ReadWarning::message).toList();
        assertEquals(1, fields.stream().filter(message -> message.contains("form field")).count(), fields.toString());
        assertEquals(1, fields.stream().filter(message -> message.contains("an image of a type")).count(), fields.toString());
        assertTrue(fields.stream().noneMatch(message -> message.contains("t1") || message.contains("x-")), "warnings name no values of the file: " + fields);

        List<Block> broken = blocks(read("<p>a</p><p style='page-break-before:always'>b</p>"));
        assertTrue(broken.size() == 3 && broken.get(1) instanceof PageBreak, "a page break before a block is read");
    }
}
