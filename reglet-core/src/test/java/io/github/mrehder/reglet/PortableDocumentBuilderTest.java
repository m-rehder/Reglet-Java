package io.github.mrehder.reglet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class PortableDocumentBuilderTest {
    @Test
    void buildsTheReadmeDocument() {
        PortableDocument document = PortableDocument.create()
            .metadata("Monthly report", "Example Ltd")
            .heading("March 2026")
            .paragraph(p -> p.text("Status: ").bold("on track"))
            .bulletList("Layout finished", "Proofs sent", "Printing next week")
            .table(t -> t.header("Metric", "Value").row("Pages", "40").row("Pictures", "12"))
            .build();

        assertEquals("Monthly report", document.metadata().title());
        assertEquals(List.of("Numbering1"), document.numbering().stream().map(NumberingDefinition::name).toList());
        assertEquals(9, document.numbering().get(0).levels().size());
        DocumentStatistics statistics = document.statistics();
        assertEquals(1, statistics.sections());
        assertEquals(1, statistics.headings());
        assertEquals(1, statistics.tables());
        assertEquals(6, statistics.tableCells());
        assertEquals(3, statistics.listItems());
        Heading heading = (Heading) document.sections().get(0).blocks().get(0);
        assertEquals("Heading1", heading.style().styleName());
        Paragraph paragraph = (Paragraph) document.sections().get(0).blocks().get(1);
        assertTrue(((TextRun) paragraph.inlines().get(1)).bold());
    }

    @Test
    void withersCopyAndValidate() {
        ParagraphStyle base = ParagraphStyle.DEFAULT.withBold(true);
        ParagraphStyle changed = base.withKeepWithNext(true);
        assertEquals(null, base.keepWithNext());
        assertEquals(true, changed.bold());
        assertEquals(base, ParagraphStyle.DEFAULT.withBold(true));
        assertThrows(IllegalArgumentException.class, () -> base.withSpaceAfter(Length.fromPoints(-1)));
        assertThrows(IllegalArgumentException.class, () -> new Hyperlink(" javascript:alert(1)", "x"));
        Comment comment = new Comment(1, "A", "text");
        assertThrows(IllegalArgumentException.class, () -> comment.withReplies(List.of(new Comment(1, "B", "reply"))));
        assertThrows(DocumentValidationException.class, () -> PortableDocument.create().build()
            .withNumbering(List.of(new NumberingDefinition("a", List.of(new NumberingLevel())), new NumberingDefinition("a", List.of(new NumberingLevel())))));
    }
}
