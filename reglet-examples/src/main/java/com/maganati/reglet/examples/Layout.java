package com.maganati.reglet.examples;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DrawingShape;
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
import com.maganati.reglet.PositionedArea;
import com.maganati.reglet.Section;
import com.maganati.reglet.SectionStartType;
import com.maganati.reglet.ShapeKind;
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
            Example.of("layout", "table-of-contents", "A table of contents built from the headings, with page numbers and links.", Layout::tableOfContents),
            Example.of("layout", "positioned-area", "A form head on a fixed grid: the address in the envelope window and boxes placed by hand, with flowing text below.",
                Layout::formHead));
    }

    private static Length mm(double value) {
        return Length.fromMillimeters(value);
    }

    /** A text box at its place in the area: left and top from the area's top left corner, then its size. */
    private static DrawingShape box(double left, double top, double width, double height, Paragraph... text) {
        return new DrawingShape(ShapeKind.TEXT_BOX, mm(width), mm(height), List.of(text), null).withOffsetX(mm(left)).withOffsetY(mm(top));
    }

    private static Paragraph line(String text) {
        return line(new TextRun(text));
    }

    private static Paragraph line(TextRun run) {
        return new Paragraph(run).withStyle(ParagraphStyle.DEFAULT.withSpaceAfter(Length.ZERO));
    }

    private static Paragraph small(String text, double size) {
        return line(new TextRun(text).withFontSize(Length.fromPoints(size)));
    }

    private static PortableDocument formHead() {
        // The area takes exactly 55 mm of the page; nothing in it moves when a text is longer (it is clipped instead).
        PositionedArea head = new PositionedArea(mm(165), mm(55), List.of(
            // The window of a DIN long envelope: return line and address, 85 mm wide.
            box(0, 0, 85, 4, small("Harbour Design · Am Hafen 7 · 28217 Bremen", 7)),
            box(0, 6, 85, 28, line("Northline Publishing Ltd"), line("Attn. Ms Clara Holm"), line("14 Mill Lane"), line("Cambridge CB2 1RX")),

            // Labels and values on a grid at the right, as a pre-printed form has them.
            box(105, 0, 28, 5, small("Order number", 8)),
            box(133, 0, 32, 5, line(new TextRun("O-2026-0417").withBold(true))),
            box(105, 6, 28, 5, small("Date", 8)),
            box(133, 6, 32, 5, line("2 December 2026")),
            box(105, 12, 28, 5, small("Customer", 8)),
            box(133, 12, 32, 5, line("10482")),

            // A frame for a stamp and a rule that closes the head.
            new DrawingShape(ShapeKind.RECTANGLE, mm(60), mm(18)).withOffsetX(mm(105)).withOffsetY(mm(22)).withOutline(Assets.PETROL).withOutlineWidth(Length.fromPoints(0.75)),
            box(107, 23, 56, 5, small("Received", 8)),
            new DrawingShape(ShapeKind.LINE, mm(165), Length.ZERO).withOffsetX(Length.ZERO).withOffsetY(mm(50)).withOutline(Assets.PETROL)))
            .withAltText("Form head with the address and the order data");

        return new PortableDocument(new DocumentMetadata().withTitle("Positioned area"), new Section(List.of(
            head,
            new Heading(HeadingLevel.LEVEL1, new TextRun("Order confirmation")),
            new Paragraph(new TextRun("The head above is one block of fixed height whose boxes are placed by hand. The text below it flows as usual, "
                + "so a form can mix a fixed grid with tables and paragraphs that grow with the data.")),
            new Paragraph(new TextRun(Words.paragraph(3, 90))))));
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
