package com.maganati.reglet.docx;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.maganati.reglet.*;
import com.maganati.reglet.html.HtmlDocumentWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The DOCX reader against .NET: the read warnings, the HTML of the read model and the DOCX written after an edit
 * (references made by {@code ref2/Program.cs} from the same files).
 */
class DocxReaderTest {
    static byte[] resource(String name) throws IOException {
        try (InputStream input = DocxReaderTest.class.getResourceAsStream("/parity/" + name)) {
            return input.readAllBytes();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "word-like.docx", "sample.docx" })
    void readMatchesDotNet(String name) throws IOException {
        byte[] docx = resource(name);
        ReadResult read = new DocxDocumentReader().read(new ByteArrayInputStream(docx));

        // The unmodified document is the source package, byte for byte (AF07).
        ByteArrayOutputStream pristine = new ByteArrayOutputStream();
        new DocxDocumentWriter().write(read.document(), pristine);
        assertArrayEquals(docx, pristine.toByteArray());

        Map<String, String> actual = new TreeMap<>();
        StringBuilder warnings = new StringBuilder();
        for (ReadWarning warning : read.warnings()) {
            warnings.append(warning.message()).append('\n');
        }
        actual.put("!!!", warnings.toString());
        ByteArrayOutputStream html = new ByteArrayOutputStream();
        new HtmlDocumentWriter().write(read.document(), html);
        actual.put("html", Base64.getEncoder().encodeToString(html.toByteArray()));

        PortableDocument document = read.document();
        List<Section> sections = new ArrayList<>(document.sections());
        Section last = sections.remove(sections.size() - 1);
        List<Block> blocks = new ArrayList<>(last.blocks());
        blocks.add(new Paragraph(new TextRun("Angefügt")));
        sections.add(last.withBlocks(blocks));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        WriteResult result = new DocxDocumentWriter().write(document.withSections(sections), output);
        StringBuilder writeWarnings = new StringBuilder();
        for (WriteWarning warning : result.warnings()) {
            writeWarnings.append(warning.message()).append('\n');
        }
        actual.put("+++", writeWarnings.toString());
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(output.toByteArray()))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                byte[] bytes = zip.readAllBytes();
                String part = entry.getName();
                actual.put(part, part.endsWith(".xml") || part.endsWith(".rels")
                        ? new String(bytes, StandardCharsets.UTF_8).replace("\n", "\\n") : Base64.getEncoder().encodeToString(bytes));
            }
        }

        Map<String, String> expected = reference(name + ".net.txt");
        assertEquals(expected.get("!!!"), actual.get("!!!"), "read warnings");
        assertEquals(expected.get("html"), actual.get("html"), "html");
        assertEquals(expected.get("+++"), actual.get("+++"), "write warnings");
        assertEquals(expected.keySet(), actual.keySet());
        for (String part : expected.keySet()) {
            assertEquals(expected.get(part), actual.get(part), part);
        }
    }

    static Map<String, String> reference(String resource) throws IOException {
        Map<String, String> parts = new TreeMap<>();
        StringBuilder read = new StringBuilder();
        StringBuilder write = new StringBuilder();
        String name = null;
        for (String line : new String(resource(resource), StandardCharsets.UTF_8).split("\n", -1)) {
            if (line.startsWith("!!! ")) {
                read.append(line.substring(4)).append('\n');
            } else if (line.startsWith("+++ ")) {
                write.append(line.substring(4)).append('\n');
            } else if (line.startsWith("=== ")) {
                name = line.substring(4);
            } else if (name != null) {
                parts.put(name, line);
                name = null;
            }
        }
        parts.put("!!!", read.toString());
        parts.put("+++", write.toString());
        return parts;
    }
}
