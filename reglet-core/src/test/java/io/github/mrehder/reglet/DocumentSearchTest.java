package io.github.mrehder.reglet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class DocumentSearchTest {
    private static PortableDocument document(String text) {
        return PortableDocument.create().paragraph(p -> p.text(text).bold(" Bold")).build();
    }

    @Test
    void findsAndReplacesKeepingFormatting() {
        PortableDocument document = document("Cat and cat and concat");
        assertEquals(3, DocumentSearch.find(document, new TextQuery("cat")).size());
        assertEquals(2, DocumentSearch.find(document, new TextQuery("cat").withWholeWord(true)).size());
        assertEquals(1, DocumentSearch.find(document, new TextQuery("Cat").withMatchCase(true)).size());
        PortableDocument replaced = DocumentSearch.replace(document, new TextQuery("bold"), "Strong");
        Paragraph paragraph = (Paragraph) replaced.sections().get(0).blocks().get(0);
        List<Inline> inlines = paragraph.inlines();
        assertEquals("Strong", ((TextRun) inlines.get(2)).text());
        assertTrue(((TextRun) inlines.get(2)).bold());
        assertSame(document, DocumentSearch.replace(document, new TextQuery("absent"), "x"));
    }

    @Test
    void regexHasATimeLimit() {
        // JDK 25 memoizes the classic (a+)+$ patterns; this one still takes seconds without the limit.
        PortableDocument document = document("a".repeat(30));
        assertThrows(DocumentValidationException.class, () -> DocumentSearch.find(document, new TextQuery("(.*a){12}x").withRegex(true)));
    }
}
