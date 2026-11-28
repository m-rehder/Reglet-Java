package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Comment;
import com.maganati.reglet.Heading;
import com.maganati.reglet.Inline;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.TrackedChange;
import com.maganati.reglet.TrackedChangeEnd;
import com.maganati.reglet.TrackedChangeKind;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.odt.OdtSignatureOptions;
import com.maganati.reglet.odt.OdtWriteOptions;
import com.maganati.reglet.pdf.PdfDocumentReader;
import com.maganati.reglet.pdf.PdfPageOperations;
import com.maganati.reglet.pdf.PdfRewriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Port of OfficeSmokeChecks: LibreOffice opens, converts and reads back the output; runs when REGLET_SOFFICE names soffice. */
class OfficeSmokeTest {
    private String soffice;

    @BeforeEach
    void requireLibreOffice() {
        soffice = System.getenv("REGLET_SOFFICE");
        assumeTrue(soffice != null && !soffice.isEmpty(), "REGLET_SOFFICE is not set");
    }

    private static String extension(DocumentFormat format) {
        return switch (format) {
            case DOCX -> "docx";
            case ODT -> "odt";
            default -> "pdf";
        };
    }

    /** Converts with LibreOffice; null when it fails. */
    private byte[] convert(String id, DocumentFormat source, String target, byte[] document) throws IOException, InterruptedException {
        Path work = Files.createTempDirectory("reglet-smoke-");
        try {
            Path input = work.resolve(id + "." + extension(source));
            Files.write(input, document);
            Process process = new ProcessBuilder(soffice, "--headless", "--convert-to", target, "--outdir", work.toString(), input.toString()).directory(work.toFile())
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (!process.waitFor(120, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return null;
            }
            Path output = work.resolve(id + "." + target);
            return process.exitValue() == 0 && Files.exists(output) ? Files.readAllBytes(output) : null;
        } finally {
            try (Stream<Path> files = Files.walk(work)) {
                files.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
            }
        }
    }

    private static String plainText(PortableDocument document) {
        StringBuilder builder = new StringBuilder();
        document.sections().forEach(section -> append(builder, section.blocks()));
        return builder.toString().replaceAll("\\s", "");
    }

    private static void append(StringBuilder builder, List<Block> blocks) {
        for (Block block : blocks) {
            switch (block) {
                case Paragraph paragraph -> appendInlines(builder, paragraph.inlines());
                case Heading heading -> appendInlines(builder, heading.inlines());
                case ListBlock list -> list.items().forEach(item -> append(builder, item.blocks()));
                case TableBlock table -> table.rows().forEach(row -> row.cells().forEach(cell -> append(builder, cell.blocks())));
                default -> { }
            }
        }
    }

    private static void appendInlines(StringBuilder builder, List<Inline> inlines) {
        inlines.stream().filter(TextRun.class::isInstance).forEach(inline -> builder.append(((TextRun) inline).text()));
    }

    private static List<Inline> inlines(PortableDocument document) {
        return document.sections().stream().flatMap(section -> section.blocks().stream()).filter(Paragraph.class::isInstance)
                .flatMap(block -> ((Paragraph) block).inlines().stream()).toList();
    }

    @Test
    void convertsTheCorpusAndASignedOdt() throws Exception {
        List<String> failures = new ArrayList<>();
        for (CorpusTest.Case item : CorpusTest.manifest()) {
            if (item.format() == DocumentFormat.PDF) {
                continue;
            }
            byte[] original = CorpusTest.generate(item.id());
            if (convert(item.id(), item.format(), "pdf", Packages.write(Packages.read(original, item.format()), item.format())) == null) {
                failures.add(item.id());
            }
            DocumentFormat target = item.format() == DocumentFormat.DOCX ? DocumentFormat.ODT : DocumentFormat.DOCX;
            String expected = plainText(Packages.read(original, item.format()));
            if (!expected.isEmpty()) {
                byte[] converted = convert(item.id() + "-import", item.format(), extension(target), original);
                if (converted == null || !plainText(Packages.read(converted, target)).contains(expected)) {
                    failures.add(item.id() + " (import)");
                }
            }
        }
        assertEquals(List.of(), failures);
        ByteArrayOutputStream signed = new ByteArrayOutputStream();
        new com.maganati.reglet.odt.OdtDocumentWriter().write(PortableDocument.create().paragraph("Signed ODT").build(), signed,
                new OdtWriteOptions().withSignature(new OdtSignatureOptions(Internals.certificate(), Internals.key())));
        assertNotNull(convert("odt-signed", DocumentFormat.ODT, "pdf", signed.toByteArray()), "LibreOffice opens the signed ODT");
    }

    private static void requireThread(PortableDocument document, String label) {
        List<Comment> comments = inlines(document).stream().filter(Comment.class::isInstance).map(Comment.class::cast).toList();
        assertEquals(List.of("Ann", "Cy", "Di"), comments.stream().map(Comment::author).toList(), label);
        assertTrue(comments.get(0).replies().size() == 1 && comments.get(0).replies().get(0).author().equals("Bob") && comments.get(0).resolved(), label);
    }

    @Test
    void keepsCommentsInLibreOffice() throws Exception {
        byte[] odt = convert("comments", DocumentFormat.DOCX, "odt", Packages.write(CommentTest.sample(), DocumentFormat.DOCX));
        assertNotNull(odt);
        byte[] back = convert("comments-back", DocumentFormat.ODT, "docx", odt);
        assertNotNull(back);
        requireThread(Packages.read(odt, DocumentFormat.ODT), "LibreOffice ODT");
        byte[] viaDocx = convert("comments-own", DocumentFormat.ODT, "docx", Packages.write(CommentTest.sample(), DocumentFormat.ODT));
        assertNotNull(viaDocx);
        requireThread(Packages.read(viaDocx, DocumentFormat.DOCX), "own ODT through LibreOffice");
        requireThread(Packages.read(back, DocumentFormat.DOCX), "DOCX through LibreOffice and back");
        Comment thread = (Comment) inlines(Packages.read(back, DocumentFormat.DOCX)).stream().filter(Comment.class::isInstance).findFirst().orElseThrow();
        assertEquals("First & <more>", thread.paragraphs().get(0));
    }

    private static void requireChanges(PortableDocument document, String label) {
        List<String> found = new ArrayList<>();
        Map<Integer, String[]> open = new LinkedHashMap<>();
        for (Inline inline : inlines(document)) {
            if (inline instanceof TrackedChange change) {
                open.put(change.id(), new String[] {change.kind() == TrackedChangeKind.INSERTION ? "ins" : "del", change.author(), ""});
            } else if (inline instanceof TrackedChangeEnd end && open.containsKey(end.id())) {
                String[] done = open.remove(end.id());
                found.add(done[0] + ":" + done[1] + ":" + done[2]);
            } else if (inline instanceof TextRun run) {
                open.values().forEach(entry -> entry[2] += run.text());
            }
        }
        assertTrue(found.containsAll(List.of("ins:Ann:new", "del:Bob:old", "del:Ann:gone", "del:Ann:too")), label + ": " + found);
    }

    @Test
    void keepsRevisionsInLibreOffice() throws Exception {
        byte[] odt = convert("revisions", DocumentFormat.DOCX, "odt", Packages.write(RevisionTest.sample(), DocumentFormat.DOCX));
        assertNotNull(odt);
        requireChanges(Packages.read(odt, DocumentFormat.ODT), "DOCX through LibreOffice to ODT");
        byte[] viaDocx = convert("revisions-own", DocumentFormat.ODT, "docx", Packages.write(RevisionTest.sample(), DocumentFormat.ODT));
        assertNotNull(viaDocx);
        requireChanges(Packages.read(viaDocx, DocumentFormat.DOCX), "own ODT through LibreOffice to DOCX");
    }

    @Test
    void preservesLibreOfficePdf() throws Exception {
        PortableDocument document = PortableDocument.create().heading("LibreOffice PDF", 1).paragraph("The quick brown fox jumps over the lazy dog.").bulletList("first", "second").build();
        byte[] pdf = convert("source", DocumentFormat.DOCX, "pdf", Packages.write(document, DocumentFormat.DOCX));
        assertNotNull(pdf, "LibreOffice produces a PDF");
        PdfDocumentReader reader = new PdfDocumentReader();
        List<String> texts = reader.readPageTexts(new ByteArrayInputStream(pdf));
        assertTrue(texts.stream().anyMatch(text -> text.contains("quick brown fox")));
        ByteArrayOutputStream rewritten = new ByteArrayOutputStream();
        PdfRewriter.rewrite(new ByteArrayInputStream(pdf), rewritten);
        assertEquals(texts, reader.readPageTexts(new ByteArrayInputStream(rewritten.toByteArray())));
        ByteArrayOutputStream extracted = new ByteArrayOutputStream();
        PdfPageOperations.extract(new ByteArrayInputStream(pdf), 1, 1, extracted);
        assertEquals(1, reader.readPageTexts(new ByteArrayInputStream(extracted.toByteArray())).size());
        ByteArrayOutputStream merged = new ByteArrayOutputStream();
        PdfPageOperations.merge(List.<InputStream>of(new ByteArrayInputStream(pdf), new ByteArrayInputStream(pdf)), merged);
        assertEquals(texts.size() * 2, reader.readPageTexts(new ByteArrayInputStream(merged.toByteArray())).size());
    }
}
