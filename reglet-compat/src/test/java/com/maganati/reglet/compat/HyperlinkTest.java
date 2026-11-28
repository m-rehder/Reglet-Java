package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.xml.XElement;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Port of HyperlinkChecks (Z02): link targets in DOCX, ODT and PDF, and the target filter. */
class HyperlinkTest {
    private static PortableDocument linkDocument() {
        return new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new Hyperlink("https://example.com/", "Example"))));
    }

    private static byte[] write(PortableDocument document, DocumentFormat format) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        DocumentWriter.write(document, buffer, format);
        return buffer.toByteArray();
    }

    private static ReadResult read(byte[] bytes, DocumentFormat format) throws IOException {
        return DocumentReader.read(new ByteArrayInputStream(bytes), format);
    }

    private static <T> Stream<T> of(Collection<? extends Inline> inlines, Class<T> type) {
        return inlines.stream().filter(type::isInstance).map(type::cast);
    }

    private static Stream<Hyperlink> links(List<Block> blocks) {
        return blocks.stream().filter(Paragraph.class::isInstance).flatMap(block -> of(((Paragraph) block).inlines(), Hyperlink.class));
    }

    @Test
    void writesAndReadsDocxAndOdt() throws IOException {
        byte[] docx = write(linkDocument(), DocumentFormat.DOCX);
        String body = Packages.readText(docx, "word/document.xml");
        assertTrue(body.contains("<w:hyperlink r:id=") && body.contains("Example"));
        String rels = Packages.readText(docx, "word/_rels/document.xml.rels");
        assertTrue(rels.contains("relationships/hyperlink") && rels.contains("Target=\"https://example.com/\"") && rels.contains("TargetMode=\"External\""));
        byte[] odt = write(linkDocument(), DocumentFormat.ODT);
        String content = Packages.readText(odt, "content.xml");
        assertTrue(content.contains("<text:a ") && content.contains("xlink:href=\"https://example.com/\"") && content.contains("Example"));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            Hyperlink link = links(read(format == DocumentFormat.DOCX ? docx : odt, format).document().sections().get(0).blocks()).findFirst().orElseThrow();
            assertEquals("https://example.com/", link.target());
            assertTrue(of(link.inlines(), TextRun.class).anyMatch(run -> run.text().equals("Example")), format.toString());
        }
    }

    @Test
    void roundTripsDocxBandHyperlinks() throws IOException {
        ImageBlock image = new ImageBlock(TestImages.rgbPng(2, 2, 0, 0, 255), ImageMediaType.PNG);
        Section section = new Section(new Paragraph(new Hyperlink("https://body.example/", "BodyLink")))
                .withHeader(new HeaderFooter(List.of(image, new Paragraph(new Hyperlink("https://header.example/", "HeaderLink")))))
                .withFooter(new HeaderFooter(List.<Block>of(new Paragraph(new Hyperlink("https://footer.example/", "FooterLink")))));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(new PortableDocument(new DocumentMetadata(), section), buffer, DocumentFormat.DOCX);
        assertTrue(result.warnings().stream().noneMatch(warning -> warning.message().toLowerCase().contains("hyperlink")), "band links get part-local relationships");
        XElement rels = Xml.parse(Packages.readText(buffer.toByteArray(), "word/_rels/header1.xml.rels"));
        List<String> ids = rels.elements().stream().map(element -> Xml.attribute(element, "Id")).toList();
        assertTrue(ids.size() == 2 && new HashSet<>(ids).size() == 2, ids.toString());
        Section read = read(buffer.toByteArray(), DocumentFormat.DOCX).document().sections().get(0);
        assertEquals(List.of("https://header.example/"), links(read.header().blocks()).map(Hyperlink::target).toList());
        assertEquals(List.of("https://footer.example/"), links(read.footer().blocks()).map(Hyperlink::target).toList());
        assertEquals(1, read.header().blocks().stream().filter(ImageBlock.class::isInstance).count());
    }

    @Test
    void readsBookmarksInsideHyperlinks() throws IOException {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.of(new TextRun("before"),
                new Hyperlink("https://example.com/", List.of(new Bookmark("Target"), new TextRun("link"))), new Bookmark("After")))));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            Paragraph paragraph = (Paragraph) read(write(document, format), format).document().sections().get(0).blocks().get(0);
            List<Hyperlink> links = of(paragraph.inlines(), Hyperlink.class).toList();
            assertEquals(1, links.size());
            assertEquals(List.of("Target"), of(links.get(0).inlines(), Bookmark.class).map(Bookmark::name).toList(), format.toString());
            assertEquals(List.of("After"), of(paragraph.inlines(), Bookmark.class).map(Bookmark::name).toList(), format.toString());
            assertTrue(of(links.get(0).inlines(), TextRun.class).anyMatch(run -> run.text().equals("link")));
            byte[] pdf = write(new PortableDocument(new DocumentMetadata(), new Section(paragraph)), DocumentFormat.PDF);
            assertTrue(new String(pdf, StandardCharsets.ISO_8859_1).contains("(Target)"), format + ": the bookmark becomes a PDF destination");
        }
    }

    @Test
    void writesPdfLinkAnnotation() throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(linkDocument(), buffer, DocumentFormat.PDF);
        assertTrue(PdfStreams.decompress(buffer.toByteArray()).contains("Example"), "the link text is drawn");
        String latin = buffer.toString(StandardCharsets.ISO_8859_1);
        assertTrue(latin.contains("/Subtype /Link") && latin.contains("/S /URI") && latin.contains("/URI (https://example.com/)") && latin.contains("/Annots ["));
        assertTrue(result.warnings().stream().noneMatch(warning -> warning.message().contains("link annotation")));
    }

    @Test
    void rejectsInvalidValuesAndScriptTargets() {
        assertThrows(IllegalArgumentException.class, () -> new Hyperlink("  ", "x"));
        assertThrows(NullPointerException.class, () -> new Hyperlink("https://x", (String) null));
        assertThrows(NullPointerException.class, () -> new Hyperlink("https://x", (Collection<Inline>) null));
        for (String script : List.of("javascript:alert(1)", "JaVaScRiPt:alert(1)", "java\tscript:alert(1)", " javascript:x", "vbscript:x", "data:text/html,x")) {
            assertThrows(IllegalArgumentException.class, () -> new Hyperlink(script, "x"), script);
        }
        for (String allowed : List.of("https://example.com", "tel:+49", "file:///C:/x", "#Anchor", "docs/data:x")) {
            assertDoesNotThrow(() -> new Hyperlink(allowed, "x"), allowed);
        }
    }

    @Test
    void classifiesLinkTargets() {
        for (String allowed : List.of("https://example.com", "HTTP://example.com", "mailto:a@example.com", "#Anchor", "../annex.pdf", "annex.pdf?a=b:c", "docs/a:b")) {
            assertTrue(ReaderGuard.isAllowedLinkTarget(allowed), allowed);
        }
        for (String denied : List.of("javascript:alert(1)", "JaVaScRiPt:alert(1)", "java\tscript:alert(1)", " javascript:alert(1)", "vbscript:x", "data:text/html,x",
                "file:///C:/x", "smb://host/x", "ms-msdt:/id x", "C:\\x", "\\\\host\\share", "//host/x", "/\\host/x", "/ /host/x", ":x")) {
            assertFalse(ReaderGuard.isAllowedLinkTarget(denied), denied);
        }
    }

    @Test
    void dropsDisallowedTargetsWhenReading() throws IOException {
        PortableDocument source = new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(new Paragraph(new Hyperlink("file:///C:/x", "Bad")),
                new Paragraph(new Hyperlink("https://example.com/", "Good")))));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            ReadResult read = read(write(source, format), format);
            List<Block> blocks = read.document().sections().get(0).blocks();
            Paragraph bad = (Paragraph) blocks.get(0);
            assertTrue(of(bad.inlines(), TextRun.class).anyMatch(run -> run.text().equals("Bad")) && of(bad.inlines(), Hyperlink.class).findAny().isEmpty(), format.toString());
            assertEquals(List.of("https://example.com/"), of(((Paragraph) blocks.get(1)).inlines(), Hyperlink.class).map(Hyperlink::target).toList());
            assertTrue(read.warnings().stream().anyMatch(warning -> warning.message().contains("disallowed target")));
            assertFalse(new String(write(read.document(), DocumentFormat.PDF), StandardCharsets.ISO_8859_1).toLowerCase().contains("file:///c:/x"));
        }
    }
}
