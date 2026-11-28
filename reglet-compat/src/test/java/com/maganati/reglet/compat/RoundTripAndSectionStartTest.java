package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.ColumnBreak;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.PageOrientation;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.SectionStartType;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Ports of RoundTripChecks (O05, with DocumentComparer) and SectionStartChecks (AI02). */
class RoundTripAndSectionStartTest {
    // --- RoundTripChecks -----------------------------------------------------------------------------------------

    /** The table layout the formats materialize in every table, and the heading typography the readers apply (AJ01). */
    private static final List<String> ALLOWED = List.of(".Border", ".CellPadding", ".ColumnWidths", ".WidthPercent", ".Style", ".Padding",
            "(Heading).Inlines[0](TextRun).Bold", "(Heading).Inlines[0](TextRun).FontSize");

    private static PortableDocument build(boolean paragraphStyles) {
        DocumentMetadata metadata = new DocumentMetadata().withTitle("Title").withAuthor("Author").withSubject("Subject").withKeywords(List.of("one", "two"))
                .withLanguage("de-DE").withCreated(OffsetDateTime.of(2026, 9, 24, 14, 30, 5, 0, ZoneOffset.ofHours(2)));
        Paragraph styled = new Paragraph(List.of(new TextRun("Normal "), new TextRun("bold").withBold(true),
                new TextRun(" italic ").withItalic(true).withFontSize(Length.fromPoints(14)).withColor(Color.fromHex("#112233")).withFontFamily("Arial"),
                new TextRun("u").withUnderline(true))).withStyle(paragraphStyles ? new ParagraphStyle().withAlignment(TextAlignment.JUSTIFY)
                .withSpaceBefore(Length.fromPoints(12)).withSpaceAfter(Length.fromPoints(8)).withLeftIndent(Length.fromPoints(24)).withRightIndent(Length.fromPoints(6))
                : ParagraphStyle.DEFAULT);
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell("A"), new TableCell("B")).withHeader(true), new TableRow(new TableCell("1"), new TableCell("2"))));
        Section first = new Section(List.<Block>of(new Heading(HeadingLevel.LEVEL1, new TextRun("Title")), styled,
                Lists.list(ListKind.BULLET, List.of(new ListItem(new Paragraph(new TextRun("a"))), new ListItem(new Paragraph(new TextRun("b"))))),
                Lists.list(ListKind.NUMBER, List.of(new ListItem(new Paragraph(new TextRun("1"))), new ListItem(new Paragraph(new TextRun("2"))))), table, new PageBreak()))
                .withPageSize(PageSize.LETTER).withMargins(PageMargins.NORMAL).withOrientation(PageOrientation.PORTRAIT);
        Section second = new Section(new Paragraph(List.of(new TextRun("Page "), new PageNumberField()))).withPageSize(new PageSize(Length.fromPoints(600), Length.fromPoints(800)))
                .withMargins(PageMargins.NORMAL).withOrientation(PageOrientation.PORTRAIT);
        return Lists.fix(new PortableDocument(metadata, List.of(first, second)));
    }

    private static PortableDocument writeRead(PortableDocument document, DocumentFormat format) {
        return Packages.read(Packages.write(document, format), format);
    }

    private static void requireEqual(PortableDocument expected, PortableDocument actual, List<String> allowed) {
        List<DocumentComparer.Difference> differences = DocumentComparer.compare(expected, actual).stream()
                .filter(difference -> allowed.stream().noneMatch(path -> difference.path().contains(path))).toList();
        assertEquals("", differences.stream().map(DocumentComparer.Difference::toString).collect(Collectors.joining("\n")));
    }

    @Test
    void roundTripsStably() {
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            PortableDocument first = writeRead(build(true), format);
            requireEqual(first, writeRead(first, format), List.of());
        }
    }

    @Test
    void readsBackTheSource() {
        requireEqual(build(true), writeRead(build(true), DocumentFormat.DOCX), ALLOWED);
        requireEqual(build(false), writeRead(build(false), DocumentFormat.ODT), ALLOWED);
    }

    @Test
    void comparerFindsADifference() {
        PortableDocument changed = build(true).withMetadata(build(true).metadata().withTitle("Other"));
        assertTrue(DocumentComparer.compare(build(true), changed).stream().anyMatch(difference -> difference.path().equals("Document.Metadata.Title")),
                DocumentComparer.compare(build(true), changed).toString());
    }

    // --- SectionStartChecks --------------------------------------------------------------------------------------

    private static PortableDocument twoSections(SectionStartType startType) {
        return new PortableDocument(new DocumentMetadata().withTitle("Section start"), List.of(new Section(new Paragraph(new TextRun("First"))),
                new Section(new Paragraph(new TextRun("Text"))).withStartType(startType)));
    }

    private static List<String> pages(PortableDocument document) throws IOException {
        return DocumentReader.readPdfPages(new ByteArrayInputStream(Packages.write(document, DocumentFormat.PDF)));
    }

    @Test
    void writesAndReadsDocxStartType() {
        String document = Packages.readText(Packages.write(twoSections(SectionStartType.CONTINUOUS), DocumentFormat.DOCX), "word/document.xml");
        assertTrue(document.contains("<w:type w:val=\"continuous\""));
        String withHeader = Packages.readText(Packages.write(new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("Text")))
                .withStartType(SectionStartType.CONTINUOUS).withFirstHeader(new HeaderFooter(new Paragraph(new TextRun("Head"))))), DocumentFormat.DOCX), "word/document.xml");
        String section = withHeader.substring(withHeader.indexOf("<w:sectPr"));
        int reference = section.indexOf("<w:headerReference");
        int type = section.indexOf("<w:type");
        assertTrue(reference >= 0 && type > reference && section.indexOf("<w:titlePg") > type, "CT_SectPr order: references, type, titlePg");
        List<Section> sections = Packages.read(Packages.write(twoSections(SectionStartType.ODD_PAGE), DocumentFormat.DOCX), DocumentFormat.DOCX).sections();
        assertTrue(sections.size() == 2 && sections.get(0).startType() == SectionStartType.NEXT_PAGE && sections.get(1).startType() == SectionStartType.ODD_PAGE);
        assertFalse(Packages.readText(Packages.write(twoSections(SectionStartType.CONTINUOUS), DocumentFormat.ODT), "content.xml").contains("text:style-name=\"SectBreak2\""),
                "ODT: a continuous section starts no new page");
    }

    @Test
    void placesSectionsInPdf() throws IOException {
        List<String> continuous = pages(twoSections(SectionStartType.CONTINUOUS));
        assertTrue(continuous.size() == 1 && continuous.get(0).contains("First") && continuous.get(0).contains("Text"));
        List<String> odd = pages(twoSections(SectionStartType.ODD_PAGE));
        assertTrue(odd.size() == 3 && odd.get(1).strip().isEmpty() && odd.get(2).contains("Text"), odd.toString());
        assertEquals(2, pages(twoSections(SectionStartType.NEXT_PAGE)).size());
        Section first = new Section(List.<Block>of(new Paragraph(new TextRun("FIRSTCOLUMN")), new ColumnBreak(), new Paragraph(new TextRun("SECONDCOLUMN")))).withTextColumns(2);
        Section second = first.withStartType(SectionStartType.CONTINUOUS).withBlocks(List.of(new Paragraph(new TextRun("CONTINUED"))));
        PortableDocument columns = new PortableDocument(new DocumentMetadata(), List.of(first, second));
        String content = PdfStreams.decompress(Packages.write(columns, DocumentFormat.PDF));
        Matcher previous = Pattern.compile("([0-9.]+) [0-9.]+ Td\n\\(SECONDCOLUMN\\) Tj").matcher(content);
        Matcher continued = Pattern.compile("([0-9.]+) [0-9.]+ Td\n\\(CONTINUED\\) Tj").matcher(content);
        assertTrue(pages(columns).size() == 1 && previous.find() && continued.find() && previous.group(1).equals(continued.group(1)), "a continuous section stays in the column");
    }

    @Test
    void absorbsAPageBreakBeforeANewSection() throws IOException {
        for (Object[] pair : new Object[][] {{SectionStartType.NEXT_PAGE, 2}, {SectionStartType.ODD_PAGE, 3}, {SectionStartType.CONTINUOUS, 2}}) {
            List<String> pages = pages(new PortableDocument(new DocumentMetadata(), List.of(new Section(List.<Block>of(new Paragraph(new TextRun("First")), new PageBreak())),
                    new Section(new Paragraph(new TextRun("Text"))).withStartType((SectionStartType) pair[0]))));
            assertEquals(pair[1], pages.size(), pair[0].toString());
            assertTrue(pages.get(pages.size() - 1).contains("Text"));
        }
        assertEquals(2, pages(new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(new Paragraph(new TextRun("First")), new PageBreak())))).size(),
                "a final page break stays");
    }
}
