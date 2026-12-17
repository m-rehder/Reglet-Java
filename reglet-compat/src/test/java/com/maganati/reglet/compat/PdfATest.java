package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.UnsupportedContentBehavior;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.pdf.PdfAConformance;
import com.maganati.reglet.pdf.PdfAnnotation;
import com.maganati.reglet.pdf.PdfAnnotationKind;
import com.maganati.reglet.pdf.PdfAttachment;
import com.maganati.reglet.pdf.PdfDocumentReader;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfPageOperations;
import com.maganati.reglet.pdf.PdfRewriter;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Port of PdfAChecks: PDF/A-2b and -3b output, kept through page operations; veraPDF checks it when REGLET_VERAPDF names its launcher. */
class PdfATest {
    private static byte[] write(PdfWriteOptions options, String text) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(PortableDocument.create().paragraph(text).build(), buffer, options.withFonts(Map.of("", SyntheticFont.pdfA())));
        return buffer.toByteArray();
    }

    private static byte[] write(PdfAConformance conformance, List<PdfAttachment> attachments) throws IOException {
        return write(PdfWriteOptions.DEFAULT.withPdfA(conformance).withAttachments(attachments), "Hello");
    }

    private static String latin(byte[] pdf) {
        return new String(pdf, StandardCharsets.ISO_8859_1);
    }

    private static byte[] extracted(byte[] source) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        PdfPageOperations.extract(new ByteArrayInputStream(source), 1, 1, output);
        return output.toByteArray();
    }

    private static byte[] merged(byte[]... sources) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        List<InputStream> streams = new ArrayList<>();
        for (byte[] source : sources) {
            streams.add(new ByteArrayInputStream(source));
        }
        PdfPageOperations.merge(streams, output);
        return output.toByteArray();
    }

    private static byte[] rewritten(byte[] source, DocumentMetadata metadata) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        PdfRewriter.rewrite(new ByteArrayInputStream(source), output, metadata, com.maganati.reglet.pdf.PdfReadOptions.DEFAULT);
        return output.toByteArray();
    }

    private static List<PdfAnnotation> allAnnotations() {
        return List.of(new PdfAnnotation().withKind(PdfAnnotationKind.TEXT).withX(100).withY(100),
                new PdfAnnotation().withKind(PdfAnnotationKind.HIGHLIGHT).withX(100).withY(200).withWidth(50).withHeight(10),
                new PdfAnnotation().withKind(PdfAnnotationKind.STAMP).withX(100).withY(300).withWidth(50).withHeight(30).withContent("Hello"),
                new PdfAnnotation().withKind(PdfAnnotationKind.FREE_TEXT).withX(100).withY(400).withWidth(50).withHeight(30).withContent("Hello"));
    }

    private static PdfAttachment data() {
        return new PdfAttachment("data.txt", "Appendix".getBytes(StandardCharsets.UTF_8)).withMimeType("text/plain").withRelationship("Data");
    }

    private static byte[] withControlCharacters() throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(PortableDocument.create().metadata("Ti\u0001tle & Co", "Au\u0002thor", null, null, "de\u0003", null).paragraph("Hello").build(), buffer,
                PdfWriteOptions.DEFAULT.withPdfA(PdfAConformance.PDF_A2B).withFonts(Map.of("", SyntheticFont.pdfA())));
        return buffer.toByteArray();
    }

    @Test
    void buildsValidSrgbIccProfile() {
        byte[] profile = (byte[]) Internals.call("com.maganati.reglet.pdf.PdfIccProfile", "srgb");
        ByteBuffer buffer = ByteBuffer.wrap(profile);
        assertEquals(profile.length, buffer.getInt(0));
        assertEquals(0x02100000, buffer.getInt(8), "ICC version 2.1");
        assertEquals("acsp", new String(profile, 36, 4, StandardCharsets.US_ASCII));
        assertEquals("mntr", new String(profile, 12, 4, StandardCharsets.US_ASCII));
        assertEquals("RGB ", new String(profile, 16, 4, StandardCharsets.US_ASCII));
        assertEquals("XYZ ", new String(profile, 20, 4, StandardCharsets.US_ASCII));
        int tags = buffer.getInt(128);
        assertTrue(tags >= 9);
        Set<String> signatures = new HashSet<>();
        for (int index = 0; index < tags; index++) {
            int entry = 132 + index * 12;
            signatures.add(new String(profile, entry, 4, StandardCharsets.US_ASCII));
            int offset = buffer.getInt(entry + 4);
            int size = buffer.getInt(entry + 8);
            assertTrue(offset >= 0 && size > 0 && offset + size <= profile.length, "the tag lies in the profile");
        }
        assertTrue(signatures.containsAll(List.of("desc", "wtpt", "rXYZ", "gXYZ", "bXYZ", "rTRC", "gTRC", "bTRC", "cprt")), signatures.toString());
    }

    @Test
    void writesPdfA2bAndPdfA3Attachments() throws IOException {
        String latin = latin(write(PdfAConformance.PDF_A2B, null));
        for (String expected : List.of("/OutputIntents [", "/S /GTS_PDFA1", "/DestOutputProfile ", "/N 3 ", "/ID [<", "<pdfaid:part>2</pdfaid:part>",
                "<pdfaid:conformance>B</pdfaid:conformance>", "/FontFile2 ")) {
            assertTrue(latin.contains(expected), expected);
        }
        assertFalse(latin.contains("/BaseFont /Helvetica"), "no standard font in PDF/A");
        assertThrows(UnsupportedFeatureException.class, () -> new PdfDocumentWriter().write(PortableDocument.create().paragraph("Hello").build(), new ByteArrayOutputStream(),
                PdfWriteOptions.DEFAULT.withPdfA(PdfAConformance.PDF_A2B)));
        byte[] three = write(PdfAConformance.PDF_A3B, List.of(data().withDescription("Sample data")));
        String text = latin(three);
        for (String expected : List.of("<pdfaid:part>3</pdfaid:part>", "/Type /EmbeddedFile ", "/Subtype /text#2Fplain", "/Type /Filespec", "/AFRelationship /Data",
                "/EmbeddedFiles ", "(data.txt)")) {
            assertTrue(text.contains(expected), expected);
        }
        assertTrue(Pattern.compile("/AF\\s*\\[").matcher(latin(extracted(three))).find(), "an extracted PDF/A-3 keeps the catalog's /AF");
        assertThrows(IllegalArgumentException.class, () -> new PdfDocumentWriter().write(PortableDocument.create().paragraph("Hello").build(), new ByteArrayOutputStream(),
                PdfWriteOptions.DEFAULT.withPdfA(PdfAConformance.PDF_A2B).withAttachments(List.of(new PdfAttachment("a.txt", "x".getBytes(StandardCharsets.UTF_8))))));
    }

    @Test
    void writesAnnotationAppearances() throws IOException {
        String text = latin(write(PdfWriteOptions.DEFAULT.withPdfA(PdfAConformance.PDF_A2B).withAnnotations(allAnnotations()), "Hello"));
        assertEquals(4, Pattern.compile("/AP").matcher(text).results().count(), "every annotation of a PDF/A file has an appearance");
        assertTrue(text.contains("/QuadPoints") && text.contains("/DA"));
        assertFalse(latin(write(PdfWriteOptions.DEFAULT.withAnnotations(allAnnotations()), "Hello")).contains("/AP"), "other files leave the appearance to the viewer");
    }

    @Test
    void handlesGlyphsAndProfiles() throws IOException {
        assertThrows(UnsupportedFeatureException.class, () -> write(PdfWriteOptions.DEFAULT.withPdfA(PdfAConformance.PDF_A2B), "Hello Z"), "no replacement glyph in PDF/A");
        PdfWriteOptions strict = PdfWriteOptions.DEFAULT.withPdfA(PdfAConformance.PDF_A2B).withUnsupportedContent(UnsupportedContentBehavior.FAIL);
        write(strict, "Hal\tlo");
        write(strict, "Ha﻿llo\u0001");
        List<String> pages = DocumentReader.readPdfPages(new ByteArrayInputStream(write(PdfWriteOptions.DEFAULT.withPdfA(PdfAConformance.PDF_A2B), "Hal lo")));
        assertTrue(pages.get(0).contains("\n"), "a line separator breaks the line");
        write(PdfWriteOptions.DEFAULT.withPdfA(PdfAConformance.PDF_A2B).withIccProfile((byte[]) Internals.call("com.maganati.reglet.pdf.PdfIccProfile", "srgb")), "Hello");
        assertThrows(DocumentValidationException.class, () -> write(PdfWriteOptions.DEFAULT.withPdfA(PdfAConformance.PDF_A2B).withIccProfile(new byte[200]), "Hello"));
    }

    @Test
    void keepsConformanceInPageOperations() throws IOException {
        byte[] source = write(PdfAConformance.PDF_A2B, null);
        for (byte[] kept : List.of(extracted(source), merged(source, source))) {
            String text = latin(kept);
            assertTrue(text.contains("pdfaid:part") && text.contains("/OutputIntents") && text.contains("/ID"), "a PDF/A selection stays PDF/A");
        }
        assertFalse(latin(merged(source, write(PdfWriteOptions.DEFAULT, "Hello"))).contains("pdfaid:part"), "a mix must not claim PDF/A");
        String rewritten = latin(rewritten(source, new DocumentMetadata().withTitle("New")));
        assertTrue(rewritten.contains("pdfaid:part") && rewritten.contains("/ID"));
    }

    @Test
    void keepsXmpWellFormedWithControlCharacters() throws IOException {
        byte[] rewritten = rewritten(write(PdfAConformance.PDF_A2B, null), new DocumentMetadata().withTitle("Ti\u0001tle & Co").withAuthor("Au\u0002thor"));
        for (byte[] pdf : List.of(withControlCharacters(), rewritten)) {
            String text = new String(pdf, StandardCharsets.UTF_8);
            int start = text.indexOf("<x:xmpmeta");
            int end = text.indexOf("</x:xmpmeta>");
            assertTrue(start >= 0 && end > start);
            XDocument xmp = XDocument.parse(text.substring(start, end + "</x:xmpmeta>".length()));
            assertTrue(xmp.root().value().contains("Ti�tle & Co"), "XMP keeps the title with U+FFFD");
            DocumentMetadata metadata = new PdfDocumentReader().read(new ByteArrayInputStream(pdf)).document().metadata();
            assertTrue("Ti�tle & Co".equals(metadata.title()) && "Au�thor".equals(metadata.author()), "Info matches XMP: " + metadata.title());
        }
    }

    @Test
    void validatesWithVeraPdfWhenConfigured() throws IOException, InterruptedException {
        String verapdf = System.getenv("REGLET_VERAPDF");
        assumeTrue(verapdf != null && Files.isExecutable(Path.of(verapdf)), "REGLET_VERAPDF is not set");
        byte[] source = write(PdfAConformance.PDF_A2B, null);
        byte[] source3 = write(PdfAConformance.PDF_A3B, List.of(data()));
        List<byte[]> samples = List.of(source, write(PdfWriteOptions.DEFAULT.withPdfA(PdfAConformance.PDF_A2B).withAnnotations(allAnnotations()), "Hello"), extracted(source),
                merged(source, source), rewritten(source, new DocumentMetadata().withTitle("New")), withControlCharacters(), source3,
                write(PdfWriteOptions.DEFAULT.withPdfA(PdfAConformance.PDF_A3B).withAttachments(List.of(data())).withAnnotations(allAnnotations()), "Hello"), extracted(source3),
                merged(source3, source3), rewritten(source3, new DocumentMetadata().withTitle("New")));
        Path path = Files.createTempFile("reglet-pdfa-", ".pdf");
        try {
            for (int sample = 0; sample < samples.size(); sample++) {
                Files.write(path, samples.get(sample));
                Process process = new ProcessBuilder(verapdf, "--format", "text", "--verbose", path.toString()).redirectErrorStream(true).start();
                String report = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                assertEquals(0, process.waitFor(), "veraPDF reports deviations in sample " + (sample + 1) + ": " + report);
            }
        } finally {
            Files.deleteIfExists(path);
        }
    }

    private record Written(byte[] bytes, List<String> warnings) {}

    private static Written uaDocument(PdfWriteOptions options, String title, boolean image) throws IOException {
        com.maganati.reglet.PortableDocumentBuilder builder = PortableDocument.create().metadata(title, null, null, null, "en", null).paragraph("Hello");
        if (image) {
            builder = builder.image(java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="),
                    com.maganati.reglet.ImageMediaType.PNG);
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        List<String> warnings = new PdfDocumentWriter().write(builder.build(), buffer, options.withFonts(Map.of("", SyntheticFont.pdfA())))
                .warnings().stream().map(com.maganati.reglet.WriteWarning::message).toList();
        return new Written(buffer.toByteArray(), warnings);
    }

    /** Phase 11a: PDF/UA-1 is claimed only on request, needs embedded fonts and warns about gaps. */
    @Test
    void claimsPdfUAOnRequest() throws IOException {
        PdfWriteOptions request = PdfWriteOptions.DEFAULT.withPdfUA(true);
        assertFalse(latin(write(PdfWriteOptions.DEFAULT, "Hello")).contains("pdfuaid"), "no PDF/UA claim by default");
        Written ua = uaDocument(request, "Report", false);
        assertTrue(latin(ua.bytes()).contains("<pdfuaid:part>1</pdfuaid:part>") && !latin(ua.bytes()).contains("pdfaExtension"));
        assertEquals(List.of(), ua.warnings());

        // With PDF/A the pdfuaid schema must be described (PDF/A-2, 6.6.2.3).
        String both = latin(uaDocument(request.withPdfA(PdfAConformance.PDF_A2B), "Report", false).bytes());
        assertTrue(both.contains("<pdfaid:part>2</pdfaid:part>") && both.contains("<pdfaSchema:namespaceURI>http://www.aiim.org/pdfua/ns/id/</pdfaSchema:namespaceURI>"));

        List<String> gaps = uaDocument(request, null, true).warnings();
        assertTrue(gaps.stream().anyMatch(warning -> warning.contains("no title")) && gaps.stream().anyMatch(warning -> warning.contains("alternative text")), gaps.toString());

        // Standard fonts cannot be embedded: the file is written without the claim and says so; PDF/A still refuses them.
        PortableDocument standard = PortableDocument.create().paragraph("Hello").build();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        assertTrue(new PdfDocumentWriter().write(standard, buffer, request).warnings().stream().anyMatch(warning -> warning.message().contains("does not claim PDF/UA")));
        assertFalse(latin(buffer.toByteArray()).contains("pdfuaid"));
        assertThrows(UnsupportedFeatureException.class, () -> new PdfDocumentWriter().write(standard, new ByteArrayOutputStream(), request.withPdfA(PdfAConformance.PDF_A2B)));

        // An embedded font without a glyph for a character: PDF/UA forbids the replacement glyph as PDF/A does.
        assertThrows(UnsupportedFeatureException.class, () -> write(request, "漢"));

        // A metadata edit keeps the claim; copied pages lose the structure tree and with it the claim, also in a compressed XMP.
        byte[] compressed = withCompressedXmp(ua.bytes());
        for (byte[] source : List.of(ua.bytes(), compressed)) {
            assertTrue(latin(rewritten(source, new DocumentMetadata().withTitle("New"))).contains("<pdfuaid:part>1</pdfuaid:part>"), "a rewrite keeps the PDF/UA claim");
            for (byte[] copied : List.of(extracted(source), merged(source, source))) {
                assertTrue(!latin(copied).contains("pdfuaid:part") && latin(copied).contains("<x:xmpmeta"), "copied pages keep the XMP without the PDF/UA claim");
            }
        }
    }

    /** The PDF with its XMP replaced, in an incremental update, by a Flate-compressed copy. */
    private static byte[] withCompressedXmp(byte[] pdf) throws IOException {
        String text = latin(pdf);
        java.util.regex.Matcher header = Pattern.compile("(\\d+) 0 obj\\n<< /Length (\\d+) /Type /Metadata /Subtype /XML >>\\nstream\\n").matcher(text);
        assertTrue(header.find());
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (java.util.zip.DeflaterOutputStream deflater = new java.util.zip.DeflaterOutputStream(packed)) {
            deflater.write(pdf, header.end(), Integer.parseInt(header.group(2)));
        }
        java.util.regex.Matcher size = Pattern.compile("/Size (\\d+)").matcher(text);
        java.util.regex.Matcher root = Pattern.compile("/Root (\\d+ 0 R)").matcher(text);
        assertTrue(size.find() && root.find());
        String previous = text.substring(text.lastIndexOf("startxref") + 9).strip().split("\\s")[0];
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        output.writeBytes(pdf);
        output.write('\n');
        int offset = output.size();
        output.writeBytes((header.group(1) + " 0 obj\n<< /Length " + packed.size() + " /Type /Metadata /Subtype /XML /Filter /FlateDecode >>\nstream\n").getBytes(StandardCharsets.ISO_8859_1));
        output.writeBytes(packed.toByteArray());
        output.writeBytes("\nendstream\nendobj\n".getBytes(StandardCharsets.ISO_8859_1));
        int xref = output.size();
        output.writeBytes(("xref\n" + header.group(1) + " 1\n" + String.format("%010d", offset) + " 00000 n \ntrailer\n<< /Size " + size.group(1) + " /Root " + root.group(1)
                + " /Prev " + previous + " >>\nstartxref\n" + xref + "\n%%EOF\n").getBytes(StandardCharsets.ISO_8859_1));
        return output.toByteArray();
    }
}
