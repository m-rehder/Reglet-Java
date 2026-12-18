package com.maganati.reglet.imaging;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.FontException;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.fonts.FontFace;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfEncryptionOptions;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/** Port of the API part of RasterChecks: options and limits, documents as images, documents as XPS. */
class RasterTest {
    private static final PortableDocument DOCUMENT = new PortableDocument(new DocumentMetadata().withTitle("XPS check"), new Section(List.<Block>of(
        new Heading(HeadingLevel.LEVEL1, new TextRun("AOA")),
        new Paragraph(List.of(new TextRun("AOAOA "), new Hyperlink("https://example.com/a?b=1&c=2", "CACA"), new TextRun(" "), new Hyperlink("#Far", "SASA"))),
        new PageBreak(),
        new Paragraph(List.of(new Bookmark("Far"), new TextRun("AAAA OOOO"))))));

    /** The test font of RasterChecks (A a square, O a diamond) standing in for Helvetica. */
    private static FontCollection fonts() throws IOException {
        try (var zip = new ZipInputStream(RasterTest.class.getResourceAsStream("/raster/raster.zip"))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals("font.ttf")) {
                    return FontCollection.EMPTY.add("Arimo", FontFace.load(zip.readAllBytes()));
                }
            }
        }

        throw new AssertionError("font.ttf is missing");
    }

    private static ByteArrayInputStream pdf(PortableDocument document) throws IOException {
        var output = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document, output);
        return new ByteArrayInputStream(output.toByteArray());
    }

    private static long ink(PdfPageImage page) throws IOException {
        var count = 0;
        for (var sample : RasterParityTest.inflated(page.png())) {
            count += sample > 4 ? 1 : 0;
        }

        return count;
    }

    @Test
    void optionsAndLimits() throws IOException {
        assertEquals(2, PdfRasterizer.countPages(pdf(DOCUMENT)));
        assertThrows(IllegalArgumentException.class, () -> PdfRasterizer.renderPage(pdf(DOCUMENT), 3));
        assertThrows(IllegalArgumentException.class, () -> PdfRasterizer.renderPage(pdf(DOCUMENT), 1, new PdfRasterOptions().withResolution(0)));
        assertThrows(IllegalArgumentException.class, () -> PdfRasterizer.renderPages(pdf(DOCUMENT), new PdfRasterOptions().withResolution(Double.NaN)));
        assertThrows(ImageException.class, () -> PdfRasterizer.renderPage(pdf(DOCUMENT), 1, new PdfRasterOptions().withResolution(2400)));
        assertThrows(DocumentValidationException.class, () -> PdfRasterizer.renderPage(new ByteArrayInputStream("no".getBytes(StandardCharsets.UTF_8)), 1));
        assertThrows(NullPointerException.class, () -> PdfRasterizer.countPages(null));

        var without = PdfRasterizer.renderPage(pdf(DOCUMENT), 1, new PdfRasterOptions().withFontCollection(FontCollection.EMPTY));
        assertTrue(without.warnings().stream().anyMatch(warning -> warning.message().contains("no installed font stands in")), without.warnings().toString());

        var limit = PdfPagePainter.maxWork;
        try {
            PdfPagePainter.maxWork = 100;
            var cut = PdfRasterizer.renderPage(pdf(DOCUMENT), 1);
            assertTrue(cut.warnings().stream().anyMatch(warning -> warning.message().contains("work limit")), cut.warnings().toString());
        } finally {
            PdfPagePainter.maxWork = limit;
        }

        Thread.currentThread().interrupt();
        try {
            assertThrows(CancellationException.class, () -> PdfRasterizer.renderPage(pdf(DOCUMENT), 1));
        } finally {
            Thread.interrupted();
        }
    }

    /** An installed font removed since the fonts were listed: the next font of the class stands in. */
    @Test
    @DisabledOnOs(OS.WINDOWS)
    void aMissingInstalledFontIsPassedOver(@TempDir Path home) throws IOException {
        var arimo = fonts().faces("Arimo").getFirst();
        FontFace gone;
        var before = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
        try {
            for (var directory : List.of(home.resolve("Library/Fonts"), home.resolve(".fonts"))) {
                Files.createDirectories(directory);
                Files.write(directory.resolve("gone.ttf"), arimo.data());
            }

            gone = FontCollection.fromSystem().faces(arimo.familyName()).getFirst();
            Files.delete(home.resolve("Library/Fonts/gone.ttf"));
            Files.delete(home.resolve(".fonts/gone.ttf"));
        } finally {
            System.setProperty("user.home", before);
        }

        assertThrows(FontException.class, gone::data);
        var expected = PdfRasterizer.renderPage(pdf(DOCUMENT), 1, new PdfRasterOptions().withFontCollection(fonts()));
        var page = PdfRasterizer.renderPage(pdf(DOCUMENT), 1, new PdfRasterOptions().withFontCollection(fonts().add("Helvetica", gone)));
        assertArrayEquals(expected.png(), page.png());
    }

    @Test
    void documentsAsImages() throws IOException {
        var options = new PdfRasterOptions().withResolution(36).withFontCollection(fonts());
        var images = DocumentRasterizer.renderPages(DOCUMENT, options, null);
        assertTrue(images.warnings().isEmpty() && images.pages().size() == 2, images.warnings().toString());
        for (var page : images.pages()) {
            assertTrue(page.width() == 298 && page.warnings().isEmpty() && ink(page) > 20, page.width() + " " + page.warnings() + " " + ink(page));
        }

        // The same images as drawing the PDF the writer writes; encryption is not applied to it.
        assertArrayEquals(images.pages().get(1).png(), PdfRasterizer.renderPages(pdf(DOCUMENT), options).get(1).png());
        var secret = new PdfWriteOptions().withEncryption(new PdfEncryptionOptions().withUserPassword("secret"));
        assertArrayEquals(images.pages().get(1).png(), DocumentRasterizer.renderPage(DOCUMENT, 2, options, secret).pages().get(0).png());
        assertThrows(IllegalArgumentException.class, () -> DocumentRasterizer.renderPage(DOCUMENT, 3, options, null));
        assertThrows(IllegalArgumentException.class, () -> DocumentRasterizer.renderPage(DOCUMENT, 0));
        assertThrows(NullPointerException.class, () -> DocumentRasterizer.renderPages(null));
    }

    @Test
    void documentsAsXps() throws IOException {
        var output = new ByteArrayOutputStream();
        var result = new XpsDocumentWriter().write(DOCUMENT, output, new PdfWriteOptions().withFontCollection(fonts()));
        assertTrue(result.warnings().isEmpty(), result.warnings().toString());
        var parts = new TreeMap<String, String>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(output.toByteArray()))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                parts.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }

        var first = parts.get("Documents/1/Pages/1.fpage");
        assertTrue(first.contains("UnicodeString=\"A") && first.contains("NavigateUri=\"https://example.com/a?b=1&amp;c=2\""), first);
        assertTrue(first.contains("NavigateUri=\"/Documents/1/FixedDocument.fdoc#Target1\"") && parts.get("Documents/1/Pages/2.fpage").contains("Name=\"Target1\""), first);
        assertTrue(parts.get("Documents/1/FixedDocument.fdoc").contains("<LinkTarget Name=\"Target1\""), parts.get("Documents/1/FixedDocument.fdoc"));
        assertTrue(parts.get("Documents/1/Structure/DocStructure.struct").contains("Description=\"AOA\"") && parts.get("docProps/core.xml").contains("XPS check"));
        assertEquals(1, parts.keySet().stream().filter(name -> name.endsWith(".ttf")).count(), "one font, shared by the pages");
        assertThrows(NullPointerException.class, () -> new XpsDocumentWriter().write(null, output));
    }

    /** PDF/A allows no DeviceCMYK with its sRGB output intent: a CMYK JPEG becomes RGB as the page is drawn (.NET WritesCmykJpeg). */
    @Test
    void writesCmykJpegInPdfAAsItIsDrawn() throws IOException {
        byte[] cmyk = RasterTest.class.getResourceAsStream("/jpeg/cmyk.jpg").readAllBytes();
        var document = new com.maganati.reglet.PortableDocument(new com.maganati.reglet.DocumentMetadata(),
            new com.maganati.reglet.Section(new com.maganati.reglet.ImageBlock(cmyk, com.maganati.reglet.ImageMediaType.JPEG)));
        var pdfA = new ByteArrayOutputStream();
        var result = new PdfDocumentWriter().write(document, pdfA, com.maganati.reglet.pdf.PdfWriteOptions.DEFAULT.withPdfA(com.maganati.reglet.pdf.PdfAConformance.PDF_A2B));
        var plain = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document, plain);
        var text = new String(pdfA.toByteArray(), StandardCharsets.ISO_8859_1);
        var options = PdfRasterOptions.DEFAULT.withResolution(72);
        assertTrue(!text.contains("/DeviceCMYK") && text.contains("/Width 61 /Height 45 /ColorSpace /DeviceRGB") && result.warnings().isEmpty()
            && java.util.Arrays.equals(PdfRasterizer.renderPage(new ByteArrayInputStream(pdfA.toByteArray()), 1, options).png(),
                PdfRasterizer.renderPage(new ByteArrayInputStream(plain.toByteArray()), 1, options).png()), "A CMYK JPEG in PDF/A is drawn as without PDF/A");
    }
}
