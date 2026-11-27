package io.github.mrehder.reglet.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.mrehder.reglet.DocumentValidationException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;

class OpcPackageWriterTest {
    @Test
    void writesPartsRelationshipsAndContentTypes() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (OpcPackageWriter writer = new OpcPackageWriter(output)) {
            writer.addOverride("word/document.xml", "application/test");
            writer.addRelationship("", new OpcRelationship("rId1", "urn:type", "word/document.xml"));
            writer.writeXmlPart("word/document.xml", xml -> {
                xml.writeStartElement("w", "document", "urn:w");
                xml.writeString("a\u0001b");
                xml.writeEndElement();
            });
        }
        Map<String, String> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(output.toByteArray()))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                parts.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        assertEquals(java.util.List.of("word/document.xml", "_rels/.rels", "[Content_Types].xml"), java.util.List.copyOf(parts.keySet()));
        assertEquals("<?xml version=\"1.0\" encoding=\"utf-8\"?><w:document xmlns:w=\"urn:w\">a�b</w:document>", parts.get("word/document.xml"));
        assertEquals("<?xml version=\"1.0\" encoding=\"utf-8\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
            + "<Relationship Id=\"rId1\" Type=\"urn:type\" Target=\"word/document.xml\" /></Relationships>", parts.get("_rels/.rels"));
        assertEquals("<?xml version=\"1.0\" encoding=\"utf-8\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
            + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\" />"
            + "<Default Extension=\"xml\" ContentType=\"application/xml\" />"
            + "<Override PartName=\"/word/document.xml\" ContentType=\"application/test\" /></Types>", parts.get("[Content_Types].xml"));
    }

    @Test
    void rejectsEscapingPaths() {
        assertThrows(DocumentValidationException.class, () -> PackagePath.validate("../evil"));
        assertThrows(DocumentValidationException.class, () -> PackagePath.validate("a\\b"));
        assertEquals("word/media/a b.png", OpcPackageWriter.resolveTarget("word/document.xml", "media/a%20b.png"));
        assertEquals("media/x+y.png", OpcPackageWriter.resolveTarget("word/document.xml", "../media/x+y.png"));
    }
}
