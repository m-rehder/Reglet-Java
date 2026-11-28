package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.facade.DocumentFormat;
import org.junit.jupiter.api.Test;

/** The helpers themselves: a sample document goes through every package format and comes back. */
class PackagesTest {
    @Test
    void sampleDocumentRoundTrips() {
        for (DocumentFormat format : new DocumentFormat[] {DocumentFormat.DOCX, DocumentFormat.ODT}) {
            byte[] bytes = Packages.write(Packages.sampleDocument(), format);
            assertEquals(5, Packages.read(bytes, format).sections().get(0).blocks().size(), format.toString());
            byte[] added = Packages.addPart(bytes, "extra/x.xml", "<x/>");
            assertTrue(Packages.hasPart(added, "extra/x.xml"));
            Packages.read(added, format);
        }
        assertTrue(PdfStreams.extractText(Packages.write(Packages.sampleDocument(), DocumentFormat.PDF)).contains("Heading"));
        assertEquals(46, SyntheticFont.cmap4().length);
    }
}
