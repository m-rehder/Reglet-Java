package com.maganati.reglet.odt;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Binding an ODT template against .NET ({@code tools/port/dotnet-ref/odt/template.cs.example}): a template the writer
 * made and one LibreOffice saved from the DOCX test template, with placeholders, conditions, repeated rows and regions,
 * block content in a list item and in the body.
 */
class OdtTemplateTest {
    private static Map<String, String> row(String... pairs) {
        Map<String, String> row = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            row.put(pairs[index], pairs[index + 1]);
        }
        return row;
    }

    @ParameterizedTest
    @ValueSource(strings = {"template.odt", "lo-template.odt"})
    void bindingMatchesDotNet(String name) throws IOException {
        PortableDocument body = PortableDocument.create()
                .paragraph("Erster Absatz")
                .bulletList("Windows", "macOS")
                .image(OdtWriterTest.PNG, ImageMediaType.PNG)
                .paragraph(p -> p.run(new TextRun("Mehr").withBold(true).withColor(Color.fromHex("AA0000"))))
                .table(t -> t.header("X").row("Y"))
                .build();
        Section bodySection = body.sections().get(0);
        List<Block> blocks = new ArrayList<>(bodySection.blocks());
        blocks.add(new Paragraph(List.of(new Hyperlink("https://example.com/v", "Verweis"), new Bookmark("_Toc1"), new TextRun("Marke"),
                new Footnote(new Paragraph(new TextRun("Notiz"))))));
        body = body.withSections(List.of(bodySection.withBlocks(blocks)));

        DocumentTemplate template = DocumentTemplate.fromBytes(OdtReaderTest.resource(name))
                .body("Content")
                .bind("Title", new Paragraph(new TextRun("Monatsbericht")))
                .bindText("Date", "1. Oktober 2026")
                .bindText("Kunde", "acme gmbh")
                .bindText("Betrag", "1234,5")
                .bindText("Kopf", "Kopfzeile")
                .bindText("Ungenutzt", "x")
                .bindBlocks("Liste", List.of(new Paragraph(new TextRun("vor der Tabelle")), new TableBlock(List.of(new TableRow(new TableCell("in der Liste")))),
                        new Paragraph(new TextRun("nach der Tabelle"))))
                .condition("Show", true)
                .condition("Hide", false)
                .condition("Extra", false)
                .repeatRows("Row", List.of(row("Name", "Eins", "Wert", "1"), row("Name", "Zwei\tTab", "Wert", "2\nZeile  zwei")))
                .repeatRegion("Pos", List.of(row("Text", "Apfel"), row("Text", "Birne & <Co>")));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        WriteResult result = new OdtDocumentWriter().write(body, output,
                OdtWriteOptions.DEFAULT.withTemplate(template).withAutoHyphenation(name.equals("template.odt")));

        Map<String, String> actual = new TreeMap<>();
        StringBuilder warnings = new StringBuilder();
        for (WriteWarning warning : result.warnings()) {
            warnings.append(warning.message()).append('\n');
        }
        actual.put("+++", warnings.toString());
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(output.toByteArray()))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                byte[] bytes = zip.readAllBytes();
                String part = entry.getName();
                if (!part.endsWith("/")) {
                    actual.put(part, part.endsWith(".xml") || part.endsWith(".rdf") || part.equals("mimetype")
                            ? new String(bytes, StandardCharsets.UTF_8).replace("\n", "\\n") : Base64.getEncoder().encodeToString(bytes));
                }
            }
        }

        Map<String, String> expected = OdtReaderTest.reference(name + ".net.txt");
        assertEquals(expected.get("+++"), actual.get("+++"), "write warnings");
        expected.remove("!!!");
        expected.remove("###");
        assertEquals(expected.keySet(), actual.keySet());
        for (String part : expected.keySet()) {
            assertEquals(expected.get(part), actual.get(part), part);
        }
    }
}
