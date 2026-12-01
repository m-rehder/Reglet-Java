package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.Comment;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Field;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.HorizontalAnchor;
import com.maganati.reglet.HorizontalFloatAlignment;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageCrop;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ImageWrap;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageCountField;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.PageOrientation;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.TrackedChange;
import com.maganati.reglet.TrackedChangeKind;
import com.maganati.reglet.UnsupportedContentBehavior;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.VerticalAnchor;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.docx.DocxDocumentReader;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.fonts.FontFace;
import com.maganati.reglet.odt.OdtDocumentReader;
import com.maganati.reglet.pdf.HtmlOutput;
import com.maganati.reglet.pdf.PdfCanvas;
import com.maganati.reglet.pdf.PdfCanvasFont;
import com.maganati.reglet.pdf.PdfCanvasPage;
import com.maganati.reglet.pdf.PdfDocumentReader;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfHtmlOptions;
import com.maganati.reglet.pdf.PdfWriteOptions;
import com.maganati.reglet.pdf.TextAnchor;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Ports of DiagnosticsReportChecks and HtmlPagedChecks (ADR-0039). */
class DiagnosticsReportAndHtmlPagedTest {
    // --- DiagnosticsReportChecks ---------------------------------------------------------------------------------

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    private static ReadResult readDocx(String body) throws IOException {
        byte[] zip = Packages.zip("word/document.xml", "<w:document xmlns:w='" + W + "'><w:body>" + body + "</w:body></w:document>");
        return new DocxDocumentReader().read(new ByteArrayInputStream(zip));
    }

    private static ReadResult readOdt(String body) throws IOException {
        byte[] zip = Packages.zip("content.xml", "<office:document-content xmlns:office='urn:oasis:names:tc:opendocument:xmlns:office:1.0'"
                + " xmlns:text='urn:oasis:names:tc:opendocument:xmlns:text:1.0' xmlns:draw='urn:oasis:names:tc:opendocument:xmlns:drawing:1.0'"
                + " xmlns:dc='http://purl.org/dc/elements/1.1/'>" + body + "</office:document-content>");
        return new OdtDocumentReader().read(new ByteArrayInputStream(zip));
    }

    private static List<Inline> inlines(PortableDocument document) {
        return document.sections().stream().flatMap(section -> section.blocks().stream()).filter(Paragraph.class::isInstance).flatMap(block -> ((Paragraph) block).inlines().stream()).toList();
    }

    private static String plainText(PortableDocument document) {
        return inlines(document).stream().filter(TextRun.class::isInstance).map(run -> ((TextRun) run).text()).collect(Collectors.joining());
    }

    private static boolean warns(ReadResult result, String text) {
        return result.warnings().stream().anyMatch(warning -> warning.message().contains(text));
    }

    @Test
    void readsGeneralDocxFields() throws IOException {
        ReadResult result = readDocx("<w:p><w:r><w:t>a</w:t></w:r><w:fldSimple w:instr=' IF 1 = 1 \"yes\" \"no\" '><w:r><w:t>yes</w:t></w:r></w:fldSimple>"
                + "<w:r><w:fldChar w:fldCharType='begin'/></w:r><w:r><w:instrText> SEQ Figure </w:instrText></w:r><w:r><w:fldChar w:fldCharType='separate'/></w:r>"
                + "<w:r><w:t>1</w:t></w:r><w:r><w:fldChar w:fldCharType='end'/></w:r></w:p>");
        List<Field> fields = inlines(result.document()).stream().filter(Field.class::isInstance).map(Field.class::cast).toList();
        assertTrue(fields.stream().anyMatch(field -> field.instruction().equals("IF 1 = 1 \"yes\" \"no\"") && "yes".equals(field.result())), fields.toString());
        assertTrue(fields.stream().anyMatch(field -> field.instruction().equals("SEQ Figure") && "1".equals(field.result())));
        assertFalse(warns(result, "field '"), "a kept field is not reported");
    }

    @Test
    void reportsDocxCommentsAndModelsTrackedDeletions() throws IOException {
        ReadResult result = readDocx("<w:p><w:commentRangeStart w:id='1'/><w:r><w:t>keep</w:t></w:r><w:commentRangeEnd w:id='1'/><w:r><w:commentReference w:id='1'/></w:r>"
                + "<w:del w:id='2' w:author='Author'><w:r><w:delText>gone</w:delText></w:r></w:del></w:p>");
        assertTrue(warns(result, "comment"), "a comment anchor is reported");
        assertFalse(warns(result, "tracked change"), "a tracked deletion is not reported");
        assertTrue(inlines(result.document()).stream().anyMatch(inline -> inline instanceof TrackedChange change && change.kind() == TrackedChangeKind.DELETION && change.author().equals("Author")));
        assertTrue(plainText(result.document()).contains("keep") && plainText(result.document()).contains("gone"));
        assertTrue(result.document().sourceHasUnmodelledContent(), "the loss report is armed for a changed body");
        assertTrue(warns(readDocx("<w:p><w:r><w:object xmlns:o='urn:schemas-microsoft-com:office:office'><o:OLEObject ProgID='Excel.Sheet.12'/></w:object></w:r></w:p>"),
                "Excel.Sheet.12"), "the embedded object is named by its program id");
    }

    @Test
    void reportsOdtUnmappedFieldsAndDrawings() throws IOException {
        ReadResult result = readOdt("<office:body><office:text><text:p><text:chapter text:display='name'>Chapter 1</text:chapter>"
                + "<office:annotation><dc:creator>Alice</dc:creator><text:p>Note</text:p></office:annotation><draw:rect draw:name='Box'/></text:p></office:text></office:body>");
        assertTrue(warns(result, "text:chapter"), "an unsupported ODF field is named");
        assertTrue(result.warnings().stream().noneMatch(warning -> warning.message().toLowerCase().contains("comment"))
                && inlines(result.document()).stream().anyMatch(inline -> inline instanceof Comment comment && comment.author().equals("Alice")), "a comment is modelled, not reported");
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("draw:rect") && warning.message().contains("Box")), "a drawing object is named");
        assertTrue(plainText(result.document()).contains("Chapter 1") && !plainText(result.document()).contains("Note"));
    }

    // --- HtmlPagedChecks -----------------------------------------------------------------------------------------

    private static final PdfWriteOptions OPTIONS = PdfWriteOptions.DEFAULT.withFontCollection(FontCollection.EMPTY.add("Hello Sans", FontFace.load(SyntheticFont.pdfA())));

    static PortableDocument offer() {
        List<TableRow> rows = new ArrayList<>(List.of(new TableRow(new TableCell("Item"), new TableCell("Price")).withHeader(true)));
        for (int index = 1; index <= 110; index++) {
            rows.add(new TableRow(new TableCell("Position " + index), new TableCell((index * 3) + ",50 EUR")));
        }
        HeaderFooter footer = new HeaderFooter(new Paragraph(List.of(new TextRun("Page "), new PageNumberField(), new TextRun(" of "), new PageCountField())));
        HeaderFooter header = new HeaderFooter(new Paragraph(new TextRun("Hello").withFontFamily("Hello Sans")));
        ImageBlock logo = new ImageBlock(TestImages.rgbPng(40, 20, 0, 0, 255), ImageMediaType.PNG).withWidth(Length.fromPoints(80)).withHeight(Length.fromPoints(40))
                .withWrap(ImageWrap.IN_FRONT).withHorizontalRelativeTo(HorizontalAnchor.PAGE).withHorizontalAlignment(HorizontalFloatAlignment.RIGHT)
                .withVerticalRelativeTo(VerticalAnchor.PAGE).withOffsetY(Length.fromMillimeters(15));
        return new PortableDocument(new DocumentMetadata().withTitle("Offer"), List.of(
                new Section(List.<Block>of(logo, new Paragraph(new TextRun("Dear customer, this offer lists the positions below.")), new TableBlock(rows))).withHeader(header).withFooter(footer),
                new Section(new Paragraph(new TextRun("Landscape appendix."))).withOrientation(PageOrientation.LANDSCAPE).withFooter(footer)));
    }

    private static String unescape(String text) {
        return text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&");
    }

    private static List<String> pageTexts(String html) {
        String[] pages = html.split("<div class=\"[a-z-]*page\"", -1);
        List<String> texts = new ArrayList<>();
        Pattern text = Pattern.compile("<text[^>]*>([^<]*)</text>");
        for (int index = 1; index < pages.length; index++) {
            Matcher matcher = text.matcher(pages[index]);
            StringBuilder page = new StringBuilder();
            while (matcher.find()) {
                page.append(unescape(matcher.group(1)));
            }
            texts.add(page.toString());
        }
        return texts;
    }

    private static String squeeze(String text) {
        return text.replaceAll("\\s+", "");
    }

    private static int count(String html, String regex) {
        return (int) Pattern.compile(regex).matcher(html).results().count();
    }

    private record Html(String text, WriteResult result) {}

    private static Html html(PortableDocument document, PdfWriteOptions options, PdfHtmlOptions html) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().writeHtml(document, buffer, options, html);
        return new Html(buffer.toString(StandardCharsets.UTF_8), result);
    }

    @Test
    void pagesMatchThePdf() throws IOException {
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(offer(), pdf, OPTIONS);
        Html written = html(offer(), OPTIONS, PdfHtmlOptions.DEFAULT);
        String html = written.text();
        List<String> pdfTexts = new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(pdf.toByteArray()));
        List<String> htmlTexts = pageTexts(html);
        assertTrue(pdfTexts.size() >= 4 && htmlTexts.size() == pdfTexts.size(), htmlTexts.size() + " / " + pdfTexts.size());
        for (int index = 0; index < pdfTexts.size(); index++) {
            assertEquals(squeeze(pdfTexts.get(index)), squeeze(htmlTexts.get(index)), "page " + (index + 1));
        }
        assertTrue(htmlTexts.get(1).contains("Page 2 of " + pdfTexts.size()), "the footer fields are resolved per page");
        assertTrue(htmlTexts.stream().filter(text -> text.contains("Item") && text.contains("Price")).count() >= 3, "the header row repeats");
        assertTrue(Pattern.compile("style=\"width:841.89\\d*pt;height:595.27\\d*pt\"").matcher(html).find(), "the landscape page has its size");
        assertTrue(count(html, "@font-face") == 1 && html.contains("data:font/ttf;base64,"), "the used font is embedded once");
        assertEquals(1, count(html, "<image id="), "the logo is embedded once");
        assertTrue(html.startsWith("<!DOCTYPE html>") && html.contains("<title>Offer</title>"));
        assertFalse(written.result().hasWarnings(), written.result().warnings().toString());
    }

    @Test
    void canvasPagesMatchThePdf() throws IOException {
        PdfCanvas canvas = new PdfCanvas(OPTIONS);
        PdfCanvasFont font = new PdfCanvasFont("Hello Sans");
        byte[] png = TestImages.rgbPng(10, 10, 255, 0, 0);
        PdfCanvasPage page = canvas.addPage(PageSize.A3, PageOrientation.LANDSCAPE);
        page.drawRectangle(20, 20, 200, 30, Color.fromRgb(230, 230, 230), null, 0);
        page.drawLine(20, 50, 220, 50, 0.5, Color.BLACK);
        page.drawText("Hello", font, 12, 220, 40, TextAnchor.CENTER_RIGHT, Color.BLACK);
        page.drawImage(png, 300, 100, 50, 50);
        page.drawImage(png, 400, 100, 20, 20);
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        canvas.writeHtml(buffer, PdfHtmlOptions.DEFAULT);
        String html = buffer.toString(StandardCharsets.UTF_8);
        assertTrue(Pattern.compile("style=\"width:1190.55\\d*pt;height:841.8\\d*pt\"").matcher(html).find(), "A3 landscape");
        assertTrue(count(html, "<image id=") == 1 && count(html, "<use href=") == 2, "the image drawn twice is embedded once");
        Matcher text = Pattern.compile("<text class=\"[^\"]+\" x=\"([^\"]+)\" y=\"([^\"]+)\" textLength=\"([^\"]+)\"[^>]*>Hello</text>").matcher(html);
        assertTrue(text.find(), "the text is drawn with its length");
        assertEquals(220, Double.parseDouble(text.group(1)) + Double.parseDouble(text.group(3)), 0.01, "the right-aligned text ends at its point");
        // Centre anchor with ascender 800 and descender 200: the baseline is 12 * 0.3 below the point.
        assertEquals(43.6, Double.parseDouble(text.group(2)), 0.01, "the text sits on the PDF's baseline");
        assertTrue(html.contains("<path d=\"M20 791.89L220 791.89\" transform=\"matrix(1 0 0 -1 0 841.89)\""), "the line is at the PDF's place");
    }

    @Test
    void standardFontsKeepTheirWidths() throws IOException {
        // Each run is drawn with the PDF's advance as textLength; a bold or italic standard font measured with the regular
        // metrics was squeezed and left a gap before the next word.
        Paragraph paragraph = new Paragraph(List.<Inline>of(new TextRun("Please pay "), new TextRun("the following").withBold(true), new TextRun(" by "),
                new TextRun("Friday").withItalic(true), new TextRun(" now")));
        String html = html(new PortableDocument(new DocumentMetadata(), new Section(paragraph)), PdfWriteOptions.DEFAULT, PdfHtmlOptions.DEFAULT).text();
        Matcher matcher = Pattern.compile("<text class=\"[^\"]+\" x=\"([\\d.]+)\" y=\"[\\d.]+\" textLength=\"([\\d.]+)\"").matcher(html);
        List<double[]> texts = new ArrayList<>();
        while (matcher.find()) {
            texts.add(new double[] {Double.parseDouble(matcher.group(1)), Double.parseDouble(matcher.group(2))});
        }
        assertEquals(5, texts.size(), "one text per run of one style");
        for (int index = 0; index + 1 < texts.size(); index++) {
            assertEquals(texts.get(index + 1)[0], texts.get(index)[0] + texts.get(index)[1], 0.01, "text " + index + " ends where the next begins");
        }
    }

    @Test
    void textDocumentsStaySmall() throws IOException {
        // A line of one style is one text element with classes for font, size and fill, not one element per word.
        String[] words = "the quick brown fox jumps over a lazy dog while five boxing wizards jump quickly".split(" ");
        List<Block> paragraphs = new ArrayList<>();
        for (int index = 0; index < 40; index++) {
            StringBuilder line = new StringBuilder();
            for (int word = 0; word < 60; word++) {
                line.append(word == 0 ? "" : " ").append(words[((word * 7) + index) % words.length]);
            }
            paragraphs.add(new Paragraph(new TextRun(line + ".")));
        }
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(paragraphs));
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document, pdf, PdfWriteOptions.DEFAULT);
        String html = html(document, PdfWriteOptions.DEFAULT, PdfHtmlOptions.DEFAULT.withOutput(HtmlOutput.FRAGMENT)).text();
        int htmlLength = html.getBytes(StandardCharsets.UTF_8).length;
        List<String> pdfTexts = new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(pdf.toByteArray()));
        List<String> htmlTexts = pageTexts(html);
        assertTrue(pdfTexts.size() >= 3, "several pages: " + pdfTexts.size());
        assertTrue(htmlLength <= pdf.size() * 4, "the HTML is at most four times the PDF (" + htmlLength + " / " + pdf.size() + " bytes)");
        assertEquals(pdfTexts.size(), htmlTexts.size());
        for (int index = 0; index < pdfTexts.size(); index++) {
            assertEquals(squeeze(pdfTexts.get(index)), squeeze(htmlTexts.get(index)), "page " + (index + 1));
        }
        assertFalse(html.contains("<text transform") || Pattern.compile("<text[^>]* style=").matcher(html).find(), "upright text has x and y and a class");
    }

    private static Set<String> groups(String html, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(html);
        Set<String> found = new HashSet<>();
        while (matcher.find()) {
            found.add(matcher.group(1));
        }
        return found;
    }

    @Test
    void fragmentsAreScoped() throws IOException {
        PdfHtmlOptions fragment = PdfHtmlOptions.DEFAULT.withOutput(HtmlOutput.FRAGMENT).withClassPrefix("doc-");
        String html = html(offer(), OPTIONS, fragment).text();
        assertTrue(html.startsWith("<div class=\"doc-document\">") && !html.contains("<html") && !html.contains("<body"), "a fragment is one root element");
        Matcher css = Pattern.compile("<style>(.*?)</style>", Pattern.DOTALL).matcher(html);
        assertTrue(css.find());
        String rules = css.group(1).replaceAll("@font-face\\{[^}]*\\}", "");
        Matcher rule = Pattern.compile("(^|\\})([^{]+)\\{").matcher(rules);
        while (rule.find()) {
            assertTrue(rule.group(2).startsWith(".doc-"), "every rule selects a prefixed class: " + rule.group(2));
        }
        String second = html(new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("Other").withFontFamily("Hello Sans")))), OPTIONS, fragment).text();
        Set<String> ids = groups(html, "id=\"([^\"]+)\"");
        Set<String> families = groups(html, "font-family:\"([^\"]+)\"");
        assertTrue(groups(second, "id=\"([^\"]+)\"").stream().noneMatch(ids::contains), "two fragments share no id");
        assertTrue(groups(second, "font-family:\"([^\"]+)\"").stream().noneMatch(families::contains), "two fragments share no font family name");
        assertThrows(IllegalArgumentException.class, () -> PdfHtmlOptions.DEFAULT.withClassPrefix("a}b"));
    }

    @Test
    void clipsCroppedImagesAndReportsApproximations() throws IOException {
        ImageBlock cropped = new ImageBlock(TestImages.rgbPng(20, 20, 0, 128, 0), ImageMediaType.PNG).withWidth(Length.fromPoints(100)).withHeight(Length.fromPoints(100))
                .withCrop(new ImageCrop(0.25, 0.25, 0.25, 0.25));
        String html = html(new PortableDocument(new DocumentMetadata(), new Section(cropped)), OPTIONS, PdfHtmlOptions.DEFAULT).text();
        Matcher clip = Pattern.compile("<clipPath id=\"([^\"]+)\"[^>]*><path d=\"([^\"]+)\"").matcher(html);
        assertTrue(clip.find(), "the crop becomes a clip path");
        assertTrue(html.contains("<g clip-path=\"url(#" + clip.group(1) + ")\"><use href="), "the image is drawn inside the clip");
        byte[] svg = ("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"100\" height=\"50\"><defs><linearGradient id=\"g\"><stop offset=\"0\" stop-color=\"#f00\"/>"
                + "<stop offset=\"1\" stop-color=\"#00f\"/></linearGradient></defs><rect width=\"100\" height=\"50\" fill=\"url(#g)\"/></svg>").getBytes(StandardCharsets.UTF_8);
        PortableDocument gradient = new PortableDocument(new DocumentMetadata(), new Section(new ImageBlock(svg, ImageMediaType.SVG)));
        assertTrue(html(gradient, OPTIONS, PdfHtmlOptions.DEFAULT).result().warnings().stream().anyMatch(warning -> warning.message().contains("gradient")));
        assertThrows(UnsupportedFeatureException.class, () -> html(gradient, OPTIONS.withUnsupportedContent(UnsupportedContentBehavior.FAIL), PdfHtmlOptions.DEFAULT));
    }
}
