package com.maganati.reglet.css;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.pdf.PdfDocumentReader;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;

/** What {@link CssParityTest} does not cover: the public API, its options, limits and cancellation. */
class CssTest {
    private static final String PNG = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==";

    private record Written(byte[] pdf, WriteResult result) {
        List<String> texts() throws IOException {
            return new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(pdf));
        }

        String raw() {
            return new String(pdf, StandardCharsets.ISO_8859_1);
        }

        List<String> warnings() {
            return result.warnings().stream().map(WriteWarning::message).toList();
        }
    }

    private static Written write(String html, HtmlPdfOptions options) throws IOException {
        var output = new ByteArrayOutputStream();
        var result = new HtmlPdfWriter().write(html, output, options);
        return new Written(output.toByteArray(), result);
    }

    @Test
    void writesText() throws IOException {
        var written = write("<html><head><title>A  test</title></head><body><h1>Heading</h1><p>Hello <b>bold</b> world.</p><p style='break-before: page'>Two</p></body></html>", null);
        assertEquals(2, written.texts().size());
        assertTrue(written.texts().get(0).contains("Hello bold world."), written.texts().get(0));
        assertTrue(written.raw().contains("(A test)"));
        assertEquals(List.of(), written.warnings());
    }

    @Test
    void takesPaperAndMarginsOfTheOptions() throws IOException {
        assertTrue(write("<p>x</p>", HtmlPdfOptions.DEFAULT.withPageSize(PageSize.LETTER)).raw().contains("612 792"));
        assertTrue(write("<style>@page { size: 200pt 100pt }</style><p>x</p>", HtmlPdfOptions.DEFAULT.withPageSize(PageSize.LETTER)).raw().contains("200 100"));
        assertThrows(NullPointerException.class, () -> HtmlPdfOptions.DEFAULT.withMargins(null));
    }

    @Test
    void readsTheEncodingOfBytes() throws IOException {
        var output = new ByteArrayOutputStream();
        new HtmlPdfWriter().write("<meta charset=windows-1252><p>Größe</p>".getBytes(Charset.forName("windows-1252")), output);
        assertTrue(new Written(output.toByteArray(), WriteResult.EMPTY).texts().get(0).contains("Größe"));
    }

    @Test
    void claimsPdfUA() throws IOException {
        byte[] font = null;
        try (var zip = new ZipInputStream(CssTest.class.getResourceAsStream("/css/css.zip"))) {
            for (var entry = zip.getNextEntry(); font == null; entry = zip.getNextEntry()) {
                font = entry.getName().equals("font.ttf") ? zip.readAllBytes() : null;
            }
        }

        var options = HtmlPdfOptions.DEFAULT.withPdf(PdfWriteOptions.DEFAULT.withPdfUA(true).withFonts(Map.of("Times New Roman", font)));
        var claimed = write("<html lang='en'><title>Report</title><p>Hello</p><img alt='dot' src='" + PNG + "'><img alt='' src='" + PNG + "'>", options);
        assertTrue(claimed.raw().contains("<pdfuaid:part>1</pdfuaid:part>"));
        assertEquals(List.of(), claimed.warnings());
        var missing = write("<p>Hello</p><img src='" + PNG + "'>", options).warnings();
        for (var reason : List.of("no title", "alternative text", "no language")) {
            assertTrue(missing.stream().anyMatch(warning -> warning.contains(reason)), reason + ": " + missing);
        }

        assertFalse(write("<title>T</title><p>x</p>", HtmlPdfOptions.DEFAULT.withPdf(PdfWriteOptions.DEFAULT.withPdfUA(true))).raw().contains("pdfuaid"));
    }

    @Test
    void resistsHostileInput() {
        assertTimeout(Duration.ofSeconds(60), () -> {
            assertThrows(DocumentValidationException.class, () -> write("<div style='height: 1e9pt'></div>".repeat(100), null));
            assertTrue(write("<div style='display: flex; flex-wrap: wrap; align-items: baseline'>".repeat(200) + "deep", null).texts().get(0).contains("deep"));
            assertFalse(write("<i style='float: left; width: 5pt'>x</i>".repeat(5000), null).texts().isEmpty());
            assertFalse(write("<table>" + "<tr><td rowspan=9>a<td colspan=3>b".repeat(5000), null).texts().isEmpty());
        });
    }

    @Test
    void stopsWhenInterrupted() {
        Thread.currentThread().interrupt();
        try {
            assertThrows(CancellationException.class, () -> write("<p>x</p>".repeat(3000), null));
        } finally {
            assertTrue(Thread.interrupted());
        }
    }
}
