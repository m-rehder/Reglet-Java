package com.maganati.reglet.odt;

import com.maganati.reglet.*;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The second, broader sample (the same document as {@code tools/port/dotnet-ref/odt/writer2.cs.example}). */
final class OdtWriterSample2 {
    private OdtWriterSample2() {}

    private static Length p(double value) {
        return Length.fromPoints(value);
    }

    private static Color c(String hex) {
        return Color.fromHex(hex);
    }

    static PortableDocument create() {
        byte[] png = OdtWriterTest.PNG;
        NumberingDefinition roman = new NumberingDefinition("Roemisch", List.of(
                new NumberingLevel().withKind(ListKind.NUMBER).withFormat(ListNumberFormat.UPPER_ROMAN).withStart(3).withNumberColor(c("AA0000")).withNumberBold(true),
                new NumberingLevel().withKind(ListKind.BULLET).withSuffix(ListSuffix.SPACE),
                new NumberingLevel().withKind(ListKind.NUMBER).withFormat(ListNumberFormat.LOWER_LETTER).withSuffix(ListSuffix.NOTHING)));
        ParagraphStyle zitat = new ParagraphStyle().withStyleName("Zitat").withItalic(true).withLeftIndent(p(24)).withSpaceAfter(p(4))
                .withAlignment(TextAlignment.JUSTIFY).withTextColor(c("333333"));
        CharacterStyle betont = new CharacterStyle("Betont").withBold(true).withColor(c("0000AA")).withHighlight(c("FFFF00")).withBackground(c("00FF00"));
        TableStyle tableStyle = new TableStyle("Raster").withHeaderBackground(c("DDDDDD")).withBandBackground(c("F4F4F4"))
                .withFirstColumnBackground(c("EEEEFF")).withHeaderRow(new TableStyleArea().withBold(true).withTextColor(c("FFFFFF")));
        ImageBlock image = new ImageBlock(png, ImageMediaType.PNG).withWrap(ImageWrap.IN_FRONT).withCrop(new ImageCrop(0.1, 0.2, 0.1, 0))
                .withOffsetX(p(10)).withOffsetY(p(20)).withHorizontalRelativeTo(HorizontalAnchor.PAGE).withVerticalAlignment(VerticalFloatAlignment.TOP);
        List<Block> body = new ArrayList<>(List.of(
                new TableOfContents().withTitle("Inhalt").withMaxLevel(2),
                new Heading(HeadingLevel.LEVEL1, new TextRun("Kapitel")),
                new Heading(HeadingLevel.LEVEL2, new TextRun("Abschnitt")),
                new Paragraph(List.of(
                        new TextRun("Zitat "), new TextRun("betont").withCharacterStyleName("Betont"),
                        new TextRun(" doppelt").withUnderlineStyle(TextUnderlineStyle.DOUBLE).withUnderlineColor(c("FF0000")),
                        new TextRun(" durch").withStrikethrough(TextStrikethrough.DOUBLE).withColor(c("00AA00")),
                        new TextRun("hoch").withBaseline(TextBaseline.SUPERSCRIPT),
                        new TextRun("tief").withPosition(p(-2)).withFontSize(p(9)),
                        new TextRun(" kap").withSmallCaps(true).withAllCaps(false).withEffects(TextEffects.OUTLINE.or(TextEffects.SHADOW)),
                        new TextRun(" weit").withCharacterSpacing(p(1.5)).withHorizontalScaling(120.0).withKerning(p(8)),
                        new TextRun(" versteckt").withHidden(true).withBorder(new ParagraphBorder(BorderStyle.DASHED, p(1), c("123456"))),
                        new TextRun(" 漢字").withEastAsianFontFamily("Noto Sans CJK JP").withFontFamily("Times New Roman"),
                        new TextRun(" wellig").withUnderlineStyle(TextUnderlineStyle.WAVE).withBold(false).withItalic(false))).withStyle(zitat),
                new Paragraph(List.of(new TextRun("Tab\tStopps"), new AlignmentTab(TabStopAlignment.RIGHT), new TextRun("rechts"))).withStyle(new ParagraphStyle()
                        .withTabStops(List.of(new TabStop(p(72), TabStopAlignment.DECIMAL, TabStopLeader.DOT), new TabStop(p(144), TabStopAlignment.CENTER, TabStopLeader.UNDERSCORE)))
                        .withLeftIndent(p(36)).withBorders(ParagraphBorders.all(new ParagraphBorder(BorderStyle.DOUBLE, p(1.5), c("0000FF")))).withBackground(c("FAFAD2"))
                        .withKeepTogether(true).withWidowControl(false).withRightToLeft(true).withLineSpacing(LineSpacing.atLeast(p(14))).withPageBreakBefore(false)
                        .withEastAsianLatinSpacing(true).withEastAsianDigitSpacing(true)),
                new Paragraph(new TextRun("Genau")).withStyle(new ParagraphStyle().withLineSpacing(LineSpacing.exactly(p(12))).withBorders(new ParagraphBorders()).withSpaceBefore(p(0))),
                new Paragraph(List.of(
                        new Comment(1, "Maik", List.of("Erste Zeile", "Zweite  Zeile")).withInitials("MR").withResolved(true)
                                .withDate(OffsetDateTime.of(2026, 11, 27, 10, 0, 0, 0, ZoneOffset.UTC)).withReplies(List.of(new Comment(2, "Anna", "Antwort"))),
                        new TextRun("kommentiert"), new CommentEnd(1),
                        new TextRun(" vor "),
                        new TrackedChange(3, TrackedChangeKind.DELETION, "Maik"), new TextRun("gelöscht"), new Hyperlink("https://example.org", "Link"), new TrackedChangeEnd(3),
                        new TextRun(" nach"),
                        new Comment(4, "Punkt", "ohne Ende"),
                        new Field("SEQ Figure \\* ROMAN", "I"), new TextRun(" "), new Field("REF Ziel \\h", "Ziel"), new TextRun(" "),
                        new Field("AUTHOR"), new TextRun(" "), new Field("PAGE \\* MERGEFORMAT", "1"), new Field("IF 1 = 1 \"ja\" \"nein\"", "ja"),
                        new DocVariableField("Kunde"), new DocPropertyField("Author"), new DocPropertyField("Projekt"),
                        new DateField(OffsetDateTime.of(2026, 11, 27, 9, 0, 0, 0, ZoneOffset.ofHours(1))),
                        new IndexEntry("Apfel"), new IndexEntry("Apfel", "Sorte"), new IndexEntry("Birne"),
                        new Bookmark("Ziel"), new TextRun("Ziel"),
                        new InlineImage(png, ImageMediaType.PNG, p(10), p(5)))),
                new ListBlock("Roemisch", List.of(
                        new ListItem(List.of(new Paragraph(new TextRun("Drei")),
                                new ListBlock("Roemisch", List.of(new ListItem(new Paragraph(new TextRun("Unterpunkt"))))).withNestingLevel(2))),
                        new ListItem(List.of(new Paragraph(new TextRun("Vier")), new TableBlock(List.of(new TableRow(new TableCell("in Liste")))),
                                new Paragraph(new TextRun("nach Tabelle")))))),
                new Paragraph(new TextRun("Zwischen")),
                new ListBlock("Roemisch", List.of(new ListItem(new Paragraph(new TextRun("Weiter"))))),
                new TableBlock(List.of(
                        new TableRow(new TableCell("Kopf A"), new TableCell("Kopf B").withColumnSpan(2)).withHeader(true),
                        new TableRow(new TableCell("1").withRowSpan(2).withVerticalAlignment(TableCellVerticalAlignment.CENTER).withBackground(c("FFEEEE")),
                                new TableCell("2").withBorders(new ParagraphBorders().withTop(new ParagraphBorder(BorderStyle.DOTTED, p(2), c("FF0000"))).withBottom(ParagraphBorder.NONE))
                                        .withPadding(p(3)),
                                new TableCell("3").withAlignment(TextAlignment.RIGHT)).withHeight(p(30)).withKeepTogether(true),
                        new TableRow(new TableCell("4"), new TableCell(new Paragraph(new TextRun("5")).withStyle(new ParagraphStyle().withAlignment(TextAlignment.CENTER))))
                                .withHeight(p(20)).withHeightRule(TableRowHeightRule.EXACTLY),
                        new TableRow(new TableCell("6"), new TableCell("7"), new TableCell(List.<Block>of()))))
                        .withStyle(tableStyle).withColumnWidths(List.of(p(100), p(150), p(80))).withFixedColumnWidths(true).withLeftIndent(p(12)).withCellPadding(p(4)),
                new TableBlock(List.of(new TableRow(new TableCell("x"), new TableCell("y")))).withWidthPercent(50.0).withBorder(new ParagraphBorder(BorderStyle.NONE))
                        .withCornerRadius(p(4)).withCellPaddingHorizontal(p(2)).withCellPaddingVertical(p(1)),
                new DrawingShape(ShapeKind.LINE, p(100), p(0)).withOutline(c("FF0000")).withOutlineWidth(p(2)).withRotation(30).withDash(ShapeDash.DASH),
                new DrawingShape(ShapeKind.ELLIPSE, p(60), p(40)).withFill(c("00FF00")).withWrap(ImageWrap.SQUARE).withOffsetX(p(30)).withOffsetY(p(10))
                        .withHorizontalAlignment(HorizontalFloatAlignment.RIGHT).withVerticalRelativeTo(VerticalAnchor.PAGE).withAltText("Ellipse"),
                new DrawingShape(ShapeKind.FREEFORM, p(50), p(50), null, List.of(new ShapePathStep(ShapePathCommand.MOVE_TO, p(0), p(0)),
                        new ShapePathStep(ShapePathCommand.LINE_TO, p(50), p(0)),
                        new ShapePathStep(ShapePathCommand.CUBIC_TO, p(25), p(50), p(50), p(25), p(0), p(50)),
                        new ShapePathStep(ShapePathCommand.CLOSE, p(0), p(0)))).withOutline(c("000000")).withDash(ShapeDash.DOT),
                new DrawingShape(ShapeKind.ROUND_RECTANGLE, p(80), p(30)).withFill(c("CCCCFF")).withRotation(45),
                new Diagram(p(300), p(100), List.of(new FlowNode("a", FlowNodeKind.PROCESS, "Start", p(0), p(0), p(100), p(40)),
                        new FlowNode("b", FlowNodeKind.DECISION, "Prüfen", p(150), p(0), p(100), p(60))),
                        List.of(new FlowConnector("a", FlowSide.RIGHT, "b", FlowSide.LEFT))).withAltText("Ablauf"),
                new Equation(new MathRow(List.of(
                        new MathNary('∑', new MathScript(new MathText("x"), null, new MathText("i")), new MathText("i=1"), new MathText("n")),
                        new MathText("="), new MathRadical(new MathText("2"), new MathText("3")),
                        new MathDelimiter('(', ')', List.of(new MathText("a"), new MathText("b"))),
                        new MathScript(new MathText("e"), new MathText("x"), new MathText("0")), new MathRadical(new MathText("y")),
                        new MathText("12.5"), new MathText("sin", MathTextStyle.NORMAL), new MathText("λ", MathTextStyle.ITALIC))))
                        .withAlignment(TextAlignment.RIGHT).withAltText("Summe"),
                new Equation(new MathNary('∏', new MathText("f"), new MathText("0"), null)),
                new FormField(FormFieldKind.DROP_DOWN, "Wahl", null, null, List.of("A", "B")).withValue("B").withToolTip("Bitte wählen"),
                new FormField(FormFieldKind.RADIO_BUTTON, "Gruppe").withExportValue("eins").withChecked(true),
                new FormField(FormFieldKind.TEXT, "Notiz").withMultiline(true).withValue("Zeile 1\r\nZeile 2").withMaxLength(200),
                new FormField(FormFieldKind.CHECK_BOX, "Ok").withReadOnly(true).withRequired(true),
                new EmbeddedObject(new byte[] {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, 1, 2, 3}, EmbeddedObjectKind.OLE_STORAGE, p(100), p(50)).withProgId("Excel.Sheet.8"),
                new Paragraph(List.of(new TextRun("Abbildung "), new Field("SEQ Figure", "1"), new TextRun(": Bild"))).withStyle(new ParagraphStyle().withStyleName("Caption")),
                new TableOfFigures().withLabel("Figure").withTitle("Abbildungen"),
                new AlphabeticalIndex().withTitle("Index"),
                image,
                new ColumnBreak(),
                new Paragraph(List.of(new TextRun("Note"), new Footnote(List.of(new Paragraph(new TextRun("Fußtext")), new Heading(HeadingLevel.LEVEL3, new TextRun("Notiz-Kopf")),
                        new TableBlock(List.of(new TableRow(new TableCell("t")))))))),
                new PageBreak(),
                new PageBreak()));
        Paragraph bandFootnote = new Paragraph(List.of(new TextRun("Kopf"), new Footnote(new Paragraph(new TextRun("im Kopf"))), new PageNumberField()));
        Map<String, String> variables = new LinkedHashMap<>();
        variables.put("Kunde", "ACME");
        variables.put("Z", "letzter");
        DocumentMetadata metadata = new DocumentMetadata().withTitle("Probe 2").withAuthor("Maik").withLanguage("en").withVariables(variables)
                .withCustomProperties(Map.of("Projekt", "Reglet"));
        List<Section> sections = List.of(
                new Section(body).withHeader(new HeaderFooter(List.of(bandFootnote, new PageBreak(), new TableBlock(List.of(new TableRow(new TableCell("Kopftabelle")))))))
                        .withEvenHeader(new HeaderFooter(new Paragraph(new TextRun("Gerade").withBold(true))))
                        .withFirstFooter(new HeaderFooter(new Paragraph(new TextRun("Erste Fußzeile"))))
                        .withHeaderDistance(p(20)).withMargins(new PageMargins(p(72), p(54), p(90), p(54))).withPageNumberStart(3),
                new Section(List.of(new Paragraph(new TextRun("Spalten")), new ListBlock("Roemisch", List.of(new ListItem(new Paragraph(new TextRun("Fortsetzung")))))))
                        .withTextColumns(2).withLineNumbering(new LineNumbering().withCountBy(5).withDistance(p(18)).withRestart(LineNumberRestart.CONTINUOUS))
                        .withPageNumberStart(5)
                        .withPageBorders(new PageBorders().withTop(new ParagraphBorder(BorderStyle.SINGLE, p(1), c("FF0000"))).withLeft(new ParagraphBorder(BorderStyle.DOUBLE)))
                        .withPageSize(new PageSize(p(500), p(700))),
                new Section(new TableBlock(List.of(new TableRow(new TableCell("Abschnitt 3"))))).withStartType(SectionStartType.CONTINUOUS),
                new Section(new TableBlock(List.of(new TableRow(new TableCell("Abschnitt 4"))))).withOrientation(PageOrientation.LANDSCAPE)
                        .withFooter(new HeaderFooter(new Paragraph(new TextRun("Fuß 4")))));
        return new PortableDocument(metadata, sections)
                .withNumbering(List.of(roman))
                .withStyles(List.of(zitat, new ParagraphStyle().withStyleName("Caption").withItalic(true).withFontSize(p(9)).withPosition(p(1))))
                .withCharacterStyles(List.of(betont))
                .withDefaults(new DocumentDefaults().withFontFamily("Arial").withFontSize(p(10)).withTextColor(c("111111")).withEastAsianFontFamily("SimSun")
                        .withParagraphStyle(new ParagraphStyle().withSpaceAfter(p(3)).withSpaceBefore(p(2)).withAlignment(TextAlignment.LEFT).withWidowControl(true)));
    }
}
