package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.docx.DocxDocumentReader;
import com.maganati.reglet.docx.DocxFlatOpc;
import com.maganati.reglet.docx.DocxSignatureOptions;
import com.maganati.reglet.docx.DocxSignatureReader;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.validation.DocumentValidator;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Port of FlatOpcChecks: a DOCX package as one XML file through the facade, and what the phase audit found. */
class FlatOpcTest {
    private static PortableDocument sample() {
        return new PortableDocument(new DocumentMetadata().withTitle("Flat"), new Section(List.of(new Heading(HeadingLevel.LEVEL1, new TextRun("Title")),
                new Paragraph(List.of(new TextRun("  two  spaces  "), new TextRun("bold").withBold(true), new Hyperlink("https://example.com", "link"))),
                new ImageBlock(TestImages.rgbPng(1, 1, 0, 0, 0), ImageMediaType.PNG).withAltText("dot"),
                new TableBlock(List.of(new TableRow(new TableCell("a"), new TableCell("b")))))));
    }

    private static byte[] toDocx(byte[] flat) throws IOException {
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        DocxFlatOpc.toDocx(new ByteArrayInputStream(flat), docx);
        return docx.toByteArray();
    }

    private static byte[] fromDocx(byte[] docx) throws IOException {
        ByteArrayOutputStream flat = new ByteArrayOutputStream();
        DocxFlatOpc.fromDocx(new ByteArrayInputStream(docx), flat);
        return flat.toByteArray();
    }

    private static boolean valid(byte[] docx) throws IOException {
        return new DocumentValidator().validate(new ByteArrayInputStream(docx)).isValid();
    }

    @Test
    void writesAndReadsThroughTheFacade() throws IOException {
        byte[] flat = Packages.write(sample(), DocumentFormat.FLAT_OPC);
        PortableDocument read = Packages.read(flat, DocumentFormat.FLAT_OPC);
        assertEquals("Flat", read.metadata().title());
        assertEquals("  two  spaces  ", ((TextRun) ((Paragraph) read.sections().get(0).blocks().get(1)).inlines().get(0)).text());
        assertEquals(4, read.sections().get(0).blocks().size());

        // The DOCX reader takes Flat OPC by its content, and a read file is written back unchanged.
        PortableDocument asDocx = new DocxDocumentReader().read(new ByteArrayInputStream(flat)).document();
        assertArrayEquals(toDocx(flat), Packages.write(asDocx, DocumentFormat.DOCX), "saved as DOCX it is the package it describes");
        byte[] again = Packages.write(asDocx, DocumentFormat.FLAT_OPC);
        assertArrayEquals(again, Packages.write(Packages.read(again, DocumentFormat.FLAT_OPC), DocumentFormat.FLAT_OPC));
        assertTrue(valid(toDocx(flat)));
        for (DocumentFormat format : List.of(DocumentFormat.ODT, DocumentFormat.PDF, DocumentFormat.HTML)) {
            assertTrue(Packages.write(read, format).length > 0, format.toString());
        }
    }

    @Test
    void keepsAuditCases() throws IOException {
        byte[] docx = Packages.write(sample(), DocumentFormat.DOCX);
        String flat = new String(fromDocx(docx), StandardCharsets.UTF_8);

        // Namespaces declared on pkg:package (as XSLT writes them) keep their prefixes in the part.
        String moved = flat.replaceAll(" (xmlns:(w|mc|w14)|mc:Ignorable)=\"[^\"]*\"", "").replaceFirst("<pkg:package ", "<pkg:package xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\""
                + " xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\" xmlns:w14=\"http://schemas.microsoft.com/office/word/2010/wordml\" ").replace("<w:document", "<w:document mc:Ignorable=\"w14\"");
        String part = Packages.readText(toDocx(moved.getBytes(StandardCharsets.UTF_8)), "word/document.xml");
        assertTrue(part.contains("<w:document") && part.contains("xmlns:w14=") && part.contains("mc:Ignorable=\"w14\""), part.substring(0, Math.min(400, part.length())));

        // A lone carriage return in text (a character reference in the part) survives the trip.
        byte[] withCr = Packages.replacePart(docx, "word/document.xml", Packages.readText(docx, "word/document.xml").replace("two", "t&#xD;o"));
        PortableDocument read = Packages.read(toDocx(fromDocx(withCr)), DocumentFormat.DOCX);
        assertTrue(com.maganati.reglet.internal.xml.XDocument.parse(Packages.readText(toDocx(fromDocx(withCr)), "word/document.xml"), true).root().value().contains("t\ro"), read.toString());

        // UTF-16 with a byte order mark is recognised.
        byte[] utf16 = ("\uFEFF" + flat.replaceFirst("(?i)encoding=\"utf-8\"", "encoding=\"utf-16\"")).getBytes(StandardCharsets.UTF_16LE);
        assertEquals(4, Packages.read(utf16, DocumentFormat.FLAT_OPC).sections().get(0).blocks().size());

        // A signed package loses its signature in Flat OPC (it covers bytes Flat OPC does not keep), not its content.
        ByteArrayOutputStream signed = new ByteArrayOutputStream();
        DocumentWriter.write(sample(), signed, DocumentFormat.DOCX, DocxWriteOptions.DEFAULT.withSignature(new DocxSignatureOptions(Internals.certificate(), Internals.key())));
        assertEquals(1, DocxSignatureReader.read(signed.toByteArray()).size());
        byte[] restored = toDocx(fromDocx(signed.toByteArray()));
        assertTrue(DocxSignatureReader.read(restored).isEmpty() && Packages.names(restored).stream().noneMatch(name -> name.startsWith("_xmlsignatures")) && valid(restored));
        assertThrows(DocumentValidationException.class, () -> DocumentWriter.write(sample(), new ByteArrayOutputStream(), DocumentFormat.DOCX,
                DocxWriteOptions.DEFAULT.withFlatOpc(true).withSignature(new DocxSignatureOptions(Internals.certificate(), Internals.key()))));

        // Duplicate content type entries are taken as the reader takes them.
        String types = Packages.readText(docx, "[Content_Types].xml");
        String twice = types.replace("<Default Extension=\"png\"", "<Default Extension=\"PNG\" ContentType=\"image/png\"/><Default Extension=\"png\"");
        assertFalse(twice.equals(types));
        assertTrue(fromDocx(Packages.replacePart(docx, "[Content_Types].xml", twice)).length > 0);
    }

    @Test
    void rejectsDamagedFiles() {
        byte[] flat = Packages.write(sample(), DocumentFormat.FLAT_OPC);
        Random random = new Random(61);
        for (int round = 0; round < 200; round++) {
            byte[] bytes = flat.clone();
            for (int change = random.nextInt(8); change >= 0; change--) {
                bytes[random.nextInt(bytes.length)] = (byte) random.nextInt(256);
            }
            try {
                Packages.read(bytes, DocumentFormat.FLAT_OPC);
            } catch (DocumentValidationException refused) {
                // The only exception a damaged file may give.
            }
        }
    }
}
