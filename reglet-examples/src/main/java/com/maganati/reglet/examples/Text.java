package com.maganati.reglet.examples;

import com.maganati.reglet.Block;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.CharacterStyle;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.Length;
import com.maganati.reglet.LineSpacing;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.ListNumberFormat;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphBorders;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TabStop;
import com.maganati.reglet.TabStopAlignment;
import com.maganati.reglet.TabStopLeader;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextBaseline;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.TextStrikethrough;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Text: character and paragraph formatting, styles, lists, links and right-to-left scripts. */
public final class Text {
    private Text() {}

    /** The examples of this category. */
    public static List<Example> all() {
        // The PDF standard fonts have no Arabic or Hebrew letters: the PDF embeds a system font that has them.
        Path font = Assets.findFont("Arial Unicode.ttf", "arial.ttf", "DejaVuSans.ttf");
        Example rightToLeft = Example.of("text", "right-to-left", "Arabic and Hebrew paragraphs next to English, in the right reading order.", Text::rightToLeft);
        rightToLeft = font == null
            ? rightToLeft.withFormats("docx", "odt")
            : rightToLeft.withOptions(extension -> extension.equals("pdf") ? new PdfWriteOptions().withFonts(Map.of("", read(font))) : null);
        return List.of(
            Example.of("text", "character-formatting", "Bold, italic, underline, colours, fonts, sizes, highlight, sub- and superscript.", Text::characterFormatting),
            Example.of("text", "paragraph-formatting", "Alignment, indents, spacing, line spacing, borders, shading and tab stops.", Text::paragraphFormatting),
            Example.of("text", "styles", "Named paragraph and character styles that Word and LibreOffice show in their style lists.", Text::styles),
            Example.of("text", "lists", "Bulleted, numbered and nested lists, a list that starts at 5 and Roman numbers.", Text::lists),
            Example.of("text", "links-and-bookmarks", "Web links, a link to a place in the document and a bookmark.", Text::links),
            rightToLeft);
    }

    private static byte[] read(Path path) {
        try {
            return Files.readAllBytes(path);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static PortableDocument characterFormatting() {
        return PortableDocument.create()
            .metadata("Character formatting", null)
            .heading("Character formatting")
            .paragraph(p -> p.bold("Bold").text(", ").italic("italic").text(", ").underline("underlined")
                .text(" and ").run(new TextRun("all three").withBold(true).withItalic(true).withUnderline(true)).text("."))
            .paragraph(p -> p.span("Petrol", false, false, false, Assets.PETROL, null, null).text(" and ")
                .span("orange", false, false, false, Assets.ACCENT, null, null).text(" text, ")
                .run(new TextRun("highlighted").withHighlight(Color.fromHex("FFF59D"))).text(", ")
                .run(new TextRun("struck through").withStrikethrough(TextStrikethrough.SINGLE)).text("."))
            .paragraph(p -> p.span("Times New Roman 14 pt", false, false, false, null, Length.fromPoints(14), "Times New Roman").text(" · ")
                .span("Courier New 10 pt", false, false, false, null, Length.fromPoints(10), "Courier New"))
            .paragraph(p -> p.text("Water is H").run(new TextRun("2").withBaseline(TextBaseline.SUBSCRIPT))
                .text("O and E = mc").run(new TextRun("2").withBaseline(TextBaseline.SUPERSCRIPT)).text(".")
                .text(" ").run(new TextRun("Small capitals").withSmallCaps(true)).text(", ")
                .run(new TextRun("spaced out").withCharacterSpacing(Length.fromPoints(2))).text("."))
            .build();
    }

    private static PortableDocument paragraphFormatting() {
        ParagraphBorder box = new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(1), Assets.PETROL);
        List<TabStop> header = List.of(new TabStop(Length.fromCentimeters(8), TabStopAlignment.CENTER),
            new TabStop(Length.fromCentimeters(15), TabStopAlignment.RIGHT));
        List<TabStop> line = List.of(new TabStop(Length.fromCentimeters(8), TabStopAlignment.CENTER),
            new TabStop(Length.fromCentimeters(15), TabStopAlignment.RIGHT, TabStopLeader.DOT));
        return PortableDocument.create()
            .metadata("Paragraph formatting", null)
            .heading("Paragraph formatting")
            .paragraph(p -> p.text("Centred.").alignment(TextAlignment.CENTER))
            .paragraph(p -> p.text("Right-aligned.").alignment(TextAlignment.RIGHT))
            .paragraph(p -> p.text("Justified: the words of this paragraph are spread so that every full line ends at the right margin, which is how books and newspapers set their columns.")
                .alignment(TextAlignment.JUSTIFY))
            .paragraph(p -> p.text("Indented 2 cm on the left and 1 cm on the right, with 12 pt of space before and after.")
                .leftIndent(Length.fromCentimeters(2)).rightIndent(Length.fromCentimeters(1))
                .spaceBefore(Length.fromPoints(12)).spaceAfter(Length.fromPoints(12)))
            .paragraph(p -> p.text("A hanging indent: the first line starts further left than the rest of the paragraph, as in a bibliography or a glossary.")
                .style(ParagraphStyle.DEFAULT.withLeftIndent(Length.fromCentimeters(1)).withFirstLineIndent(Length.fromCentimeters(-1))))
            .paragraph(p -> p.text("Double line spacing makes room for handwritten notes between the lines of a draft.")
                .style(ParagraphStyle.DEFAULT.withLineSpacing(LineSpacing.multiple(2))))
            .paragraph(p -> p.text("A paragraph in a box with a tinted background.")
                .style(ParagraphStyle.DEFAULT.withBorders(ParagraphBorders.all(box)).withBackground(Assets.TINT)))
            .paragraph(p -> p.text("Item\tQuantity\tPrice").style(ParagraphStyle.DEFAULT.withTabStops(header)))
            .paragraph(p -> p.text("Coffee\t2\t5.80").style(ParagraphStyle.DEFAULT.withTabStops(line)))
            .build();
    }

    private static PortableDocument styles() {
        // Named styles: a document changes its look by changing the style, not every paragraph.
        ParagraphStyle note = new ParagraphStyle().withStyleName("Note").withLeftIndent(Length.fromCentimeters(1))
            .withTextColor(Assets.PETROL).withItalic(true);
        CharacterStyle term = new CharacterStyle("Term").withBold(true).withColor(Assets.ACCENT);
        List<Block> blocks = List.of(
            new Heading(HeadingLevel.LEVEL1, new TextRun("Styles")),
            new Paragraph(List.of(
                new TextRun("A "), new TextRun("paragraph style").withCharacterStyleName("Term"),
                new TextRun(" formats whole paragraphs, a "), new TextRun("character style").withCharacterStyleName("Term"),
                new TextRun(" formats words inside them."))),
            new Paragraph(new TextRun("This paragraph uses the style \"Note\". Change the style in Word or LibreOffice and every note follows."))
                .withStyle(new ParagraphStyle().withStyleName("Note")));
        return new PortableDocument(new DocumentMetadata().withTitle("Styles"), new Section(blocks))
            .withStyles(List.of(note))
            .withCharacterStyles(List.of(term));
    }

    private static ListItem item(String text) {
        return new ListItem(new Paragraph(new TextRun(text)));
    }

    private static ListItem item(String text, ListBlock children) {
        return new ListItem(List.of(new Paragraph(new TextRun(text)), children));
    }

    private static PortableDocument lists() {
        NumberingDefinition bullets = new NumberingDefinition("bullets",
            List.of(new NumberingLevel().withKind(ListKind.BULLET), new NumberingLevel().withKind(ListKind.BULLET)));
        NumberingDefinition steps = new NumberingDefinition("steps",
            List.of(new NumberingLevel().withKind(ListKind.NUMBER), new NumberingLevel().withKind(ListKind.NUMBER).withFormat(ListNumberFormat.LOWER_LETTER)));
        NumberingDefinition fromFive = new NumberingDefinition("from-five",
            List.of(new NumberingLevel().withKind(ListKind.NUMBER).withStart(5).withNumberColor(Assets.ACCENT).withNumberBold(true)));
        NumberingDefinition roman = new NumberingDefinition("roman",
            List.of(new NumberingLevel().withKind(ListKind.NUMBER).withFormat(ListNumberFormat.UPPER_ROMAN)));

        List<Block> blocks = List.of(
            new Heading(HeadingLevel.LEVEL1, new TextRun("Lists")),
            new Paragraph(new TextRun("Packing list:")),
            new ListBlock("bullets", List.of(item("Passport"), item("Charger", new ListBlock("bullets", List.of(item("Phone"), item("Laptop")))), item("Umbrella"))),
            new Paragraph(new TextRun("Setting up:")),
            new ListBlock("steps", List.of(item("Unpack the device."), item("Connect it:", new ListBlock("steps", List.of(item("power"), item("network")))), item("Switch it on."))),
            new Paragraph(new TextRun("Continued from page 2:")),
            new ListBlock("from-five", List.of(item("Check the seals."), item("Sign the form."))),
            new Paragraph(new TextRun("Chapters:")),
            new ListBlock("roman", List.of(item("Introduction"), item("Method"), item("Results"))));
        return new PortableDocument(new DocumentMetadata().withTitle("Lists"), new Section(blocks))
            .withNumbering(List.of(bullets, steps, fromFive, roman));
    }

    private static PortableDocument links() {
        List<Block> blocks = List.of(
            new Heading(HeadingLevel.LEVEL1, new TextRun("Links and bookmarks")),
            new Paragraph(List.of(new TextRun("Read the specification of "), new Hyperlink("https://www.iso.org/standard/71178.html", "Office Open XML"), new TextRun("."))),
            new Paragraph(List.of(new TextRun("Jump to the "), new Hyperlink("#appendix", "appendix"), new TextRun(" at the end of this document."))),
            new PageBreak(),
            new Heading(HeadingLevel.LEVEL2, List.of(new Bookmark("appendix"), new TextRun("Appendix"))),
            new Paragraph(new TextRun("The link on the first page brings you here.")));
        return new PortableDocument(new DocumentMetadata().withTitle("Links and bookmarks"), new Section(blocks));
    }

    private static PortableDocument rightToLeft() {
        return PortableDocument.create()
            .metadata("Right-to-left", null, null, null, "ar", null)
            .heading("Right-to-left scripts")
            .paragraph("Arabic and Hebrew run from right to left; numbers and Latin words inside them keep their own direction.")
            .paragraph(p -> p.text("مرحبا بالعالم، هذا مستند تجريبي رقم 42.").style(new ParagraphStyle().withRightToLeft(true)))
            .paragraph(p -> p.text("שלום עולם, זהו מסמך לדוגמה עם Reglet.").style(new ParagraphStyle().withRightToLeft(true)))
            .build();
    }
}
