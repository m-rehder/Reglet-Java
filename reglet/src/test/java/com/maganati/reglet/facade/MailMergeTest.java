package com.maganati.reglet.facade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.UnsupportedFeatureException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Port of the MailMerge.MergeAsync cases of MailMergeChecks. */
class MailMergeTest {
    @TempDir
    Path directory;

    @Test
    void mergesToFiles() throws IOException {
        List<Map<String, String>> rows = List.of(Map.of("Name", "Ada", "City", "London"), Map.of("Name", "Grace", "City", "Paris"));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            DocumentTemplate template = DocumentTemplate.fromBytes(template(format, "Hello {{Name}} from {{City}}."));
            List<Path> paths = MailMerge.merge(template, rows, directory.resolve(format.toString()), format);
            assertEquals(2, paths.size());
            assertEquals("merge-001." + format.toString().toLowerCase(), paths.get(0).getFileName().toString());
            String part = format == DocumentFormat.DOCX ? "word/document.xml" : "content.xml";
            String first = DocumentWriterTest.entry(Files.readAllBytes(paths.get(0)), part);
            String second = DocumentWriterTest.entry(Files.readAllBytes(paths.get(1)), part);
            assertTrue(first.contains("Ada") && first.contains("London"), format + ": first row bound");
            assertTrue(second.contains("Grace") && second.contains("Paris"), format + ": second row bound");
        }
    }

    @Test
    void mergeSkipsColumnsThatCannotBePlaceholders() throws IOException {
        Map<String, String> row = new LinkedHashMap<>();
        row.put("Name", "Ada");
        row.put("{x}", "1");
        row.put("", "2");
        row.put(" ", "3");
        List<Path> paths = MailMerge.merge(DocumentTemplate.fromBytes(template(DocumentFormat.DOCX, "{{Name}}")), List.of(row), directory, DocumentFormat.DOCX);
        String text = DocumentReader.read(paths.get(0)).document().sections().get(0).blocks().stream().filter(Paragraph.class::isInstance)
                .map(block -> ((Paragraph) block).inlines().stream().filter(TextRun.class::isInstance).map(run -> ((TextRun) run).text()).collect(Collectors.joining()))
                .collect(Collectors.joining("|"));
        assertEquals("Ada", text);
    }

    @Test
    void rejectsInvalidValues() throws IOException {
        DocumentTemplate template = DocumentTemplate.fromBytes(template(DocumentFormat.DOCX, "{{Name}}"));
        assertThrows(UnsupportedFeatureException.class, () -> MailMerge.merge(template, List.of(), directory, DocumentFormat.PDF));
        assertThrows(IllegalArgumentException.class, () -> MailMerge.merge(template, List.of(), Path.of(" "), DocumentFormat.DOCX));
    }

    private static byte[] template(DocumentFormat format, String text) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        DocumentWriter.write(PortableDocument.create().paragraph(text).build(), buffer, format);
        return buffer.toByteArray();
    }
}
