package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocPropertyField;
import com.maganati.reglet.DocVariableField;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.PageRefField;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.UnsupportedContentBehavior;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Port of PdfBandChecks: headers and footers with the full block layout, and page/property/variable fields. */
class PdfBandTest {
    private static final double PAGE_HEIGHT = PageSize.A4.height().points();

    private record Written(byte[] pdf, WriteResult result) {
        String content() {
            return PdfStreams.decompress(pdf);
        }
    }

    private static Written write(PortableDocument document) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().write(document, buffer);
        return new Written(buffer.toByteArray(), result);
    }

    private static Written write(Section section) throws IOException {
        return write(new PortableDocument(new DocumentMetadata(), section));
    }

    /** The baseline (y) of the first text piece that equals the text. */
    private static double baseline(String content, String text) {
        Matcher match = Pattern.compile("[0-9.]+ ([0-9.]+) Td\n\\(" + Pattern.quote(text) + "\\) Tj").matcher(content);
        assertTrue(match.find(), "text '" + text + "' is drawn");
        return Double.parseDouble(match.group(1));
    }

    private static long count(String content, String regex) {
        return Pattern.compile(regex).matcher(content).results().count();
    }

    @Test
    void drawsImagesTablesAndFormattingInBands() throws IOException {
        byte[] logo = TestImages.png(8, 4, 6, 8, (x, y) -> new int[] {200, 0, 0, x < 4 ? 0 : 255});
        Section section = new Section(new Paragraph(new TextRun("Body")))
                .withHeader(new HeaderFooter(List.of(new ImageBlock(logo, ImageMediaType.PNG).withWidth(Length.fromPoints(40)).withHeight(Length.fromPoints(20)),
                        new Heading(HeadingLevel.LEVEL2, new TextRun("Letterhead")), new TableBlock(List.of(new TableRow(new TableCell("Left"), new TableCell("Right")))))))
                .withFooter(new HeaderFooter(List.<Block>of(new Paragraph(List.of(new TextRun("Bold").withBold(true).withColor(new Color(255, 0, 0)), new TextRun(" "),
                        new TextRun("Small").withFontSize(Length.fromPoints(7)))))));
        Written written = write(section);
        String content = written.content();
        assertFalse(written.result().hasWarnings(), written.result().warnings().toString());
        assertTrue(content.contains("/Im1 Do") && new String(written.pdf(), StandardCharsets.ISO_8859_1).contains("/SMask"));
        assertTrue(content.contains("(Letterhead) Tj") && content.contains("(Left) Tj") && content.contains("(Right) Tj"));
        assertTrue(content.contains("/F2 ") && content.contains("1 0 0 rg") && Pattern.compile("/F\\d+ 7 Tf").matcher(content).find());
    }

    @Test
    void placesBandsLikeWord() throws IOException {
        String content = write(new Section(new Paragraph(new TextRun("Body"))).withHeader(new HeaderFooter(List.<Block>of(new Paragraph(new TextRun("Head")))))
                .withFooter(new HeaderFooter(List.<Block>of(new Paragraph(new TextRun("Foot")))))).content();
        double head = baseline(content, "Head");
        double foot = baseline(content, "Foot");
        double body = baseline(content, "Body");
        assertTrue(head < PAGE_HEIGHT - 36 && head > PAGE_HEIGHT - 36 - 14, "the header starts 36 pt below the top edge");
        assertTrue(foot > 36 && foot < 36 + 14, "the footer ends 36 pt above the bottom edge");
        assertTrue(body < PAGE_HEIGHT - 72 && body > PAGE_HEIGHT - 72 - 14, "the body starts at the top margin");
    }

    @Test
    void pushesBodyBelowTallBands() throws IOException {
        HeaderFooter footer = new HeaderFooter(List.<Block>of(new Paragraph(new TextRun("Line1")), new Paragraph(new TextRun("Line2")),
                new Paragraph(new TextRun("Line3")), new Paragraph(new TextRun("Line4"))));
        Section section = new Section(new Paragraph(new TextRun("Body")))
                .withHeader(new HeaderFooter(List.<Block>of(new ImageBlock(TestImages.rgbPng(4, 4, 0, 0, 255), ImageMediaType.PNG).withWidth(Length.fromPoints(100))
                        .withHeight(Length.fromPoints(100))))).withFooter(footer);
        String content = write(section).content();
        assertTrue(baseline(content, "Body") < PAGE_HEIGHT - 36 - 100, "a tall header pushes the body down");
        assertTrue(baseline(content, "Line4") > 36 - 1e-6 && baseline(content, "Line1") > baseline(content, "Line4"));
        List<Block> rows = new ArrayList<>();
        for (int index = 0; index < 80; index++) {
            rows.add(new Paragraph(new TextRun("Row" + index)));
        }
        String longContent = write(new Section(rows).withFooter(footer)).content();
        double lowest = Pattern.compile("[0-9.]+ ([0-9.]+) Td\n\\(Row\\d+\\) Tj").matcher(longContent).results().mapToDouble(match -> Double.parseDouble(match.group(1))).min().orElseThrow();
        assertTrue(lowest > baseline(longContent, "Line1"), "the body ends above a tall footer");
    }

    @Test
    void keepsBandsOutOfStructureAndOutline() throws IOException {
        Written written = write(new Section(new Paragraph(new TextRun("Body"))).withHeader(new HeaderFooter(List.of(
                new Heading(HeadingLevel.LEVEL1, List.<Inline>of(new Bookmark("InHeader"), new TextRun("HeaderHeading"))), new TableBlock(List.of(new TableRow(new TableCell("Cell"))))))));
        String raw = new String(written.pdf(), StandardCharsets.ISO_8859_1);
        String content = written.content();
        assertFalse(raw.contains("/Outlines"), "a heading in the header adds no outline entry");
        assertTrue(raw.contains("(InHeader)"), "a bookmark in the header gets a named destination");
        assertTrue(!raw.contains("/S /H1") && !raw.contains("/S /Table"), "band content is not tagged");
        int artifact = content.indexOf("/Artifact BMC");
        int heading = content.indexOf("(HeaderHeading) Tj");
        assertTrue(artifact >= 0 && artifact < heading, "the band is an artifact");
        assertFalse(content.substring(artifact, heading).contains("BDC"), "no tagged content inside the band");
    }

    @Test
    void reportsUnrenderableBandContent() throws IOException {
        Section section = new Section(List.<Block>of(new Paragraph(new TextRun("Body")), new PageBreak(), new Paragraph(new TextRun("More"))))
                .withFooter(new HeaderFooter(List.of(new Paragraph(List.of(new TextRun("Note"), new Footnote(new Paragraph(new TextRun("footnote text"))))), new PageBreak())));
        Written written = write(section);
        assertEquals(1, written.result().warnings().stream().filter(warning -> warning.message().contains("note in a header or footer")).count(), "reported once");
        assertTrue(written.result().warnings().stream().anyMatch(warning -> warning.message().contains("PageBreak in a header or footer")));
        String content = written.content();
        assertTrue(content.contains("(Note) Tj") && content.contains("(footnote) Tj") && content.contains("(text) Tj"), "the band note is drawn in the band");
        assertTrue(DocumentReader.readPdfPages(new ByteArrayInputStream(written.pdf())).stream().noneMatch(page -> page.contains("1. footnote")));
        Section huge = new Section(new Paragraph(new TextRun("Body"))).withHeader(new HeaderFooter(List.<Block>of(
                new ImageBlock(TestImages.rgbPng(2, 2, 0, 0, 0), ImageMediaType.PNG).withWidth(Length.fromPoints(100)).withHeight(Length.fromPoints(700)))));
        assertTrue(baseline(write(huge).content(), "Body") > PAGE_HEIGHT / 3, "a header is limited to a third of the page");
    }

    @Test
    void resolvesPageReferences() throws IOException {
        Written written = write(new Section(List.<Block>of(new Paragraph(List.of(new TextRun("See "), new PageRefField("Target"), new TextRun(" and "), new PageRefField("Early"))),
                new Paragraph(List.of(new Bookmark("Early"), new TextRun("Early"))), new PageBreak(), new PageBreak(),
                new Paragraph(List.of(new Bookmark("Target"), new TextRun("Target"))))).withPageNumberStart(10));
        String content = written.content();
        assertFalse(written.result().hasWarnings(), written.result().warnings().toString());
        assertTrue(content.contains("(12) Tj") && content.contains("(10) Tj") && !content.contains("(0) Tj"));
        assertTrue(write(new Section(new Paragraph(new PageNumberField())).withPageNumberStart(7)).content().contains("(7) Tj"), "PAGE follows PageNumberStart");
        String banded = write(new Section(List.<Block>of(new Paragraph(new TextRun("One")), new PageBreak(), new Paragraph(List.of(new Bookmark("Appendix"), new TextRun("Appendix")))))
                .withFooter(new HeaderFooter(List.<Block>of(new Paragraph(List.of(new TextRun("Appendix on "), new PageRefField("Appendix"))))))).content();
        assertEquals(2, count(banded, "\\(2\\) Tj"), "PAGEREF in the footer is resolved on every page");
    }

    @Test
    void resolvesPropertiesAndVariables() throws IOException {
        DocumentMetadata metadata = new DocumentMetadata().withTitle("Offer").withAuthor("Jane").withSubject("Pricing").withKeywords(List.of("alpha", "beta"))
                .withCreated(OffsetDateTime.of(2026, 9, 25, 10, 0, 0, 0, ZoneOffset.UTC)).withCustomProperties(Map.of("Client", "ACME"));
        Written written = write(new PortableDocument(metadata, new Section(new Paragraph(List.of(new DocPropertyField("Title"), new TextRun(" "), new DocPropertyField("author"),
                new TextRun(" "), new DocPropertyField("Subject"), new TextRun(" "), new DocPropertyField("Keywords"), new TextRun(" "), new DocPropertyField("CreateTime"),
                new TextRun(" "), new DocPropertyField("client"))))));
        assertFalse(written.result().hasWarnings(), written.result().warnings().toString());
        String text = PdfStreams.extractText(written.pdf());
        for (String expected : List.of("Offer", "Jane", "Pricing", "alpha,", "beta", "2026-09-25", "ACME")) {
            assertTrue(text.contains(expected), expected);
        }
        Written variables = write(new PortableDocument(new DocumentMetadata().withVariables(Map.of("CaseNumber", "AZ-4711")),
                new Section(new Paragraph(new DocVariableField("casenumber"))).withHeader(new HeaderFooter(List.<Block>of(new Paragraph(new DocVariableField("CaseNumber")))))));
        assertFalse(variables.result().hasWarnings());
        assertEquals(2, count(variables.content(), "\\(AZ-4711\\) Tj"), "DOCVARIABLE resolves in the body and the header");
    }

    @Test
    void reportsUnresolvableFields() throws IOException {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.of(new PageRefField("Missing"), new DocPropertyField("Nope"),
                new DocVariableField("Unset")))));
        List<String> messages = write(document).result().warnings().stream().map(warning -> warning.message()).toList();
        assertTrue(messages.stream().anyMatch(message -> message.contains("bookmark 'Missing'")), messages.toString());
        assertTrue(messages.stream().anyMatch(message -> message.contains("document property 'Nope'")));
        assertTrue(messages.stream().anyMatch(message -> message.contains("document variable 'Unset'")));
        assertThrows(UnsupportedFeatureException.class, () -> new PdfDocumentWriter().write(document, new ByteArrayOutputStream(),
                PdfWriteOptions.DEFAULT.withUnsupportedContent(UnsupportedContentBehavior.FAIL)));
    }
}
