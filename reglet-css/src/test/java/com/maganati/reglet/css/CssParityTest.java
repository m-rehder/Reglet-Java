package com.maganati.reglet.css;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.fonts.FontFace;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;

/**
 * The HTML that CssChecks of .NET lays out (the box model, tables, floats, positioning, margin boxes, named pages, flex
 * containers, tagged PDF, hostile input): {@code css.zip} holds each document with what .NET made of it: the digest of the PDF
 * and the warnings, with the default options and with embedded fonts on other paper.
 * {@code tools/port/dotnet-ref/css} writes it, and compares whole files when a digest differs.
 */
class CssParityTest {
    // What differs by compressor, and the time.
    private static final Pattern VARYING = Pattern.compile(
        "/Length1? \\d+|\\d{10} \\d{5} [nf]|startxref\\s+\\d+|/(?:CreationDate|ModDate) ?\\([^)]*\\)|/ID ?\\[[^\\]]*\\]");
    private static final Pattern LENGTH = Pattern.compile("/Length (\\d+)");

    private static void add(MessageDigest digest, String text) {
        digest.update(VARYING.matcher(text).replaceAll("").getBytes(StandardCharsets.ISO_8859_1));
    }

    /** The PDF with its streams inflated, without lengths, cross-reference table, identifier and dates. */
    private static String digest(byte[] pdf) throws IOException, NoSuchAlgorithmException {
        var digest = MessageDigest.getInstance("SHA-256");
        var text = new String(pdf, StandardCharsets.ISO_8859_1);
        var at = 0;
        for (var start = text.indexOf(">>\nstream\n"); start >= 0; start = text.indexOf(">>\nstream\n", at)) {
            var head = text.substring(at, start);
            add(digest, head);
            var dictionary = head.substring(head.lastIndexOf(" obj") + 1);
            var length = LENGTH.matcher(dictionary);
            assertTrue(length.find(), dictionary);
            var from = start + 10;
            at = from + Integer.parseInt(length.group(1));
            var data = new ByteArrayInputStream(pdf, from, at - from);
            digest.update(dictionary.contains("/FlateDecode") ? new InflaterInputStream(data).readAllBytes() : data.readAllBytes());
        }

        add(digest, text.substring(at));
        return HexFormat.of().withUpperCase().formatHex(digest.digest()).substring(0, 16);
    }

    private static String written(byte[] html, HtmlPdfOptions options) throws IOException, NoSuchAlgorithmException {
        try {
            var output = new ByteArrayOutputStream();
            var result = new HtmlPdfWriter().write(html, output, options);
            var text = new StringBuilder(digest(output.toByteArray())).append('\n');
            result.warnings().forEach(warning -> text.append("  ").append(warning.message()).append('\n'));
            return text.toString();
        } catch (DocumentValidationException exception) {
            return "error " + exception.getMessage() + "\n";
        }
    }

    @Test
    void documentsAsDotNet() throws IOException, NoSuchAlgorithmException {
        var files = new TreeMap<String, byte[]>();
        try (var zip = new ZipInputStream(CssParityTest.class.getResourceAsStream("/css/css.zip"))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                files.put(entry.getName(), zip.readAllBytes());
            }
        }

        var font = FontFace.load(files.get("font.ttf"));
        var fonts = FontCollection.EMPTY.add("Times New Roman", font).add("Arial", font);
        var embedded = new HtmlPdfOptions(PageSize.LETTER, new PageMargins(Length.fromPoints(30)), PdfWriteOptions.DEFAULT.withFontCollection(fonts));
        var count = 0;
        for (var name : files.keySet()) {
            if (name.endsWith(".html")) {
                count++;
                var html = files.get(name);
                var expected = new String(files.get(name.replace(".html", ".txt")), StandardCharsets.UTF_8);
                assertEquals(expected, written(html, null) + written(html, embedded), name);
            }
        }

        assertTrue(count > 800, "documents in the archive: " + count);
    }
}
