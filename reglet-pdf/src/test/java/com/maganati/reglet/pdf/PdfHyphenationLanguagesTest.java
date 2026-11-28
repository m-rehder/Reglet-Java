package com.maganati.reglet.pdf;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.hyphenation.HyphenationLanguages;
import java.io.ByteArrayOutputStream;
import org.junit.jupiter.api.Test;

/** HyphenationLanguagesChecks.BreaksAPdfWithTheShippedPatterns. */
class PdfHyphenationLanguagesTest {
    @Test
    void breaksAPdfWithTheShippedPatterns() throws Exception {
        PortableDocument document = new PortableDocument(new DocumentMetadata(),
                new Section(new Paragraph(new TextRun("Silbentrennung")))
                        .withPageSize(new PageSize(Length.fromPoints(70), Length.fromPoints(200)))
                        .withMargins(new PageMargins(Length.fromPoints(10))));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document, buffer, PdfWriteOptions.DEFAULT.withHyphenation(HyphenationLanguages.load("de")));
        String content = String.join("\n", PdfDump.of(buffer.toByteArray()));
        int hyphen = content.indexOf("(-) Tj");
        assertTrue(hyphen >= 0, "the hyphen is drawn");
        int ben = content.indexOf("(ben) Tj");
        int tren = content.indexOf("(tren) Tj");
        assertTrue(ben >= 0 && ben < hyphen && tren > hyphen, "Silben- / trennung");
    }
}
