package com.maganati.reglet.examples;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageCountField;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.PageOrientation;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.SectionStartType;
import com.maganati.reglet.TableOfContents;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

/** Page layout: sizes and margins, sections, headers and footers, columns, notes and a table of contents. */
public final class Layout {
    private Layout() {}

    /** The examples of this category. */
    public static List<Example> all() {
        return List.of(
            Example.of("layout", "page-setup", "A4 portrait, A4 landscape and US Letter in one document, each with its own margins.", Layout::pageSetup),
            Example.of("layout", "headers-and-footers", "A different first page, \"Page 3 of 7\" in the footer and the title in the header.", Layout::headersAndFooters),
            Example.of("layout", "columns", "A newspaper page: a headline across the page and the text in two columns.", Layout::columns),
            Example.of("layout", "footnotes", "Footnotes numbered automatically at the foot of each page.", Layout::footnotes),
            Example.of("layout", "table-of-contents", "A table of contents built from the headings, with page numbers and links.", Layout::tableOfContents));
    }

    private static Length cm(double value) {
        return Length.fromCentimeters(value);
    }

    private static Section page(String text, PageSize size, PageOrientation orientation, PageMargins margins) {
        return new Section(List.of(new Heading(HeadingLevel.LEVEL1, new TextRun(text)),
                new Paragraph(new TextRun("Each section has its own page size, orientation and margins."))))
            .withPageSize(size)
            .withOrientation(orientation)
            .withMargins(margins);
    }

    private static PortableDocument pageSetup() {
        return new PortableDocument(new DocumentMetadata().withTitle("Page setup"), List.of(
            page("A4 portrait, normal margins", PageSize.A4, PageOrientation.PORTRAIT, PageMargins.NORMAL),
            page("A4 landscape, narrow margins", PageSize.A4, PageOrientation.LANDSCAPE, new PageMargins(cm(1.27), cm(1.27), cm(1.27), cm(1.27))),
            page("US Letter, wide left margin for binding", PageSize.LETTER, PageOrientation.PORTRAIT, new PageMargins(cm(2.5), cm(2), cm(4), cm(2)))));
    }

    private static PortableDocument headersAndFooters() {
        List<Block> blocks = new ArrayList<>(List.of(new Heading(HeadingLevel.LEVEL1, new TextRun("Annual report"))));
        for (int chapter = 1; chapter <= 6; chapter++) {
            blocks.add(new Heading(HeadingLevel.LEVEL2, new TextRun("Chapter " + chapter)));
            blocks.add(new Paragraph(new TextRun(Words.paragraph(chapter, 120))));
            blocks.add(new PageBreak());
        }
        blocks.remove(blocks.size() - 1);
        ParagraphStyle centred = ParagraphStyle.DEFAULT.withAlignment(TextAlignment.CENTER);
        Section section = new Section(blocks)
            // The first page is a title page: no header, a short footer.
            .withFirstHeader(new HeaderFooter(new Paragraph(new TextRun(""))))
            .withFirstFooter(new HeaderFooter(new Paragraph(new TextRun("Reglet examples · 2026")).withStyle(centred)))
            .withHeader(new HeaderFooter(new Paragraph(new TextRun("Annual report").withColor(Assets.PETROL))
                .withStyle(ParagraphStyle.DEFAULT.withAlignment(TextAlignment.RIGHT))))
            .withFooter(new HeaderFooter(new Paragraph(List.of(new TextRun("Page "), new PageNumberField(), new TextRun(" of "), new PageCountField()))
                .withStyle(centred)));
        return new PortableDocument(new DocumentMetadata().withTitle("Headers and footers"), section);
    }

    private static PortableDocument columns() {
        Section headline = new Section(List.of(
                new Heading(HeadingLevel.LEVEL1, new TextRun("Town opens its new library")),
                new Paragraph(new TextRun("A reglet is the strip of wood a printer puts between paragraphs. This page sets its text in two columns.").withItalic(true))))
            .withMargins(PageMargins.NORMAL);
        Section body = new Section(IntStream.rangeClosed(1, 6).mapToObj(index -> (Block) new Paragraph(new TextRun(Words.paragraph(index, 70)))).toList())
            .withTextColumns(2)
            .withStartType(SectionStartType.CONTINUOUS);
        return new PortableDocument(new DocumentMetadata().withTitle("Columns"), List.of(headline, body));
    }

    private static Paragraph withNote(String before, String note, String after) {
        return new Paragraph(List.of(new TextRun(before), new Footnote(new Paragraph(new TextRun(note))), new TextRun(after)));
    }

    private static PortableDocument footnotes() {
        List<Block> blocks = List.of(
            new Heading(HeadingLevel.LEVEL1, new TextRun("Footnotes")),
            withNote("Movable type came to Europe in the fifteenth century", "Johannes Gutenberg, Mainz, about 1450.", " and changed how books were made."),
            withNote("Between the lines of type the printer set strips of lead or wood", "Thin strips of lead are called leads, wider strips of wood reglets.",
                "; their width decided the spacing."),
            new Paragraph(new TextRun(Words.paragraph(3, 90))));
        return new PortableDocument(new DocumentMetadata().withTitle("Footnotes"), new Section(blocks));
    }

    private static PortableDocument tableOfContents() {
        List<Block> blocks = new ArrayList<>(List.of(
            new Heading(HeadingLevel.LEVEL1, new TextRun("Handbook")),
            new TableOfContents().withTitle("Contents").withMaxLevel(2),
            new PageBreak()));
        String[][] chapters = {
            {"Getting started", "Installation", "First document"}, {"Formatting", "Text", "Tables"}, {"Output", "PDF", "HTML"},
        };
        for (String[] chapter : chapters) {
            blocks.add(new Heading(HeadingLevel.LEVEL1, new TextRun(chapter[0])));
            for (int index = 1; index < chapter.length; index++) {
                blocks.add(new Heading(HeadingLevel.LEVEL2, new TextRun(chapter[index])));
                blocks.add(new Paragraph(new TextRun(Words.paragraph(chapter[index].length(), 160))));
            }
        }
        return new PortableDocument(new DocumentMetadata().withTitle("Table of contents"), new Section(blocks));
    }
}
