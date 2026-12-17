package com.maganati.reglet.docx;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.internal.ReaderGuard;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** Flat OPC and Strict Open XML (ADR-0053); compared with .NET on the DOCX corpus, see PORTING.md. */
class DocxFlatOpcTest {
    private static final String PACKAGE = "<pkg:package xmlns:pkg='http://schemas.microsoft.com/office/2006/xmlPackage'>%s</pkg:package>";

    private static PortableDocument sample() {
        return new PortableDocument(new DocumentMetadata(), new Section(List.of(
                new Heading(HeadingLevel.values()[0], List.of(new TextRun("Kopf"))), new Paragraph(new TextRun("  zwei  Leer ")))));
    }

    private static byte[] write(DocxWriteOptions options) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        new DocxDocumentWriter().write(sample(), output, options);
        return output.toByteArray();
    }

    private static ReadResult read(byte[] data) throws IOException {
        return new DocxDocumentReader().read(new ByteArrayInputStream(data));
    }

    private static String text(ReadResult read) {
        StringBuilder text = new StringBuilder();
        read.document().sections().get(0).blocks().forEach(block -> (block instanceof Heading heading ? heading.inlines() : ((Paragraph) block).inlines())
                .forEach(inline -> text.append(((TextRun) inline).text())));
        return text.toString();
    }

    @Test
    void writesAndReadsOneXmlFile() throws IOException {
        byte[] flat = write(DocxWriteOptions.DEFAULT.withFlatOpc(true));
        assertTrue(new String(flat, StandardCharsets.UTF_8).contains("<?mso-application progid=\"Word.Document\"?>"));
        assertEquals("Kopf  zwei  Leer ", text(read(flat)));

        // Part by part: the parts keep their XML, the conversion gives the same bytes each time.
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        DocxFlatOpc.toDocx(new ByteArrayInputStream(flat), docx);
        ByteArrayOutputStream again = new ByteArrayOutputStream();
        DocxFlatOpc.fromDocx(new ByteArrayInputStream(docx.toByteArray()), again);
        assertArrayEquals(flat, again.toByteArray());
    }

    @Test
    void refusesWhatItCannotKeep() {
        assertThrows(DocumentValidationException.class, () -> write(DocxWriteOptions.DEFAULT.withFlatOpc(true).withEncryption(new DocxEncryptionOptions("geheim"))));
        String part = "<pkg:part pkg:name='%s' pkg:contentType='text/xml'><pkg:xmlData><a/></pkg:xmlData></pkg:part>";
        for (String parts : new String[] { "", part.formatted("word"), part.formatted("/../a.xml"), part.formatted("/a.xml").repeat(2), part.formatted("/a\\b.xml"),
                part.formatted("/[Content_Types].xml"), part.formatted("/C:/a.xml"), "<pkg:part pkg:name='/a.xml' pkg:contentType='text/xml'/>" }) {
            assertThrows(DocumentValidationException.class, () -> read(PACKAGE.formatted(parts).getBytes(StandardCharsets.UTF_8)), parts);
        }
    }

    @Test
    void readsStrictOpenXml() throws IOException {
        Map<String, byte[]> parts = new TreeMap<>(ReaderGuard.readPackageParts(write(DocxWriteOptions.DEFAULT), "DOCX"));
        parts.replaceAll((name, data) -> name.endsWith(".xml") || name.endsWith(".rels") ? new String(data, StandardCharsets.UTF_8)
                .replace("http://schemas.openxmlformats.org/wordprocessingml/2006/main", "http://purl.oclc.org/ooxml/wordprocessingml/main")
                .replace("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "http://purl.oclc.org/ooxml/officeDocument/relationships")
                .replaceAll("(<w:pgSz w:w=\")[0-9]+(\" w:h=\")[0-9]+", "$1148mm$2210mm").getBytes(StandardCharsets.UTF_8) : data);
        ReadResult read = read(DocxFlatOpc.zip(parts));
        assertEquals("Kopf  zwei  Leer ", text(read));
        assertEquals(419.55, read.document().sections().get(0).pageSize().width().points(), 0.001);
    }
}
