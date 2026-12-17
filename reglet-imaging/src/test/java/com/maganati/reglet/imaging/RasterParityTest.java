package com.maganati.reglet.imaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.fonts.FontFace;
import com.maganati.reglet.pdf.internal.PdfFile;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;

/**
 * The pages RasterChecks of .NET draws (fills, strokes, clips, fonts, images, shadings, patterns, transparency, hostile and
 * damaged files): {@code raster.zip} holds each PDF with what .NET made of it at 72 dpi: the pixels, and the sizes, warnings
 * and XPS parts as text. {@code tools/port/dotnet-ref/imaging} writes it.
 */
class RasterParityTest {
    private static Map<String, byte[]> unzip(byte[] archive) throws IOException {
        var parts = new TreeMap<String, byte[]>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                parts.put(entry.getName(), zip.readAllBytes());
            }
        }

        return parts;
    }

    /** The inflated image data of a PNG (the row filters included). */
    static byte[] inflated(byte[] png) throws IOException {
        var data = new ByteArrayOutputStream();
        for (var at = 8; at + 12 <= png.length;) {
            var length = (png[at] & 0xFF) << 24 | (png[at + 1] & 0xFF) << 16 | (png[at + 2] & 0xFF) << 8 | png[at + 3] & 0xFF;
            if (png[at + 4] == 'I' && png[at + 5] == 'D') {
                data.write(png, at + 8, length);
            }

            at += length + 12;
        }

        return new InflaterInputStream(new ByteArrayInputStream(data.toByteArray())).readAllBytes();
    }

    private static String message(Exception exception) {
        return "error " + (exception instanceof DocumentValidationException || exception instanceof ImageException ? exception.getMessage() : exception.toString());
    }

    @Test
    void pagesAsDotNet() throws IOException {
        var files = unzip(RasterParityTest.class.getResourceAsStream("/raster/raster.zip").readAllBytes());
        var font = files.get("font.ttf");
        var fonts = FontCollection.EMPTY.add("Arimo", FontFace.load(font)).add("Tinos", FontFace.load(font));
        var options = new PdfRasterOptions().withResolution(72).withFontCollection(fonts);
        var count = 0;
        for (var name : files.keySet()) {
            if (!name.endsWith(".pdf")) {
                continue;
            }

            count++;
            var base = name.substring(0, name.length() - 4);
            var pdf = files.get(name);
            var text = new StringBuilder();
            try {
                var pages = Math.min(PdfRasterizer.countPages(new ByteArrayInputStream(pdf)), 8);
                text.append("pages ").append(pages).append('\n');
                for (var page = 1; page <= pages; page++) {
                    try {
                        var image = PdfRasterizer.renderPage(new ByteArrayInputStream(pdf), page, options);
                        text.append(page).append(": ").append(image.width()).append('x').append(image.height()).append('\n');
                        image.warnings().forEach(warning -> text.append("  ").append(warning.message()).append('\n'));
                        same(files.get(base + "-" + page + ".raw"), inflated(image.png()), base + " page " + page);
                    } catch (RuntimeException exception) {
                        text.append(page).append(": ").append(message(exception)).append('\n');
                    }
                }
            } catch (RuntimeException exception) {
                text.append(message(exception)).append('\n');
            }

            text.append(xps(pdf, fonts));
            assertEquals(new String(files.get(base + ".txt"), StandardCharsets.UTF_8), text.toString(), base);
        }

        assertTrue(count > 200, "PDFs in the archive: " + count);
    }

    /** The same pixels; a processor whose powers and roots differ in the last bit may round a few channels the other way. */
    private static void same(byte[] expected, byte[] actual, String what) {
        assertEquals(expected.length, actual.length, what);
        var differ = 0;
        for (var at = 0; at < expected.length; at++) {
            if (expected[at] != actual[at]) {
                differ++;
                assertTrue(Math.abs((expected[at] & 0xFF) - (actual[at] & 0xFF)) <= 1, what + " at " + at);
            }
        }

        assertTrue(differ <= expected.length / 1000, what + ": " + differ + " samples differ");
    }

    private static String xps(byte[] pdf, FontCollection fonts) throws IOException {
        var text = new StringBuilder();
        try {
            var warnings = new LinkedHashSet<String>();
            var output = new ByteArrayOutputStream();
            var metadata = new DocumentMetadata().withTitle("T & x").withLanguage("de-DE").withKeywords(List.of("a", "b"));
            XpsDocumentWriter.translate(PdfFile.load(pdf, null), metadata, output, fonts, warnings::add);
            warnings.forEach(warning -> text.append("xps ").append(warning).append('\n'));
            unzip(output.toByteArray()).forEach((name, part) -> {
                var content = name.endsWith(".png") ? "PNG" : name.endsWith(".ttf") ? hash(part) : new String(part, StandardCharsets.UTF_8);
                text.append("=== ").append(name).append('\n').append(content.startsWith("\uFEFF") ? content.substring(1) : content).append('\n');
            });
        } catch (RuntimeException exception) {
            text.append("xps ").append(message(exception)).append('\n');
        }

        return text.toString();
    }

    private static String hash(byte[] bytes) {
        try {
            return HexFormat.of().withUpperCase().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).substring(0, 16);
        } catch (NoSuchAlgorithmException exception) {
            throw new AssertionError(exception);
        }
    }
}
