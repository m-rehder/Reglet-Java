package com.maganati.reglet.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.maganati.reglet.*;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;

/** The DOCX template writer and the merge number pictures against .NET ({@code ref4} and {@code ref3}). */
class DocxTemplateTest {
    private static Map<String, String> row(String... pairs) {
        Map<String, String> row = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            row.put(pairs[i], pairs[i + 1]);
        }
        return row;
    }

    @Test
    void templateMatchesDotNet() throws IOException {
        PortableDocument body = PortableDocument.create()
                .paragraph("Erster Absatz")
                .bulletList("Windows", "macOS")
                .image(DocxWriterTest.PNG, ImageMediaType.PNG)
                .paragraph(p -> p.run(new TextRun("Mehr")))
                .build();
        Section section = body.sections().get(0);
        List<Block> blocks = new ArrayList<>(section.blocks());
        blocks.add(new Paragraph(new Hyperlink("https://example.com/v", "Verweis")));
        body = body.withSections(List.of(section.withBlocks(blocks)));

        DocumentTemplate template = DocumentTemplate.fromBytes(DocxReaderTest.resource("template.docx"))
                .body("Content")
                .bind("Title", new Paragraph(new TextRun("Monatsbericht")))
                .bindText("Date", "1. Oktober 2026")
                .bindText("Kunde", "acme gmbh")
                .bindText("Betrag", "1234,5")
                .bindText("Kopf", "Kopfzeile")
                .bindText("Ungenutzt", "x")
                .condition("Show", true)
                .condition("Hide", false)
                .condition("Extra", false)
                .repeatRows("Row", List.of(row("Name", "Eins", "Wert", "1"), row("Name", "Zwei\tTab", "Wert", "2\nZeile")))
                .repeatRegion("Pos", List.of(row("Text", "Apfel"), row("Text", "Birne & <Co>")));

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        WriteResult result = new DocxDocumentWriter().write(body, output, DocxWriteOptions.DEFAULT.withTemplate(template));
        Map<String, String> actual = new TreeMap<>();
        StringBuilder warnings = new StringBuilder();
        for (WriteWarning warning : result.warnings()) {
            warnings.append(warning.message()).append('\n');
        }
        actual.put("+++", warnings.toString());
        actual.put("!!!", "");
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(output.toByteArray()))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                byte[] bytes = zip.readAllBytes();
                String part = entry.getName();
                actual.put(part, part.endsWith(".xml") || part.endsWith(".rels")
                        ? new String(bytes, StandardCharsets.UTF_8).replace("\n", "\\n") : Base64.getEncoder().encodeToString(bytes));
            }
        }

        Map<String, String> expected = DocxReaderTest.reference("template.net.txt");
        assertEquals(expected.get("+++"), actual.get("+++"), "write warnings");
        assertEquals(expected.keySet(), actual.keySet());
        for (String part : expected.keySet()) {
            assertEquals(expected.get(part), actual.get(part), part);
        }
    }

    @Test
    void mergeNumbersMatchDotNet() throws IOException {
        String[] lines = new String(DocxReaderTest.resource("merge-number.net.txt"), StandardCharsets.UTF_8).split("\n");
        int compared = 0;
        for (String line : lines) {
            if (line.isEmpty()) {
                continue;
            }
            String[] fields = line.split("\t", -1);
            String language = fields[0].equals("-") ? null : fields[0];
            String formatted = DocxMergeNumber.tryFormat(fields[1], fields[2], language);
            assertEquals(fields[3], formatted == null ? "!" : formatted, line);
            compared++;
        }
        assertEquals(1870, compared);
    }
}
