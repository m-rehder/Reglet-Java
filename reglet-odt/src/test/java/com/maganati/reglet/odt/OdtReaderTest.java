package com.maganati.reglet.odt;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.maganati.reglet.Block;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.ReadWarning;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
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
 * The ODT reader against .NET: the read warnings, the HTML of the read model, the ODT written after an edit of the
 * body and after an edit of the metadata (references made by {@code tools/port/dotnet-ref/odt/reader.cs.example}).
 * Two files were saved by LibreOffice 25 from the DOCX test files, two by the writer samples.
 */
class OdtReaderTest {
    static byte[] resource(String name) throws IOException {
        try (InputStream input = OdtReaderTest.class.getResourceAsStream("/parity/" + name)) {
            return input.readAllBytes();
        }
    }

    private static void dump(byte[] odt, String prefix, Map<String, String> parts) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(odt))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                byte[] bytes = zip.readAllBytes();
                String part = entry.getName();
                if (part.endsWith("/")) {
                    continue;
                }
                parts.put(prefix + part, part.endsWith(".xml") || part.endsWith(".rdf") || part.equals("mimetype")
                        ? new String(bytes, StandardCharsets.UTF_8).replace("\n", "\\n") : Base64.getEncoder().encodeToString(bytes));
            }
        }
    }

    private static String messages(List<WriteWarning> warnings) {
        StringBuilder text = new StringBuilder();
        for (WriteWarning warning : warnings) {
            text.append(warning.message()).append('\n');
        }
        return text.toString();
    }

    static Map<String, String> reference(String resource) throws IOException {
        Map<String, String> parts = new TreeMap<>();
        StringBuilder[] messages = {new StringBuilder(), new StringBuilder(), new StringBuilder()};
        String[] markers = {"!!! ", "+++ ", "### "};
        String name = null;
        for (String line : new String(resource(resource), StandardCharsets.UTF_8).split("\n", -1)) {
            boolean marker = false;
            for (int index = 0; index < markers.length; index++) {
                if (name == null && line.startsWith(markers[index])) {
                    messages[index].append(line.substring(4)).append('\n');
                    marker = true;
                }
            }
            if (marker) {
                continue;
            }
            if (name == null && line.startsWith("=== ")) {
                name = line.substring(4);
            } else if (name != null) {
                parts.put(name, line);
                name = null;
            }
        }
        for (int index = 0; index < markers.length; index++) {
            parts.put(markers[index].strip(), messages[index].toString());
        }
        return parts;
    }

    @ParameterizedTest
    @ValueSource(strings = {"read-lo-sample.odt", "read-lo-word-like.odt", "read-sample.odt", "read-sample2.odt"})
    void readMatchesDotNet(String name) throws IOException {
        byte[] odt = resource(name);
        ReadResult read = new OdtDocumentReader().read(new ByteArrayInputStream(odt));

        // The unmodified document is the source package, byte for byte (AF11).
        ByteArrayOutputStream pristine = new ByteArrayOutputStream();
        new OdtDocumentWriter().write(read.document(), pristine);
        assertArrayEquals(odt, pristine.toByteArray());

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
        WriteResult result = new OdtDocumentWriter().write(document.withSections(sections), output);
        actual.put("+++", messages(result.warnings()));
        dump(output.toByteArray(), "", actual);

        ByteArrayOutputStream metaOnly = new ByteArrayOutputStream();
        WriteResult metaResult = new OdtDocumentWriter().write(document.withMetadata(document.metadata().withTitle("Geändert")), metaOnly);
        actual.put("###", messages(metaResult.warnings()));
        dump(metaOnly.toByteArray(), "M/", actual);

        Map<String, String> expected = reference(name + ".net.txt");
        assertEquals(expected.get("!!!"), actual.get("!!!"), "read warnings");
        assertEquals(expected.get("html"), actual.get("html"), "html");
        assertEquals(expected.get("+++"), actual.get("+++"), "write warnings");
        assertEquals(expected.get("###"), actual.get("###"), "metadata write warnings");
        assertEquals(expected.keySet(), actual.keySet());
        for (String part : expected.keySet()) {
            assertEquals(expected.get(part), actual.get(part), part);
        }
    }
}
