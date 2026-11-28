package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Heading;
import com.maganati.reglet.Length;
import com.maganati.reglet.LineSpacing;
import com.maganati.reglet.LineSpacingRule;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.ListNumberFormat;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphBorders;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TabStop;
import com.maganati.reglet.TabStopAlignment;
import com.maganati.reglet.TabStopLeader;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.TextUnderlineStyle;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.odt.OdtDocumentReader;
import com.maganati.reglet.odt.OdtDocumentWriter;
import com.maganati.reglet.odt.OdtEncryptionOptions;
import com.maganati.reglet.odt.OdtReadOptions;
import com.maganati.reglet.odt.OdtSignatureInfo;
import com.maganati.reglet.odt.OdtSignatureOptions;
import com.maganati.reglet.odt.OdtSignatureReader;
import com.maganati.reglet.odt.OdtWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Ports of ImportFidelityChecks (AC01) and OdtSignatureChecks (OF-E05). */
class ImportFidelityAndOdtSignatureTest {
    // --- ImportFidelityChecks ------------------------------------------------------------------------------------

    private static PortableDocument fidelity() {
        ParagraphStyle style = new ParagraphStyle().withAlignment(TextAlignment.CENTER).withSpaceBefore(Length.fromPoints(6)).withSpaceAfter(Length.fromPoints(9))
                .withLeftIndent(Length.fromPoints(12)).withLineSpacing(LineSpacing.multiple(1.5)).withKeepWithNext(true).withKeepTogether(true).withPageBreakBefore(true)
                .withRightToLeft(true).withTabStops(List.of(new TabStop(Length.fromPoints(120), TabStopAlignment.RIGHT, TabStopLeader.DOT)))
                .withBorders(ParagraphBorders.all(new ParagraphBorder(BorderStyle.DASHED, Length.fromPoints(1), new Color(255, 0, 0)))).withBackground(new Color(240, 240, 240));
        ListBlock list = Lists.list(ListKind.NUMBER, List.of(new ListItem(new Paragraph(new TextRun("Entry")))), ListNumberFormat.UPPER_ROMAN, 5, null, false, 1);
        return Lists.fix(new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(new Paragraph(new TextRun("Text")).withStyle(style), list)).withTextColumns(2)));
    }

    private static PortableDocument readDocx(PortableDocument document) {
        return Packages.read(Packages.write(document, DocumentFormat.DOCX), DocumentFormat.DOCX);
    }

    private static Paragraph firstParagraph(PortableDocument document) {
        return (Paragraph) document.sections().get(0).blocks().stream().filter(Paragraph.class::isInstance).findFirst().orElseThrow();
    }

    @Test
    void readsParagraphFormatting() {
        PortableDocument read = readDocx(fidelity());
        ParagraphStyle style = firstParagraph(read).style();
        assertEquals(TextAlignment.CENTER, style.alignment());
        assertTrue(style.spaceBefore().points() == 6 && style.spaceAfter().points() == 9 && style.leftIndent().points() == 12);
        assertTrue(style.lineSpacing().rule() == LineSpacingRule.MULTIPLE && Math.abs(style.lineSpacing().factor() - 1.5) < 0.01);
        assertTrue(Boolean.TRUE.equals(style.keepWithNext()) && Boolean.TRUE.equals(style.keepTogether()) && Boolean.TRUE.equals(style.pageBreakBefore())
                && Boolean.TRUE.equals(style.rightToLeft()));
        assertEquals(List.of(new TabStop(Length.fromPoints(120), TabStopAlignment.RIGHT, TabStopLeader.DOT)), style.tabStops());
        ParagraphBorder top = style.borders().top();
        assertNotNull(top);
        assertTrue(top.style() == BorderStyle.DASHED && Math.abs(top.width().points() - 1) < 0.01 && top.color().equals(new Color(255, 0, 0)));
        assertEquals(new Color(240, 240, 240), style.background());
        assertEquals(Integer.valueOf(2), read.sections().get(0).textColumns());
        ListBlock list = (ListBlock) read.sections().get(0).blocks().stream().filter(ListBlock.class::isInstance).findFirst().orElseThrow();
        NumberingLevel level = Lists.level(read, list);
        assertTrue(level.kind() == ListKind.NUMBER && level.format() == ListNumberFormat.UPPER_ROMAN && level.start() == 5);
    }

    @Test
    void readsRunFormatting() {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("Text").withUnderlineStyle(TextUnderlineStyle.WAVE)
                .withUnderlineColor(Color.fromHex("#123456")).withBackground(Color.fromHex("#ABCDEF")).withCharacterSpacing(Length.fromPoints(-1)).withHorizontalScaling(85.0)
                .withKerning(Length.fromPoints(10)).withPosition(Length.fromPoints(2)))));
        TextRun run = (TextRun) ((Paragraph) readDocx(document).sections().get(0).blocks().get(0)).inlines().get(0);
        assertTrue(run.underlineStyle() == TextUnderlineStyle.WAVE && "#123456".equals(String.valueOf(run.underlineColor())));
        assertEquals("#ABCDEF", String.valueOf(run.background()));
        assertTrue(run.characterSpacing().points() == -1 && run.horizontalScaling() == 85 && run.kerning().points() == 10 && run.position().points() == 2);
    }

    @Test
    void readsOdtParagraphFormatting() {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(
                new Paragraph(new TextRun("First")).withStyle(new ParagraphStyle().withKeepWithNext(true).withKeepTogether(true)),
                new Paragraph(new TextRun("Second")).withStyle(new ParagraphStyle().withPageBreakBefore(true)
                        .withTabStops(List.of(new TabStop(Length.fromPoints(120), TabStopAlignment.RIGHT, TabStopLeader.DOT)))))));
        PortableDocument read = Packages.read(Packages.write(document, DocumentFormat.ODT), DocumentFormat.ODT);
        List<Paragraph> paragraphs = read.sections().get(0).blocks().stream().filter(Paragraph.class::isInstance).map(Paragraph.class::cast).toList();
        assertTrue(Boolean.TRUE.equals(paragraphs.get(0).style().keepWithNext()) && Boolean.TRUE.equals(paragraphs.get(0).style().keepTogether()));
        assertTrue(read.sections().get(0).blocks().stream().anyMatch(PageBreak.class::isInstance), "the page break is a block of its own");
        List<TabStop> tabs = paragraphs.get(1).style().tabStops();
        assertTrue(tabs.size() == 1 && tabs.get(0).alignment() == TabStopAlignment.RIGHT && tabs.get(0).leader() == TabStopLeader.DOT);
    }

    // --- OdtSignatureChecks --------------------------------------------------------------------------------------

    private static PortableDocument signedDocument() {
        return PortableDocument.create().heading("Signed ODT", 1).paragraph("Signed content").bulletList("one", "two").build();
    }

    private static byte[] write(OdtWriteOptions options) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new OdtDocumentWriter().write(signedDocument(), buffer, options);
        return buffer.toByteArray();
    }

    private static OdtSignatureOptions signature() {
        return new OdtSignatureOptions(Internals.certificate(), Internals.key());
    }

    private static String text(PortableDocument document) {
        return document.sections().stream().flatMap(section -> section.blocks().stream()).flatMap(block -> block instanceof Paragraph paragraph ? paragraph.inlines().stream()
                : block instanceof Heading heading ? heading.inlines().stream() : java.util.stream.Stream.empty()).filter(TextRun.class::isInstance)
                .map(run -> ((TextRun) run).text()).collect(Collectors.joining());
    }

    @Test
    void roundTripsSignature() throws IOException {
        byte[] signed = write(OdtWriteOptions.DEFAULT.withSignature(signature()));
        List<OdtSignatureInfo> signatures = OdtSignatureReader.read(signed);
        assertEquals(1, signatures.size());
        OdtSignatureInfo info = signatures.get(0);
        assertTrue(info.isValid(), info.problems().toString());
        assertEquals(Internals.certificate().getSubjectX500Principal().getName(), info.certificate().getSubjectX500Principal().getName());
        assertTrue(info.signedParts().containsAll(List.of("content.xml", "mimetype", "META-INF/manifest.xml")), info.signedParts().toString());
        assertTrue(text(new OdtDocumentReader().read(new ByteArrayInputStream(signed)).document()).contains("Signed content"));
    }

    @Test
    void detectsTampering() throws IOException {
        byte[] signed = write(OdtWriteOptions.DEFAULT.withSignature(signature()));
        XElement content = Xml.parsePreserving(Packages.readText(signed, "content.xml"));
        content.setAttributeValue(XName.of("tampered"), "true");
        byte[] tampered = Packages.replacePart(signed, "content.xml", content.document().toString());
        OdtSignatureInfo info = OdtSignatureReader.read(tampered).get(0);
        assertFalse(info.isValid(), "a changed part invalidates the signature");
        assertTrue(info.problems().stream().anyMatch(problem -> problem.contains("content.xml")), info.problems().toString());
    }

    @Test
    void signsEncryptedPackage() throws IOException {
        byte[] signed = write(OdtWriteOptions.DEFAULT.withEncryption(new OdtEncryptionOptions("secret")).withSignature(signature()));
        assertTrue(Packages.hasPart(signed, "META-INF/documentsignatures.xml"));
        assertFalse(Packages.readText(signed, "META-INF/manifest.xml").contains("documentsignatures.xml"), "the signature file is not encrypted");
        OdtSignatureInfo info = OdtSignatureReader.read(signed).get(0);
        assertTrue(info.isValid(), info.problems().toString());
        assertTrue(text(new OdtDocumentReader().read(new ByteArrayInputStream(signed), OdtReadOptions.DEFAULT.withPassword("secret")).document()).contains("Signed content"));
    }
}
