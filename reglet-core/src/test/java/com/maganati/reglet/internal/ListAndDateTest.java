package com.maganati.reglet.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListNumberFormat;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class ListAndDateTest {
    private static final NumberingDefinition LEGAL = new NumberingDefinition("L", List.of(
        new NumberingLevel().withFormat(ListNumberFormat.UPPER_ROMAN).withLabel("ARTICLE %1."),
        new NumberingLevel().withFormat(ListNumberFormat.DECIMAL_ZERO).withLabel("Section %1.%2").withLegalNumbering(true)));

    @Test
    void showsDatesWithWordPictures() {
        OffsetDateTime date = OffsetDateTime.parse("2026-12-07T15:05:09+01:00");
        assertEquals("2026-12-07", DatePicture.format(date, null));
        assertEquals("12/7/26", DatePicture.format(date, "M/d/yy"));
        assertEquals("Monday, December 07, 2026", DatePicture.format(date, "dddd, MMMM DD, YYYY"));
        assertEquals("Dec 3:05 pm of 2026 15h", DatePicture.format(date, "MMM h:mm am/pm 'of' yyyy HH'h"));
        assertEquals("7", DatePicture.format(date, "d"));
    }

    @Test
    void countsLegalNumbersLikeWord() {
        ListCounters counters = new ListCounters();
        assertEquals("ARTICLE I.", counters.next(LEGAL, 0, "-"));
        assertEquals("Section 1.01", counters.next(LEGAL, 1, "-"));
        assertEquals("Section 1.02", counters.next(LEGAL, 1, "-"));
        assertEquals("ARTICLE II.", counters.next(LEGAL, 0, "-"));
        assertEquals("Section 2.01", counters.next(LEGAL, 1, "-"));
        assertEquals("\u2022", ListNumbers.bulletText("\uF0B7", "Symbol"));
        assertEquals("\u25AA", ListNumbers.bulletText("\uF0A7", "Wingdings"));
    }

    @Test
    void nestsItemsByTheirOwnLevel() {
        // A list that starts at the second level, then goes up: the first-level item is not nested.
        BlockCollector blocks = new BlockCollector();
        blocks.addListItem(LEGAL, 1, new ListItem(text("a")));
        blocks.addListItem(LEGAL, 2, new ListItem(text("b")));
        blocks.addListItem(LEGAL, 1, new ListItem(text("c")));
        blocks.addListItem(LEGAL, 0, new ListItem(text("d")));
        List<Block> read = blocks.toList();
        assertEquals(2, read.size());
        assertEquals(2, ((ListBlock) read.get(0)).items().size());
        assertEquals(2, ((ListBlock) read.get(0)).items().get(0).blocks().size());

        BlockCollector paragraphs = new BlockCollector();
        paragraphs.add(text("a"));
        paragraphs.add(text("b"));
        assertFalse(paragraphs.tryGroupParagraphs(3, group -> new PageBreak()));
        assertTrue(paragraphs.tryGroupParagraphs(1, group -> new PageBreak()));
        assertTrue(paragraphs.toList().get(1) instanceof PageBreak && paragraphs.toList().size() == 2);
    }

    @Test
    void statesListIndentsWholeAndBack() {
        PortableDocument plain = document(ParagraphStyle.DEFAULT);
        assertSame(plain, ListIndents.whole(plain));
        PortableDocument own = document(ParagraphStyle.DEFAULT.withLeftIndent(Length.fromPoints(10)));
        PortableDocument whole = ListIndents.whole(own);
        assertEquals(Length.fromPoints(46), style(whole).leftIndent());
        assertEquals(Length.fromPoints(-18), style(whole).firstLineIndent());
        assertEquals(style(own), style(ListIndents.relative(whole)));
    }

    @Test
    void leftToRightShortcutEqualsTheFullAlgorithm() {
        int[] text = "Text 123 (a-b), 4.5%\u200B \u0301x\t\u00AD".codePoints().toArray();
        BidiAlgorithm.Result fast = BidiAlgorithm.resolve(text, 0);
        BidiAlgorithm.Result full = BidiAlgorithm.resolveFull(text, 0);
        assertArrayEquals(full.levels(), fast.levels());
        assertArrayEquals(full.removed(), fast.removed());
    }

    private static Paragraph text(String text) {
        return new Paragraph(List.of(new TextRun(text)));
    }

    private static PortableDocument document(ParagraphStyle style) {
        return new PortableDocument(new DocumentMetadata(), new Section(new ListBlock("L", List.of(new ListItem(text("a").withStyle(style))))))
            .withNumbering(List.of(LEGAL));
    }

    private static ParagraphStyle style(PortableDocument document) {
        return ((Paragraph) ((ListBlock) document.sections().get(0).blocks().get(0)).items().get(0).blocks().get(0)).style();
    }
}
