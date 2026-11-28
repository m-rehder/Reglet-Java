package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.CharacterStyle;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentDefaults;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Length;
import com.maganati.reglet.LineSpacing;
import com.maganati.reglet.LineSpacingRule;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphBorders;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TabStop;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.docx.DocxDocumentReader;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.internal.RunFormatResolver;
import com.maganati.reglet.odt.OdtDocumentReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Port of NamedStyleChecks (phase AC, AC01): named paragraph styles, their inheritance, run formatting and document defaults. */
class NamedStyleTest {
    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    private static PortableDocument quoteDocument() {
        ParagraphStyle quote = ParagraphStyle.DEFAULT.withStyleName("Quote").withAlignment(TextAlignment.CENTER).withSpaceBefore(Length.fromPoints(6))
                .withSpaceAfter(Length.fromPoints(12)).withLeftIndent(Length.fromPoints(24));
        return new PortableDocument(new DocumentMetadata(), List.of(new Section(new Paragraph(new TextRun("Quote")).withStyle(quote)))).withStyles(List.of(quote));
    }

    private static PortableDocument docx(byte[] pkg) {
        try {
            return new DocxDocumentReader().read(new ByteArrayInputStream(pkg)).document();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static com.maganati.reglet.ReadResult odtResult(byte[] pkg) {
        try {
            return new OdtDocumentReader().read(new ByteArrayInputStream(pkg));
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static PortableDocument odt(byte[] pkg) {
        return odtResult(pkg).document();
    }

    private static ParagraphStyle style(PortableDocument document, String name) {
        List<ParagraphStyle> found = document.styles().stream().filter(style -> name.equals(style.styleName())).toList();
        assertEquals(1, found.size(), "style " + name);
        return found.get(0);
    }

    private static double points(Length length) {
        return length == null ? 0 : length.points();
    }

    private static List<TextRun> runs(Paragraph paragraph) {
        return paragraph.inlines().stream().filter(TextRun.class::isInstance).map(TextRun.class::cast).toList();
    }

    /** The effective formatting of a run: paragraph style, then character style by name, then the run (ADR-0010). */
    private static TextRun effective(PortableDocument document, Paragraph paragraph, TextRun run) {
        return RunFormatResolver.resolve(run, paragraph.style(), RunFormatResolver.find(document.characterStyles(), run.characterStyleName()));
    }

    /** A DOCX package with a paragraph that uses the style "Child" (no content types, as in C#). */
    private static byte[] docxPackage(String styles, String body, String... parts) {
        List<String> entries = new ArrayList<>(List.of("word/document.xml",
                "<w:document xmlns:w='" + W + "'><w:body>" + (body != null ? body : "<w:p><w:pPr><w:pStyle w:val='Child'/></w:pPr><w:r><w:t>Text</w:t></w:r></w:p>")
                        + "</w:body></w:document>", "word/styles.xml", styles));
        entries.addAll(List.of(parts));
        return Packages.zip(entries.toArray(String[]::new));
    }

    /** A minimal ODT package with the given office:styles and automatic styles. */
    private static byte[] odtPackage(String styles, String automaticStyles, String body) {
        String ns = " xmlns:office='urn:oasis:names:tc:opendocument:xmlns:office:1.0' xmlns:style='urn:oasis:names:tc:opendocument:xmlns:style:1.0'"
                + " xmlns:fo='urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0'";
        return Packages.zip("content.xml", "<office:document-content" + ns + " xmlns:text='urn:oasis:names:tc:opendocument:xmlns:text:1.0'>"
                        + "<office:automatic-styles>" + automaticStyles + "</office:automatic-styles><office:body><office:text>" + body
                        + "</office:text></office:body></office:document-content>",
                "styles.xml", "<office:document-styles" + ns + ">" + styles + "</office:document-styles>");
    }

    private static byte[] odtPackage(String styles) {
        return odtPackage(styles, "", "<text:p>Text</text:p>");
    }

    @Test
    void readsDocxStyles() {
        ParagraphStyle style = style(Packages.read(Packages.write(quoteDocument(), DocumentFormat.DOCX), DocumentFormat.DOCX), "Quote");
        assertEquals(TextAlignment.CENTER, style.alignment());
        assertEquals(6, style.spaceBefore().points());
        assertEquals(24, points(style.leftIndent()));
    }

    @Test
    void readsOdtStyles() {
        ParagraphStyle style = style(Packages.read(Packages.write(quoteDocument(), DocumentFormat.ODT), DocumentFormat.ODT), "Quote");
        assertEquals(TextAlignment.CENTER, style.alignment());
        assertEquals(6, style.spaceBefore().points());
        assertEquals(24, points(style.leftIndent()));
    }

    /** Read and write keeps the named styles in the package. */
    @Test
    void writesStylesAgain() {
        PortableDocument read = Packages.read(Packages.write(quoteDocument(), DocumentFormat.DOCX), DocumentFormat.DOCX);
        assertTrue(Packages.readText(Packages.write(read, DocumentFormat.DOCX), "word/styles.xml").contains("w:styleId=\"Quote\""), "DOCX: the named style is written again.");
    }

    /** A paragraph style inherits the formatting of its parent style (w:basedOn). */
    @Test
    void readsDocxStyleInheritance() {
        String styles = "<w:styles xmlns:w='" + W + "'>"
                + "<w:style w:type='paragraph' w:styleId='Base'><w:pPr><w:jc w:val='center'/><w:spacing w:before='120'/><w:keepNext/><w:pBdr>"
                + "<w:top w:val='single' w:sz='8' w:color='FF0000'/><w:bottom w:val='single' w:sz='8' w:color='FF0000'/></w:pBdr></w:pPr></w:style>"
                + "<w:style w:type='paragraph' w:styleId='Child'><w:basedOn w:val='Base'/><w:pPr><w:spacing w:after='60'/><w:pBdr>"
                + "<w:left w:val='single' w:sz='8' w:color='0000FF'/></w:pBdr></w:pPr></w:style></w:styles>";
        ParagraphStyle child = style(docx(docxPackage(styles, null)), "Child");
        assertEquals(TextAlignment.CENTER, child.alignment(), "DOCX: the inherited alignment is missing.");
        assertEquals(6, child.spaceBefore().points(), "DOCX: the inherited space before is missing.");
        assertEquals(3, child.spaceAfter().points(), "DOCX: the own space after is missing.");
        assertEquals(Boolean.TRUE, child.keepWithNext(), "DOCX: the inherited keep-with-next is missing.");
        // The borders are one property with several sides: the own left border must not drop the inherited top and bottom.
        assertTrue(child.borders() != null && child.borders().top() != null && child.borders().bottom() != null, "DOCX: the inherited borders are missing.");
        assertNotNull(child.borders().left(), "DOCX: the own border is missing.");
    }

    /** A style that is based on itself, on a cycle or on a style the model does not name is still read. */
    @Test
    void survivesStyleCycles() {
        String styles = "<w:styles xmlns:w='" + W + "'>"
                + "<w:style w:type='paragraph' w:styleId='Normal'><w:pPr><w:keepLines/></w:pPr></w:style>"
                + "<w:style w:type='paragraph' w:styleId='A'><w:basedOn w:val='B'/><w:pPr><w:jc w:val='center'/></w:pPr></w:style>"
                + "<w:style w:type='paragraph' w:styleId='B'><w:basedOn w:val='A'/><w:pPr><w:spacing w:after='60'/></w:pPr></w:style>"
                + "<w:style w:type='paragraph' w:styleId='C'><w:basedOn w:val='Normal'/></w:style></w:styles>";
        PortableDocument read = docx(docxPackage(styles, null));
        ParagraphStyle a = style(read, "A");
        assertTrue(a.alignment() == TextAlignment.CENTER && a.spaceAfter() != null && a.spaceAfter().points() == 3, "DOCX: a cycle lost the formatting.");
        // Normal is a built-in style and not part of the styles, but its formatting is inherited.
        assertEquals(Boolean.TRUE, style(read, "C").keepTogether(), "DOCX: the formatting of the built-in parent is missing.");

        // The same for ODT, whose automatic styles may reuse a name of the shared styles.
        ParagraphStyle odtA = style(odt(odtPackage("<office:styles>"
                + "<style:style style:name='A' style:family='paragraph' style:parent-style-name='B'><style:paragraph-properties fo:text-align='center'/></style:style>"
                + "<style:style style:name='B' style:family='paragraph' style:parent-style-name='A'><style:paragraph-properties fo:margin-top='6pt'/></style:style>"
                + "</office:styles>")), "A");
        assertTrue(odtA.alignment() == TextAlignment.CENTER && odtA.spaceBefore() != null && odtA.spaceBefore().points() == 6, "ODT: a cycle lost the formatting.");
    }

    /**
     * A crafted file with tens of thousands of chained styles reads in linear time: each style is resolved once. The
     * time bound is far above the linear cost and far below the quadratic one.
     */
    @Test
    void resolvesLongStyleChainsInLinearTime() {
        int count = 50_000;
        long start = System.nanoTime();
        StringBuilder styles = new StringBuilder("<w:styles xmlns:w='" + W + "'>");
        for (int index = 0; index < count; index++) {
            styles.append("<w:style w:type='paragraph' w:styleId='S").append(index).append("'><w:basedOn w:val='S").append(index + 1).append("'/></w:style>");
        }
        styles.append("<w:style w:type='paragraph' w:styleId='S").append(count).append("'><w:name w:val='heading 2'/><w:pPr><w:jc w:val='center'/></w:pPr></w:style></w:styles>");
        List<Block> blocks = docx(docxPackage(styles.toString(), "<w:p><w:pPr><w:pStyle w:val='S0'/></w:pPr><w:r><w:t>x</w:t></w:r></w:p>")).sections().get(0).blocks();
        Heading heading = (Heading) blocks.stream().filter(Heading.class::isInstance).findFirst().orElseThrow();
        assertTrue(heading.level() == HeadingLevel.LEVEL2 && heading.style().alignment() == TextAlignment.CENTER, "DOCX: level and formatting come from the end of the chain.");

        StringBuilder paragraphs = new StringBuilder();
        StringBuilder texts = new StringBuilder();
        for (int index = 0; index < count; index++) {
            paragraphs.append("<style:style style:name='P").append(index).append("' style:family='paragraph' style:parent-style-name='P").append(index + 1).append("'/>");
            texts.append("<style:style style:name='T").append(index).append("' style:family='text' style:parent-style-name='T").append(index + 1).append("'/>");
        }
        paragraphs.append("<style:style style:name='P").append(count).append("' style:family='paragraph'><style:paragraph-properties fo:text-align='center'/></style:style>");
        texts.append("<style:style style:name='T").append(count).append("' style:family='text'><style:text-properties fo:font-weight='bold'/></style:style>");
        Paragraph paragraph = (Paragraph) odt(odtPackage("<office:styles/>", paragraphs.toString() + texts,
                "<text:p text:style-name='P0'><text:span text:style-name='T0'>x</text:span></text:p>")).sections().get(0).blocks().get(0);
        assertEquals(TextAlignment.CENTER, paragraph.style().alignment(), "ODT: the paragraph formatting comes from the end of the chain.");
        assertEquals(Boolean.TRUE, ((TextRun) paragraph.inlines().get(0)).bold(), "ODT: the text formatting comes from the end of the chain.");
        assertTrue(System.nanoTime() - start < 20_000_000_000L, "Long style chains took too long.");

        // A missing or cyclic parent is still reported once.
        String cells = "<style:style style:name='C1' style:family='table-cell' style:parent-style-name='Missing'/>"
                + "<style:style style:name='C2' style:family='table-cell' style:parent-style-name='C3'/>"
                + "<style:style style:name='C3' style:family='table-cell' style:parent-style-name='C2'/>";
        assertTrue(odtResult(odtPackage("<office:styles/>", cells, "<text:p>Text</text:p>")).warnings().stream().anyMatch(warning -> warning.message().contains("table cell style")),
                "ODT: a broken cell style chain is reported.");
        String fine = "<style:style style:name='C1' style:family='table-cell' style:parent-style-name='C2'/><style:style style:name='C2' style:family='table-cell'/>";
        assertFalse(odtResult(odtPackage("<office:styles/>", fine, "<text:p>Text</text:p>")).warnings().stream().anyMatch(warning -> warning.message().contains("table cell style")),
                "ODT: an intact cell style chain is not reported.");
    }

    /** A named style keeps its own formatting when an automatic style has the same name. */
    @Test
    void keepsOwnStyleProperties() {
        PortableDocument read = odt(odtPackage("<office:styles><style:style style:name='P1' style:family='paragraph'><style:paragraph-properties fo:text-align='center'/>"
                + "</style:style></office:styles>", "<style:style style:name='P1' style:family='paragraph'><style:paragraph-properties fo:margin-left='99pt'/></style:style>",
                "<text:p>Text</text:p>"));
        assertEquals(1, read.styles().size());
        ParagraphStyle style = read.styles().get(0);
        assertEquals(TextAlignment.CENTER, style.alignment(), "ODT: the own alignment was lost.");
        assertEquals(0, points(style.leftIndent()), "ODT: the formatting of the automatic style was taken.");
    }

    /** The ODT writer emits the whole paragraph formatting of a named style. */
    @Test
    void writesNamedStyleProperties() {
        ParagraphStyle rich = ParagraphStyle.DEFAULT.withStyleName("Reich").withLineSpacing(LineSpacing.multiple(1.5)).withBackground(Color.fromHex("EEEEEE"))
                .withPageBreakBefore(true).withBorders(new ParagraphBorders().withTop(new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(1), Color.fromHex("FF0000"))))
                .withTabStops(List.of(new TabStop(Length.fromPoints(36))));
        byte[] odt = Packages.write(new PortableDocument(new DocumentMetadata(), List.of(new Section(new Paragraph(new TextRun("x")).withStyle(rich)))).withStyles(List.of(rich)),
                DocumentFormat.ODT);
        String styles = Packages.readText(odt, "styles.xml");
        for (String part : List.of("fo:line-height=\"150%\"", "fo:background-color=\"#EEEEEE\"", "fo:border-top=", "style:tab-stops", "fo:break-before=\"page\"")) {
            assertTrue(styles.contains(part), "ODT: not written: " + part);
        }
        List<ParagraphStyle> styleList = odt(odt).styles();
        assertEquals(1, styleList.size());
        ParagraphStyle read = styleList.get(0);
        assertEquals(LineSpacingRule.MULTIPLE, read.lineSpacing().rule(), "ODT: the line spacing is not read.");
        assertNotNull(read.background(), "ODT: the background is not read.");
        assertNotNull(read.borders().top(), "ODT: the border is not read.");
        assertEquals(1, read.tabStops().size(), "ODT: the tab stops are not read.");
        assertEquals(Boolean.TRUE, read.pageBreakBefore(), "ODT: the page break is not read.");
    }

    /** The formatting of the referenced style counts for the paragraph; its own wins. */
    @Test
    void readsDocxParagraphStyle() {
        String styles = "<w:styles xmlns:w='" + W + "'>"
                + "<w:style w:type='paragraph' w:styleId='Basis'><w:pPr><w:jc w:val='center'/><w:spacing w:before='120'/></w:pPr></w:style>"
                + "<w:style w:type='paragraph' w:styleId='Quote'><w:basedOn w:val='Basis'/><w:pPr><w:ind w:left='567' w:firstLine='567'/></w:pPr></w:style>"
                + "<w:style w:type='paragraph' w:styleId='OwnHeading'><w:pPr><w:outlineLvl w:val='0'/><w:spacing w:before='240'/></w:pPr></w:style></w:styles>";
        String body = "<w:p><w:pPr><w:pStyle w:val='Quote'/></w:pPr><w:r><w:t>Quote</w:t></w:r></w:p>"
                + "<w:p><w:pPr><w:pStyle w:val='Quote'/><w:jc w:val='right'/></w:pPr><w:r><w:t>Right</w:t></w:r></w:p>"
                + "<w:p><w:pPr><w:pStyle w:val='Quote'/><w:ind w:hanging='284'/></w:pPr><w:r><w:t>Hanging</w:t></w:r></w:p>"
                + "<w:p><w:pPr><w:pStyle w:val='OwnHeading'/></w:pPr><w:r><w:t>Title</w:t></w:r></w:p>"
                + "<w:p><w:pPr><w:pStyle w:val='Quote'/></w:pPr><w:r><w:t>Again</w:t></w:r></w:p>";
        List<Block> blocks = docx(docxPackage(styles, body)).sections().get(0).blocks();

        ParagraphStyle quote = ((Paragraph) blocks.get(0)).style();
        assertEquals(TextAlignment.CENTER, quote.alignment(), "DOCX: the alignment of the style is not on the paragraph.");
        assertEquals(6, quote.spaceBefore().points(), "DOCX: the inherited space before is missing.");
        assertEquals(28.35, points(quote.leftIndent()), 0.01, "DOCX: the indent of the style is missing.");

        ParagraphStyle own = ((Paragraph) blocks.get(1)).style();
        assertEquals(TextAlignment.RIGHT, own.alignment(), "DOCX: the own alignment does not win.");
        assertEquals(6, own.spaceBefore().points(), "DOCX: the style is lost on the paragraph with own properties.");

        // The own hanging indent replaces the first-line indent of the style.
        ParagraphStyle hanging = ((Paragraph) blocks.get(2)).style();
        assertEquals(-14.2, points(hanging.firstLineIndent()), 0.01, "DOCX: the own hanging indent did not win.");
        assertEquals(28.35, points(hanging.leftIndent()), 0.01, "DOCX: the inherited left indent is missing.");

        Heading heading = (Heading) blocks.get(3);
        assertEquals(HeadingLevel.LEVEL1, heading.level());
        assertEquals(12, heading.style().spaceBefore().points(), "DOCX: the spacing of the heading style is missing.");

        // The style of the later paragraph is the same as before: the merge must not change it.
        ParagraphStyle again = ((Paragraph) blocks.get(4)).style();
        assertEquals(TextAlignment.CENTER, again.alignment(), "DOCX: the style was changed by an earlier paragraph.");
        assertEquals(28.35, points(again.firstLineIndent()), 0.01, "DOCX: the style lost its first-line indent.");
    }

    /** w:pPrDefault is the root of the paragraph formatting; the own properties win. */
    @Test
    void readsDocxParagraphDefaults() {
        String styles = "<w:styles xmlns:w='" + W + "'><w:docDefaults><w:pPrDefault><w:pPr><w:jc w:val='center'/><w:spacing w:after='240' w:line='276' w:lineRule='auto'/>"
                + "</w:pPr></w:pPrDefault></w:docDefaults><w:style w:type='paragraph' w:styleId='Right'><w:pPr><w:jc w:val='right'/></w:pPr></w:style></w:styles>";
        String body = "<w:p><w:r><w:t>Standard</w:t></w:r></w:p><w:p><w:pPr><w:jc w:val='right'/></w:pPr><w:r><w:t>Right</w:t></w:r></w:p>"
                + "<w:p><w:pPr><w:pStyle w:val='Right'/></w:pPr><w:r><w:t>Style</w:t></w:r></w:p>";
        PortableDocument read = docx(docxPackage(styles, body));
        ParagraphStyle defaults = read.defaults().paragraphStyle();
        assertEquals(TextAlignment.CENTER, defaults.alignment(), "DOCX: the document paragraph default alignment is missing.");
        assertEquals(12, defaults.spaceAfter().points(), "DOCX: the document paragraph default spacing is missing.");
        assertTrue(defaults.lineSpacing().rule() == LineSpacingRule.MULTIPLE && defaults.lineSpacing().factor() > 1.1, "DOCX: the default line spacing is missing.");
        List<Block> blocks = read.sections().get(0).blocks();
        ParagraphStyle standard = ((Paragraph) blocks.get(0)).style();
        assertEquals(TextAlignment.CENTER, standard.alignment(), "DOCX: the default alignment is missing.");
        assertEquals(12, standard.spaceAfter().points(), "DOCX: the default spacing is missing.");
        assertTrue(standard.lineSpacing().rule() == LineSpacingRule.MULTIPLE && standard.lineSpacing().factor() > 1.1, "DOCX: the default line spacing is missing.");
        assertEquals(TextAlignment.RIGHT, ((Paragraph) blocks.get(1)).style().alignment(), "DOCX: the own alignment does not win.");
        assertEquals(TextAlignment.RIGHT, ((Paragraph) blocks.get(2)).style().alignment(), "DOCX: the style does not win over the defaults.");

        // Values that match the built-in typography are not materialized on the paragraph.
        String builtIn = "<w:styles xmlns:w='" + W + "'><w:docDefaults><w:pPrDefault><w:pPr><w:spacing w:after='120' w:line='240' w:lineRule='auto'/>"
                + "</w:pPr></w:pPrDefault></w:docDefaults></w:styles>";
        PortableDocument plainDocument = docx(docxPackage(builtIn, "<w:p><w:r><w:t>Text</w:t></w:r></w:p>"));
        ParagraphStyle plain = ((Paragraph) plainDocument.sections().get(0).blocks().get(0)).style();
        assertTrue(plain.spaceAfter() == null && plain.lineSpacing() == null, "DOCX: the built-in defaults were written onto the paragraph.");
        assertEquals(ParagraphStyle.DEFAULT, plainDocument.defaults().paragraphStyle(), "DOCX: the built-in defaults were written into the document defaults.");
    }

    /** The run formatting of a paragraph style stays on the style; a run overrides it. */
    @Test
    void readsDocxStyleRunFormatting() {
        String styles = "<w:styles xmlns:w='" + W + "'>"
                + "<w:style w:type='paragraph' w:styleId='Basis'><w:rPr><w:color w:val='CC0000'/><w:sz w:val='28'/></w:rPr></w:style>"
                + "<w:style w:type='paragraph' w:styleId='Quote'><w:basedOn w:val='Basis'/><w:rPr><w:b/><w:i/></w:rPr></w:style>"
                + "<w:style w:type='character' w:styleId='Small'><w:rPr><w:color w:val='0000CC'/><w:sz w:val='16'/></w:rPr></w:style>"
                + "<w:style w:type='character' w:styleId='Upright'><w:rPr><w:b w:val='0'/><w:i/></w:rPr></w:style></w:styles>";
        String body = "<w:p><w:pPr><w:pStyle w:val='Quote'/></w:pPr><w:r><w:t>Quote</w:t></w:r><w:r><w:rPr><w:i w:val='0'/></w:rPr><w:t>upright</w:t></w:r>"
                + "<w:r><w:rPr><w:rStyle w:val='Small'/></w:rPr><w:t>small</w:t></w:r><w:r><w:rPr><w:rStyle w:val='Upright'/></w:rPr><w:t>not bold</w:t></w:r></w:p>";
        PortableDocument document = docx(docxPackage(styles, body));
        Paragraph paragraph = (Paragraph) document.sections().get(0).blocks().get(0);
        List<TextRun> runs = runs(paragraph);
        assertEquals(4, runs.size(), "DOCX: the runs were not read.");

        // ADR-0010: the run carries its own formatting only, the style provides the base.
        assertTrue(runs.get(0).bold() == null && runs.get(0).color() == null, "DOCX: the style formatting was baked into the run.");
        assertTrue(Boolean.TRUE.equals(paragraph.style().bold()) && Boolean.TRUE.equals(paragraph.style().italic()), "DOCX: the paragraph style does not carry bold and italic.");
        assertEquals("#CC0000", String.valueOf(paragraph.style().textColor()), "DOCX: the paragraph style lost the inherited color.");
        assertEquals(14, paragraph.style().fontSize().points(), "DOCX: the paragraph style lost the inherited size.");
        TextRun quoted = effective(document, paragraph, runs.get(0));
        assertTrue(Boolean.TRUE.equals(quoted.bold()) && Boolean.TRUE.equals(quoted.italic()), "DOCX: the style formatting does not reach the run.");
        assertEquals("#CC0000", String.valueOf(quoted.color()));
        assertEquals(14, quoted.fontSize().points());
        assertEquals(Boolean.TRUE, style(document, "Quote").bold(), "DOCX: the named style lost its run formatting.");

        // w:i with val=0 switches the inherited italic off, the bold of the style stays.
        assertEquals(Boolean.FALSE, runs.get(1).italic(), "DOCX: the own italic-off is not read.");
        TextRun upright = effective(document, paragraph, runs.get(1));
        assertTrue(Boolean.TRUE.equals(upright.bold()) && Boolean.FALSE.equals(upright.italic()), "DOCX: the own italic-off does not win.");

        // The character style sits between the paragraph style and the run: it stays a reference.
        assertTrue("Small".equals(runs.get(2).characterStyleName()) && runs.get(2).color() == null, "DOCX: the character style formatting was baked into the run.");
        TextRun small = effective(document, paragraph, runs.get(2));
        assertEquals("#0000CC", String.valueOf(small.color()), "DOCX: the character style lost the color.");
        assertEquals(8, small.fontSize().points(), "DOCX: the character style lost the size.");
        assertTrue(Boolean.TRUE.equals(small.bold()) && Boolean.TRUE.equals(small.italic()), "DOCX: the character style dropped the inherited weight.");

        assertEquals("Upright", runs.get(3).characterStyleName());
        assertEquals(Boolean.FALSE, document.characterStyles().stream().filter(entry -> entry.name().equals("Upright")).findFirst().orElseThrow().bold(),
                "DOCX: the character style lost its explicit bold-off.");
        TextRun notBold = effective(document, paragraph, runs.get(3));
        assertTrue(Boolean.FALSE.equals(notBold.bold()) && Boolean.TRUE.equals(notBold.italic()), "DOCX: the character style does not switch the bold off.");
        assertEquals(14, notBold.fontSize().points(), "DOCX: the character style lost the inherited size.");
    }

    /** style:default-style is the root of the ODT paragraph formatting; the own style wins. */
    @Test
    void readsOdtParagraphDefaults() {
        String styles = "<office:styles><style:default-style style:family='paragraph'><style:paragraph-properties fo:margin-bottom='12pt' fo:text-align='center'/>"
                + "</style:default-style><style:style style:name='Right' style:family='paragraph'><style:paragraph-properties fo:text-align='right'/></style:style></office:styles>";
        String body = "<text:p>Standard</text:p><text:p text:style-name='Right'>Right</text:p><text:h text:outline-level='1'>Title</text:h>"
                + "<text:h text:outline-level='2' text:style-name='Heading2'>Subtitle</text:h>";
        PortableDocument read = odt(odtPackage(styles, "", body));
        assertEquals(TextAlignment.CENTER, read.defaults().paragraphStyle().alignment(), "ODT: the document paragraph default alignment is missing.");
        assertEquals(12, read.defaults().paragraphStyle().spaceAfter().points(), "ODT: the document paragraph default spacing is missing.");
        List<Block> blocks = read.sections().get(0).blocks();
        ParagraphStyle standard = ((Paragraph) blocks.get(0)).style();
        assertEquals(TextAlignment.CENTER, standard.alignment());
        assertEquals(12, standard.spaceAfter().points());
        ParagraphStyle styled = ((Paragraph) blocks.get(1)).style();
        assertEquals(TextAlignment.RIGHT, styled.alignment(), "ODT: the own alignment does not win.");
        assertEquals(12, styled.spaceAfter().points(), "ODT: the style lost the default spacing.");
        assertEquals(TextAlignment.CENTER, ((Heading) blocks.get(2)).style().alignment(), "ODT: a heading lost the default alignment.");
        assertEquals(TextAlignment.CENTER, ((Heading) blocks.get(3)).style().alignment(), "ODT: a heading with an excluded built-in style lost the default alignment.");

        // The built-in spacing is not materialized on the paragraph.
        PortableDocument plainDocument = odt(odtPackage("<office:styles><style:default-style style:family='paragraph'><style:paragraph-properties fo:margin-bottom='6pt'/>"
                + "</style:default-style></office:styles>", "", "<text:p>Text</text:p>"));
        assertNull(((Paragraph) plainDocument.sections().get(0).blocks().get(0)).style().spaceAfter(), "ODT: the built-in default was written onto the paragraph.");
        assertEquals(ParagraphStyle.DEFAULT, plainDocument.defaults().paragraphStyle(), "ODT: the built-in default was written into the document defaults.");
    }

    /** Bold and italic from style:default-style apply to runs; a style can switch them off. */
    @Test
    void readsOdtDefaultRunFormatting() {
        String styles = "<office:styles><style:default-style style:family='paragraph'><style:text-properties fo:font-weight='bold' fo:font-style='italic' fo:font-size='13pt'/>"
                + "</style:default-style><style:style style:name='Upright' style:family='paragraph'><style:text-properties fo:font-weight='normal'/></style:style></office:styles>";
        PortableDocument document = odt(odtPackage(styles, "", "<text:p>Standard</text:p><text:p text:style-name='Upright'>Upright</text:p>"));
        Paragraph standardParagraph = (Paragraph) document.sections().get(0).blocks().get(0);
        TextRun standard = runs(standardParagraph).get(0);
        assertNull(standard.bold(), "ODT: the default bold was baked into the run.");
        assertTrue(Boolean.TRUE.equals(standardParagraph.style().bold()) && Boolean.TRUE.equals(standardParagraph.style().italic()), "ODT: the default bold/italic are missing.");
        assertNull(standard.fontSize(), "ODT: the default size was written onto the run.");
        assertEquals(13, document.defaults().fontSize().points(), "ODT: the default size is missing in DocumentDefaults.");
        TextRun plain = effective(document, standardParagraph, standard);
        assertTrue(Boolean.TRUE.equals(plain.bold()) && Boolean.TRUE.equals(plain.italic()), "ODT: the default bold/italic do not reach the run.");

        Paragraph uprightParagraph = (Paragraph) document.sections().get(0).blocks().get(1);
        assertEquals(Boolean.FALSE, uprightParagraph.style().bold(), "ODT: the style did not switch the default bold off.");
        TextRun upright = effective(document, uprightParagraph, runs(uprightParagraph).get(0));
        assertTrue(Boolean.FALSE.equals(upright.bold()) && Boolean.TRUE.equals(upright.italic()), "ODT: the style did not switch the default bold off.");
    }

    /** The run formatting of an ODT paragraph style applies to its runs; a span overrides it. */
    @Test
    void readsOdtStyleRunFormatting() {
        String styles = "<office:styles><style:style style:name='Basis' style:family='paragraph'><style:text-properties fo:color='#CC0000' fo:font-size='14pt'/></style:style>"
                + "<style:style style:name='Quote' style:family='paragraph' style:parent-style-name='Basis'><style:text-properties fo:font-weight='bold' fo:font-style='italic'/>"
                + "</style:style></office:styles>";
        String automatic = "<style:style style:name='T1' style:family='text'><style:text-properties fo:font-size='8pt'/></style:style>";
        String body = "<text:p text:style-name='Quote'>Quote<text:span text:style-name='T1'> small</text:span></text:p><text:p>Without</text:p>";
        PortableDocument document = odt(odtPackage(styles, automatic, body));
        List<Block> blocks = document.sections().get(0).blocks();
        Paragraph paragraph = (Paragraph) blocks.get(0);
        List<TextRun> runs = runs(paragraph);
        assertEquals(2, runs.size(), "ODT: the runs were not read.");

        // ADR-0010: the run formatting of the style stays on the paragraph style.
        assertTrue(runs.get(0).bold() == null && runs.get(0).color() == null, "ODT: the style formatting was baked into the run.");
        assertTrue(Boolean.TRUE.equals(paragraph.style().bold()) && Boolean.TRUE.equals(paragraph.style().italic()), "ODT: the paragraph style does not carry bold and italic.");
        assertEquals("#CC0000", String.valueOf(paragraph.style().textColor()), "ODT: the style lost the inherited color.");
        assertEquals(14, paragraph.style().fontSize().points(), "ODT: the style lost the inherited size.");
        TextRun quoted = effective(document, paragraph, runs.get(0));
        assertTrue(Boolean.TRUE.equals(quoted.bold()) && Boolean.TRUE.equals(quoted.italic()), "ODT: the style formatting does not reach the run.");
        assertEquals("#CC0000", String.valueOf(quoted.color()));
        assertEquals(14, quoted.fontSize().points());

        // A span sets its own size and keeps the formatting of the paragraph style.
        assertEquals(8, runs.get(1).fontSize().points(), "ODT: the own size of the span is missing.");
        assertNull(runs.get(1).bold(), "ODT: the span took the formatting of the paragraph style.");
        TextRun span = effective(document, paragraph, runs.get(1));
        assertTrue(Boolean.TRUE.equals(span.bold()) && Boolean.TRUE.equals(span.italic()) && "#CC0000".equals(String.valueOf(span.color())),
                "ODT: the span dropped the formatting of the paragraph style.");

        Paragraph plainParagraph = (Paragraph) blocks.get(1);
        TextRun plain = runs(plainParagraph).get(0);
        assertTrue(plainParagraph.style().bold() == null && plainParagraph.style().fontSize() == null, "ODT: an unstyled paragraph took the style formatting.");
        assertTrue(plain.bold() == null && plain.fontSize() == null, "ODT: an unstyled paragraph took the style formatting.");
    }

    /** An explicit "normal" in a span switches the paragraph style's bold off. */
    @Test
    void readsOdtSpanTurnsBoldOff() {
        String styles = "<office:styles><style:style style:name='Quote' style:family='paragraph'><style:text-properties fo:font-weight='bold' fo:font-size='14pt'/>"
                + "</style:style></office:styles>";
        String automatic = "<style:style style:name='Upright' style:family='text'><style:text-properties fo:font-weight='normal'/></style:style>";
        PortableDocument document = odt(odtPackage(styles, automatic, "<text:p text:style-name='Quote'>Bold<text:span text:style-name='Upright'>upright</text:span></text:p>"));
        Paragraph paragraph = (Paragraph) document.sections().get(0).blocks().get(0);
        List<TextRun> runs = runs(paragraph);
        assertEquals(2, runs.size());
        assertEquals(Boolean.TRUE, paragraph.style().bold(), "ODT: the bold of the paragraph style is missing.");
        assertEquals(Boolean.FALSE, runs.get(1).bold(), "ODT: an explicit normal in a span is not read as an off.");
        TextRun upright = effective(document, paragraph, runs.get(1));
        assertEquals(Boolean.FALSE, upright.bold(), "ODT: an explicit normal in a span does not switch the bold off.");
        assertEquals(14, upright.fontSize().points(), "ODT: the span lost the inherited size.");
    }

    /** Automatic text styles inherit along their parent chain; cycles terminate. */
    @Test
    void readsOdtNestedTextStyles() {
        String styles = "<office:styles><style:style style:name='Quote' style:family='paragraph'><style:text-properties fo:font-weight='bold' fo:font-size='14pt'/>"
                + "</style:style></office:styles>";
        String automatic = "<style:style style:name='T2' style:family='text'><style:text-properties fo:font-size='9pt'/></style:style>"
                + "<style:style style:name='T1' style:family='text' style:parent-style-name='T2'><style:text-properties fo:font-weight='normal'/></style:style>"
                + "<style:style style:name='C1' style:family='text' style:parent-style-name='C2'><style:text-properties fo:font-size='10pt'/></style:style>"
                + "<style:style style:name='C2' style:family='text' style:parent-style-name='C1'><style:text-properties fo:font-style='italic'/></style:style>";
        String body = "<text:p text:style-name='Quote'>Bold<text:span text:style-name='T1'>small</text:span><text:span text:style-name='C1'>Kreis</text:span></text:p>";
        List<TextRun> runs = runs((Paragraph) odt(odtPackage(styles, automatic, body)).sections().get(0).blocks().get(0));
        assertEquals(3, runs.size());
        assertTrue(Boolean.FALSE.equals(runs.get(1).bold()) && runs.get(1).fontSize().points() == 9, "ODT: the nested text style lost the inherited size or the bold-off.");
        assertTrue(Boolean.TRUE.equals(runs.get(2).italic()) && runs.get(2).fontSize().points() == 10, "ODT: a text style cycle lost the formatting.");
    }

    /** A note body does not take the run formatting of the paragraph with the note. */
    @Test
    void readsOdtNoteFormatting() {
        String styles = "<office:styles><style:style style:name='Quote' style:family='paragraph'><style:text-properties fo:font-weight='bold' fo:font-size='14pt'/>"
                + "</style:style></office:styles>";
        String body = "<text:p text:style-name='Quote'>Text<text:note text:note-class='footnote'><text:note-body><text:p>Footnote</text:p></text:note-body></text:note></text:p>";
        Paragraph paragraph = (Paragraph) odt(odtPackage(styles, "", body)).sections().get(0).blocks().get(0);
        assertEquals(Boolean.TRUE, paragraph.style().bold(), "ODT: the style formatting of the paragraph is missing.");
        Footnote note = paragraph.inlines().stream().filter(Footnote.class::isInstance).map(Footnote.class::cast).findFirst().orElseThrow();
        Paragraph noteParagraph = (Paragraph) note.blocks().get(0);
        TextRun noteRun = runs(noteParagraph).get(0);
        assertTrue(noteParagraph.style().bold() == null && noteRun.bold() == null && noteRun.fontSize() == null,
                "ODT: the note took the run formatting of the paragraph with the note.");
    }

    /** A note body reads the paragraph style of the note's own paragraph. */
    @Test
    void readsOdtNoteParagraphStyle() {
        String styles = "<office:styles><style:style style:name='Footnote' style:family='paragraph'><style:paragraph-properties fo:text-align='center'/>"
                + "<style:text-properties fo:font-style='italic' fo:font-size='9pt'/></style:style></office:styles>";
        String body = "<text:p>Text<text:note text:note-class='footnote'><text:note-body><text:p text:style-name='Footnote'>Footnote</text:p></text:note-body></text:note></text:p>";
        Paragraph outer = (Paragraph) odt(odtPackage(styles, "", body)).sections().get(0).blocks().get(0);
        assertNotEquals(Boolean.TRUE, runs(outer).get(0).italic(), "ODT: the note style reached the paragraph with the note.");
        Paragraph note = (Paragraph) outer.inlines().stream().filter(Footnote.class::isInstance).map(Footnote.class::cast).findFirst().orElseThrow().blocks().get(0);
        assertTrue(Boolean.TRUE.equals(note.style().italic()) && note.style().fontSize() != null && note.style().fontSize().points() == 9,
                "ODT: the run formatting of the note paragraph style is missing.");
        assertNull(runs(note).get(0).italic(), "ODT: the run formatting of the note style was baked into the run.");
        assertEquals(TextAlignment.CENTER, note.style().alignment(), "ODT: the paragraph formatting of the note paragraph style is missing.");
    }

    /** An empty style name is ignored instead of rejecting the file. */
    @Test
    void ignoresEmptyOdtStyleName() {
        Paragraph paragraph = (Paragraph) odt(odtPackage("<office:styles/>", "", "<text:p text:style-name=''>Text</text:p>")).sections().get(0).blocks().get(0);
        assertEquals("Text", runs(paragraph).get(0).text());
    }

    /** The numbering of a paragraph style counts for its paragraphs; numId 0 removes it. */
    @Test
    void readsDocxStyleNumbering() {
        String styles = "<w:styles xmlns:w='" + W + "'><w:style w:type='paragraph' w:styleId='List'><w:pPr><w:numPr><w:numId w:val='7'/><w:ilvl w:val='1'/></w:numPr>"
                + "</w:pPr></w:style></w:styles>";
        String body = "<w:p><w:pPr><w:pStyle w:val='List'/></w:pPr><w:r><w:t>Item</w:t></w:r></w:p>"
                + "<w:p><w:pPr><w:pStyle w:val='List'/><w:numPr><w:numId w:val='0'/></w:numPr></w:pPr><w:r><w:t>Without</w:t></w:r></w:p>";
        String numbering = "<w:numbering xmlns:w='" + W + "'><w:abstractNum w:abstractNumId='0'><w:lvl w:ilvl='0'><w:numFmt w:val='decimal'/></w:lvl>"
                + "<w:lvl w:ilvl='1'><w:numFmt w:val='bullet'/></w:lvl></w:abstractNum><w:num w:numId='7'><w:abstractNumId w:val='0'/></w:num></w:numbering>";
        PortableDocument read = docx(docxPackage(styles, body, "word/numbering.xml", numbering));
        List<Block> blocks = read.sections().get(0).blocks();
        assertTrue(blocks.get(0) instanceof ListBlock list && Lists.level(read, list).kind() == ListKind.BULLET, "DOCX: the numbering of the style is not on the paragraph: " + blocks.get(0));
        assertTrue(blocks.get(1) instanceof Paragraph, "DOCX: numId 0 does not remove the numbering: " + blocks.get(1));
    }

    /** A paragraph style inherits the properties of its parent style (style:parent-style-name). */
    @Test
    void readsOdtStyleInheritance() {
        ParagraphStyle child = style(odt(odtPackage("<office:styles><style:style style:name='Base' style:family='paragraph'><style:paragraph-properties fo:text-align='center' "
                + "fo:margin-top='6pt'/></style:style><style:style style:name='Child' style:family='paragraph' style:parent-style-name='Base'><style:paragraph-properties "
                + "fo:margin-bottom='3pt'/></style:style></office:styles>")), "Child");
        assertEquals(TextAlignment.CENTER, child.alignment(), "ODT: the inherited alignment is missing.");
        assertEquals(6, child.spaceBefore().points(), "ODT: the inherited space before is missing.");
        assertEquals(3, child.spaceAfter().points(), "ODT: the own space after is missing.");
    }

    /** The automatic paragraph styles of the header and footer are not named styles. */
    @Test
    void ignoresOdtBandStyles() {
        Paragraph header = new Paragraph(new TextRun("Head")).withStyle(ParagraphStyle.DEFAULT.withAlignment(TextAlignment.CENTER));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), List.of(new Section(new Paragraph(new TextRun("Text"))).withHeader(new HeaderFooter(header))));
        List<ParagraphStyle> styles = Packages.read(Packages.write(document, DocumentFormat.ODT), DocumentFormat.ODT).styles();
        assertTrue(styles.isEmpty(), "ODT: a generated header style was read as a named style: " + styles.stream().map(ParagraphStyle::styleName).toList());
    }

    private static void requireDefaults(DocumentDefaults defaults, String format) {
        assertEquals("Georgia", defaults.fontFamily(), format + ": the default font is not read.");
        assertEquals(13, defaults.fontSize().points(), format + ": the default size is not read.");
        assertEquals("#112233", defaults.textColor().toString(), format + ": the default color is not read.");
    }

    /** The document-wide run defaults (font, size, colour) are read from both formats. */
    @Test
    void readsDocumentRunDefaults() {
        String styles = "<w:styles xmlns:w='" + W + "'><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii='Georgia'/><w:sz w:val='26'/><w:color w:val='112233'/>"
                + "</w:rPr></w:rPrDefault></w:docDefaults></w:styles>";
        requireDefaults(docx(docxPackage(styles, "<w:p><w:r><w:t>Text</w:t></w:r></w:p>")).defaults(), "DOCX");
        requireDefaults(odt(odtPackage("<office:styles><style:default-style style:family='paragraph'><style:text-properties fo:font-family='\"Georgia\", serif' "
                + "fo:font-size='13pt' fo:color='#112233'/></style:default-style></office:styles>")).defaults(), "ODT");
    }

    /** Custom document defaults survive a write and read in both formats. */
    @Test
    void roundTripsDocumentRunDefaults() {
        DocumentDefaults defaults = DocumentDefaults.DEFAULT.withFontFamily("Georgia").withFontSize(Length.fromPoints(13)).withTextColor(Color.fromHex("112233"))
                .withParagraphStyle(ParagraphStyle.DEFAULT.withAlignment(TextAlignment.CENTER).withSpaceBefore(Length.fromPoints(12)).withLeftIndent(Length.fromPoints(18))
                        .withKeepTogether(true));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), List.of(new Section(new Paragraph(new TextRun("Text"))))).withDefaults(defaults);
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            DocumentDefaults read = Packages.read(Packages.write(document, format), format).defaults();
            requireDefaults(read, format.name());
            assertEquals(TextAlignment.CENTER, read.paragraphStyle().alignment(), format + ": the default paragraph alignment is lost on writing.");
            assertEquals(12, read.paragraphStyle().spaceBefore().points(), format + ": the default paragraph space before is lost on writing.");
            assertEquals(18, points(read.paragraphStyle().leftIndent()), format + ": the default paragraph indent is lost on writing.");
            assertEquals(Boolean.TRUE, read.paragraphStyle().keepTogether(), format + ": the default keep-together is lost on writing.");
        }
    }

    /** A linked paragraph and character style keep their link across a write and read. */
    @Test
    void writesStyleLinks() {
        ParagraphStyle paragraph = ParagraphStyle.DEFAULT.withStyleName("Title").withLinkedStyleName("TitelZeichen");
        CharacterStyle character = new CharacterStyle("TitelZeichen").withBold(true).withLinkedStyleName("Title");
        PortableDocument document = new PortableDocument(new DocumentMetadata(), List.of(new Section(new Paragraph(new TextRun("Text")).withStyle(paragraph))))
                .withStyles(List.of(paragraph)).withCharacterStyles(List.of(character));
        PortableDocument read = Packages.read(Packages.write(document, DocumentFormat.DOCX), DocumentFormat.DOCX);
        assertEquals(1, read.styles().size());
        assertEquals("TitelZeichen", read.styles().get(0).linkedStyleName(), "DOCX: the link of the paragraph style is not written.");
        assertEquals(1, read.characterStyles().size());
        assertEquals("Title", read.characterStyles().get(0).linkedStyleName(), "DOCX: the link of the character style is not written.");
    }

    /** A changed link regenerates the styles instead of keeping the source definitions. */
    @Test
    void writesChangedStyleLinks() {
        String styles = "<w:styles xmlns:w='" + W + "'><w:style w:type='paragraph' w:styleId='Title'><w:name w:val='Title'/><w:link w:val='TitleChar'/></w:style>"
                + "<w:style w:type='character' w:styleId='TitleChar'><w:name w:val='Title Char'/><w:link w:val='Title'/><w:rPr><w:b/></w:rPr></w:style></w:styles>";
        PortableDocument document = docx(docxPackage(styles, null));
        assertEquals(1, document.styles().size());
        PortableDocument changed = document.withStyles(List.of(document.styles().get(0).withLinkedStyleName("Other")));
        assertTrue(Packages.readText(Packages.write(changed, DocumentFormat.DOCX), "word/styles.xml").contains("w:link w:val=\"Other\""), "DOCX: a changed style link is not written.");
    }

    /** A link to a style the reader dropped is not written as a dangling reference. */
    @Test
    void dropsLinksToUnwrittenStyles() {
        // No w:rPr: the character style is dropped by the reader.
        String styles = "<w:styles xmlns:w='" + W + "'><w:style w:type='paragraph' w:styleId='Title'><w:name w:val='Title'/><w:link w:val='TitleChar'/></w:style>"
                + "<w:style w:type='character' w:styleId='TitleChar'><w:name w:val='Title Char'/><w:link w:val='Title'/></w:style></w:styles>";
        PortableDocument document = docx(docxPackage(styles, null));
        assertTrue(document.characterStyles().isEmpty(), "DOCX: a character style without rPr must be dropped.");
        assertEquals(1, document.styles().size());
        assertNull(document.styles().get(0).linkedStyleName(), "DOCX: a link to a dropped character style was kept.");
    }
}
