package com.maganati.reglet.pdf;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Port of DocumentStructureChecks.ExtractsPdfOutlineHierarchy and MergesPdfOutlineHierarchy (they need PdfFile). */
class PdfOutlineTest {
    private static byte[] write(String title) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(new Heading(HeadingLevel.LEVEL1, new TextRun(title)),
                new Heading(HeadingLevel.LEVEL2, new TextRun(title + " child")), new PageBreak(), new Paragraph(new TextRun("tail"))))), buffer);
        return buffer.toByteArray();
    }

    private static PdfDictionary firstOutline(byte[] pdf) {
        PdfFile file = PdfFile.load(pdf);
        PdfDictionary outline = file.dictionary(file.dictionary(file.trailer().get("Root")).get("Outlines"));
        return file.dictionary(outline.get("First"));
    }

    @Test
    void extractAndMergeKeepTheHierarchy() throws IOException {
        ByteArrayOutputStream extracted = new ByteArrayOutputStream();
        PdfPageOperations.extract(new ByteArrayInputStream(write("Parent")), 1, 1, extracted);
        assertNotNull(firstOutline(extracted.toByteArray()).get("First"), "extract keeps the outline hierarchy");
        ByteArrayOutputStream merged = new ByteArrayOutputStream();
        PdfPageOperations.merge(List.<InputStream>of(new ByteArrayInputStream(write("A")), new ByteArrayInputStream(write("B"))), merged);
        PdfFile file = PdfFile.load(merged.toByteArray());
        PdfDictionary first = firstOutline(merged.toByteArray());
        assertNotNull(first.get("First"), "merge keeps the first hierarchy");
        assertNotNull(file.dictionary(first.get("Next")).get("First"), "merge keeps the second hierarchy");
    }
}
