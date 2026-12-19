# Reglet API reference

Generated from the public API and its Javadoc; do not edit by hand. Regenerate with
`mvn -o test -pl reglet-examples -am -Dtest=ApiReferenceTest -Dsurefire.failIfNoSpecifiedTests=false -Dapi.write=true`.

Layout, so that it can be searched line by line: `## <module>`, `### <package>`,
`#### <type>` with its declaration, then one line per member: `- <signature> — <summary>`.
Members inherited from a base type are listed under that base type; record components are in the
declaration and read with an accessor of the same name. Start with `DocumentWriter` (write a
`PortableDocument` as DOCX/ODT/PDF/HTML) and `DocumentReader` (read one); build documents with
`PortableDocument.create()` (a `PortableDocumentBuilder`). Properties are read with `x()` and changed with
`withX(value)`, which returns a copy. Lengths are `Length` values (see docs/units.md).
Examples: docs/examples.md; guide: docs/guide.md.

## reglet

### com.maganati.reglet.facade

#### DocumentFormat

`enum DocumentFormat` — Output format of a document.

- `DOCX` — WordprocessingML according to ECMA-376 (`.docx`).
- `ODT` — OpenDocument Text according to ODF 1.3 (`.odt`).
- `PDF` — Portable Document Format according to ISO 32000-1 (`.pdf`).
- `HTML` — HTML (a subset, ADR-0032).
- `MARKDOWN` — Markdown, CommonMark with GitHub tables (`.md`, `.markdown`; ADR-0053).
- `TEXT` — Plain text (`.txt`; ADR-0053).
- `FLAT_OPC` — Flat OPC: a DOCX package as one XML file, Word's "Word XML Document" (`.xml`, ADR-0053).
- `RTF` — Rich Text Format (`.rtf`; ADR-0053).
- `DOC` — Word 97–2003 (`.doc`); read only (ADR-0053).

#### DocumentReader

`final class DocumentReader` — Entry point of the library: reads a DOCX, ODT, PDF, HTML, Markdown, text, RTF or DOC file into an immutable `PortableDocument` content model. The format is recognized from the extension of a path, or specified explicitly for a stream. Layout is not preserved. Interrupting the thread cancels the read.

- `static DocumentFormat formatFromPath(String path)` — Determines the source format from a file extension (normalized).
- `static ReadResult read(InputStream input, DocumentFormat format) throws IOException` — Reads a stream in the specified format into the content model; the stream is not closed.
- `static ReadResult read(InputStream input, DocumentFormat format, String password) throws IOException` — Reads a stream in the specified format, opening an encrypted DOCX, ODT or PDF with `password`. An unencrypted document ignores the password.
- `static ReadResult read(Path path) throws IOException` — Reads a file into the content model based on the file extension.
- `static List<String> readPdfPages(InputStream input) throws IOException` — Extracts the text of each page of a PDF, in document order. Layout is not reconstructed.
- `static List<String> readPdfPages(InputStream input, String password) throws IOException` — Extracts the text of each page of a PDF and opens an encrypted file with `password`.

#### DocumentWriter

`final class DocumentWriter` — Entry point of the library: writes an immutable `PortableDocument` to DOCX, ODT, PDF, HTML, Markdown, text or RTF. For a path the format is recognized from the extension, or specified explicitly for a stream. Interrupting the thread cancels the write.

- `static DocumentFormat formatFromPath(String path)` — Determines the output format from a file extension (normalized).
- `static WriteResult write(PortableDocument document, OutputStream output, DocumentFormat format) throws IOException` — Writes the document in the specified format to a stream, which is not closed.
- `static WriteResult write(PortableDocument document, OutputStream output, DocumentFormat format, WriteOptions<?> options) throws IOException` — Writes the document in the specified format to a stream, which is not closed.
- `static WriteResult write(PortableDocument document, Path path) throws IOException` — Writes the document to a file based on the file extension.
- `static WriteResult write(PortableDocument document, Path path, WriteOptions<?> options) throws IOException` — Writes the document to a file based on the file extension, with options. The file is written next to the target and moved over it at the end, so a failed write keeps an existing file intact.

#### MailMerge

`final class MailMerge` — Mail merge: binds a template with data rows and writes one document per row.

- `static List<Path> merge(DocumentTemplate template, Iterable<? extends Map<String, String>> rows, Path directory, DocumentFormat format) throws IOException` — Binds each row and writes one document per row into `directory`. Only DOCX and ODT templates are supported (PDF uses page templates). The files are named `merge-001.docx` and so on; a file with that name in the directory is replaced.

#### MergeDataSource

`final class MergeDataSource` — Data sources of a mail merge: CSV, XML, JSON and Excel (xlsx). The rows are returned as maps of name and value whose names are compared without case; the first row of a CSV or a spreadsheet holds the names. Malformed data fails with an `IOException` (.NET `InvalidDataException`).

- `static List<Map<String, String>> fromCsv(Reader reader) throws IOException` — Reads the rows of a CSV file (comma separated, RFC 4180: a quoted field may contain the separator and line breaks). The first line holds the names of the fields.
- `static List<Map<String, String>> fromCsv(Reader reader, char separator) throws IOException` — Reads the rows of a CSV file with the given separator.
- `static List<Map<String, String>> fromCsvFile(Path path) throws IOException` — Reads the rows of a CSV file.
- `static List<Map<String, String>> fromCsvFile(Path path, char separator) throws IOException` — Reads the rows of a CSV file with the given separator.
- `static List<Map<String, String>> fromExcel(InputStream stream) throws IOException` — Reads the rows of an Excel workbook (xlsx). The first sheet is read; its first line holds the names of the fields. Only the values are read, no formulas, no dates. The stream is not closed.
- `static List<Map<String, String>> fromExcel(InputStream stream, String namedRange) throws IOException` — Reads a single rectangular named range from an Excel workbook. Its first row contains field names.
- `static List<Map<String, String>> fromExcelFile(Path path) throws IOException` — Reads the rows of an Excel workbook file (xlsx).
- `static List<Map<String, String>> fromExcelFile(Path path, String namedRange) throws IOException` — Reads a named rectangular range from an Excel workbook file.
- `static List<Map<String, String>> fromJson(Reader reader) throws IOException` — Reads the rows of a JSON file: an array of objects. The name of a property is the name of the field; a null value is null, a number and a boolean are written as text.
- `static List<Map<String, String>> fromJsonFile(Path path) throws IOException` — Reads the rows of a JSON file.
- `static List<Map<String, String>> fromXml(Reader reader) throws IOException` — Reads the rows of an XML file. Every element with the given name is a row; its attributes and its child elements are the fields. Without a name, the child elements of the root element are the rows.
- `static List<Map<String, String>> fromXml(Reader reader, String rowElement) throws IOException` — Reads the rows of an XML file; every element named `rowElement` is a row.
- `static List<Map<String, String>> fromXmlFile(Path path) throws IOException` — Reads the rows of an XML file.
- `static List<Map<String, String>> fromXmlFile(Path path, String rowElement) throws IOException` — Reads the rows of an XML file; every element named `rowElement` is a row.

## reglet-core

### com.maganati.reglet

#### AlignmentTab

`final class AlignmentTab extends Inline` — An alignment tab (`w:ptab`): the text after it is aligned left, centered or right in the text area, whatever the tab stops of the paragraph are. DOCX writes and reads it as it is. ODT and PDF have no such tab; they write a normal tab and a tab stop at the position it stands for.

- `new AlignmentTab(TabStopAlignment alignment)` — Creates an alignment tab without leader, measured from the margins.
- `new AlignmentTab(TabStopAlignment alignment, TabStopLeader leader, AlignmentTabRelativeTo relativeTo)` — Creates an alignment tab.
- `TabStopAlignment alignment()` — Where the text after the tab sits.
- `TabStopLeader leader()` — The leader before the text.
- `AlignmentTabRelativeTo relativeTo()` — What the position is measured from.

#### AlignmentTabRelativeTo

`enum AlignmentTabRelativeTo` — What an `AlignmentTab` is measured from.

- `MARGIN` — The page margins: right is the right margin, center the middle of the text area.
- `INDENT` — The paragraph indents: right is the right indent, center the middle between the indents.

#### AlphabeticalIndex

`final class AlphabeticalIndex extends Block implements Cloneable` — An alphabetical index of the `IndexEntry` marks of the document. DOCX writes an `INDEX` field and ODT an alphabetical index, so the application fills in the page numbers; PDF renders the sorted entries with page numbers and links.

- `new AlphabeticalIndex()` — Creates an index without title.
- `String title()` — Optional title above the entries, or `null`.
- `AlphabeticalIndex withTitle(String title)` — Returns a copy with the given title (`null` for none).

#### Barcode

`final class Barcode` — Creates barcodes as vector shapes (ADR-0023): a `DrawingShape` of kind freeform whose path is the dark modules. The shape is transparent around the code; put it on a light surface.

- `static List<Integer> code128Values(String content)` — Internal API: the Code 128 symbol values of the content, including start, check and stop (for tests).
- `static DrawingShape create(BarcodeSymbology symbology, String content)` — Creates a barcode shape with the default sizes, black bars, the default quiet zone and medium QR error correction.
- `static DrawingShape create(BarcodeSymbology symbology, String content, Length moduleWidth, Length height, Color color, Integer quietZoneModules, QrErrorCorrection errorCorrection)` — Creates a barcode shape.
- `static int eanCheckDigit(String digits)` — The check digit of an EAN-13 or EAN-8 number without its check digit.

#### BarcodeSymbology

`enum BarcodeSymbology` — The symbology of a barcode created with `Barcode` (ADR-0023).

- `CODE128` — Code 128 (ISO/IEC 15417), character codes 0–127.
- `EAN13` — EAN-13: 12 digits plus check digit (the check digit may be omitted).
- `EAN8` — EAN-8: 7 digits plus check digit (the check digit may be omitted).
- `QR_CODE` — QR code (ISO/IEC 18004): any text, versions 1-40, square.

#### Block

`abstract sealed class Block` — Common base type for all block elements of a section: paragraph, heading, list, table, image and page break. Sealed: only the model of this library derives from it (C# private protected).

- `new Block()`

#### Bookmark

`final class Bookmark extends Inline` — A named target (bookmark) at a position in the text. DOCX and ODT write a zero-width bookmark; PDF records a named destination and adds it to the outline.

- `new Bookmark(String name)` — Creates the element.
- `String name()` — The bookmark name (unique within the document).

#### BookmarkEnd

`final class BookmarkEnd extends Inline` — The end of a bookmark range. A `Bookmark` marks the start; the text between the two is the content of the bookmark, which is what a `REF` field shows. Without an end the bookmark is a zero-width target (a jump destination).

- `new BookmarkEnd(String name)` — Creates the element.
- `String name()` — The name of the bookmark that starts the range.

#### BorderStyle

`enum BorderStyle` — Line style of a paragraph or frame border.

- `NONE` — No border.
- `SINGLE` — Solid line.
- `DOUBLE` — Double line.
- `DOTTED` — Dotted line.
- `DASHED` — Dashed line.

#### CellBorderLine

`record CellBorderLine(CellBorderStyle style, Color color)` — One border line of a cell.

- `new CellBorderLine(CellBorderStyle style, Color color)`
- `new CellBorderLine(CellBorderStyle style)` — A line in the automatic colour.
- `Color color()`
- `CellBorderStyle style()`

#### CellBorderStyle

`enum CellBorderStyle` — The weight of a cell border.

- `THIN` — Thin (Excel's default line).
- `MEDIUM` — Medium.
- `THICK` — Thick.

#### CellBorders

`final class CellBorders implements Cloneable` — The borders of a cell's four sides; a null side has none.

- `new CellBorders()` — Creates an instance with default values.
- `static final CellBorders NONE` — No borders.
- `static CellBorders all(CellBorderLine line)` — The same line on all four sides.
- `CellBorderLine bottom()` — The bottom side.
- `CellBorderLine left()` — The left side.
- `CellBorderLine right()` — The right side.
- `CellBorderLine top()` — The top side.
- `CellBorders withBottom(CellBorderLine value)` — Returns a copy with `bottom()` set.
- `CellBorders withLeft(CellBorderLine value)` — Returns a copy with `left()` set.
- `CellBorders withRight(CellBorderLine value)` — Returns a copy with `right()` set.
- `CellBorders withTop(CellBorderLine value)` — Returns a copy with `top()` set.

#### CellFont

`final class CellFont implements Cloneable` — The font of a cell or of a rich-text run; a null property keeps the workbook's default.

- `new CellFont()` — Creates an instance with default values.
- `static final CellFont DEFAULT` — The workbook's default font (Calibri 11 when written).
- `boolean bold()` — Bold.
- `Color color()` — The text colour; null keeps the default (automatic).
- `boolean italic()` — Italic.
- `String name()` — The font family; null keeps the default.
- `Double size()` — The size in points; null keeps the default.
- `CellFont withBold(boolean value)` — Returns a copy with `bold()` set.
- `CellFont withColor(Color value)` — Returns a copy with `color()` set.
- `CellFont withItalic(boolean value)` — Returns a copy with `italic()` set.
- `CellFont withName(String value)` — Returns a copy with `name()` set.
- `CellFont withSize(Double value)` — Returns a copy with `size()` set.

#### CellHorizontalAlignment

`enum CellHorizontalAlignment` — Horizontal alignment in a cell.

- `GENERAL` — Text left, numbers right.
- `LEFT` — Left.
- `CENTER` — Centred.
- `RIGHT` — Right.

#### CellRange

`record CellRange(int firstRow, int firstColumn, int lastRow, int lastColumn)` — A rectangular range of cells, such as `A1:C3`; all 1-based.

- `int firstColumn()`
- `int firstRow()`
- `boolean isSingleCell()` — Whether the range is a single cell.
- `int lastColumn()`
- `int lastRow()`
- `boolean overlaps(CellRange other)` — Whether the two ranges share a cell.
- `static CellRange parse(String range)` — Parses `A1:C3` (corners in any order) or a single cell `B2`.

#### CellStyle

`final class CellStyle implements Cloneable` — The formatting of a worksheet cell (ADR-0043); change it with the withers.

- `new CellStyle()` — Creates an instance with default values.
- `static final CellStyle DEFAULT` — No formatting: the workbook's default font, no fill, no border, General format.
- `CellBorders border()` — The borders of the cell's four sides.
- `Color fill()` — A solid background; null means none.
- `CellFont font()` — The font; `CellFont.DEFAULT` keeps the workbook's.
- `CellHorizontalAlignment horizontalAlignment()` — Horizontal alignment; General aligns text left and numbers right.
- `int indent()` — Indent in Excel's steps (about three characters each); 0 means none. Excel indents only left or right aligned cells, so the writer aligns an indented General cell to the left.
- `String numberFormat()` — An Excel number format code, such as `#,##0.00` or `m/d/yyyy`; null means General.
- `CellVerticalAlignment verticalAlignment()` — Vertical alignment; Excel's default is bottom.
- `CellStyle withBorder(CellBorders value)` — Returns a copy with `border()` set.
- `CellStyle withFill(Color value)` — Returns a copy with `fill()` set.
- `CellStyle withFont(CellFont value)` — Returns a copy with `font()` set.
- `CellStyle withHorizontalAlignment(CellHorizontalAlignment value)` — Returns a copy with `horizontalAlignment()` set.
- `CellStyle withIndent(int value)` — Returns a copy with `indent()` set.
- `CellStyle withNumberFormat(String value)` — Returns a copy with `numberFormat()` set.
- `CellStyle withVerticalAlignment(CellVerticalAlignment value)` — Returns a copy with `verticalAlignment()` set.
- `CellStyle withWrapText(boolean value)` — Returns a copy with `wrapText()` set.
- `boolean wrapText()` — Wraps text onto several lines inside the cell.

#### CellVerticalAlignment

`enum CellVerticalAlignment` — Vertical alignment in a cell.

- `BOTTOM` — Bottom (Excel's default).
- `TOP` — Top.
- `CENTER` — Centred.

#### CharacterStyle

`final class CharacterStyle implements Cloneable` — A named character style (a reusable set of character formatting). A run references a style by name (`TextRun.characterStyleName()`); the formatting of the run itself takes precedence. The toggles and enumerations are tri-state: `null` means the style does not set the property, so the paragraph style provides it, while `false` or `TextUnderlineStyle.NONE` switch an inherited property off.

- `new CharacterStyle(String name)` — Creates a character style.
- `Boolean allCaps()` — All letters as uppercase; `null` means "not set".
- `Color background()` — The background color of the text.
- `TextBaseline baseline()` — Vertical position (superscript or subscript); `null` means "not set", NORMAL switches an inherited one off.
- `Boolean bold()` — Bold. `null` means "not set", so a style provides the value; `false` switches an inherited bold off.
- `ParagraphBorder border()` — The border around the text.
- `Length characterSpacing()` — The spacing between the characters.
- `Color color()` — The text color.
- `TextEffects effects()` — Text effects (outline, shadow, relief); `null` means "not set", NONE switches them off. DOCX and ODT write them, the PDF does not draw them.
- `String fontFamily()` — The font family.
- `Length fontSize()` — The font size.
- `Boolean hidden()` — Hidden text; `null` means "not set".
- `Color highlight()` — The highlighting color.
- `Double horizontalScaling()` — The horizontal scaling in percent (100 = unchanged).
- `Boolean italic()` — Italic; `null` means "not set".
- `Length kerning()` — The minimum font size for the kerning.
- `String linkedStyleName()` — Optional name of the linked paragraph style (DOCX `w:link`); null means none.
- `String name()` — The name of the style (referenced by `TextRun.characterStyleName()`).
- `Length position()` — The vertical position (raised or lowered).
- `Boolean smallCaps()` — Small capitals; `null` means "not set".
- `TextStrikethrough strikethrough()` — Strikethrough (single or double); `null` means "not set", NONE switches an inherited one off.
- `Boolean underline()` — Single underline; `null` means "not set". Corresponds to `underlineStyle()` = SINGLE.
- `Color underlineColor()` — Underline color; null means the text color.
- `TextUnderlineStyle underlineStyle()` — Underline style; `null` means "not set", NONE switches an inherited underline off. Overrides `underline()` when not null.
- `CharacterStyle withAllCaps(Boolean value)` — Returns a copy with `allCaps()` set.
- `CharacterStyle withBackground(Color value)` — Returns a copy with `background()` set.
- `CharacterStyle withBaseline(TextBaseline value)` — Returns a copy with `baseline()` set.
- `CharacterStyle withBold(Boolean value)` — Returns a copy with `bold()` set.
- `CharacterStyle withBorder(ParagraphBorder value)` — Returns a copy with `border()` set.
- `CharacterStyle withCharacterSpacing(Length value)` — Returns a copy with `characterSpacing()` set.
- `CharacterStyle withColor(Color value)` — Returns a copy with `color()` set.
- `CharacterStyle withEffects(TextEffects value)` — Returns a copy with `effects()` set.
- `CharacterStyle withFontFamily(String value)` — Returns a copy with `fontFamily()` set.
- `CharacterStyle withFontSize(Length value)` — Returns a copy with `fontSize()` set.
- `CharacterStyle withHidden(Boolean value)` — Returns a copy with `hidden()` set.
- `CharacterStyle withHighlight(Color value)` — Returns a copy with `highlight()` set.
- `CharacterStyle withHorizontalScaling(Double value)` — Returns a copy with `horizontalScaling()` set.
- `CharacterStyle withItalic(Boolean value)` — Returns a copy with `italic()` set.
- `CharacterStyle withKerning(Length value)` — Returns a copy with `kerning()` set.
- `CharacterStyle withLinkedStyleName(String value)` — Returns a copy with `linkedStyleName()` set.
- `CharacterStyle withPosition(Length value)` — Returns a copy with `position()` set.
- `CharacterStyle withSmallCaps(Boolean value)` — Returns a copy with `smallCaps()` set.
- `CharacterStyle withStrikethrough(TextStrikethrough value)` — Returns a copy with `strikethrough()` set.
- `CharacterStyle withUnderline(Boolean value)` — Returns a copy with `underline()` set.
- `CharacterStyle withUnderlineColor(Color value)` — Returns a copy with `underlineColor()` set.
- `CharacterStyle withUnderlineStyle(TextUnderlineStyle value)` — Returns a copy with `underlineStyle()` set.

#### Chart

`final class Chart extends Block implements Cloneable` — A chart (ADR-0025), inline in the text flow like a shape. The PDF writer draws it, DOCX and ODT carry it as a native chart object.

- `new Chart(ChartKind kind, Collection<ChartSeries> series, Collection<String> categories)` — Creates a chart in the default size (400 × 250 pt).
- `new Chart(ChartKind kind, Collection<ChartSeries> series, Collection<String> categories, Length width, Length height)` — Creates a chart.
- `static final List<Color> DEFAULT_PALETTE` — The palette used when a series has no color (readable for color-blind viewers).
- `String altText()` — The description for screen readers.
- `List<String> categories()` — The category labels; null for numbers.
- `String categoryAxisTitle()` — The title of the category axis (the x axis of a scatter).
- `Length height()` — The height.
- `ChartKind kind()` — The kind.
- `ChartLegendPosition legend()` — Where the legend stands; at the bottom by default (a single series without a name shows none).
- `Double maximum()` — The highest value of the value axis; computed from the data when null.
- `Double minimum()` — The lowest value of the value axis; computed from the data when null.
- `List<ChartSeries> series()` — The series.
- `Color seriesColor(int index)` — The color of a series: its own, else the palette color of its index.
- `boolean stacked()` — Whether the series of a column, bar or area chart are stacked.
- `String title()` — The title above the chart.
- `String valueAxisTitle()` — The title of the value axis.
- `Length width()` — The width.
- `Chart withAltText(String value)` — Returns a copy with `altText()` set.
- `Chart withCategoryAxisTitle(String value)` — Returns a copy with `categoryAxisTitle()` set.
- `Chart withLegend(ChartLegendPosition value)` — Returns a copy with `legend()` set.
- `Chart withMaximum(Double value)` — Returns a copy with `maximum()` set.
- `Chart withMinimum(Double value)` — Returns a copy with `minimum()` set.
- `Chart withStacked(boolean value)` — Returns a copy with `stacked()` set.
- `Chart withTitle(String value)` — Returns a copy with `title()` set.
- `Chart withValueAxisTitle(String value)` — Returns a copy with `valueAxisTitle()` set.

#### ChartKind

`enum ChartKind` — The kind of a `Chart` (ADR-0025).

- `COLUMN` — Vertical bars, grouped by category.
- `BAR` — Horizontal bars, grouped by category.
- `LINE` — Lines with markers through the values of each series.
- `AREA` — Filled areas below the values of each series.
- `PIE` — A pie of the values of the single series.
- `SCATTER` — Points at (x, y) pairs; every series needs x values.

#### ChartLegendPosition

`enum ChartLegendPosition` — Where the legend of a chart stands.

- `NONE` — No legend.
- `BOTTOM` — Below the plot area.
- `RIGHT` — Right of the plot area.

#### ChartSeries

`final class ChartSeries implements Cloneable` — One data series of a `Chart`.

- `new ChartSeries(String name, Collection<Double> values)` — Creates a series without x values.
- `new ChartSeries(String name, Collection<Double> values, Collection<Double> xValues)` — Creates a series.
- `Color color()` — The color of the series; the palette color when null.
- `String name()` — The name shown in the legend.
- `List<Double> values()` — The values.
- `ChartSeries withColor(Color value)` — Returns a copy with `color()` set.
- `List<Double> xValues()` — The x values of a scatter; null otherwise.

#### Color

`record Color(int red, int green, int blue)` — An RGB color value without a dependency on backend types. The channels are limited to 0–255; hex values are validated.

- `new Color(int red, int green, int blue)` — Creates a color from the three color channels.
- `static final Color BLACK` — Black (0, 0, 0).
- `static final Color WHITE` — White (255, 255, 255).
- `int blue()`
- `static Color fromHex(String value)` — Creates a color from a hex value of the form `RRGGBB` or `#RRGGBB`.
- `static Color fromRgb(int red, int green, int blue)` — Creates a color from the three color channels.
- `int green()`
- `int red()`
- `static Optional<Color> tryParseHex(String value)` — Parses a hex value of the form `RRGGBB` or `#RRGGBB` without throwing.

#### ColumnBreak

`final class ColumnBreak extends Block` — A column break (switch to the next column of a multi-column section).

- `new ColumnBreak()` — Creates a column break.

#### Comment

`final class Comment extends Inline implements Cloneable` — A review comment, anchored in the text. The comment starts here; a `CommentEnd` with the same `id()` ends the commented range. Without an end the comment is a point. A reply is a comment in `replies()`; it has no anchor of its own. The body is plain text (ADR-0026); the writers drop character formatting and report it.

- `new Comment(int id, String author, String text)` — Creates a comment with a single paragraph of text.
- `new Comment(int id, String author, Collection<String> paragraphs)` — Creates a comment with several paragraphs of text.
- `String author()` — The author's name.
- `OffsetDateTime date()` — When the comment was written (default: unknown).
- `int id()` — The id that ties the comment to its `CommentEnd`; unique within the document.
- `String initials()` — The author's initials (default: none).
- `List<String> paragraphs()` — The paragraphs of the comment text.
- `List<Comment> replies()` — The replies, oldest first. A reply has no replies of its own, and the ids of all replies must differ.
- `boolean resolved()` — Whether the comment is marked as done (resolved).
- `Comment withDate(OffsetDateTime value)` — Returns a copy with `date()` set.
- `Comment withInitials(String value)` — Returns a copy with `initials()` set.
- `Comment withReplies(List<Comment> value)` — Returns a copy with `replies()` set.
- `Comment withResolved(boolean value)` — Returns a copy with `resolved()` set.

#### CommentEnd

`final class CommentEnd extends Inline` — The end of a commented range. A `Comment` marks the start; the text between the two is what the comment refers to. Without an end the comment is a point in the text.

- `new CommentEnd(int id)` — Creates the end of a commented range.
- `int id()` — The id of the comment that starts the range.

#### CustomXmlPart

`final class CustomXmlPart implements Cloneable` — An application-defined XML document that travels with the document (DOCX `customXml/itemN.xml`, for example the data that content controls are bound to). Only DOCX stores it; ODT and PDF ignore it.

- `new CustomXmlPart(String xml)` — Creates a part from its XML text.
- `String itemId()` — The store item id (a GUID such as `{1B3C...}`); null derives a stable one from the content.
- `CustomXmlPart withItemId(String value)` — Returns a copy with `itemId()` set.
- `String xml()` — The XML text of the part; a well-formed document.

#### DateField

`final class DateField extends Inline implements Cloneable` — Inline placeholder for a date. In DOCX/ODT a date field is written (the value serves as a cached result), in PDF the value is rendered directly.

- `new DateField()` — Creates a date field with the current date at runtime.
- `new DateField(OffsetDateTime value)` — Creates a date field.
- `String format()` — How the date is shown, as a Word date picture (`M/d/yy`, `MMMM d, yyyy`, `dddd`, `h:mm am/pm`; text in single quotes). Null: `yyyy-MM-dd`, and an application that updates the field shows its own default.
- `OffsetDateTime value()` — The value of the field; `null` means the current date.
- `DateField withFormat(String value)` — Returns a copy with `format()` set.

#### Diagram

`final class Diagram extends Block implements Cloneable` — A flow diagram (ADR-0030): nodes with fixed positions and connectors between them, in an area of fixed size. It is drawn as a group of shapes; the connectors are paths with arrowheads, not glued to the nodes. The caller places the nodes; there is no automatic layout and the elbow route does not avoid other nodes.

- `new Diagram(Length width, Length height, Collection<FlowNode> nodes)` — Creates a diagram without connectors.
- `new Diagram(Length width, Length height, Collection<FlowNode> nodes, Collection<FlowConnector> connectors)` — Creates a diagram.
- `static final int MAX_NODES` — The most nodes in one diagram.
- `static final int MAX_CONNECTORS` — The most connectors in one diagram.
- `String altText()` — Alternative text for accessibility.
- `List<FlowConnector> connectors()` — The connectors.
- `Length height()` — The height of the area.
- `boolean isFigure()` — Internal API: true, a diagram is a figure.
- `List<FlowNode> nodes()` — The nodes.
- `static String num(double value)` — Internal API: a number in the round-trip form (`ToString("R")`).
- `List<PlacedShape> shapes()` — Internal API: the shapes the diagram is drawn as, with their positions in the area, in drawing order.
- `Length width()` — The width of the area.
- `Diagram withAltText(String value)` — Returns a copy with `altText()` set.

#### DocPropertyField

`final class DocPropertyField extends Inline` — Inline placeholder for a document property (DOCPROPERTY), e.g. the title or author. In DOCX/ODT the field is written; the PDF resolves it from `DocumentMetadata` (Title, Subject, Author, Keywords, CreateTime or a custom property).

- `new DocPropertyField(String name)` — Creates the field.
- `String name()` — Name of the document property (e.g. `Title`, `Author`).

#### DocVariableField

`final class DocVariableField extends Inline` — inline placeholder for a document variable (DOCVARIABLE). In DOCX/ODT the field is written; the PDF resolves it from `DocumentMetadata.variables()`.

- `new DocVariableField(String name)` — Creates the field.
- `String name()` — Name of the document variable.

#### DocumentBookmarks

`final class DocumentBookmarks` — Edits a document at a bookmark: replaces the content of a bookmark range or inserts blocks after the block that holds the bookmark. The model is immutable, so each call returns a new document. The body, list items and table cells are searched; headers, footers and notes are not. Content taken from another document keeps the styles it names; the styles of the other document are not merged.

- `static PortableDocument insertBlocksAfter(PortableDocument document, String name, Collection<? extends Block> blocks)` — Inserts the blocks right after the block that holds the bookmark.
- `static PortableDocument replaceContent(PortableDocument document, String name, Collection<? extends Inline> content)` — Replaces what lies between a `Bookmark` and its `BookmarkEnd` with the content; a bookmark without an end gets the content inserted after it.

#### DocumentDefaults

`final class DocumentDefaults implements Cloneable` — Document-wide defaults (the default style).

- `new DocumentDefaults()` — Creates an instance with default values.
- `static final DocumentDefaults DEFAULT` — Documented initial values.
- `boolean addParagraphSpacing()` — Whether the space after a paragraph and the space before the next add up, as Word lays out a document whose settings say so (`w:doNotUseHTMLParagraphAutoSpacing`, which documents Word makes carry). False, the default, means the larger of the two is the gap: Word's layout of a document without that setting, and the PDF layout's. The DOCX reader and writer keep the setting. The PDF layout always uses the larger of the two.
- `String eastAsianFontFamily()` — The default font for East Asian characters (`TextRun.eastAsianFontFamily()`); null means `fontFamily()`. DOCX writes it to `w:docDefaults`, ODT to the default style.
- `String fontFamily()` — Default font family.
- `Length fontSize()` — Default font size.
- `ParagraphStyle paragraphStyle()` — Default paragraph style. Readers fill it from `w:docDefaults/w:pPrDefault` or the ODT default style; DOCX and ODT write it and the PDF layout applies it to a document built from the model.
- `Color textColor()` — Default text color.
- `DocumentDefaults withAddParagraphSpacing(boolean value)` — Returns a copy with `addParagraphSpacing()` set.
- `DocumentDefaults withEastAsianFontFamily(String value)` — Returns a copy with `eastAsianFontFamily()` set.
- `DocumentDefaults withFontFamily(String value)` — Returns a copy with `fontFamily()` set.
- `DocumentDefaults withFontSize(Length value)` — Returns a copy with `fontSize()` set.
- `DocumentDefaults withParagraphStyle(ParagraphStyle value)` — Returns a copy with `paragraphStyle()` set.
- `DocumentDefaults withTextColor(Color value)` — Returns a copy with `textColor()` set.

#### DocumentFormatReader

`interface DocumentFormatReader` — Contract for a format reader (C# `IDocumentReader`). The reader reads a file (stream) into a `PortableDocument` content model. Layout is not preserved; the reader represents only a documented subset. The passed stream is not closed. Interrupting the thread cancels the read.

- `ReadResult read(InputStream input) throws IOException` — Reads a document from the stream into the content model.

#### DocumentFormatWriter

`interface DocumentFormatWriter` — Contract for a format writer (C# `IDocumentWriter`). The writer reads the immutable model and writes it into the specified stream, which is not closed. Writing is synchronous, as in the C# original; interrupting the thread cancels it.

- `WriteResult write(PortableDocument document, OutputStream output) throws IOException` — Writes the document to the stream and returns collected warnings.

#### DocumentMetadata

`final class DocumentMetadata implements Cloneable` — Optional document metadata.

- `new DocumentMetadata()` — Creates an instance with default values.
- `String author()` — Author or creator.
- `OffsetDateTime created()` — Creation time.
- `String creator()` — The application that created the document. Written to PDF as Info `/Creator` and XMP `xmp:CreatorTool`; DOCX and ODT do not store it.
- `Map<String, String> customProperties()` — Custom properties (name → value) in insertion order. Written in DOCX as `docProps/custom.xml`, in ODT as `meta:user-defined` and in PDF as non-standard entries of the Info dictionary.
- `List<CustomXmlPart> customXmlParts()` — Custom XML parts, written to DOCX as `customXml/itemN.xml` and read back from there. ODT and PDF do not store them.
- `List<String> keywords()` — Keywords.
- `String language()` — Language (e.g. `en-GB`).
- `MacroProject macroProject()` — The VBA project (DOCX only, ADR-0028). Opaque bytes, never executed; the DOCX reader fills it only with `DocxReadOptions.keepMacros`. Setting it makes the DOCX writer produce a macro-enabled package.
- `String subject()` — Subject.
- `String title()` — Title of the document.
- `Map<String, String> variables()` — Document variables (name → value) that `DocVariableField` refers to. Written in DOCX as `w:docVars` and in ODT as `text:user-field-decl`; the PDF resolves the fields with them.
- `DocumentMetadata withAuthor(String value)` — Returns a copy with `author()` set.
- `DocumentMetadata withCreated(OffsetDateTime value)` — Returns a copy with `created()` set.
- `DocumentMetadata withCreator(String value)` — Returns a copy with `creator()` set.
- `DocumentMetadata withCustomProperties(Map<String, String> value)` — Returns a copy with `customProperties()` set.
- `DocumentMetadata withCustomXmlParts(List<CustomXmlPart> value)` — Returns a copy with `customXmlParts()` set.
- `DocumentMetadata withKeywords(List<String> value)` — Returns a copy with `keywords()` set.
- `DocumentMetadata withLanguage(String value)` — Returns a copy with `language()` set.
- `DocumentMetadata withMacroProject(MacroProject value)` — Returns a copy with `macroProject()` set.
- `DocumentMetadata withSubject(String value)` — Returns a copy with `subject()` set.
- `DocumentMetadata withTitle(String value)` — Returns a copy with `title()` set.
- `DocumentMetadata withVariables(Map<String, String> value)` — Returns a copy with `variables()` set.

#### DocumentRevisions

`final class DocumentRevisions` — Accepts and rejects tracked changes (ADR-0027). The model is immutable, so every call returns a new document; the markers of the changes touched are gone, the content they marked is kept or removed. Only the text of the body is changed. A paragraph left empty by a deletion across paragraphs is not merged with its neighbour.

- `static PortableDocument accept(PortableDocument document, int id)` — Accepts the tracked change with this id; the document is returned unchanged if there is none.
- `static PortableDocument acceptAll(PortableDocument document)` — Accepts every tracked change: insertions stay, deleted text is removed.
- `static PortableDocument markup(PortableDocument document, BiFunction<TextRun, TrackedChange, TextRun> restyle)` — Internal API: marks every tracked change in the text of the body: `restyle` gets each run inside a change together with the innermost change that covers it; the markers are removed (the markup mode of the PDF).
- `static PortableDocument reject(PortableDocument document, int id)` — Rejects the tracked change with this id; the document is returned unchanged if there is none.
- `static PortableDocument rejectAll(PortableDocument document)` — Rejects every tracked change: insertions are removed, deleted text stays.

#### DocumentSearch

`final class DocumentSearch` — Searches and replaces text in the document model (phase AH). The model is immutable, so replacing returns a new document; the formatting of the affected runs is kept. Interrupting the thread cancels the search before the next text run.

- `static List<Block> blocksOf(Section section)` — Internal API: the blocks of a section, nested tables and list items included, then those of the bands.
- `static TextRun copy(TextRun run, String text)` — Internal API: the run with a changed text; the formatting stays.
- `static TextRun copy(TextRun run, String text, TextUnderlineStyle underlineStyle, TextStrikethrough strikethrough, Color color)` — Internal API: the run with a changed text, underline, strikethrough and color (the revision markup of the PDF).
- `static List<TextMatch> find(PortableDocument document, TextQuery query)` — Finds all occurrences of the query in the document, including headers and footers. A text that is spread over several runs is not found.
- `static PortableDocument replace(PortableDocument document, TextQuery query, String replacement)` — Replaces all occurrences of the query with the replacement and returns the new document; the original is not changed. Headers and footers are replaced as well.
- `static List<TextRun> runsOf(Block block)` — Internal API: the text runs of a paragraph or heading, also inside hyperlinks.

#### DocumentStatistics

`record DocumentStatistics(int sections, int blocks, int paragraphs, int headings, int lists, int listItems, int tables, int tableRows, int tableCells, int images, int words, int characters)` — Content statistics of a document (phase AE, AE02): counts of the model elements and of the text.

- `int blocks()`
- `int characters()`
- `int headings()`
- `int images()`
- `int listItems()`
- `int lists()`
- `int paragraphs()`
- `int sections()`
- `int tableCells()`
- `int tableRows()`
- `int tables()`
- `int words()`

#### DocumentTemplate

`final class DocumentTemplate` — A template for DOCX and ODT: an existing file whose named placeholders `{{Name}}` are bound with format-neutral content when writing. The writers adopt the template unchanged and patch a copy, so that styles and layout are preserved. The template is the immutable byte snapshot of a file; it is not read into the document model. Placeholder names are compared case-sensitively. Every binding method returns a new template.

- `static final String OPENING_DELIMITER` — Opening identifier of a placeholder (&#123;&#123;).
- `static final String CLOSING_DELIMITER` — Closing identifier of a placeholder (&#125;&#125;).
- `DocumentTemplate bind(Map<String, String> values)` — Binds all placeholders named in `values` to their text value (mail merge); a null value is skipped.
- `DocumentTemplate bind(String name, Block block)` — Binds a placeholder to exactly one block element.
- `DocumentTemplate bind(String name, Inline inline)` — Binds a placeholder to exactly one inline element.
- `DocumentTemplate bind(String name, TemplateContent content)` — Binds a placeholder to content; an already bound name is replaced.
- `DocumentTemplate bindBlocks(String name, Collection<? extends Block> blocks)` — Binds a placeholder to block content.
- `DocumentTemplate bindEmpty(String name)` — Binds a placeholder to empty block content, removing its paragraph (phase AB, AB02).
- `DocumentTemplate bindInlines(String name, Collection<? extends Inline> inlines)` — Binds a placeholder to inline content.
- `DocumentTemplate bindText(String name, String text)` — Binds a placeholder to plain text.
- `DocumentTemplate body(String placeholderName)` — Sets which placeholder receives the document's blocks. If the template contains it once in each of several sections, the writers bind the model section at the same position.
- `String bodyPlaceholder()` — The name of the placeholder that receives the document's blocks; null appends them at the end.
- `DocumentTemplate condition(String name, boolean value)` — Sets the condition of an `{{If Name}}…{{EndIf}}` region; a false (or absent) one is removed when writing.
- `Map<String, Boolean> conditions()` — The conditions of the `{{If Name}}` regions (phase AB, AB02).
- `static Map<String, String> copyRow(Map<String, String> row)` — Internal API: an unmodifiable copy of a data row that keeps the row's key comparison (a .NET dictionary keeps its comparer, so a case-insensitive row still finds `Amount` under `amount`).
- `byte[] data()` — The template bytes as a defensive copy.
- `DocumentTemplate declare(String name, TemplatePlaceholderType type)` — Declares a type and validates existing bindings and repeat rows for the name.
- `static DocumentTemplate fromBytes(byte[] data)` — Creates a template from the bytes of an existing DOCX or ODT file; the bytes are copied.
- `static boolean isValidName(String name)` — Internal API: whether a data column can name a placeholder at all.
- `static String marker(String name)` — Forms the identifier of a placeholder, e.g. `{{Title}}`.
- `Map<String, List<TemplateRegionRow>> nestedRegionRepeats()` — Named repeated-region data with per-row nested data sets.
- `Map<String, TemplatePlaceholderType> placeholderTypes()` — Declared placeholder types; names are compared ordinally.
- `Map<String, TemplateContent> placeholders()` — The bound placeholders (name → content).
- `byte[] rawData()` — Internal API: the template bytes without a copy for the writers; do not modify.
- `Map<String, List<TemplateRegionRow>> regionData()` — Internal API: the shared and the nested region data as region rows.
- `Map<String, List<Map<String, String>>> regionRepeats()` — Named data sets for repeated regions.
- `DocumentTemplate repeatNestedRegion(String name, Collection<TemplateRegionRow> rows)` — Sets rows whose nested regions can have different data for each parent row. A nested data set overrides a shared one with the same name; an absent set falls back to it.
- `DocumentTemplate repeatRegion(String name, Collection<? extends Map<String, String>> rows)` — Sets the rows for a region delimited by standalone `{{Repeat:Name}}` and `{{EndRepeat}}` paragraphs or table rows. Regions may be nested.
- `DocumentTemplate repeatRows(String name, Collection<? extends Map<String, String>> rows)` — Repeats the table row that contains the placeholder once per data row (phase AB, AB03).
- `Map<String, List<Map<String, String>>> repeats()` — The row repetitions (phase AB, AB03): placeholder → data rows.
- `void validateTypes()` — Internal API: checks every repeat row against the declared types.

#### DocumentValidationException

`final class DocumentValidationException extends IllegalArgumentException implements RegletError` — Invalid input or model values.

- `new DocumentValidationException(String message)` — Creates the exception with a message.
- `new DocumentValidationException(String message, String paramName)` — Creates the exception with a message and a parameter name, formatted like .NET `ArgumentException`.
- `new DocumentValidationException(String message, Throwable cause)` — Creates the exception with a message and a cause.

#### DocumentWriteException

`final class DocumentWriteException extends IOException implements RegletError` — Error when writing to the target file or stream.

- `new DocumentWriteException(String message)` — Creates the exception with a message.
- `new DocumentWriteException(String message, Throwable cause)` — Creates the exception with a message and a cause.

#### DrawingShape

`final class DrawingShape extends Block implements Cloneable` — A vector shape or a text box (ADR-0022), inline or anchored like an `ImageBlock`. In version 1 the fill is a solid color; a text box holds paragraphs, headings, form fields, lists and tables.

- `new DrawingShape(ShapeKind kind, Length width, Length height)` — Creates a shape without content or path (line, rectangle, round rectangle, ellipse).
- `new DrawingShape(ShapeKind kind, Length width, Length height, Collection<? extends Block> content, Collection<ShapePathStep> path)` — Creates a shape.
- `String altText()` — Alternative text for accessibility.
- `List<Block> content()` — The paragraphs of a text box, or the label of a line or freeform: text centred on the middle of its bounding box, as LibreOffice draws the text of a connector. Null for a shape without text.
- `ShapeDash dash()` — The dash pattern of the outline.
- `ShapeArrow endArrow()` — The mark at the end of a line (its bottom right end) or of an open freeform (its last point).
- `ShapeArrowSize endArrowLength()` — The length of the end mark along the line.
- `ShapeArrowSize endArrowWidth()` — The width of the end mark across the line.
- `Color fill()` — The fill color; null means no fill.
- `boolean growsWithText()` — Whether a `ShapeKind.TEXT_BOX` grows with its text: `height()` is then the least height and the box is as tall as its text needs (ODT fo:min-height, DOCX a:spAutoFit). Without it the text is cut off at the height.
- `Length height()` — The height of the bounding box.
- `HorizontalFloatAlignment horizontalAlignment()` — Aligns a floating object within `horizontalRelativeTo()`; when set, `offsetX()` is ignored.
- `HorizontalAnchor horizontalRelativeTo()` — What `offsetX()` or `horizontalAlignment()` of a floating object counts from; the column by default.
- `ShapeKind kind()` — The kind of the shape.
- `HorizontalFloatAlignment labelHorizontalAlignment()` — Where the label (`content()` of a line or freeform) stands across its bounding box: centred by default.
- `Length labelOffsetX()` — Moves the label from its aligned place to the right (negative: to the left), as the padding of LibreOffice's text area does; it may move the label outside the box.
- `Length labelOffsetY()` — Moves the label from its aligned place down (negative: up).
- `VerticalFloatAlignment labelVerticalAlignment()` — Where the label stands up and down its bounding box: centred by default.
- `Length offsetX()` — Horizontal offset of an anchored shape; null means 0.
- `Length offsetY()` — Vertical offset of an anchored shape; null means 0.
- `Color outline()` — The outline color; null means no outline.
- `Length outlineWidth()` — The outline width (default one point).
- `List<ShapePathStep> path()` — The path of a freeform; null for another kind.
- `double rotation()` — Rotation in degrees, clockwise.
- `ShapeArrow startArrow()` — The mark at the start of a `ShapeKind.LINE` (its top left end) or of an open `ShapeKind.FREEFORM` (its first point); other kinds draw none.
- `ShapeArrowSize startArrowLength()` — The length of the start mark along the line.
- `ShapeArrowSize startArrowWidth()` — The width of the start mark across the line.
- `PageMargins textInsets()` — The space between the edge of a `ShapeKind.TEXT_BOX` and its text. Null means the default of the format written: Word's 0.1 in left and right and 0.05 in top and bottom in DOCX and RTF, 0.14 cm (4 pt) in ODT and PDF. The readers set it as the source means it, so a text box keeps the room for its text across formats.
- `VerticalFloatAlignment verticalAlignment()` — Aligns a floating object within `verticalRelativeTo()`; when set, `offsetY()` is ignored.
- `VerticalAnchor verticalRelativeTo()` — What `offsetY()` or `verticalAlignment()` of a floating object counts from; the paragraph by default.
- `Length width()` — The width of the bounding box.
- `DrawingShape withAltText(String value)` — Returns a copy with `altText()` set.
- `DrawingShape withDash(ShapeDash value)` — Returns a copy with `dash()` set.
- `DrawingShape withEndArrow(ShapeArrow value)` — Returns a copy with `endArrow()` set.
- `DrawingShape withEndArrowLength(ShapeArrowSize value)` — Returns a copy with `endArrowLength()` set.
- `DrawingShape withEndArrowWidth(ShapeArrowSize value)` — Returns a copy with `endArrowWidth()` set.
- `DrawingShape withFill(Color value)` — Returns a copy with `fill()` set.
- `DrawingShape withGrowsWithText(boolean value)` — Returns a copy with `growsWithText()` set.
- `DrawingShape withHorizontalAlignment(HorizontalFloatAlignment value)` — Returns a copy with `horizontalAlignment()` set.
- `DrawingShape withHorizontalRelativeTo(HorizontalAnchor value)` — Returns a copy with `horizontalRelativeTo()` set.
- `DrawingShape withLabelHorizontalAlignment(HorizontalFloatAlignment value)` — Returns a copy with `labelHorizontalAlignment()` set.
- `DrawingShape withLabelOffsetX(Length value)` — Returns a copy with `labelOffsetX()` set.
- `DrawingShape withLabelOffsetY(Length value)` — Returns a copy with `labelOffsetY()` set.
- `DrawingShape withLabelVerticalAlignment(VerticalFloatAlignment value)` — Returns a copy with `labelVerticalAlignment()` set.
- `DrawingShape withOffsetX(Length value)` — Returns a copy with `offsetX()` set.
- `DrawingShape withOffsetY(Length value)` — Returns a copy with `offsetY()` set.
- `DrawingShape withOutline(Color value)` — Returns a copy with `outline()` set.
- `DrawingShape withOutlineWidth(Length value)` — Returns a copy with `outlineWidth()` set.
- `DrawingShape withRotation(double value)` — Returns a copy with `rotation()` set.
- `DrawingShape withStartArrow(ShapeArrow value)` — Returns a copy with `startArrow()` set.
- `DrawingShape withStartArrowLength(ShapeArrowSize value)` — Returns a copy with `startArrowLength()` set.
- `DrawingShape withStartArrowWidth(ShapeArrowSize value)` — Returns a copy with `startArrowWidth()` set.
- `DrawingShape withTextInsets(PageMargins value)` — Returns a copy with `textInsets()` set.
- `DrawingShape withVerticalAlignment(VerticalFloatAlignment value)` — Returns a copy with `verticalAlignment()` set.
- `DrawingShape withVerticalRelativeTo(VerticalAnchor value)` — Returns a copy with `verticalRelativeTo()` set.
- `DrawingShape withWrap(ImageWrap value)` — Returns a copy with `wrap()` set.
- `ImageWrap wrap()` — Wrapping of the text; `ImageWrap.NONE` is inline.

#### EmbeddedObject

`final class EmbeddedObject extends Block implements Cloneable` — An object another program owns, embedded in the document (ADR-0029): kept as opaque bytes with a preview picture. The library never opens, runs or updates it. DOCX and ODT store it; PDF draws the preview.

- `new EmbeddedObject(byte[] data, EmbeddedObjectKind kind, Length width, Length height)` — Creates an embedded object; the bytes are copied.
- `static final byte[] PLACEHOLDER_PREVIEW_PNG` — Internal API: a transparent 1x1 PNG, drawn by the writers when an object has no preview (so the file stays valid).
- `byte[] data()` — The bytes of the object as a defensive copy.
- `String fileExtension()` — The file extension of a `EmbeddedObjectKind.PACKAGE` part without the dot (`xlsx`); letters and digits, at most 8. `bin` by default.
- `Length height()` — The size on the page.
- `EmbeddedObjectKind kind()` — What the bytes are.
- `ImageBlock preview()` — The preview picture (PNG, JPEG, or SVG as the readers make of an EMF or WMF preview), or null. ODT writes an SVG preview as it is, DOCX as a placeholder.
- `String progId()` — The OLE program id (`Excel.Sheet.12`); may be empty.
- `byte[] rawData()` — Internal API: the bytes without a copy; do not modify.
- `Length width()` — The size on the page.
- `EmbeddedObject withFileExtension(String value)` — Returns a copy with `fileExtension()` set.
- `EmbeddedObject withPreview(ImageBlock value)` — Returns a copy with `preview()` set.
- `EmbeddedObject withProgId(String value)` — Returns a copy with `progId()` set.

#### EmbeddedObjectKind

`enum EmbeddedObjectKind` — What the bytes of an `EmbeddedObject` are.

- `OLE_STORAGE` — An OLE compound file (DOCX `oleObjectN.bin`, ODT `draw:object-ole`).
- `PACKAGE` — An Open XML package such as an embedded workbook (DOCX `PackageN.xlsx`); DOCX only.

#### Equation

`final class Equation extends Block implements Cloneable` — A display equation (ADR-0031): a formula in a paragraph of its own. DOCX and ODT store it as an editable formula (OMML, MathML); the PDF draws it.

- `new Equation(MathNode root)` — Creates an equation.
- `TextAlignment alignment()` — Alignment of the formula; null means centred.
- `String altText()` — Alternative text for accessibility.
- `MathNode root()` — The formula.
- `Equation withAlignment(TextAlignment value)` — Returns a copy with `alignment()` set.
- `Equation withAltText(String value)` — Returns a copy with `altText()` set.

#### Field

`final class Field extends Inline` — A field with a field code, for example `SEQ Figure \* ARABIC`, `IF` or `MERGEFIELD Name`. The typed fields (`PageNumberField`, `DateField`, `DocPropertyField`, …) cover the common cases; this type carries every other field code.

- `new Field(String instruction)` — Creates a field without cached result.
- `new Field(String instruction, String result)` — Creates a field.
- `String instruction()` — The field code without the surrounding braces.
- `String result()` — The cached result of the field: the text that an application shows until it calculates the field. Null means that the field has no result.

#### FieldContext

`final class FieldContext implements Cloneable` — The values a field calculation uses (phase AJ, AJ02): the document properties, the document variables, the values of a mail merge, the text of the bookmarks, the page numbers and the date. The names are compared case-insensitively, as in Word.

- `new FieldContext()` — Creates an empty context.
- `static final FieldContext EMPTY` — A context without any values.
- `Map<String, String> bookmarks()` — The text of the bookmarks (`REF`).
- `static FieldContext create(Map<String, String> properties, Map<String, String> variables, Map<String, String> mergeValues, Map<String, String> bookmarks)` — Creates a context with the given values (null: none).
- `OffsetDateTime created()` — The document creation time (`CREATEDATE`); null means unknown.
- `FieldContext forPage(Integer pageNumber, Integer totalPages)` — A context for the given page numbers (null keeps this context's). The sequence counters are shared with this context, so a `SEQ` field continues over several fields.
- `static FieldContext fromMetadata(DocumentMetadata metadata)` — A context with the properties and the variables of the document metadata (`DOCPROPERTY`, `DOCVARIABLE`).
- `Map<String, String> mergeValues()` — The values of a mail merge (`MERGEFIELD`).
- `int nextSequenceValue(String name)` — The number of the next `SEQ` field with the name; the counter belongs to the context.
- `OffsetDateTime now()` — The date of the calculation (`DATE`); null means "now".
- `Integer pageNumber()` — The current page number (`PAGE`); null when it is unknown.
- `int peekSequenceValue(String name)` — The current number of the `SEQ` counter, without counting on (`\c`).
- `OffsetDateTime printed()` — The last print time (`PRINTDATE`); null means unknown.
- `Map<String, String> properties()` — The document properties (`DOCPROPERTY`).
- `int resetSequenceValue(String name, int value)` — Sets the number of the `SEQ` counter (`\r`).
- `OffsetDateTime saved()` — The last save time (`SAVEDATE`); null means unknown.
- `Integer sectionPages()` — The number of pages in the current section (`SECTIONPAGES`); null when unknown.
- `Integer totalPages()` — The total number of pages (`NUMPAGES`); null when it is unknown.
- `Map<String, String> variables()` — The document variables (`DOCVARIABLE`).
- `FieldContext withBookmarks(Map<String, String> value)` — Returns a copy with `bookmarks()` set.
- `FieldContext withBookmarksShared(Map<String, String> value)` — Internal API: the context with the text of the document's bookmarks, sharing the sequence counters.
- `FieldContext withCreated(OffsetDateTime value)` — Returns a copy with `created()` set.
- `FieldContext withMergeValues(Map<String, String> value)` — Returns a copy with `mergeValues()` set.
- `FieldContext withNow(OffsetDateTime value)` — Returns a copy with `now()` set.
- `FieldContext withPageNumber(Integer value)` — Returns a copy with `pageNumber()` set.
- `FieldContext withPrinted(OffsetDateTime value)` — Returns a copy with `printed()` set.
- `FieldContext withProperties(Map<String, String> value)` — Returns a copy with `properties()` set; a copy has its own sequence counters.
- `FieldContext withSaved(OffsetDateTime value)` — Returns a copy with `saved()` set.
- `FieldContext withSectionPages(Integer value)` — Returns a copy with `sectionPages()` set.
- `FieldContext withTotalPages(Integer value)` — Returns a copy with `totalPages()` set.
- `FieldContext withVariables(Map<String, String> value)` — Returns a copy with `variables()` set.

#### FieldEvaluator

`final class FieldEvaluator` — Calculates the fields of a document (phase AJ, AJ02). Supported field codes: `IF`, `MERGEFIELD`, `SEQ`, `REF`, `DOCPROPERTY`, `DOCVARIABLE`, `PAGE`, `NUMPAGES`, `DATE`, `TIME` and `QUOTE`. Nested fields (a field code in braces) are calculated first. Names are compared case-insensitively; `IF` compares numerically when both operands are numbers and otherwise as case-insensitive text. A field whose value cannot be resolved returns null.

- `static String evaluate(Field field, FieldContext context)` — Calculates a field.
- `static String evaluate(String instruction, FieldContext context)` — Calculates a field code; null when the value cannot be resolved.
- `static String formatDate(String picture, OffsetDateTime value)` — Internal API: formats a date with a Word date picture (`yyyy`, `MM`, `dd`, `HH`, `mm`, `ss`, `MMM`, `MMMM`, `ddd`, `dddd`, `t`); invariant (English) names.

#### FieldResolver

`final class FieldResolver` — Calculates the general fields of a document and returns a new document with the results (phase AJ, AJ02). The input document stays unchanged. A field whose value cannot be calculated keeps its cached result.

- `static PortableDocument resolve(PortableDocument document, FieldContext context)` — Calculates the fields of the document (body, headers and footers).

#### FlowConnector

`final class FlowConnector implements Cloneable` — An arrow between two nodes of a `Diagram`, drawn as a path (not glued to the nodes).

- `new FlowConnector(String from, FlowSide fromSide, String to, FlowSide toSide)` — Creates a connector.
- `boolean arrowEnd()` — Whether an arrowhead stands at the end (default true).
- `boolean arrowStart()` — Whether an arrowhead stands at the start (default false).
- `Color color()` — The color of line and arrowheads; black when null.
- `ShapeDash dash()` — The dash pattern of the line.
- `String from()` — The id of the node it leaves.
- `FlowSide fromSide()` — The side it leaves.
- `String label()` — A short text next to the start ("Yes", "No"); null for none.
- `FlowRoute route()` — The path; elbow by default.
- `String to()` — The id of the node it reaches.
- `FlowSide toSide()` — The side it reaches.
- `FlowConnector withArrowEnd(boolean value)` — Returns a copy with `arrowEnd()` set.
- `FlowConnector withArrowStart(boolean value)` — Returns a copy with `arrowStart()` set.
- `FlowConnector withColor(Color value)` — Returns a copy with `color()` set.
- `FlowConnector withDash(ShapeDash value)` — Returns a copy with `dash()` set.
- `FlowConnector withLabel(String value)` — Returns a copy with `label()` set.
- `FlowConnector withRoute(FlowRoute value)` — Returns a copy with `route()` set.

#### FlowNode

`final class FlowNode implements Cloneable` — A symbol of a `Diagram`: its look, text and place.

- `new FlowNode(String id, FlowNodeKind kind, String text, Length x, Length y, Length width, Length height)` — Creates a node.
- `Color fill()` — The fill; a light blue when null.
- `Length fontSize()` — The font size of the text (default 10 points).
- `Length height()` — The height.
- `String id()` — The identifier.
- `FlowNodeKind kind()` — The symbol.
- `Color outline()` — The outline; a dark blue when null.
- `String text()` — The text.
- `Color textColor()` — The text color; black when null.
- `Length width()` — The width.
- `FlowNode withFill(Color value)` — Returns a copy with `fill()` set.
- `FlowNode withFontSize(Length value)` — Returns a copy with `fontSize()` set.
- `FlowNode withOutline(Color value)` — Returns a copy with `outline()` set.
- `FlowNode withTextColor(Color value)` — Returns a copy with `textColor()` set.
- `Length x()` — The left edge in the diagram.
- `Length y()` — The top edge in the diagram.

#### FlowNodeKind

`enum FlowNodeKind` — The symbol of a `FlowNode` (ADR-0030).

- `PROCESS` — A step: a rectangle.
- `DECISION` — A decision: a diamond.
- `TERMINATOR` — Start or end: a pill.
- `INPUT_OUTPUT` — Input or output: a parallelogram.

#### FlowRoute

`enum FlowRoute` — The path of a `FlowConnector`.

- `ELBOW` — Horizontal and vertical segments (default).
- `STRAIGHT` — One straight line between the two points.

#### FlowSide

`enum FlowSide` — The side of a node a connector leaves or reaches.

- `TOP` — The middle of the top edge.
- `RIGHT` — The middle of the right edge.
- `BOTTOM` — The middle of the bottom edge.
- `LEFT` — The middle of the left edge.

#### FontException

`final class FontException extends RuntimeException implements RegletError` — A font file is corrupted or unsupported.

- `new FontException(String message)` — Creates the exception with a message.
- `new FontException(String message, Throwable cause)` — Creates the exception with a message and a cause.

#### Footnote

`final class Footnote extends Inline implements Cloneable` — A footnote or endnote reference in the text. The writers place the reference marker and the note content (for example at the bottom of the page). A note inside a header or footer is written as its text at the reference and reported: Word shows no notes in a band, LibreOffice drops a `text:note` there, and a note reference in a header or footer part makes a DOCX unreadable for LibreOffice.

- `new Footnote(Block block)` — Creates a footnote with exactly one block.
- `new Footnote(Collection<? extends Block> blocks)` — Creates a footnote with several blocks.
- `List<Block> blocks()` — The blocks of the note content.
- `NoteKind kind()` — Footnote or endnote (default: footnote).
- `Integer sourceId()` — Internal API: the note id in the source package when the note was read from DOCX. The writer keeps it when it is unique, so a preserved block that references the note stays valid (AF07).
- `Footnote withKind(NoteKind value)` — Returns a copy with `kind()` set.
- `Footnote withSourceId(Integer value)` — Returns a copy with `sourceId()` set.

#### FormField

`final class FormField extends Block implements Cloneable` — A fillable form field (ADR-0024), placed in the text flow like a shape and also allowed in table cells and text boxes (ADR-0051). PDF writes an AcroForm widget, DOCX a content control, ODT a form control and HTML the matching `input`, `select` or `textarea`.

- `new FormField(FormFieldKind kind, String name)` — Creates a form field in the default size without options (not a drop-down).
- `new FormField(FormFieldKind kind, String name, Length width, Length height, Collection<String> options)` — Creates a form field.
- `boolean checked()` — Whether a check box or radio button is checked.
- `String exportValue()` — The value the group takes when this radio button is chosen (required for a radio button; the values of one group differ). Ignored by the other kinds.
- `Length fontSize()` — The font size of the text; 10 pt when null.
- `Length height()` — The height.
- `FormFieldKind kind()` — The kind.
- `Integer maxLength()` — The most characters a text field takes; null for no limit.
- `boolean multiline()` — Whether a text field takes several lines.
- `String name()` — The field name.
- `List<String> options()` — The entries of a drop-down; null for another kind.
- `String placeholder()` — The text a text or choice field shows while it is empty, such as Word's "[Phone]" or "Click here to enter text." (DOCX `w:showingPlcHdr`, the HTML `placeholder`, drawn grey in the PDF). It is not a value. ODT and RTF form fields have none. Null for none.
- `boolean readOnly()` — Whether the user may change the field.
- `boolean required()` — Whether the field must be filled in before the form is submitted.
- `String toolTip()` — The name a screen reader or tooltip shows (the PDF entry `TU`).
- `String value()` — The text of a text field or the selected entry of a drop-down (one of `options()`).
- `Length width()` — The width.
- `FormField withChecked(boolean value)` — Returns a copy with `checked()` set.
- `FormField withExportValue(String value)` — Returns a copy with `exportValue()` set.
- `FormField withFontSize(Length value)` — Returns a copy with `fontSize()` set.
- `FormField withMaxLength(Integer value)` — Returns a copy with `maxLength()` set.
- `FormField withMultiline(boolean value)` — Returns a copy with `multiline()` set.
- `FormField withPlaceholder(String value)` — Returns a copy with `placeholder()` set.
- `FormField withReadOnly(boolean value)` — Returns a copy with `readOnly()` set.
- `FormField withRequired(boolean value)` — Returns a copy with `required()` set.
- `FormField withToolTip(String value)` — Returns a copy with `toolTip()` set.
- `FormField withValue(String value)` — Returns a copy with `value()` set.

#### FormFieldKind

`enum FormFieldKind` — The kind of a `FormField` (ADR-0024).

- `TEXT` — A text entry (single line, or several lines with `FormField.multiline()`).
- `CHECK_BOX` — A box that is checked or not.
- `DROP_DOWN` — A choice of one entry from `FormField.options()`.
- `RADIO_BUTTON` — One button of a group of radio buttons; the buttons of a group share the name.

#### FormulaException

`final class FormulaException extends IllegalStateException implements RegletError` — A worksheet formula cannot be calculated (see `WorksheetCell.evaluate`).

- `new FormulaException(String message)` — Creates the exception with a message.
- `new FormulaException(String message, Throwable cause)` — Creates the exception with a message and a cause.

#### HeaderFooter

`record HeaderFooter(List<Block> blocks)` — A simple header or footer with blocks.

- `new HeaderFooter(List<Block> blocks)` — Creates a header/footer with several blocks.
- `new HeaderFooter(Block block)` — Creates a header/footer with exactly one block.
- `List<Block> blocks()`

#### Heading

`final class Heading extends Block implements Cloneable` — A heading of level 1 to 6. Internally it is mapped to a paragraph style (`Heading1` to `Heading6`).

- `new Heading(HeadingLevel level, Inline inline)` — Creates a heading with exactly one inline element.
- `new Heading(HeadingLevel level, Collection<? extends Inline> inlines)` — Creates a heading with several inline elements.
- `List<Inline> inlines()` — The inline content of the heading.
- `HeadingLevel level()` — The heading level.
- `ParagraphStyle style()` — Paragraph style; by default `Heading1` to `Heading6`.
- `static String styleNameFor(HeadingLevel level)` — Returns the internal paragraph style name for a level.
- `Heading withStyle(ParagraphStyle value)` — Returns a copy with `style()` set.

#### HeadingLevel

`enum HeadingLevel` — Level of a heading (1 to 6).

- `LEVEL1` — Heading 1.
- `LEVEL2` — Heading 2.
- `LEVEL3` — Heading 3.
- `LEVEL4` — Heading 4.
- `LEVEL5` — Heading 5.
- `LEVEL6` — Heading 6.
- `static HeadingLevel of(int level)` — The level with the given number.
- `int value()` — The numeric level (1 to 6), the C# enum value.

#### HorizontalAnchor

`enum HorizontalAnchor` — What the horizontal position of a floating image or shape counts from.

- `COLUMN` — The text column (the default).
- `PAGE` — The left edge of the page.
- `MARGIN` — The left page margin.
- `CHARACTER` — The anchor character; the PDF writer places a block-level object like `COLUMN`.

#### HorizontalFloatAlignment

`enum HorizontalFloatAlignment` — A horizontal alignment of a floating object within its `HorizontalAnchor`, instead of an offset.

- `LEFT` — At the left edge.
- `CENTER` — Centred.
- `RIGHT` — At the right edge.

#### Hyperlink

`final class Hyperlink extends Inline` — A hyperlink with target and visible text. The target is a URL (http, https, mailto or a file path).

- `new Hyperlink(String target, String text)` — Creates a hyperlink with plain text.
- `new Hyperlink(String target, Collection<? extends Inline> inlines)` — Creates a hyperlink with several inline elements.
- `List<Inline> inlines()` — The visible content of the hyperlink.
- `String target()` — The target (URL or path).

#### HyphenationPatterns

`final class HyphenationPatterns implements Cloneable` — The hyphenation patterns of a language (the Liang algorithm, phase AJ, BJ01). The patterns have the TeX format: letters with digits that give the priority of the position, for example `hy3ph` or `.ach4`. A position may be broken where the priority is odd. The core library ships no patterns; the caller supplies them, or uses the optional module `reglet-hyphenation`. Without patterns the hyphenation does nothing.

- `new HyphenationPatterns()` — Creates a pattern set without patterns (no hyphenation).
- `static final HyphenationPatterns EMPTY` — A pattern set without patterns (no hyphenation).
- `String apply(String word)` — Inserts the soft hyphen (U+00AD) at the positions where a break is allowed.
- `String applyToText(String text)` — Inserts the soft hyphens in a text: every word between letters is hyphenated, the rest stays.
- `List<Integer> breakPositions(String word)` — The positions of a word where a break is allowed (the number of characters before the break).
- `int count()` — The number of patterns.
- `int leftMinimum()` — The least number of characters before a break (TeX: `\lefthyphenmin`); the default is 2.
- `static HyphenationPatterns parse(Reader reader)` — Reads the patterns (one or more per line separated by spaces; `%` starts a comment).
- `static HyphenationPatterns parse(Reader reader, int leftMinimum, int rightMinimum)` — Reads the patterns and sets the least number of characters before and after a break.
- `static HyphenationPatterns parse(String text)` — Reads the patterns from a text (see `parse(Reader)`).
- `int rightMinimum()` — The least number of characters after a break (TeX: `\righthyphenmin`); the default is 3.
- `HyphenationPatterns withLeftMinimum(int value)` — Returns a copy with `leftMinimum()` set.
- `HyphenationPatterns withRightMinimum(int value)` — Returns a copy with `rightMinimum()` set.

#### ImageBlock

`final class ImageBlock extends Block implements Cloneable` — An embedded image.

- `new ImageBlock(byte[] data, ImageMediaType mediaType)` — Creates an image from bytes and media type; the bytes are copied.
- `String altText()` — Alternative text for accessibility.
- `ImageCrop crop()` — Cropping cut off on each side (phase AA, AA02); null means no cropping.
- `byte[] data()` — The image bytes as a defensive copy.
- `Length height()` — Display height; null means automatic.
- `HorizontalFloatAlignment horizontalAlignment()` — Aligns a floating object within `horizontalRelativeTo()`; when set, `offsetX()` is ignored.
- `HorizontalAnchor horizontalRelativeTo()` — What `offsetX()` or `horizontalAlignment()` of a floating object counts from; the column by default.
- `ImageMediaType mediaType()` — The media type of the image bytes.
- `Length offsetX()` — Horizontal offset of a floating image; null means 0.
- `Length offsetY()` — Vertical offset of a floating image; null means 0.
- `ImageBlock rasterFallback()` — Optional PNG or JPEG used by DOCX readers that do not support SVG.
- `byte[] rawData()` — Internal API: the image bytes without a copy for the writers; do not modify.
- `ImageScaleMode scaleMode()` — Scaling mode.
- `boolean takesAnchorLine()` — Whether a floating image takes an empty line of its own (its anchor paragraph), as Word and LibreOffice lay it out; false places it without one, as MigraDoc does. The PDF writer honours it; DOCX and ODT need the anchor paragraph and report that they keep it.
- `VerticalFloatAlignment verticalAlignment()` — Aligns a floating object within `verticalRelativeTo()`; when set, `offsetY()` is ignored.
- `VerticalAnchor verticalRelativeTo()` — What `offsetY()` or `verticalAlignment()` of a floating object counts from; the paragraph by default.
- `Length width()` — Display width; null means automatic.
- `ImageBlock withAltText(String value)` — Returns a copy with `altText()` set.
- `ImageBlock withCrop(ImageCrop value)` — Returns a copy with `crop()` set.
- `ImageBlock withHeight(Length value)` — Returns a copy with `height()` set.
- `ImageBlock withHorizontalAlignment(HorizontalFloatAlignment value)` — Returns a copy with `horizontalAlignment()` set.
- `ImageBlock withHorizontalRelativeTo(HorizontalAnchor value)` — Returns a copy with `horizontalRelativeTo()` set.
- `ImageBlock withOffsetX(Length value)` — Returns a copy with `offsetX()` set.
- `ImageBlock withOffsetY(Length value)` — Returns a copy with `offsetY()` set.
- `ImageBlock withRasterFallback(ImageBlock value)` — Returns a copy with `rasterFallback()` set.
- `ImageBlock withScaleMode(ImageScaleMode value)` — Returns a copy with `scaleMode()` set.
- `ImageBlock withTakesAnchorLine(boolean value)` — Returns a copy with `takesAnchorLine()` set.
- `ImageBlock withVerticalAlignment(VerticalFloatAlignment value)` — Returns a copy with `verticalAlignment()` set.
- `ImageBlock withVerticalRelativeTo(VerticalAnchor value)` — Returns a copy with `verticalRelativeTo()` set.
- `ImageBlock withWidth(Length value)` — Returns a copy with `width()` set.
- `ImageBlock withWrap(ImageWrap value)` — Returns a copy with `wrap()` set.
- `ImageWrap wrap()` — Wrapping of the text around a floating image (phase AA, AA01); `ImageWrap.NONE` is inline.

#### ImageConversion

`final class ImageConversion` — Converts the raster formats Reglet does not embed as they are (BMP, GIF, TIFF) into PNG, which every writer takes (ADR-0053 phase 3), and the metafiles EMF and WMF into SVG (phase 6). The readers of DOCX, ODT and HTML use it for such pictures.

- `static boolean canConvert(byte[] data)` — Whether the bytes start like a BMP, GIF or TIFF file (by their signature, not their extension).
- `static boolean isMetafile(byte[] data)` — Whether the bytes start like an EMF or WMF picture (placeable or not).
- `static byte[] toPng(byte[] data)` — Decodes a BMP (1–32 bits, RLE, bit fields), GIF (the first frame, with transparency) or baseline TIFF (the first page; uncompressed, PackBits, LZW or Deflate, strips or tiles; grey, palette, RGB, CMYK, with alpha) and encodes it as PNG.
- `static byte[] toSvg(byte[] data)` — Translates an EMF or WMF picture into SVG: lines, curves, shapes, text and bitmaps of its GDI records, with pens, brushes (solid and hatched), fonts, clipping and mappings. EMF+ records, gradient fills, pattern brushes, raster operations other than copy and region outlines are not translated.
- `static byte[] toSvg(byte[] data, Collection<String> warnings)` — Translates an EMF or WMF picture into SVG like `toSvg(byte[])`.

#### ImageCrop

`record ImageCrop(double left, double top, double right, double bottom)` — Cropping of an image (phase AA, AA02): the fraction cut off on each side (0 to 0.5 of the image size).

- `static final ImageCrop NONE` — No cropping.
- `double bottom()`
- `boolean isEmpty()` — Whether nothing is cropped.
- `double left()`
- `double right()`
- `double top()`

#### ImageException

`final class ImageException extends RuntimeException implements RegletError` — Image data is corrupted, incomplete or unsupported.

- `new ImageException(String message)` — Creates the exception with a message.
- `new ImageException(String message, Throwable cause)` — Creates the exception with a message and a cause.

#### ImageInfo

`record ImageInfo(ImageMediaType mediaType, int pixelWidth, int pixelHeight, Double dpiX, Double dpiY)` — The intrinsic size of a PNG or JPEG image, read from its header without decoding the pixels.

- `Double dpiX()`
- `Double dpiY()`
- `ImageMediaType mediaType()`
- `int pixelHeight()`
- `int pixelWidth()`
- `static ImageInfo read(byte[] data)` — Reads the header of a PNG or JPEG image.

#### ImageMediaType

`enum ImageMediaType` — Supported media type of an image.

- `PNG` — Portable Network Graphics (PNG).
- `JPEG` — JPEG.
- `SVG` — Scalable Vector Graphics (SVG). Supported by ODT; DOCX and PDF report it.

#### ImageScaleMode

`enum ImageScaleMode` — Scaling mode of an image.

- `ORIGINAL` — Original size from pixels and resolution.
- `FIT_WIDTH` — Scale to the available width (preserving the aspect ratio).
- `CONTAIN` — Fit into the available area (preserving the aspect ratio).

#### ImageWrap

`enum ImageWrap` — Wrapping of the text around a floating image.

- `NONE` — Inline (as character); the image is part of the text line.
- `SQUARE` — Floating; the text wraps on both sides of the image.
- `TOP_AND_BOTTOM` — Floating; the text stops above and continues below the image.
- `THROUGH` — Floating; the text runs through the image (Word wraps tightly around its contour, the PDF and ODT wrap around the bounding box without reserving space).
- `BEHIND` — Floating behind the text; the text is not moved.
- `IN_FRONT` — Floating in front of the text; the text is not moved.

#### IndexEntry

`final class IndexEntry extends Inline` — A zero-width mark for an entry of the `AlphabeticalIndex` at this position of the text. DOCX writes an `XE` field, ODT an alphabetical index mark; PDF records the page.

- `new IndexEntry(String text)` — Creates an index entry.
- `new IndexEntry(String text, String subText)` — Creates an index entry, optionally below a main entry.
- `String subText()` — The entry below the main entry, or null.
- `String text()` — The entry; the main entry when `subText()` is set.

#### Inline

`abstract sealed class Inline` — Common base type for inline content of a paragraph or a heading. Sealed: only the model of this library derives from it (C# private protected).

- `new Inline()`

#### InlineImage

`final class InlineImage extends Inline` — An image in the line of a paragraph (Word's `wp:inline`): it stands on the baseline like a large character and follows the paragraph's alignment. The image's size, crop and alternative text come from `image()`; its wrap and float settings do not apply.

- `new InlineImage(ImageBlock image)` — Creates an inline image from an image.
- `new InlineImage(byte[] data, ImageMediaType mediaType)` — Creates an inline image from bytes and media type with the image's own size.
- `new InlineImage(byte[] data, ImageMediaType mediaType, Length width, Length height)` — Creates an inline image from bytes and media type with a size (null keeps the image's own).
- `ImageBlock image()` — The image: bytes, size, crop and alternative text.
- `static List<ImageBlock> in(List<Inline> inlines)` — Internal API: the images in a run of inlines, also inside hyperlinks.

#### InvalidXmlCharacterBehavior

`enum InvalidXmlCharacterBehavior` — Behavior for characters that XML 1.0 does not allow.

- `REPLACE` — Replace invalid characters with U+FFFD (default).
- `FAIL` — Throw an error.

#### Length

`record Length(double points)` — Canonical length value. Stored internally in points; other units are converted with low loss (1 inch = 72 points). Negative values are allowed (e.g. for indents); non-finite values are rejected.

- `new Length(double points)` — Creates a length from a point value.
- `static final Length ZERO` — Length of zero points.
- `static Length from(double value, LengthUnit unit)` — Creates a length from value and unit.
- `static Length fromCentimeters(double centimeters)` — Creates a length from centimeters.
- `static Length fromInches(double inches)` — Creates a length from inches.
- `static Length fromMillimeters(double millimeters)` — Creates a length from millimeters.
- `static Length fromPoints(double points)` — Creates a length from points.
- `double points()`
- `double to(LengthUnit unit)` — Converts the length into the specified unit.

#### LengthUnit

`enum LengthUnit` — Unit for specifying a length.

- `POINTS` — Points (1/72 inch), the canonical unit.
- `MILLIMETERS` — Millimeter.
- `CENTIMETERS` — Centimeters.
- `INCHES` — Inches.

#### LineNumberRestart

`enum LineNumberRestart` — Describes when the line numbering restarts.

- `CONTINUOUS` — The numbering continues across pages and sections.
- `NEW_PAGE` — The numbering restarts on every page (the default, as in Word).
- `NEW_SECTION` — The numbering restarts with every section.

#### LineNumbering

`final class LineNumbering implements Cloneable` — The line numbering of a section: the numbers are placed in the margin next to the text lines (phase D). DOCX writes `w:lnNumType`, ODT the document-wide `text:linenumbering-configuration`, the PDF draws the numbers in the left margin.

- `new LineNumbering()` — Creates an instance with default values.
- `int countBy()` — Every n-th line receives a number; 1 numbers every line.
- `Length distance()` — The distance between the text and the numbers (default 12 pt).
- `LineNumberRestart restart()` — When the numbering restarts (default: on every page).
- `int start()` — The number of the first line.
- `LineNumbering withCountBy(int value)` — Returns a copy with `countBy()` set.
- `LineNumbering withDistance(Length value)` — Returns a copy with `distance()` set.
- `LineNumbering withRestart(LineNumberRestart value)` — Returns a copy with `restart()` set.
- `LineNumbering withStart(int value)` — Returns a copy with `start()` set.

#### LineSpacing

`final class LineSpacing` — Line spacing of a paragraph: a multiple or a fixed minimum/line height.

- `static LineSpacing atLeast(Length height)` — Creates a line spacing with a minimum height.
- `static LineSpacing exactly(Length height)` — Creates a fixed line spacing.
- `double factor()` — Multiple (only for `LineSpacingRule.MULTIPLE`).
- `Length height()` — Height (only for `LineSpacingRule.AT_LEAST` or `LineSpacingRule.EXACTLY`).
- `static LineSpacing multiple(double factor)` — Creates a line spacing as a multiple of a single line.
- `LineSpacingRule rule()` — Rule of the line spacing.

#### LineSpacingRule

`enum LineSpacingRule` — Rule for the line spacing of a paragraph.

- `MULTIPLE` — Multiple of a single line (e.g. 1.5).
- `AT_LEAST` — Minimum height of a row.
- `EXACTLY` — Fixed line height.

#### ListBlock

`final class ListBlock extends Block implements Cloneable` — An ordered or unordered list that uses a numbering definition of the document.

- `new ListBlock(String numberingName, Collection<ListItem> items)` — Creates a list.
- `static final int MAX_NESTING_LEVEL` — Maximum supported nesting depth.
- `List<ListItem> items()` — The entries of the list.
- `int nestingLevel()` — Minimum nesting depth (1 = top level). A list in a list item sits in DOCX and PDF automatically at least one level deeper than the surrounding list; ODT represents the level solely via the nesting. The depth selects the level of the numbering definition; a deeper list repeats the last defined level.
- `String numberingName()` — Name of the numbering definition the list uses (`PortableDocument.numbering()`); later lists with the same name continue.
- `ListBlock withNestingLevel(int value)` — Returns a copy with `nestingLevel()` set.

#### ListItem

`record ListItem(List<Block> blocks)` — An item of a list. The indents of its paragraphs are relative to the list level's: a paragraph's `ParagraphStyle.leftIndent()` adds to the level's `NumberingLevel.leftIndent()`, and the first paragraph's `ParagraphStyle.firstLineIndent()`, where set, replaces the level's `NumberingLevel.firstLineIndent()`. The DOCX, ODT and PDF writers all lay an item out so.

- `new ListItem(List<Block> blocks)` — Creates a list item with several blocks.
- `new ListItem(Block block)` — Creates a list item with exactly one block.
- `List<Block> blocks()`

#### ListKind

`enum ListKind` — Kind of a list.

- `BULLET` — Bullet list (unordered).
- `NUMBER` — Numbered list (ordered).

#### ListNumberFormat

`enum ListNumberFormat` — Number format of a numbered list.

- `DECIMAL` — Arabic numerals: 1, 2, 3.
- `LOWER_ROMAN` — Lowercase Roman numerals: i, ii, iii.
- `UPPER_ROMAN` — Uppercase Roman numerals: I, II, III.
- `LOWER_LETTER` — Lowercase letters: a, b, c.
- `UPPER_LETTER` — Uppercase letters: A, B, C.
- `DECIMAL_ZERO` — Arabic numerals, below 10 with a leading zero: 01, 02, 10 (Word's decimalZero, ODT's "01, 02, 03, ...").

#### ListSuffix

`enum ListSuffix` — What follows the number or the bullet of a list item before the text.

- `TAB` — A tab to the text indent (the default).
- `SPACE` — A single space.
- `NOTHING` — Nothing: the text follows the marker directly.

#### MacroProject

`final class MacroProject` — The VBA project of a macro-enabled document (DOCX `word/vbaProject.bin`), carried as opaque bytes (ADR-0028). The library never runs, parses or changes it. Only DOCX stores it; ODT and PDF ignore it.

- `new MacroProject(byte[] data)` — Creates the project from its bytes; the value is copied.
- `byte[] data()` — A copy of the bytes of the project.

#### MathDelimiter

`final class MathDelimiter extends MathNode` — Brackets around one or more parts separated by commas.

- `new MathDelimiter(Character open, Character close, Collection<? extends MathNode> items)` — Creates a bracketed group.
- `static final String BRACKETS` — The characters that are allowed as opening or closing bracket.
- `Character close()` — The closing bracket; null for none.
- `List<MathNode> items()` — The parts, set apart by commas.
- `Character open()` — The opening bracket; null for none.

#### MathFraction

`final class MathFraction extends MathNode` — A fraction.

- `new MathFraction(MathNode numerator, MathNode denominator)` — Creates a fraction.
- `MathNode denominator()` — The part below the bar.
- `MathNode numerator()` — The part above the bar.

#### MathNary

`final class MathNary extends MathNode` — A big operator (sum, product, integral, union, intersection) with limits and a body.

- `new MathNary(char op, MathNode body, MathNode lower, MathNode upper)` — Creates an operator.
- `static final String OPERATORS` — The operators that are allowed.
- `MathNode body()` — What the operator applies to.
- `boolean limitsAbove()` — Whether the limits stand above and below (sum, product, union, intersection) and not beside (integrals).
- `MathNode lower()` — The lower limit; null for none.
- `char operator()` — The operator character.
- `MathNode upper()` — The upper limit; null for none.

#### MathNode

`abstract sealed class MathNode` — A part of a formula (ADR-0031). The kinds are fixed: text, row, fraction, script, radical, n-ary operator, delimiter.

- `static final int MAX_NODES` — The most nodes in one formula.
- `static final int MAX_DEPTH` — The deepest nesting of one formula.
- `int depth()` — Internal API: the levels of this part, itself included.
- `int nodeCount()` — Internal API: the number of nodes in this part, itself included.

#### MathRadical

`final class MathRadical extends MathNode` — A root: a square root, or a root with a degree.

- `new MathRadical(MathNode radicand)` — Creates a square root.
- `new MathRadical(MathNode radicand, MathNode degree)` — Creates a root with a degree (null for a square root).
- `MathNode degree()` — The degree; null for a square root.
- `MathNode radicand()` — The part under the sign.

#### MathRow

`final class MathRow extends MathNode` — A sequence of parts, set side by side.

- `new MathRow(Collection<? extends MathNode> items)` — Creates a row.
- `List<MathNode> items()` — The parts.

#### MathScript

`final class MathScript extends MathNode` — A base with a superscript, a subscript or both.

- `new MathScript(MathNode baseNode, MathNode superscript, MathNode subscript)` — Creates a script.
- `MathNode base()` — The part the scripts belong to.
- `MathNode subscript()` — The lowered part; null for none.
- `MathNode superscript()` — The raised part; null for none.

#### MathText

`final class MathText extends MathNode` — A run of characters in a formula.

- `new MathText(String text)` — Creates a run; letters only are set italic, anything else upright.
- `new MathText(String text, MathTextStyle style)` — Creates a run.
- `MathTextStyle style()` — How the text is set (never null: the automatic choice is resolved).
- `String text()` — The characters.

#### MathTextStyle

`enum MathTextStyle` — How the text of a `MathText` is set.

- `NORMAL` — Upright: numbers, operators, function names.
- `ITALIC` — Slanted: variables.

#### NoteKind

`enum NoteKind` — Kind of a note.

- `FOOTNOTE` — Footnote at the bottom of the page.
- `ENDNOTE` — Endnote at the end of the document.

#### NumberingDefinition

`record NumberingDefinition(String name, List<NumberingLevel> levels)` — A named multi-level numbering definition. Lists reference it by name (`ListBlock.numberingName()`), so several lists share format, start value and number formatting; the level is selected by the nesting depth.

- `new NumberingDefinition(String name, List<NumberingLevel> levels)` — Creates a definition; missing levels repeat the last one.
- `static final int MAX_LEVELS` — Maximum number of levels (Word and ODF both define nine).
- `static boolean isNcName(String name)` — Whether the name is a valid XML name without a namespace prefix. Internal API.
- `List<NumberingLevel> levels()`
- `String name()`

#### NumberingLevel

`final class NumberingLevel implements Cloneable` — One level of a `NumberingDefinition`: the kind, the number format, the start value and the formatting of the number or bullet.

- `new NumberingLevel()` — Creates an instance with default values.
- `Length firstLineIndent()` — Where the first line of an item starts, the marker with it, relative to `leftIndent()`: negative hangs the marker to the left of the text (Word's hanging indent). Null (default) means −18 pt. The paragraph of an item can set its own `ParagraphStyle.firstLineIndent()`, which wins over this.
- `ListNumberFormat format()` — Number format of a numbered level (default: `ListNumberFormat.DECIMAL`). Ignored for bullet levels.
- `ListKind kind()` — Bullet or numbered level (default: `ListKind.NUMBER`).
- `String label()` — The marker's text. For a numbered level a pattern in which `%1` to `%9` stand for the current numbers of levels 1 to 9, each in its own level's format: `"%1.%2"`, `"(%3)"`, `"Section %1.%2"`, `"ARTICLE %1."`. For a bullet level the bullet character. Null (default) means the level's number with a dot (`"%N."`), or the writer's own bullet. DOCX (`w:lvlText`) keeps any pattern; ODT keeps the text before and after the numbers and how many levels are shown, and any other pattern in LibreOffice's `loext:num-list-format`.
- `Length leftIndent()` — Where the text of an item at this level starts, from the left edge of the text area (Word's `w:ind` of the level, ODT's `fo:margin-left` of the level). Null (default) means 0.5 inch per level (36 pt for the first level, 72 pt for the second …). The paragraph of an item adds its own `ParagraphStyle.leftIndent()` to it.
- `boolean legalNumbering()` — The numbers of the levels above this one in `label()` are written as Arabic numerals, whatever their own format; this level's own number keeps its format, as Word shows it (Word's legal numbering, `w:isLgl`: "Section 1.01" under "ARTICLE I", the 01 being this level's zero-padded number). False (default) uses each level's format. ODT keeps it in LibreOffice's `loext:is-legal`.
- `boolean numberBold()` — The number or the bullet is written in bold (phase AJ, AJ04); false means normal.
- `Color numberColor()` — The color of the number or of the bullet (phase AJ, AJ04); null means the color of the text. The formats that have no list styles per list (ODT) report the value.
- `int start()` — First number of a numbered level (default 1). Ignored for bullet levels.
- `ListSuffix suffix()` — What follows the marker before the text: a tab (default), a space or nothing. DOCX (`w:suff`) and ODT (`text:label-followed-by`) keep it; the PDF starts the text after a tab at the item indent, else right after the marker.
- `NumberingLevel withFirstLineIndent(Length value)` — Returns a copy with `firstLineIndent()` set.
- `NumberingLevel withFormat(ListNumberFormat value)` — Returns a copy with `format()` set.
- `NumberingLevel withKind(ListKind value)` — Returns a copy with `kind()` set.
- `NumberingLevel withLabel(String value)` — Returns a copy with `label()` set.
- `NumberingLevel withLeftIndent(Length value)` — Returns a copy with `leftIndent()` set.
- `NumberingLevel withLegalNumbering(boolean value)` — Returns a copy with `legalNumbering()` set.
- `NumberingLevel withNumberBold(boolean value)` — Returns a copy with `numberBold()` set.
- `NumberingLevel withNumberColor(Color value)` — Returns a copy with `numberColor()` set.
- `NumberingLevel withStart(int value)` — Returns a copy with `start()` set.
- `NumberingLevel withSuffix(ListSuffix value)` — Returns a copy with `suffix()` set.

#### PageBorders

`final class PageBorders implements Cloneable` — The border of a page (phase AJ, AJ05): the four sides (optional) and the distance between the border and the text. A page border belongs to the section; the formats draw it around the text area of every page of the section.

- `new PageBorders()` — Creates an instance with default values.
- `ParagraphBorder bottom()` — The bottom border; null means no border on this side.
- `boolean isEmpty()` — Whether no side has a border.
- `ParagraphBorder left()` — The left border; null means no border on this side.
- `Length offset()` — The distance between the border and the text (default: 24 points); null means the default.
- `ParagraphBorder right()` — The right border; null means no border on this side.
- `ParagraphBorder top()` — The top border; null means no border on this side.
- `PageBorders withBottom(ParagraphBorder value)` — Returns a copy with `bottom()` set.
- `PageBorders withLeft(ParagraphBorder value)` — Returns a copy with `left()` set.
- `PageBorders withOffset(Length value)` — Returns a copy with `offset()` set.
- `PageBorders withRight(ParagraphBorder value)` — Returns a copy with `right()` set.
- `PageBorders withTop(ParagraphBorder value)` — Returns a copy with `top()` set.

#### PageBreak

`final class PageBreak extends Block` — A manual page break.

- `new PageBreak()` — Creates a page break.

#### PageCountField

`final class PageCountField extends Inline` — Inline placeholder for the total page count of the document (typically in the header or footer of a continuous document).

- `new PageCountField()` — Creates a page count field.

#### PageFrame

`final class PageFrame implements Cloneable` — A frame at the paper edge (phase S). The frame lies `inset()` from the paper edge and is drawn with `width()`.

- `new PageFrame()` — Creates an instance with default values.
- `Color color()` — Border color. Default is black.
- `Length inset()` — Distance of the frame from the paper edge. Default is 18 points.
- `Length width()` — Line width of the border. Default is 1 point.
- `PageFrame withColor(Color value)` — Returns a copy with `color()` set.
- `PageFrame withInset(Length value)` — Returns a copy with `inset()` set.
- `PageFrame withWidth(Length value)` — Returns a copy with `width()` set.

#### PageMargins

`record PageMargins(Length top, Length right, Length bottom, Length left)` — Page margins.

- `new PageMargins(Length top, Length right, Length bottom, Length left)` — Creates margins with individual values.
- `new PageMargins(Length all)` — Creates uniform margins.
- `static final PageMargins NORMAL` — Equal margin on all sides (default: 1 inch).
- `Length bottom()`
- `Length left()`
- `Length right()`
- `Length top()`

#### PageNumberField

`final class PageNumberField extends Inline` — Inline placeholder for the current page number (typically in the header or footer).

- `new PageNumberField()` — Creates a page number field.

#### PageOrientation

`enum PageOrientation` — Orientation of a page.

- `PORTRAIT` — Portrait.
- `LANDSCAPE` — Landscape.

#### PageRefField

`final class PageRefField extends Inline implements Cloneable` — Inline placeholder for a cross-reference to a bookmark (PAGEREF). In DOCX/ODT the field is written (the application resolves the page number); the PDF shows the displayed page number of the bookmark.

- `new PageRefField(String bookmarkName)` — Creates the field.
- `String bookmarkName()` — Name of the referenced bookmark.
- `String result()` — The page number the source document showed (the field's cached result), kept until the application updates the field. Null: no cached result.
- `PageRefField withResult(String value)` — Returns a copy with `result()` set.

#### PageSize

`record PageSize(Length width, Length height)` — Paper size of a page.

- `new PageSize(Length width, Length height)` — Creates a paper size from width and height.
- `static final PageSize A4` — DIN A4 (210 × 297 mm).
- `static final PageSize A5` — DIN A5 (148 × 210 mm).
- `static final PageSize A3` — DIN A3 (297 × 420 mm).
- `static final PageSize LETTER` — US Letter (8.5 × 11 in).
- `static final PageSize LEGAL` — US Legal (8.5 × 14 in).
- `Length height()`
- `Length width()`

#### PageTemplate

`final class PageTemplate implements Cloneable` — A page template: design elements applied to every page. Unlike `DocumentTemplate` it is not file-based, but is built from the model (phase S). It extends the PDF writer's options with headers/footers, a watermark and a page frame; missing elements are not drawn.

- `new PageTemplate()` — Creates an instance with default values.
- `HeaderFooter footer()` — Optional footer for all pages.
- `HeaderFooter header()` — Optional header for all pages.
- `PageFrame pageFrame()` — Optional page frame around the type area.
- `PictureWatermark pictureWatermark()` — Optional picture watermark behind the content (OF-B09).
- `Watermark watermark()` — Optional watermark behind the content.
- `PageTemplate withFooter(HeaderFooter value)` — Returns a copy with `footer()` set.
- `PageTemplate withHeader(HeaderFooter value)` — Returns a copy with `header()` set.
- `PageTemplate withPageFrame(PageFrame value)` — Returns a copy with `pageFrame()` set.
- `PageTemplate withPictureWatermark(PictureWatermark value)` — Returns a copy with `pictureWatermark()` set.
- `PageTemplate withWatermark(Watermark value)` — Returns a copy with `watermark()` set.

#### Paragraph

`final class Paragraph extends Block implements Cloneable` — A paragraph with inline content and paragraph style.

- `new Paragraph(Inline inline)` — Creates a paragraph with exactly one inline element.
- `new Paragraph(Collection<? extends Inline> inlines)` — Creates a paragraph with several inline elements.
- `List<Inline> inlines()` — The inline content of the paragraph.
- `ParagraphStyle sourceStyleBase()` — Internal API: the formatting the paragraph inherited from its named style when it was read, without its direct formatting (ADR-0011); null for a paragraph built from the model.
- `ParagraphStyle style()` — Paragraph style.
- `Paragraph withSourceStyleBase(ParagraphStyle value)` — Returns a copy with `sourceStyleBase()` set.
- `Paragraph withStyle(ParagraphStyle value)` — Returns a copy with `style()` set.

#### ParagraphBorder

`record ParagraphBorder(BorderStyle style, Length width, Color color)` — A border (line style, width, color).

- `new ParagraphBorder(BorderStyle style, Length width, Color color)` — Creates a border with style, width and color.
- `new ParagraphBorder()` — A single black line of 0.5 points.
- `new ParagraphBorder(BorderStyle style)` — A black line of 0.5 points in the given style.
- `static final ParagraphBorder NONE` — No border; on a `TableBlock` it removes the default grid.
- `Color color()`
- `BorderStyle style()`
- `Length width()`

#### ParagraphBorders

`final class ParagraphBorders implements Cloneable` — Borders of a paragraph (per side optional).

- `new ParagraphBorders()` — Creates an instance with default values.
- `static final ParagraphBorders NONE` — The explicit empty border set (no borders on any side). A `null` `ParagraphStyle.borders()` means "not set" and inherits; this instance removes an inherited border.
- `static ParagraphBorders all(ParagraphBorder border)` — Creates borders on all four sides.
- `ParagraphBorder bottom()` — Bottom border.
- `ParagraphBorder left()` — Left border.
- `ParagraphBorder right()` — Right border.
- `ParagraphBorder top()` — Top border.
- `ParagraphBorders withBottom(ParagraphBorder value)` — Returns a copy with `bottom()` set.
- `ParagraphBorders withLeft(ParagraphBorder value)` — Returns a copy with `left()` set.
- `ParagraphBorders withRight(ParagraphBorder value)` — Returns a copy with `right()` set.
- `ParagraphBorders withTop(ParagraphBorder value)` — Returns a copy with `top()` set.

#### ParagraphBuilder

`final class ParagraphBuilder` — Fluent builder for a paragraph.

- `ParagraphBuilder alignment(TextAlignment alignment)` — Sets the horizontal alignment.
- `ParagraphBuilder bold(String text)` — Appends a bold text run.
- `Paragraph build()` — Creates the paragraph.
- `ParagraphBuilder italic(String text)` — Appends an italic text run.
- `ParagraphBuilder leftIndent(Length length)` — Sets the left indent.
- `ParagraphBuilder rightIndent(Length length)` — Sets the right indent.
- `ParagraphBuilder run(TextRun run)` — Appends a finished text run with full formatting.
- `ParagraphBuilder spaceAfter(Length length)` — Sets the spacing after the paragraph.
- `ParagraphBuilder spaceBefore(Length length)` — Sets the spacing before the paragraph.
- `ParagraphBuilder span(String text, boolean bold, boolean italic, boolean underline, Color color, Length fontSize, String fontFamily)` — Appends a text run with freely choosable formatting; null color, size or font mean the default.
- `ParagraphBuilder style(ParagraphStyle style)` — Sets a complete paragraph style.
- `ParagraphBuilder text(String text)` — Appends a normal text run.
- `ParagraphBuilder underline(String text)` — Appends an underlined text run.

#### ParagraphStyle

`final class ParagraphStyle implements Cloneable` — Style attributes of a paragraph.

- `new ParagraphStyle()` — Creates an instance with default values.
- `static final ParagraphStyle DEFAULT` — Default style without special attributes.
- `TextAlignment alignment()` — Horizontal alignment; `null` means "not set" and inherits.
- `Boolean allCaps()` — All letters as uppercase; `null` means "not set".
- `Color background()` — Background color of the paragraph (shading); null means none.
- `TextBaseline baseline()` — Vertical position (superscript or subscript); `null` means "not set", NORMAL switches an inherited one off.
- `Boolean bold()` — Bold. `null` means "not set", so a style provides the value; `false` switches an inherited bold off.
- `ParagraphBorders borders()` — Paragraph borders; `null` means "not set" and inherits, `ParagraphBorders.NONE` means no borders.
- `Length characterSpacing()` — Additional character spacing; null means the default.
- `Boolean eastAsianDigitSpacing()` — Room between East Asian text and digits, as Word's `w:autoSpaceDN` ("1 個"); `null` means on, as in Word; `false` sets the text without it.
- `Boolean eastAsianLatinSpacing()` — Room between East Asian text (Han, kana, Hangul) and Latin letters, as Word's `w:autoSpaceDE`: a quarter of the font size, as in "パーツ No.". `null` means on, as in Word; `false` sets the text without it.
- `TextEffects effects()` — Text effects (outline, shadow, relief); `null` means "not set", NONE switches them off. DOCX and ODT write them, the PDF does not draw them.
- `Length firstLineIndent()` — First-line indent (negative = hanging indent); `null` means "not set" and inherits.
- `String fontFamily()` — Font family of the runs; null means the document default.
- `Length fontSize()` — Font size of the runs; null means the document default.
- `Boolean hidden()` — Hidden text; `null` means "not set".
- `Color highlight()` — Highlighting of the text; null means none.
- `Double horizontalScaling()` — Horizontal scaling in percent (100 = unchanged); null means the default.
- `Boolean italic()` — Italic; `null` means "not set".
- `Boolean keepTogether()` — Keep the whole paragraph on one page (do not split across pages); `null` means "not set".
- `Boolean keepWithNext()` — Keep a heading/paragraph together with the first line of the following block; `null` means "not set".
- `Length kerning()` — Minimum font size for the kerning; null means no specification.
- `Length leftIndent()` — Left indent; `null` means "not set" and inherits.
- `LineSpacing lineSpacing()` — Line spacing (multiple or fixed height); null means the font's default.
- `String linkedStyleName()` — Optional name of the linked character style (DOCX `w:link`); null means none.
- `Boolean markBold()` — Whether the paragraph mark is bold (Word's `w:pPr/w:rPr/w:b`); null means `bold()` (the paragraph's, else its style's). A list's number has the mark's formatting, as in Word: DOCX and PDF honour it; ODT has no paragraph mark.
- `String markFontFamily()` — Font family of the paragraph mark (Word's `w:pPr/w:rPr`); null means `fontFamily()`, else the document default. DOCX and PDF honour it; ODT has no paragraph mark.
- `Length markFontSize()` — Font size of the paragraph mark; null means `fontSize()`, else the document default.
- `Boolean pageBreakBefore()` — Start a new page before the paragraph; `null` means "not set".
- `Length position()` — Baseline shift of the runs (positive = up); null means the default.
- `Length rightIndent()` — Right indent; `null` means "not set" and inherits.
- `Boolean rightToLeft()` — Paragraph direction from right to left (base direction); `null` means "not set" and inherits, `false` is an explicit left-to-right.
- `Boolean smallCaps()` — Small capitals; `null` means "not set".
- `Length spaceAfter()` — Space after the paragraph; `null` means "not set" and inherits. The built-in default is `Typography.PARAGRAPH_SPACE_AFTER` for normal paragraphs and 0 in lists, table cells and headers/footers; `Length.ZERO` is an explicit zero.
- `Length spaceBefore()` — Space before the paragraph; `null` means "not set" and inherits.
- `TextStrikethrough strikethrough()` — Strikethrough (single or double); `null` means "not set", NONE switches an inherited one off.
- `String styleName()` — Optional name of the paragraph style (e.g. `Heading1`).
- `List<TabStop> tabStops()` — Tab stops; `null` means "not set" and inherits, an empty list means no tab stops.
- `Color textBackground()` — Background of the text (not the paragraph shading); null means none.
- `ParagraphBorder textBorder()` — Border around the text (`borders()` is the box of the paragraph).
- `Color textColor()` — Text color of the runs; `null` means the document default. (`background()` is the shading of the paragraph box, not of the text.)
- `Boolean underline()` — Single underline; `null` means "not set". Corresponds to `underlineStyle()` = SINGLE.
- `Color underlineColor()` — Underline color; null means the text color.
- `TextUnderlineStyle underlineStyle()` — Underline style; `null` means "not set", NONE switches an inherited underline off. Overrides `underline()` when not null.
- `Boolean widowControl()` — Widow and orphan control: a paragraph split across pages keeps at least two lines on each. `null` means on, as in Word; `false` splits a paragraph exactly where the room ends. DOCX writes it as `w:widowControl`, ODT as `fo:widows`/`fo:orphans`.
- `ParagraphStyle withAlignment(TextAlignment value)` — Returns a copy with `alignment()` set.
- `ParagraphStyle withAllCaps(Boolean value)` — Returns a copy with `allCaps()` set.
- `ParagraphStyle withBackground(Color value)` — Returns a copy with `background()` set.
- `ParagraphStyle withBaseline(TextBaseline value)` — Returns a copy with `baseline()` set.
- `ParagraphStyle withBold(Boolean value)` — Returns a copy with `bold()` set.
- `ParagraphStyle withBorders(ParagraphBorders value)` — Returns a copy with `borders()` set.
- `ParagraphStyle withCharacterSpacing(Length value)` — Returns a copy with `characterSpacing()` set.
- `ParagraphStyle withEastAsianDigitSpacing(Boolean value)` — Returns a copy with `eastAsianDigitSpacing()` set.
- `ParagraphStyle withEastAsianLatinSpacing(Boolean value)` — Returns a copy with `eastAsianLatinSpacing()` set.
- `ParagraphStyle withEffects(TextEffects value)` — Returns a copy with `effects()` set.
- `ParagraphStyle withFirstLineIndent(Length value)` — Returns a copy with `firstLineIndent()` set.
- `ParagraphStyle withFontFamily(String value)` — Returns a copy with `fontFamily()` set.
- `ParagraphStyle withFontSize(Length value)` — Returns a copy with `fontSize()` set.
- `ParagraphStyle withHidden(Boolean value)` — Returns a copy with `hidden()` set.
- `ParagraphStyle withHighlight(Color value)` — Returns a copy with `highlight()` set.
- `ParagraphStyle withHorizontalScaling(Double value)` — Returns a copy with `horizontalScaling()` set.
- `ParagraphStyle withItalic(Boolean value)` — Returns a copy with `italic()` set.
- `ParagraphStyle withKeepTogether(Boolean value)` — Returns a copy with `keepTogether()` set.
- `ParagraphStyle withKeepWithNext(Boolean value)` — Returns a copy with `keepWithNext()` set.
- `ParagraphStyle withKerning(Length value)` — Returns a copy with `kerning()` set.
- `ParagraphStyle withLeftIndent(Length value)` — Returns a copy with `leftIndent()` set.
- `ParagraphStyle withLineSpacing(LineSpacing value)` — Returns a copy with `lineSpacing()` set.
- `ParagraphStyle withLinkedStyleName(String value)` — Returns a copy with `linkedStyleName()` set.
- `ParagraphStyle withMarkBold(Boolean value)` — Returns a copy with `markBold()` set.
- `ParagraphStyle withMarkFontFamily(String value)` — Returns a copy with `markFontFamily()` set.
- `ParagraphStyle withMarkFontSize(Length value)` — Returns a copy with `markFontSize()` set.
- `ParagraphStyle withPageBreakBefore(Boolean value)` — Returns a copy with `pageBreakBefore()` set.
- `ParagraphStyle withPosition(Length value)` — Returns a copy with `position()` set.
- `ParagraphStyle withRightIndent(Length value)` — Returns a copy with `rightIndent()` set.
- `ParagraphStyle withRightToLeft(Boolean value)` — Returns a copy with `rightToLeft()` set.
- `ParagraphStyle withSmallCaps(Boolean value)` — Returns a copy with `smallCaps()` set.
- `ParagraphStyle withSpaceAfter(Length value)` — Returns a copy with `spaceAfter()` set.
- `ParagraphStyle withSpaceBefore(Length value)` — Returns a copy with `spaceBefore()` set.
- `ParagraphStyle withStrikethrough(TextStrikethrough value)` — Returns a copy with `strikethrough()` set.
- `ParagraphStyle withStyleName(String value)` — Returns a copy with `styleName()` set.
- `ParagraphStyle withTabStops(List<TabStop> value)` — Returns a copy with `tabStops()` set.
- `ParagraphStyle withTextBackground(Color value)` — Returns a copy with `textBackground()` set.
- `ParagraphStyle withTextBorder(ParagraphBorder value)` — Returns a copy with `textBorder()` set.
- `ParagraphStyle withTextColor(Color value)` — Returns a copy with `textColor()` set.
- `ParagraphStyle withUnderline(Boolean value)` — Returns a copy with `underline()` set.
- `ParagraphStyle withUnderlineColor(Color value)` — Returns a copy with `underlineColor()` set.
- `ParagraphStyle withUnderlineStyle(TextUnderlineStyle value)` — Returns a copy with `underlineStyle()` set.
- `ParagraphStyle withWidowControl(Boolean value)` — Returns a copy with `widowControl()` set.

#### PictureWatermark

`final class PictureWatermark implements Cloneable` — A picture watermark that is placed behind the page content (OF-B09). It is the picture counterpart of the text `Watermark`.

- `new PictureWatermark(byte[] data, ImageMediaType mediaType)` — Creates a picture watermark from image bytes and a media type; the bytes are copied.
- `byte[] data()` — The image bytes as a defensive copy.
- `Length height()` — Display height. Null means: the height that follows from the width and the aspect ratio of the image.
- `ImageMediaType mediaType()` — The media type of the image bytes.
- `Length offsetX()` — Horizontal offset from the center of the page. Default is 0.
- `Length offsetY()` — Vertical offset from the center of the page. Default is 0.
- `double opacity()` — Opacity between 0 (invisible) and 1 (opaque). Default is 0.1.
- `byte[] rawData()` — Internal API: the image bytes without a copy for the writers; do not modify.
- `Length width()` — Display width. Null means: half the page width. The aspect ratio of the image is kept if only one of the two sizes is given.
- `PictureWatermark withHeight(Length value)` — Returns a copy with `height()` set.
- `PictureWatermark withOffsetX(Length value)` — Returns a copy with `offsetX()` set.
- `PictureWatermark withOffsetY(Length value)` — Returns a copy with `offsetY()` set.
- `PictureWatermark withOpacity(double value)` — Returns a copy with `opacity()` set.
- `PictureWatermark withWidth(Length value)` — Returns a copy with `width()` set.

#### PortableDocument

`final class PortableDocument implements Cloneable` — Immutable root object of a document: metadata, default style and at least one section. A built document can be written to several formats in parallel.

- `new PortableDocument(DocumentMetadata metadata, Section section)` — Creates a document with exactly one section.
- `new PortableDocument(DocumentMetadata metadata, Collection<Section> sections)` — Creates a document with several sections.
- `List<CharacterStyle> characterStyles()` — Named character styles defined by the document (see `CharacterStyle`); empty means none. A run references a style by name (`TextRun.characterStyleName()`).
- `static PortableDocumentBuilder create()` — Creates a new fluent builder for a document.
- `DocumentDefaults defaults()` — The document-wide default values (default style).
- `DocumentMetadata metadata()` — The document metadata.
- `List<NumberingDefinition> numbering()` — The numbering definitions of the document (empty means none). A list references one by `ListBlock.numberingName()`; the writers reject a name that does not resolve.
- `boolean odfStyleNames()` — Internal API: whether the style names are those of an ODT file (set by the ODT reader): LibreOffice's names for Word's built-in styles ("Quotations", "Footnote") then become Word's ids in DOCX; in any other document they are names of their own.
- `List<Section> sections()` — The sections of the document (at least one).
- `Map<Block, Integer> sourceBlockOrigins()` — Internal API: for a document read from ODT, the source `content.xml` element index of every top-level block, keyed by identity (AF12).
- `List<CharacterStyle> sourceCharacterStyles()` — Internal API: the named character styles as they were read from the source package.
- `DocumentDefaults sourceDefaults()` — Internal API: the defaults as they were when the document was created or read (change detection).
- `boolean sourceHasUnmodelledContent()` — Internal API: whether the source package contained content the reader does not model (phase AF, AF09).
- `DocumentMetadata sourceMetadata()` — Internal API: the metadata as it was when the document was created or read (change detection).
- `byte[] sourcePackage()` — Internal API: opaque bytes of the source package the model was read from, used by the writers to carry over package parts they do not generate (round-trip preservation). Null for a model created from scratch. Do not modify.
- `List<Section> sourceSections()` — Internal API: the sections list as first set (change detection: reference equality means untouched).
- `List<ParagraphStyle> sourceStyles()` — Internal API: the named styles as they were read from the source package (phase AC, AC01).
- `List<String> sourceUnmodelledWarnings()` — Internal API: the reader warnings that explain which source content was not modelled.
- `DocumentStatistics statistics()` — Computes the content statistics of the document (phase AE, AE02).
- `List<ParagraphStyle> styles()` — Named paragraph styles defined by the document (each with `ParagraphStyle.styleName()` set); empty means none. DOCX and ODT write the definitions, the PDF uses them for named style references.
- `PortableDocument withCharacterStyles(List<CharacterStyle> value)` — Returns a copy with `characterStyles()` set.
- `PortableDocument withDefaults(DocumentDefaults value)` — Returns a copy with `defaults()` set.
- `PortableDocument withMetadata(DocumentMetadata value)` — Returns a copy with `metadata()` set, e.g. to adjust a read document.
- `PortableDocument withNumbering(List<NumberingDefinition> value)` — Returns a copy with `numbering()` set.
- `PortableDocument withOdfStyleNames(boolean value)` — Returns a copy with `odfStyleNames()` set.
- `PortableDocument withSections(Collection<Section> value)` — Returns a copy with `sections()` set.
- `PortableDocument withSourceBlockOrigins(Map<Block, Integer> value)` — Returns a copy with `sourceBlockOrigins()` set.
- `PortableDocument withSourceCharacterStyles(List<CharacterStyle> value)` — Returns a copy with `sourceCharacterStyles()` set.
- `PortableDocument withSourceHasUnmodelledContent(boolean value)` — Returns a copy with `sourceHasUnmodelledContent()` set.
- `PortableDocument withSourcePackage(byte[] value)` — Returns a copy with `sourcePackage()` set.
- `PortableDocument withSourceStyles(List<ParagraphStyle> value)` — Returns a copy with `sourceStyles()` set.
- `PortableDocument withSourceUnmodelledWarnings(List<String> value)` — Returns a copy with `sourceUnmodelledWarnings()` set.
- `PortableDocument withStyles(List<ParagraphStyle> value)` — Returns a copy with `styles()` set.

#### PortableDocumentBuilder

`final class PortableDocumentBuilder` — Fluent builder for a `PortableDocument`. It collects metadata, page settings and blocks and produces in `build()` a validated, immutable document.

- `PortableDocument build()` — Creates the validated, immutable document.
- `PortableDocumentBuilder bulletList(String... items)` — Adds a bullet list.
- `PortableDocumentBuilder defaults(DocumentDefaults defaults)` — Sets the document-wide default values (default style).
- `PortableDocumentBuilder heading(String text)` — Adds a heading of level 1.
- `PortableDocumentBuilder heading(String text, int level)` — Adds a heading of level 1–6.
- `PortableDocumentBuilder image(byte[] data, ImageMediaType mediaType)` — Adds an image in its original size.
- `PortableDocumentBuilder image(byte[] data, ImageMediaType mediaType, String altText, Length width, Length height, ImageScaleMode scaleMode)` — Adds an image.
- `PortableDocumentBuilder list(String numberingName, String... items)` — Adds a list that uses a numbering definition added via `numbering`. Several such lists continue each other.
- `PortableDocumentBuilder metadata(String title, String author)` — Sets title and author; null values remain unchanged.
- `PortableDocumentBuilder metadata(String title, String author, String subject, List<String> keywords, String language, OffsetDateTime created)` — Sets document metadata; null values remain unchanged.
- `PortableDocumentBuilder numberedList(String... items)` — Adds a numbered list.
- `PortableDocumentBuilder numbering(NumberingDefinition... definitions)` — Adds numbering definitions that lists can reference by name. `bulletList` and `numberedList` create one definition per call, so they restart their numbering; a definition added here lets several lists continue each other.
- `PortableDocumentBuilder page(PageSize size)` — Sets the paper size; margins, orientation stay, line numbering is removed.
- `PortableDocumentBuilder page(PageSize size, PageMargins margins)` — Sets paper size and margins (null keeps the margins).
- `PortableDocumentBuilder page(PageSize size, PageMargins margins, PageOrientation orientation)` — Sets paper size, margins (null keeps them) and orientation.
- `PortableDocumentBuilder page(PageSize size, PageMargins margins, PageOrientation orientation, LineNumbering lineNumbering)` — Sets paper size, margins (null keeps them), orientation and line numbering (null for none).
- `PortableDocumentBuilder pageBreak()` — Adds a manual page break.
- `PortableDocumentBuilder paragraph(Consumer<ParagraphBuilder> configure)` — Adds a paragraph via the paragraph builder.
- `PortableDocumentBuilder paragraph(String text)` — Adds a paragraph from plain text.
- `PortableDocumentBuilder table(Consumer<TableBuilder> configure)` — Adds a table via the table builder.

#### PositionedArea

`final class PositionedArea extends Block implements Cloneable` — A block of fixed size in the text flow whose shapes and text boxes are placed by hand (ADR-0048): each item's `DrawingShape.offsetX()` and `DrawingShape.offsetY()` are the position of its top left corner in the area. The area takes exactly its height in the flow; the text of a text box sits at its place without an inset, and what does not fit is clipped. The other placement properties of the items (wrap, anchors, alignment) are not used. With a `wrap()` the whole area floats like a `DrawingShape`. A form with a fixed grid is built from such areas, with tables that grow with the data between them.

- `new PositionedArea(Length width, Length height, Collection<DrawingShape> items)` — Creates a positioned area.
- `static final int MAX_ITEMS` — The most items in one area.
- `String altText()` — Alternative text for accessibility.
- `Length height()` — The height of the area; the space it takes in the flow.
- `HorizontalFloatAlignment horizontalAlignment()` — Aligns a floating area within `horizontalRelativeTo()`; when set, `offsetX()` is ignored.
- `HorizontalAnchor horizontalRelativeTo()` — What `offsetX()` or `horizontalAlignment()` of a floating area counts from; the column by default.
- `boolean isFigure()` — Internal API: false, an area is a part of the text, not a figure.
- `List<DrawingShape> items()` — The shapes and text boxes, in drawing order.
- `Length offsetX()` — Horizontal offset of a floating area; null means 0.
- `Length offsetY()` — Vertical offset of a floating area; null means 0.
- `FloatPlacement placement()` — Internal API: the position of a floating area.
- `List<PlacedShape> shapes()` — Internal API: the items at their offsets, in drawing order.
- `VerticalFloatAlignment verticalAlignment()` — Aligns a floating area within `verticalRelativeTo()`; when set, `offsetY()` is ignored.
- `VerticalAnchor verticalRelativeTo()` — What `offsetY()` or `verticalAlignment()` of a floating area counts from; the paragraph by default.
- `Length width()` — The width of the area.
- `PositionedArea withAltText(String value)` — Returns a copy with `altText()` set.
- `PositionedArea withHorizontalAlignment(HorizontalFloatAlignment value)` — Returns a copy with `horizontalAlignment()` set.
- `PositionedArea withHorizontalRelativeTo(HorizontalAnchor value)` — Returns a copy with `horizontalRelativeTo()` set.
- `PositionedArea withOffsetX(Length value)` — Returns a copy with `offsetX()` set.
- `PositionedArea withOffsetY(Length value)` — Returns a copy with `offsetY()` set.
- `PositionedArea withVerticalAlignment(VerticalFloatAlignment value)` — Returns a copy with `verticalAlignment()` set.
- `PositionedArea withVerticalRelativeTo(VerticalAnchor value)` — Returns a copy with `verticalRelativeTo()` set.
- `PositionedArea withWrap(ImageWrap value)` — Returns a copy with `wrap()` set.
- `ImageWrap wrap()` — Wrapping of the text around a floating area; `ImageWrap.NONE` stands in the text flow.

#### QrErrorCorrection

`enum QrErrorCorrection` — The error correction level of a QR code: the share of damaged codewords it survives.

- `LOW` — About 7 percent.
- `MEDIUM` — About 15 percent (the default).
- `QUARTILE` — About 25 percent.
- `HIGH` — About 30 percent.

#### ReadResult

`record ReadResult(PortableDocument document, List<ReadWarning> warnings)` — Result of a read operation: content model plus collected warnings.

- `new ReadResult(PortableDocument document, List<ReadWarning> warnings)` — Creates a read result from the model and a snapshot of the warnings.
- `static ReadResult create(PortableDocument document)` — Result without warnings.
- `PortableDocument document()`
- `boolean hasWarnings()` — True if at least one warning arose when reading.
- `static ReadResult of(PortableDocument document, Collection<ReadWarning> warnings)` — Creates a read result from any collection of warnings.
- `List<ReadWarning> warnings()`

#### ReadWarning

`record ReadWarning(String message)` — A warning that arose when reading (unmappable content element).

- `String message()`

#### RegletError

`interface RegletError` — Marker for all errors raised by Reglet (C# `IRegletError`). This allows catching its own errors together while the concrete types remain distinguishable.


#### ResourceLimits

`final class ResourceLimits implements Cloneable` — Configurable limits for resource consumption and document size. Protect server processes from oversized input.

- `new ResourceLimits()` — Creates an instance with default values.
- `static final ResourceLimits DEFAULT` — The default limits.
- `int maxBlocks()` — Maximum number of blocks in the document (default: 1,000,000).
- `long maxImageBytes()` — Maximum byte count of an image (default: 32 MiB).
- `long maxImagePixels()` — Maximum pixel count of an image (default: 100 megapixels).
- `int maxNestingDepth()` — Maximum nesting depth of tables, lists and notes (default: 256). The writers recurse per level, and a stack overflow would end the process instead of throwing.
- `int maxPages()` — Maximum number of pages a PDF may get (default: 100,000).
- `int maxTableCells()` — Maximum number of table cells in the document (default: 1,000,000).
- `long maxTemplateCharacters()` — Maximum number of characters that binding a template may add in total (default: 256 MiB, the size up to which the readers accept a decompressed part).
- `int maxTextLength()` — Maximum text length of a text run (default: 10,000,000 characters).
- `ResourceLimits withMaxBlocks(int value)` — Returns a copy with `maxBlocks()` set.
- `ResourceLimits withMaxImageBytes(long value)` — Returns a copy with `maxImageBytes()` set.
- `ResourceLimits withMaxImagePixels(long value)` — Returns a copy with `maxImagePixels()` set.
- `ResourceLimits withMaxNestingDepth(int value)` — Returns a copy with `maxNestingDepth()` set.
- `ResourceLimits withMaxPages(int value)` — Returns a copy with `maxPages()` set.
- `ResourceLimits withMaxTableCells(int value)` — Returns a copy with `maxTableCells()` set.
- `ResourceLimits withMaxTemplateCharacters(long value)` — Returns a copy with `maxTemplateCharacters()` set.
- `ResourceLimits withMaxTextLength(int value)` — Returns a copy with `maxTextLength()` set.

#### RichText

`final class RichText` — Text in a cell with runs of their own font, such as a bold label followed by normal text.

- `new RichText(Collection<RichTextRun> runs)` — Creates rich text from runs.
- `new RichText(RichTextRun... runs)` — Creates rich text from runs.
- `List<RichTextRun> runs()` — The runs.

#### RichTextRun

`record RichTextRun(String text, CellFont font)` — A run of rich text.

- `new RichTextRun(String text, CellFont font)`
- `new RichTextRun(String text)` — A run in the cell's font.
- `CellFont font()`
- `String text()`

#### Section

`final class Section implements Cloneable` — A document section with page settings and blocks.

- `new Section(Block block)` — Creates a section with exactly one block.
- `new Section(Collection<? extends Block> blocks)` — Creates a section with several blocks.
- `List<Block> blocks()` — The blocks of the section.
- `HeaderFooter evenFooter()` — Optional footer of even pages.
- `HeaderFooter evenHeader()` — Optional header of even pages.
- `HeaderFooter firstFooter()` — Optional footer of the first page.
- `HeaderFooter firstHeader()` — Optional header of the first page.
- `HeaderFooter footer()` — Optional footer.
- `Length footerDistance()` — Distance of the footer from the bottom edge of the sheet (`w:pgMar w:footer`); null means 0.5 in.
- `HeaderFooter header()` — Optional header.
- `Length headerDistance()` — Distance of the header from the top edge of the sheet (Word's `w:pgMar w:header`); null means 0.5 in. Larger than the top margin, the PDF starts the header there and the body below max(top margin, distance + header height), as Word does.
- `boolean headerPushesBody()` — Whether a header taller than the top margin pushes the body down (true, the default, as in Word). False keeps the body at the top margin, and the header may overlap it (MigraDoc's behaviour). The PDF honours it; DOCX and ODT report it.
- `LineNumbering lineNumbering()` — The line numbering of the section; null means no line numbers (phase D).
- `PageMargins margins()` — Page margins.
- `PageOrientation orientation()` — Orientation (portrait or landscape).
- `PageBorders pageBorders()` — The border around the text area of every page of the section (phase AJ, AJ05); null means no page border. DOCX writes `w:pgBorders`, the PDF draws the border, ODT has no portable page border and reports it.
- `ListNumberFormat pageNumberFormat()` — How the section's page numbers are shown (Word's `w:pgNumType w:fmt`): i, ii, iii for `ListNumberFormat.LOWER_ROMAN`. Null (default) means Arabic numerals.
- `Integer pageNumberStart()` — First page number of the section; null means continuous.
- `PageSize pageSize()` — Paper size.
- `SectionStartType startType()` — How the section starts (the break before it); `SectionStartType.NEXT_PAGE` is the default.
- `Integer textColumns()` — Number of text columns (1 = single-column); null means single-column.
- `Section withBlocks(List<Block> value)` — Returns a copy with `blocks()` set.
- `Section withEvenFooter(HeaderFooter value)` — Returns a copy with `evenFooter()` set.
- `Section withEvenHeader(HeaderFooter value)` — Returns a copy with `evenHeader()` set.
- `Section withFirstFooter(HeaderFooter value)` — Returns a copy with `firstFooter()` set.
- `Section withFirstHeader(HeaderFooter value)` — Returns a copy with `firstHeader()` set.
- `Section withFooter(HeaderFooter value)` — Returns a copy with `footer()` set.
- `Section withFooterDistance(Length value)` — Returns a copy with `footerDistance()` set.
- `Section withHeader(HeaderFooter value)` — Returns a copy with `header()` set.
- `Section withHeaderDistance(Length value)` — Returns a copy with `headerDistance()` set.
- `Section withHeaderPushesBody(boolean value)` — Returns a copy with `headerPushesBody()` set.
- `Section withLineNumbering(LineNumbering value)` — Returns a copy with `lineNumbering()` set.
- `Section withMargins(PageMargins value)` — Returns a copy with `margins()` set.
- `Section withOrientation(PageOrientation value)` — Returns a copy with `orientation()` set.
- `Section withPageBorders(PageBorders value)` — Returns a copy with `pageBorders()` set.
- `Section withPageNumberFormat(ListNumberFormat value)` — Returns a copy with `pageNumberFormat()` set.
- `Section withPageNumberStart(Integer value)` — Returns a copy with `pageNumberStart()` set.
- `Section withPageSize(PageSize value)` — Returns a copy with `pageSize()` set.
- `Section withStartType(SectionStartType value)` — Returns a copy with `startType()` set.
- `Section withTextColumns(Integer value)` — Returns a copy with `textColumns()` set.

#### SectionStartType

`enum SectionStartType` — How a section starts (the break before the section).

- `NEXT_PAGE` — The section starts on the next page (the default).
- `CONTINUOUS` — The section continues on the same page (no page break).
- `ODD_PAGE` — The section starts on the next odd page (a blank page is inserted if needed).
- `EVEN_PAGE` — The section starts on the next even page (a blank page is inserted if needed).

#### ShapeArrow

`enum ShapeArrow` — The mark at an end of a line or an open path, as Word (`a:headEnd`, `a:tailEnd`) and LibreOffice draw it.

- `NONE` — No mark: the line ends plainly.
- `TRIANGLE` — A filled triangle.
- `STEALTH` — A filled arrowhead with a notch at its back.
- `DIAMOND` — A filled diamond.
- `OVAL` — A filled circle.
- `OPEN` — An open arrowhead: two strokes.

#### ShapeArrowSize

`enum ShapeArrowSize` — The width or length of an arrowhead relative to the line, as Word's `w` and `len` (`sm`, `med`, `lg`): two, three or five times the line width.

- `MEDIUM` — Medium: three times the line width (the default).
- `SMALL` — Small: twice the line width.
- `LARGE` — Large: five times the line width.

#### ShapeDash

`enum ShapeDash` — The dash pattern of the outline of a shape.

- `SOLID` — A continuous line.
- `DASH` — Dashes.
- `DOT` — Dots.

#### ShapeKind

`enum ShapeKind` — The kind of a `DrawingShape` (ADR-0022).

- `LINE` — A straight line from the top left to the bottom right corner of the bounding box.
- `RECTANGLE` — A rectangle.
- `ROUND_RECTANGLE` — A rectangle with rounded corners.
- `ELLIPSE` — An ellipse (a circle for equal width and height).
- `FREEFORM` — A free path of `ShapePathStep`s.
- `TEXT_BOX` — A rectangle that holds paragraphs.

#### ShapePathCommand

`enum ShapePathCommand` — The command of a `ShapePathStep`.

- `MOVE_TO` — Starts a new sub path at the point.
- `LINE_TO` — A straight line to the point.
- `CUBIC_TO` — A cubic Bézier curve to the point with two control points.
- `CLOSE` — Closes the current sub path; the points are ignored.

#### ShapePathStep

`record ShapePathStep(ShapePathCommand command, Length x, Length y, Length x1, Length y1, Length x2, Length y2)` — One step of the path of a freeform. Coordinates are measured from the top left corner of the bounding box of the shape.

- `new ShapePathStep(ShapePathCommand command, Length x, Length y, Length x1, Length y1, Length x2, Length y2)` — Missing lengths are zero (C# `default`).
- `new ShapePathStep(ShapePathCommand command, Length x, Length y)` — A step without control points.
- `ShapePathCommand command()`
- `Length x()`
- `Length x1()`
- `Length x2()`
- `Length y()`
- `Length y1()`
- `Length y2()`

#### SheetPageSetup

`final class SheetPageSetup implements Cloneable` — How a worksheet prints: paper, orientation, scaling, margins, print area and repeated rows.

- `new SheetPageSetup()` — Creates an instance with default values.
- `static final PageMargins DEFAULT_MARGINS` — Excel's default margins: 0.75 in top and bottom, 0.7 in left and right.
- `Integer fitToPagesTall()` — Fits the print to this many pages tall, 0 meaning as many as needed; null with a width means 1.
- `Integer fitToPagesWide()` — Fits the print to this many pages wide; null prints at 100 %. With `fitToPagesTall()` 0 the sheet is one page wide and as many pages tall as it needs.
- `PageMargins margins()` — The page margins.
- `PageOrientation orientation()` — Portrait or landscape.
- `SheetPaperSize paperSize()` — The paper size.
- `String printArea()` — The printed range, such as `A1:F40`; null prints the used range.
- `SheetPageSetup.Rows repeatRows()` — The first and last 1-based row repeated at the top of every printed page; null means none.
- `SheetPageSetup withFitToPagesTall(Integer value)` — Returns a copy with `fitToPagesTall()` set.
- `SheetPageSetup withFitToPagesWide(Integer value)` — Returns a copy with `fitToPagesWide()` set.
- `SheetPageSetup withMargins(PageMargins value)` — Returns a copy with `margins()` set.
- `SheetPageSetup withOrientation(PageOrientation value)` — Returns a copy with `orientation()` set.
- `SheetPageSetup withPaperSize(SheetPaperSize value)` — Returns a copy with `paperSize()` set.
- `SheetPageSetup withPrintArea(String value)` — Returns a copy with `printArea()` set.
- `SheetPageSetup withRepeatRows(SheetPageSetup.Rows value)` — Returns a copy with `repeatRows()` set.

#### SheetPageSetup.Rows

`record Rows(int first, int last)` — A span of rows.

- `int first()`
- `int last()`

#### SheetPaperSize

`enum SheetPaperSize` — The paper a worksheet prints on.

- `A4` — A4 (210 × 297 mm).
- `LETTER` — US Letter (8.5 × 11 in).

#### TabStop

`record TabStop(Length position, TabStopAlignment alignment, TabStopLeader leader)` — A tab stop with position, alignment and optional leader.

- `new TabStop(Length position, TabStopAlignment alignment, TabStopLeader leader)` — Creates a tab stop.
- `new TabStop(Length position)` — A left tab stop without leader.
- `new TabStop(Length position, TabStopAlignment alignment)` — A tab stop without leader.
- `TabStopAlignment alignment()`
- `TabStopLeader leader()`
- `Length position()`

#### TabStopAlignment

`enum TabStopAlignment` — Alignment of a tab stop.

- `LEFT` — Text begins at the tab stop.
- `CENTER` — Text is centered on the tab stop.
- `RIGHT` — Text ends at the tab stop.
- `DECIMAL` — Decimal separator is placed at the tab stop.

#### TabStopLeader

`enum TabStopLeader` — Leader before a tab stop.

- `NONE` — No leader.
- `DOT` — Points.
- `HYPHEN` — Hyphens.
- `UNDERSCORE` — Underline.

#### TableBlock

`final class TableBlock extends Block implements Cloneable` — A table with rows and optional column widths.

- `new TableBlock(Collection<TableRow> rows)` — Creates a table from rows.
- `static final double MAX_WIDTH_PERCENT` — Internal API: the largest `widthPercent()`, Word's limit.
- `boolean autoFit()` — Distributes the columns by their content (Word's AutoFit to contents) when the table has neither `columnWidths()` nor `columnWidthPercents()`; ignored otherwise. DOCX writes Word's automatic layout, the PDF measures the cells, ODT reports it and writes equal columns. False, the default, gives equal columns.
- `ParagraphBorder border()` — Borders of the table (all grid lines); null means the default thin black grid (0.5 pt), `ParagraphBorder.NONE` means no borders.
- `Length cellPadding()` — Uniform cell padding; null means the default spacing.
- `Length cellPaddingHorizontal()` — Left and right padding of the cells; overrides `cellPadding()` on those sides.
- `Length cellPaddingVertical()` — Top and bottom padding of the cells; overrides `cellPadding()` on those sides.
- `List<Double> columnWidthPercents()` — Column widths in percent of the table width (Word's `w:tcW w:type="pct"`); null means none. When set, it replaces `columnWidths()`: the writers turn it into widths from the section's text width (times `widthPercent()`). Columns past the list share what is left of 100 percent equally; a full list that sums to less than 100 is stretched in proportion, as Word does.
- `List<Length> columnWidths()` — Optional column widths; null means automatic widths.
- `Length cornerRadius()` — Radius of the corners of the table outline (OF-B04); null means square corners. The PDF draws the background and the outer border of the table with rounded corners; DOCX and ODT have no rounded table corners and report the value.
- `boolean fixedColumnWidths()` — Keeps a full set of `columnWidths()` even when it is wider than the text area, so the table runs into the right margin (Word's fixed table layout, `w:tblLayout w:type="fixed"`). False, the default, shrinks such a table in proportion and, as Word's automatic layout, widens a column to its longest word.
- `Length leftIndent()` — Moves the table and its borders from the left margin (Word's table indent); negative moves it into the margin. Null means 0.
- `List<TableRow> rows()` — The rows of the table (header rows are marked).
- `TableStyle style()` — Reusable table style (phase Y, Y05). Its borders and cell padding apply where the table has no direct value; header and banded-row backgrounds are conditional formats.
- `Double widthPercent()` — Table width in percent of the available width, up to 600 as in Word (above 100 the table runs into the right margin); null means full width.
- `TableBlock withAutoFit(boolean value)` — Returns a copy with `autoFit()` set.
- `TableBlock withBorder(ParagraphBorder value)` — Returns a copy with `border()` set.
- `TableBlock withCellPadding(Length value)` — Returns a copy with `cellPadding()` set.
- `TableBlock withCellPaddingHorizontal(Length value)` — Returns a copy with `cellPaddingHorizontal()` set.
- `TableBlock withCellPaddingVertical(Length value)` — Returns a copy with `cellPaddingVertical()` set.
- `TableBlock withColumnWidthPercents(List<Double> value)` — Returns a copy with `columnWidthPercents()` set.
- `TableBlock withColumnWidths(List<Length> value)` — Returns a copy with `columnWidths()` set.
- `TableBlock withCornerRadius(Length value)` — Returns a copy with `cornerRadius()` set.
- `TableBlock withFixedColumnWidths(boolean value)` — Returns a copy with `fixedColumnWidths()` set.
- `TableBlock withLeftIndent(Length value)` — Returns a copy with `leftIndent()` set.
- `TableBlock withRows(Collection<TableRow> rows)` — Internal API: a copy with other rows and every other property kept (used by the tree rebuilds).
- `TableBlock withStyle(TableStyle value)` — Returns a copy with `style()` set.
- `TableBlock withWidthPercent(Double value)` — Returns a copy with `widthPercent()` set.

#### TableBuilder

`final class TableBuilder` — Fluent builder for a table.

- `TableBlock build()` — Creates the table.
- `TableBuilder columnWidths(Length... widths)` — Sets optional column widths.
- `TableBuilder header(String... cells)` — Adds a header row with the specified cell texts.
- `TableBuilder row(String... cells)` — Adds a data row with the specified cell texts.

#### TableCell

`final class TableCell implements Cloneable` — A table cell.

- `new TableCell(String text)` — Creates a cell with a paragraph from the specified text.
- `new TableCell(Block block)` — Creates a cell with exactly one block.
- `new TableCell(Collection<? extends Block> blocks)` — Creates a cell with several blocks.
- `static final int MAX_SPAN` — The largest column or row span (1000). The writers lay out a span cell by cell, so an unbounded span from a file kept them busy indefinitely; real tables stay far below (Word has at most 63 columns).
- `TextAlignment alignment()` — Horizontal alignment of the cell content.
- `Color background()` — Background color of the cell; null means none.
- `List<Block> blocks()` — The blocks of the cell.
- `ParagraphBorders borders()` — Custom cell borders; null means the table borders.
- `int columnSpan()` — Number of spanned columns (default 1, at most `MAX_SPAN`).
- `Length padding()` — Padding of the cell; null means the table spacing.
- `Length paddingHorizontal()` — Left and right padding of this cell; overrides `padding()` on those sides.
- `Length paddingVertical()` — Top and bottom padding of this cell; overrides `padding()` on those sides.
- `int rowSpan()` — Number of spanned rows (default 1, at most `MAX_SPAN`).
- `TableCellVerticalAlignment verticalAlignment()` — Vertical alignment of the cell content.
- `TableCell withAlignment(TextAlignment value)` — Returns a copy with `alignment()` set.
- `TableCell withBackground(Color value)` — Returns a copy with `background()` set.
- `TableCell withBlocks(Collection<? extends Block> blocks)` — Internal API: a copy with other blocks and every other property kept (used by the tree rebuilds).
- `TableCell withBorders(ParagraphBorders value)` — Returns a copy with `borders()` set.
- `TableCell withColumnSpan(int value)` — Returns a copy with `columnSpan()` set.
- `TableCell withPadding(Length value)` — Returns a copy with `padding()` set.
- `TableCell withPaddingHorizontal(Length value)` — Returns a copy with `paddingHorizontal()` set.
- `TableCell withPaddingVertical(Length value)` — Returns a copy with `paddingVertical()` set.
- `TableCell withRowSpan(int value)` — Returns a copy with `rowSpan()` set.
- `TableCell withVerticalAlignment(TableCellVerticalAlignment value)` — Returns a copy with `verticalAlignment()` set.

#### TableCellVerticalAlignment

`enum TableCellVerticalAlignment` — Vertical alignment of the content of a table cell.

- `TOP` — Top.
- `CENTER` — Centered.
- `BOTTOM` — Bottom.

#### TableOfContents

`final class TableOfContents extends Block implements Cloneable` — A table of contents (phase Z, Z04). The entries are the headings of the document up to `maxLevel()`; DOCX and ODT write a field so the application can fill in the page numbers, PDF renders the entries statically.

- `new TableOfContents()` — Creates an instance with default values.
- `List<Paragraph> entries()` — The entries as the source document showed them (the field's last result: entry text, page numbers, links to the headings). Null: a writer makes the entries from the headings.
- `int maxLevel()` — Deepest heading level that appears (1–6; default 3).
- `String title()` — Optional title above the entries.
- `TableOfContents withEntries(List<Paragraph> value)` — Returns a copy with `entries()` set.
- `TableOfContents withMaxLevel(int value)` — Returns a copy with `maxLevel()` set.
- `TableOfContents withTitle(String value)` — Returns a copy with `title()` set.

#### TableOfFigures

`final class TableOfFigures extends Block implements Cloneable` — A list of the captions of one label, for example "Figure" or "Table" (a table of figures). A caption is a paragraph with a `SEQ` field of the label (`Field`, for example `SEQ Figure \* ARABIC`); its text is the entry. DOCX writes a `TOC \c` field and ODT an illustration or table index, so the application fills in the page numbers; PDF renders the entries with page numbers and links.

- `new TableOfFigures()` — Creates an instance with default values.
- `String label()` — The label of the captions that are listed (default "Figure").
- `String title()` — Optional title above the entries.
- `TableOfFigures withLabel(String value)` — Returns a copy with `label()` set.
- `TableOfFigures withTitle(String value)` — Returns a copy with `title()` set.

#### TableRow

`final class TableRow implements Cloneable` — A table row.

- `new TableRow(Collection<TableCell> cells)` — Creates a row from cells.
- `new TableRow(TableCell... cells)` — Creates a row from individual cells.
- `List<TableCell> cells()` — The cells of the row.
- `Length height()` — Row height; null means automatic. As in Word, a minimum height is for the content (the cells' padding and the grid above the row come on top of it), an exact height (`TableRowHeightRule.EXACTLY`) includes both.
- `TableRowHeightRule heightRule()` — Rule for the row height.
- `boolean isHeader()` — Marks the row as a header row.
- `boolean keepTogether()` — Keeps the row on one page (Word's `w:cantSplit`, ODT's `fo:keep-together`): a row that does not fit at the bottom of a page moves whole to the next one. A row taller than a page is still split.
- `TableRow withCells(Collection<TableCell> cells)` — Internal API: a copy with other cells and every other property kept (used by the tree rebuilds).
- `TableRow withHeader(boolean value)` — Returns a copy with `isHeader()` set.
- `TableRow withHeight(Length value)` — Returns a copy with `height()` set.
- `TableRow withHeightRule(TableRowHeightRule value)` — Returns a copy with `heightRule()` set.
- `TableRow withKeepTogether(boolean value)` — Returns a copy with `keepTogether()` set.

#### TableRowHeightRule

`enum TableRowHeightRule` — Rule for the row height of a table.

- `AUTO` — Height from the content (default).
- `AT_LEAST` — Minimum height.
- `EXACTLY` — Fixed height.

#### TableStyle

`final class TableStyle implements Cloneable` — A reusable table style (phase Y, Y05): borders, cell padding, a header row background and a banded-row background. The direct values on `TableBlock` override the style.

- `new TableStyle(String name)` — Creates a table style.
- `Color bandBackground()` — Background of the banded (alternating) rows; null means none.
- `TableStyleArea bandRow()` — The conditional formatting of the banded (alternating) rows; null means none.
- `ParagraphBorder border()` — Borders of the grid; null means the default thin black grid (a border of style NONE removes it).
- `Length cellPadding()` — Cell padding; null means the default spacing.
- `TableStyleArea firstColumn()` — The conditional formatting of the first column; null means none.
- `Color firstColumnBackground()` — Background of the first column; null means none.
- `Color headerBackground()` — Background of the header rows; null means none.
- `TableStyleArea headerRow()` — The conditional formatting of the header rows; null means none.
- `TableStyleArea lastColumn()` — The conditional formatting of the last column; null means none.
- `Color lastColumnBackground()` — Background of the last column; null means none.
- `TableStyleArea lastRow()` — The conditional formatting of the last row; null means none.
- `Color lastRowBackground()` — Background of the last row; null means none.
- `String name()` — Style name; used as the DOCX style ID and the ODT style name.
- `TableStyle withBandBackground(Color value)` — Returns a copy with `bandBackground()` set.
- `TableStyle withBandRow(TableStyleArea value)` — Returns a copy with `bandRow()` set.
- `TableStyle withBorder(ParagraphBorder value)` — Returns a copy with `border()` set.
- `TableStyle withCellPadding(Length value)` — Returns a copy with `cellPadding()` set.
- `TableStyle withFirstColumn(TableStyleArea value)` — Returns a copy with `firstColumn()` set.
- `TableStyle withFirstColumnBackground(Color value)` — Returns a copy with `firstColumnBackground()` set.
- `TableStyle withHeaderBackground(Color value)` — Returns a copy with `headerBackground()` set.
- `TableStyle withHeaderRow(TableStyleArea value)` — Returns a copy with `headerRow()` set.
- `TableStyle withLastColumn(TableStyleArea value)` — Returns a copy with `lastColumn()` set.
- `TableStyle withLastColumnBackground(Color value)` — Returns a copy with `lastColumnBackground()` set.
- `TableStyle withLastRow(TableStyleArea value)` — Returns a copy with `lastRow()` set.
- `TableStyle withLastRowBackground(Color value)` — Returns a copy with `lastRowBackground()` set.

#### TableStyleArea

`final class TableStyleArea implements Cloneable` — The conditional formatting of a table area (a header row, a banded row, the first or last column, the last row). A table style can define an area per `TableStyle`; the direct values of the table and the cells win.

- `new TableStyleArea()` — Creates an instance with default values.
- `Boolean bold()` — Bold text; null means unchanged.
- `ParagraphBorder border()` — The border of the cells in the area; null means no border.
- `Boolean italic()` — Italic text; null means unchanged.
- `Color textColor()` — The text color; null means unchanged.
- `TableStyleArea withBold(Boolean value)` — Returns a copy with `bold()` set.
- `TableStyleArea withBorder(ParagraphBorder value)` — Returns a copy with `border()` set.
- `TableStyleArea withItalic(Boolean value)` — Returns a copy with `italic()` set.
- `TableStyleArea withTextColor(Color value)` — Returns a copy with `textColor()` set.

#### TemplateContent

`final class TemplateContent` — Format-neutral content that is bound to a template placeholder when writing: either `TemplateContentKind.INLINE` (within a paragraph) or `TemplateContentKind.BLOCK` (its own paragraph area); the other collection is empty. The content is an immutable snapshot; the writers apply it in the placeholder's style.

- `List<Block> blocks()` — The block content for `TemplateContentKind.BLOCK`, otherwise empty.
- `static TemplateContent fromBlock(Block block)` — Creates block content from exactly one element.
- `static TemplateContent fromBlocks(Collection<? extends Block> blocks)` — Creates block content from several elements (also empty).
- `static TemplateContent fromInline(Inline inline)` — Creates inline content from exactly one element.
- `static TemplateContent fromInlines(Collection<? extends Inline> inlines)` — Creates inline content from several elements (also empty).
- `List<Inline> inlines()` — The inline content for `TemplateContentKind.INLINE`, otherwise empty.
- `TemplateContentKind kind()` — The kind of content.

#### TemplateContentKind

`enum TemplateContentKind` — Kind of content that is bound to a template placeholder. The kind decides whether the placeholder is replaced within the surrounding paragraph (inline) or receives its own area (block).

- `INLINE` — Inline content such as text or a page number field; the surrounding paragraph remains.
- `BLOCK` — Block content such as paragraphs, headings, lists, tables, images or page breaks.

#### TemplatePlaceholderType

`enum TemplatePlaceholderType` — The expected value of a typed template placeholder.

- `TEXT` — Plain text.
- `DATE` — An ISO date (yyyy-MM-dd) or a date field with a value.
- `NUMBER` — An invariant decimal number.
- `IMAGE` — A single image block.
- `FIELD` — A single field inline.

#### TemplateRegionRow

`final class TemplateRegionRow` — A repeated-region row and its per-row nested data sets.

- `new TemplateRegionRow(Map<String, String> values)` — Creates a row without nested data sets.
- `new TemplateRegionRow(Map<String, String> values, Map<String, ? extends List<TemplateRegionRow>> regions)` — Creates a row; nested lists are snapshotted and the values are checked when writing.
- `Map<String, List<TemplateRegionRow>> regions()` — Per-row data sets for nested regions; names are case-sensitive.
- `Map<String, String> values()` — Field values for this row.

#### TextAlignment

`enum TextAlignment` — Horizontal alignment of a paragraph.

- `LEFT` — Left-aligned (default).
- `CENTER` — Centered.
- `RIGHT` — Right-aligned.
- `JUSTIFY` — Justified.

#### TextBaseline

`enum TextBaseline` — Vertical position of a text run (superscript or subscript).

- `NORMAL` — Normal baseline.
- `SUPERSCRIPT` — Superscript.
- `SUBSCRIPT` — Subscript.

#### TextEffects

`record TextEffects(int bits)` — Visual effects of the glyphs; a set of flags (C# `[Flags] enum`). Combine with `or`.

- `static final TextEffects NONE` — No effect; switches inherited effects off.
- `static final TextEffects OUTLINE` — Only the outline of the glyphs is drawn.
- `static final TextEffects SHADOW` — A shadow behind the text.
- `static final TextEffects EMBOSS` — Raised letters (relief).
- `static final TextEffects ENGRAVE` — Pressed-in letters (engraved).
- `int bits()`
- `boolean has(TextEffects flag)` — Whether all flags of `flag` are set (C# `HasFlag`).
- `TextEffects or(TextEffects other)` — The combination of both effect sets.

#### TextMatch

`record TextMatch(int sectionIndex, Block block, TextRun run, int index, int length, String text)` — A found occurrence of a search text (phase AH).

- `Block block()`
- `int index()`
- `int length()`
- `TextRun run()`
- `int sectionIndex()`
- `String text()`

#### TextQuery

`final class TextQuery implements Cloneable` — The criteria of a search in the document model (phase AH). The search runs over the text of the text runs; a text that is spread over several runs is not found.

- `new TextQuery(String text)` — Creates a search query.
- `boolean isRegex()` — Whether `text()` is a regular expression (default: no).
- `boolean matchCase()` — Whether the search distinguishes upper and lower case (default: no).
- `String text()` — The search text; with `isRegex()` a regular expression (Java syntax, which differs from .NET in details).
- `boolean wholeWord()` — Whether only whole words match (default: no).
- `TextQuery withMatchCase(boolean value)` — Returns a copy with `matchCase()` set.
- `TextQuery withRegex(boolean value)` — Returns a copy with `isRegex()` set.
- `TextQuery withWholeWord(boolean value)` — Returns a copy with `wholeWord()` set.

#### TextRun

`final class TextRun extends Inline implements Cloneable` — A text run with optional formatting.

- `new TextRun(String text)` — Creates a text run.
- `Boolean allCaps()` — All letters as uppercase; `null` means "not set".
- `Color background()` — Background color behind the text (shading).
- `TextBaseline baseline()` — Vertical position (superscript or subscript); `null` means "not set", NORMAL switches an inherited one off.
- `Boolean bold()` — Bold. `null` means "not set", so a style provides the value; `false` switches an inherited bold off.
- `ParagraphBorder border()` — Border around the run (character border); null means none.
- `Length characterSpacing()` — Additional character spacing (positive = wider, negative = tighter).
- `String characterStyleName()` — The name of the character style (see `CharacterStyle`); null means no style. The formatting of the run itself takes precedence over the style.
- `Color color()` — Text color; null means the document default.
- `String eastAsianFontFamily()` — The font for East Asian characters (Han, kana, Hangul, CJK punctuation and full-width forms); null means `DocumentDefaults.eastAsianFontFamily()`, then `fontFamily()`. DOCX writes it as `w:rFonts/@w:eastAsia`, ODT as `style:font-name-asian`; the PDF draws those characters with it.
- `TextEffects effects()` — Text effects (outline, shadow, relief); `null` means "not set", NONE switches them off. DOCX and ODT write them, the PDF does not draw them.
- `String fontFamily()` — Font family; null means the document default.
- `Length fontSize()` — Font size; null means the document default.
- `Boolean hidden()` — Hidden text; `null` means "not set".
- `Color highlight()` — Text highlighter color (highlight).
- `Double horizontalScaling()` — Horizontal scaling in per cent (100 = normal).
- `boolean isUnderlined()` — Whether the run is underlined: an underline style other than `TextUnderlineStyle.NONE` or, when no style is set, the `underline()` shorthand.
- `Boolean italic()` — Italic; `null` means "not set".
- `Length kerning()` — Minimum font size from which kerning is applied; null means no specification.
- `Length position()` — Baseline shift (positive = up).
- `Boolean smallCaps()` — Small capitals; `null` means "not set".
- `TextStrikethrough strikethrough()` — Strikethrough (single or double); `null` means "not set", NONE switches an inherited one off.
- `String text()` — The text content.
- `Boolean underline()` — Single underline; `null` means "not set". Corresponds to `underlineStyle()` = SINGLE.
- `Color underlineColor()` — Underline color; null means the text color.
- `TextUnderlineStyle underlineStyle()` — Underline style; `null` means "not set", NONE switches an inherited underline off. Overrides `underline()` when not null.
- `TextRun withAllCaps(Boolean value)` — Returns a copy with `allCaps()` set.
- `TextRun withBackground(Color value)` — Returns a copy with `background()` set.
- `TextRun withBaseline(TextBaseline value)` — Returns a copy with `baseline()` set.
- `TextRun withBold(Boolean value)` — Returns a copy with `bold()` set.
- `TextRun withBorder(ParagraphBorder value)` — Returns a copy with `border()` set.
- `TextRun withCharacterSpacing(Length value)` — Returns a copy with `characterSpacing()` set.
- `TextRun withCharacterStyleName(String value)` — Returns a copy with `characterStyleName()` set.
- `TextRun withColor(Color value)` — Returns a copy with `color()` set.
- `TextRun withEastAsianFontFamily(String value)` — Returns a copy with `eastAsianFontFamily()` set.
- `TextRun withEffects(TextEffects value)` — Returns a copy with `effects()` set.
- `TextRun withFontFamily(String value)` — Returns a copy with `fontFamily()` set.
- `TextRun withFontSize(Length value)` — Returns a copy with `fontSize()` set.
- `TextRun withHidden(Boolean value)` — Returns a copy with `hidden()` set.
- `TextRun withHighlight(Color value)` — Returns a copy with `highlight()` set.
- `TextRun withHorizontalScaling(Double value)` — Returns a copy with `horizontalScaling()` set.
- `TextRun withItalic(Boolean value)` — Returns a copy with `italic()` set.
- `TextRun withKerning(Length value)` — Returns a copy with `kerning()` set.
- `TextRun withPosition(Length value)` — Returns a copy with `position()` set.
- `TextRun withSmallCaps(Boolean value)` — Returns a copy with `smallCaps()` set.
- `TextRun withStrikethrough(TextStrikethrough value)` — Returns a copy with `strikethrough()` set.
- `TextRun withTextAndFontFamily(String text, String fontFamily)` — A copy of the run with other text and font family, all other formatting kept. Internal API.
- `TextRun withUnderline(Boolean value)` — Returns a copy with `underline()` set.
- `TextRun withUnderlineColor(Color value)` — Returns a copy with `underlineColor()` set.
- `TextRun withUnderlineStyle(TextUnderlineStyle value)` — Returns a copy with `underlineStyle()` set.

#### TextStrikethrough

`enum TextStrikethrough` — Strikethrough of a text run.

- `NONE` — No strikethrough.
- `SINGLE` — Single strikethrough.
- `DOUBLE` — Double strikethrough.

#### TextUnderlineStyle

`enum TextUnderlineStyle` — Underline style of a text run.

- `NONE` — No underline.
- `SINGLE` — Single solid line.
- `DOUBLE` — Double line.
- `DOTTED` — Dotted line.
- `DASHED` — Dashed line.
- `WAVE` — Wavy line.

#### TrackedChange

`final class TrackedChange extends Inline implements Cloneable` — The start of a tracked change (ADR-0027). The inlines up to the `TrackedChangeEnd` with the same `id()` were inserted or deleted by `author()`; the range may run across paragraphs.

- `new TrackedChange(int id, TrackedChangeKind kind, String author)` — Creates the start of a tracked change.
- `String author()` — The author's name.
- `OffsetDateTime date()` — When the change was made (default: unknown).
- `int id()` — The id that ties the start to its `TrackedChangeEnd`.
- `TrackedChangeKind kind()` — Whether the text was inserted or deleted.
- `TrackedChange withDate(OffsetDateTime value)` — Returns a copy with `date()` set.

#### TrackedChangeEnd

`final class TrackedChangeEnd extends Inline` — The end of a tracked change; the `TrackedChange` with the same id marks the start (ADR-0027).

- `new TrackedChangeEnd(int id)` — Creates the end of a tracked change.
- `int id()` — The id of the change that starts the range.

#### TrackedChangeKind

`enum TrackedChangeKind` — What a tracked change did to the text between its markers (ADR-0027).

- `INSERTION` — The text was inserted.
- `DELETION` — The text was deleted; it is still in the document until the change is accepted.

#### Typography

`final class Typography` — Central typography baseline used by all writers. Changes here affect all formats the same way.

- `static final double LINE_HEIGHT_FACTOR` — Line height relative to the font size for the PDF default fonts (WinAnsi). Default fonts have no font file with layout metrics and therefore use the usual factor 1.2. Embedded TrueType fonts compute with the metrics of the font file itself (ascender + descender + line gap from `hhea`); that matches Word and LibreOffice.
- `static final Length PARAGRAPH_SPACE_AFTER` — Default spacing after a paragraph when `ParagraphStyle.spaceAfter()` is `null` (not set). List items (except the last paragraph of a list), table cells and headers/footers are compact and receive 0.
- `static final Length SPACE_BEFORE_REDUCTION_AT_SECTION_START` — Obsolete: the amount by which Word in an older compatibility mode reduced the space before of the first paragraph after a section break. Reglet no longer applies this reduction.
- `static final Length TABLE_CELL_PADDING_HORIZONTAL` — Padding of a table cell left and right (Word default 108 twips).
- `static final Length TABLE_BORDER_WIDTH` — Line width of the table borders (black, outer and inner).
- `static final Length TABLE_CELL_PADDING_VERTICAL` — Padding of a table cell top and bottom.
- `static final Length HEADER_FOOTER_DISTANCE` — Distance of the header/footer from the sheet edge (Word default 0.5 inch). The area lies within the page margin; the body still begins at the page margin.
- `static final Length HEADING_SPACE_BEFORE` — Space before a heading.
- `static final Length HEADING_SPACE_AFTER` — Space after a heading.
- `static Length headingSize(HeadingLevel level)` — Font size of a heading of the specified level (1–6).

#### UnsupportedContentBehavior

`enum UnsupportedContentBehavior` — Behavior for unsupported features.

- `WARN` — Collect a warning and omit the feature (default).
- `FAIL` — Throw an error.

#### UnsupportedFeatureException

`final class UnsupportedFeatureException extends UnsupportedOperationException implements RegletError` — A feature cannot be rendered in the target format (or in version 1).

- `new UnsupportedFeatureException(String message)` — Creates the exception with a message.
- `new UnsupportedFeatureException(String message, Throwable cause)` — Creates the exception with a message and a cause.

#### ValidationIssue

`record ValidationIssue(ValidationSeverity severity, String part, Integer line, String message)` — One finding of the document validator.

- `new ValidationIssue(ValidationSeverity severity, String part, Integer line, String message)`
- `Integer line()`
- `String message()`
- `String part()`
- `ValidationSeverity severity()`

#### ValidationSeverity

`enum ValidationSeverity` — How serious a validation finding is.

- `WARNING` — The file opens, but something may be lost or need a newer program (for example Office 2010 or later).
- `ERROR` — A program may refuse the file or offer to repair it.

#### VerticalAnchor

`enum VerticalAnchor` — What the vertical position of a floating image or shape counts from.

- `PARAGRAPH` — The top of the anchor paragraph (the default).
- `PAGE` — The top edge of the page.
- `MARGIN` — The top page margin.
- `LINE` — The anchor line; the PDF writer places a block-level object like `PARAGRAPH`.

#### VerticalFloatAlignment

`enum VerticalFloatAlignment` — A vertical alignment of a floating object within its `VerticalAnchor`, instead of an offset.

- `TOP` — At the top edge.
- `CENTER` — Centred.
- `BOTTOM` — At the bottom edge.

#### Watermark

`final class Watermark implements Cloneable` — A text-based watermark that is placed behind the page content (phase S).

- `new Watermark(String text)` — Creates a watermark with the specified text.
- `Color color()` — Watermark color. Default is a medium gray.
- `Length fontSize()` — Font size of the watermark. Default is 48 points.
- `double opacity()` — Opacity between 0 (invisible) and 1 (opaque). Default is 0.1.
- `double rotation()` — Rotation in degrees (counterclockwise), e.g. 45 for a diagonal. Default is 45.
- `String text()` — The displayed text.
- `Watermark withColor(Color value)` — Returns a copy with `color()` set.
- `Watermark withFontSize(Length value)` — Returns a copy with `fontSize()` set.
- `Watermark withOpacity(double value)` — Returns a copy with `opacity()` set.
- `Watermark withRotation(double value)` — Returns a copy with `rotation()` set.

#### Workbook

`final class Workbook` — A spreadsheet workbook (ADR-0043): named worksheets in a fixed order. Unlike the document model it is filled step by step; `XlsxWorkbookWriter` (module reglet-xlsx) writes it.

- `new Workbook()` — Creates an empty workbook.
- `Worksheet addReadWorksheet(String name)` — Internal API: adds a sheet read from a file as it is named there, without the name rules.
- `Worksheet addWorksheet(String name)` — Adds a worksheet at the end.
- `static boolean isValidSheetName(String name)` — Whether Excel accepts the name for a sheet: 1 to 31 characters, none of `[ ] : * ? / \`, not starting or ending with an apostrophe, no control characters.
- `Worksheet worksheet(String name)` — The worksheet with this name, ignoring case.
- `List<Worksheet> worksheets()` — The worksheets in the order they were added.

#### Worksheet

`final class Worksheet` — A worksheet: addressed cells, merged ranges, column widths, row heights, images and the page setup.

- `WorksheetCell cell(String reference)` — The cell at an A1 reference such as `B3`; it is created when it does not exist yet.
- `WorksheetCell cell(int row, int column)` — The cell at a 1-based row and column; it is created when it does not exist yet.
- `Collection<WorksheetCell> cells()` — The cells that exist, by row and then column.
- `Map<Integer, Double> columnWidths()` — Column widths as Excel shows them (characters of the default font's digit width), by 1-based column; a column without one has the default width (8.43). Modifiable.
- `WorksheetCell find(int row, int column)` — Internal API: the cell if it exists, without creating it.
- `List<WorksheetImage> images()` — Images anchored at cells. Modifiable.
- `void merge(String range)` — Merges a range such as `A1:C1`; the top-left cell keeps the value.
- `List<CellRange> mergedRanges()` — Merged ranges, in the order they were merged.
- `String name()` — The sheet name.
- `SheetPageSetup pageSetup()` — Paper, orientation, scaling, margins, print area and repeated rows.
- `Map<Integer, Double> rowHeights()` — Row heights in points, by 1-based row; a row without one is as high as its content. Modifiable.
- `void setOutsideBorder(String range, CellBorderLine line)` — Draws a border around a range: the outer side of each edge cell gets the line.
- `void setPageSetup(SheetPageSetup value)` — Replaces the page setup.
- `void setStyle(String range, UnaryOperator<CellStyle> change)` — Changes the style of every cell in a range such as `A1:D4` (creating the cells).
- `Workbook workbook()` — Internal API: the workbook the sheet belongs to (for references to other sheets).

#### WorksheetCell

`final class WorksheetCell` — A cell of a worksheet: a value or a formula, and a style.

- `int column()` — The 1-based column.
- `double evaluate()` — Calculates the cell (ADR-0046): the formula when there is one, otherwise the value as a number. The formula may use numbers, cell references (also `Sheet2!B3` and `'My sheet'!$B$3`), `SUM` and `PRODUCT`, `+ - * / ^`, a sign, `%` and parentheses; an empty cell counts as 0. Meant for checking a workbook in tests.
- `String formattedText()` — The value as Excel shows it with the cell's number format, in the default locale.
- `String formattedText(Locale locale)` — The value as Excel shows it with the cell's number format (Excel's TEXT of the value) in the locale.
- `String formula()` — A formula without the leading `=`, such as `SUM(A1:A3)`; null means none.
- `boolean isTooLong()` — Internal API: whether the value is a text longer than Excel's 32,767 characters (possible only for read cells).
- `String reference()` — The A1 reference, such as `B3`.
- `int row()` — The 1-based row.
- `void setFormula(String value)` — Sets a formula (a leading `=` is dropped) and clears the value.
- `void setFormulaResult(String formula, Object cached)` — Internal API: sets the formula and the value Excel cached for it (used by the reader).
- `void setReadValue(Object value)` — Internal API: sets a value read from a file, also a text longer than Excel's limit (used by the reader).
- `void setStyle(CellStyle value)` — Replaces the style.
- `void setValue(Object value)` — Sets the value and clears the formula.
- `Worksheet sheet()` — Internal API: the sheet the cell belongs to.
- `CellStyle style()` — The style; `CellStyle.DEFAULT` means none.
- `Object value()` — The value: null, a `String`, `RichText`, a number (stored as `Double`), a `LocalDateTime` (a `LocalDate` becomes one) or a `Boolean`. A read formula cell carries the value Excel cached, if any.

#### WorksheetImage

`final class WorksheetImage implements Cloneable` — A PNG or JPEG image whose top-left corner sits in a cell (Excel's one-cell anchor).

- `new WorksheetImage(byte[] data, int row, int column)` — Creates an image anchored at a 1-based row and column; the bytes are copied.
- `String alternativeText()` — Alternative text; null means none.
- `int column()` — The 1-based column of the anchor cell.
- `byte[] data()` — A copy of the image bytes.
- `Integer heightPixels()` — The shown height in pixels; null keeps the image's own height.
- `ImageInfo info()` — The format and pixel size read from the bytes.
- `byte[] rawData()` — Internal API: the image bytes without a copy; do not modify.
- `int row()` — The 1-based row of the anchor cell.
- `Integer widthPixels()` — The shown width in pixels; null keeps the image's own width.
- `WorksheetImage withAlternativeText(String value)` — Returns a copy with `alternativeText()` set.
- `WorksheetImage withHeightPixels(Integer value)` — Returns a copy with `heightPixels()` set.
- `WorksheetImage withWidthPixels(Integer value)` — Returns a copy with `widthPixels()` set.

#### WriteMetrics

`final class WriteMetrics implements Cloneable` — Optional metrics of a write operation. They are only filled if `WriteOptions.collectMetrics()` is enabled.

- `new WriteMetrics()` — Creates an instance with default values.
- `long bytes()` — Bytes written to the target.
- `Duration duration()` — Duration of the write operation (build and transfer).
- `Integer pages()` — Page count if the format knows it (PDF). DOCX and ODT flow freely and report `null`.
- `WriteMetrics withBytes(long value)` — Returns a copy with `bytes()` set.
- `WriteMetrics withDuration(Duration value)` — Returns a copy with `duration()` set.
- `WriteMetrics withPages(Integer value)` — Returns a copy with `pages()` set.

#### WriteOptions

`abstract class WriteOptions<T extends WriteOptions<T>> implements Cloneable` — Base class for format-specific writer options. Concrete options remain optional; if none is passed, the respective writer's defaults apply. The withers return the concrete options type.

- `new WriteOptions()` — Creates options with default values.
- `boolean collectMetrics()` — Whether `WriteResult.metrics()` (duration, pages, bytes) is collected. Default is `false`.
- `protected T copy()` — A shallow copy for the withers of this class and its subclasses.
- `InvalidXmlCharacterBehavior invalidXmlCharacters()` — Behavior for characters that XML 1.0 does not allow (DOCX/ODT). Default is `InvalidXmlCharacterBehavior.REPLACE`.
- `ResourceLimits limits()` — Configurable resource and document limits.
- `Consumer<WriteProgress> progress()` — Optional progress receiver (phase AE, AE01); the writers report the completed sections ("section"). The PDF writer also reports every page as it starts ("page", with the page count of the previous layout pass as total, 0 while unknown; a document with a table of contents or page count is laid out twice and counts again), and paged HTML every page it paints ("html page").
- `boolean streamNonSeekableOutput()` — Whether a non-seekable target is written directly instead of building the output completely in memory. Benefit: no complete intermediate buffer (important for large documents). If the build aborts, already-written data can remain in the target. Default is `false`.
- `UnsupportedContentBehavior unsupportedContent()` — Behavior for unsupported features. Default is `UnsupportedContentBehavior.WARN`.
- `T withCollectMetrics(boolean value)` — Returns a copy with `collectMetrics()` set.
- `T withInvalidXmlCharacters(InvalidXmlCharacterBehavior value)` — Returns a copy with `invalidXmlCharacters()` set.
- `T withLimits(ResourceLimits value)` — Returns a copy with `limits()` set.
- `T withProgress(Consumer<WriteProgress> value)` — Returns a copy with `progress()` set (`null` for none).
- `T withStreamNonSeekableOutput(boolean value)` — Returns a copy with `streamNonSeekableOutput()` set.
- `T withUnsupportedContent(UnsupportedContentBehavior value)` — Returns a copy with `unsupportedContent()` set.

#### WriteProgress

`record WriteProgress(String step, int completed, int total)` — Progress of a write operation (phase AE, AE01).

- `int completed()`
- `String step()`
- `int total()`

#### WriteResult

`final class WriteResult implements Cloneable` — Result of a write operation with the collected warnings.

- `new WriteResult(Collection<WriteWarning> warnings)` — Creates a result from a snapshot of the warnings.
- `static final WriteResult EMPTY` — Result without warnings.
- `boolean hasWarnings()` — True if at least one warning was collected.
- `WriteMetrics metrics()` — Optional metrics; `null` if `WriteOptions.collectMetrics()` is not set.
- `List<WriteWarning> warnings()` — Immutable snapshot of the warnings.
- `WriteResult withMetrics(WriteMetrics value)` — Returns a copy with `metrics()` set.

#### WriteWarning

`record WriteWarning(String message)` — A warning that arose when writing.

- `String message()`

## reglet-docx

### com.maganati.reglet.docx

#### DocxDocumentReader

`final class DocxDocumentReader implements DocumentFormatReader` — Reads a DOCX package (subset) into the content model: paragraphs, headings, text with formatting, lists, tables, page breaks, fields, sections (page size/margins/orientation) and metadata from core/settings. Layout is not preserved; unmappable content is reported instead of dropped silently.

- `new DocxDocumentReader()` — Creates the reader.
- `ReadResult read(InputStream input) throws IOException`
- `ReadResult read(InputStream input, DocxReadOptions options) throws IOException` — Reads a DOCX from the stream; an encrypted document is opened with the password of `options` (OF-E01). The stream stays open.

#### DocxDocumentWriter

`final class DocxDocumentWriter implements DocumentFormatWriter` — Writes a `PortableDocument` as DOCX directly according to ECMA-376 (OPC package with WordprocessingML). Uses only the Java platform.

- `new DocxDocumentWriter()` — Creates the writer.
- `WriteResult write(PortableDocument document, OutputStream output) throws IOException`
- `WriteResult write(PortableDocument document, OutputStream output, DocxWriteOptions options) throws IOException` — Writes the document as DOCX to the stream; the stream stays open.

#### DocxEncryptionOptions

`final class DocxEncryptionOptions implements Cloneable` — The ECMA-376 agile encryption of a DOCX (OF-E01). The package is encrypted with AES-256-CBC and a password-derived key (SHA-512, iterated); the result is a compound file that Word and LibreOffice open with the password.

- `new DocxEncryptionOptions(String password)` — Creates the options with the password that protects the document.
- `String password()` — The password that opens the document.
- `int spinCount()` — The number of hash iterations of the key derivation. Default is 100000, the value Word writes.
- `DocxEncryptionOptions withSpinCount(int value)` — Returns a copy with `spinCount()` set.

#### DocxFlatOpc

`final class DocxFlatOpc` — Flat OPC (ADR-0053 phase 2): a DOCX package as one XML file, as Word saves a "Word XML Document" (`.xml`). Each part is a `pkg:part` with its name and content type, XML parts inline (`pkg:xmlData`), the others in Base64 (`pkg:binaryData`). The conversion keeps every part as it is, without going through the model.

- `static void fromDocx(InputStream docx, OutputStream flat) throws IOException` — Converts a DOCX package into a Flat OPC file.
- `static void toDocx(InputStream flat, OutputStream docx) throws IOException` — Converts a Flat OPC file into a DOCX package.

#### DocxProtection

`enum DocxProtection` — Editing protection of a DOCX document (phase AD, AD03), stored in `settings.xml` as `w:documentProtection`. This is protection without encryption; the user can remove it.

- `NONE` — Leave any existing protection unchanged; add none to a new document.
- `REMOVE` — Remove an existing protection.
- `READ_ONLY` — Read-only: editing is blocked.
- `COMMENTS` — Only comments may be added.
- `TRACKED_CHANGES` — Only tracked changes are allowed.
- `FORMS` — Only form fields may be filled.

#### DocxReadOptions

`final class DocxReadOptions implements Cloneable` — Options for the DOCX reader.

- `new DocxReadOptions()` — Creates options with default values.
- `static final DocxReadOptions DEFAULT` — Default options.
- `boolean keepMacros()` — Keeps the VBA project of a macro-enabled document in `DocumentMetadata.macroProject()` (ADR-0028). Off by default: the project is dropped and reported. It is never executed either way.
- `String password()` — The password of an encrypted DOCX (OF-E01). A document without encryption ignores it.
- `DocxReadOptions withKeepMacros(boolean value)` — Returns a copy with `keepMacros()` set.
- `DocxReadOptions withPassword(String value)` — Returns a copy with `password()` set.

#### DocxSignatureInfo

`record DocxSignatureInfo(X509Certificate certificate, List<String> signedParts, boolean isValid, Boolean isTrusted, List<String> chainProblems, List<String> problems)` — The result of reading one signature of a DOCX package (OF-E02).

- `new DocxSignatureInfo(X509Certificate certificate, List<String> signedParts, boolean isValid, Boolean isTrusted, List<String> chainProblems, List<String> problems)` — Copies the lists.
- `X509Certificate certificate()`
- `List<String> chainProblems()`
- `Boolean isTrusted()`
- `boolean isValid()`
- `List<String> problems()`
- `List<String> signedParts()`
- `String subject()` — The subject of the certificate, for display.

#### DocxSignatureOptions

`final class DocxSignatureOptions implements Cloneable` — The digital signature of a DOCX package (OF-E02): an OPC signature part with an XML signature (XMLDSig) over the parts of the package. Java keeps the certificate and its private key apart (C# `X509Certificate2` holds both).

- `new DocxSignatureOptions(X509Certificate certificate, PrivateKey privateKey)` — Creates the options with the certificate of the signer and its RSA private key.
- `List<X509Certificate> additionalCertificates()` — Further certificates of the chain that are embedded in the signature.
- `X509Certificate certificate()` — The certificate of the signer.
- `List<String> parts()` — The parts to sign; null signs every part of the package except the signature parts. A part name is written with a leading slash (`/word/document.xml`).
- `PrivateKey privateKey()` — The private key of the signer (it must be an RSA key).
- `DocxSignatureOptions withAdditionalCertificates(List<X509Certificate> value)` — Returns a copy with `additionalCertificates()` set.
- `DocxSignatureOptions withParts(List<String> value)` — Returns a copy with `parts()` set.

#### DocxSignatureReadOptions

`final class DocxSignatureReadOptions implements Cloneable` — The trust settings for reading a DOCX signature (OF-E02).

- `new DocxSignatureReadOptions()` — Creates options with default values.
- `static final DocxSignatureReadOptions DEFAULT` — Default options: the signature is verified, the certificate chain is not evaluated.
- `boolean checkRevocation()` — Whether the chain check asks for revocation (C# `X509RevocationMode.Online`). Off by default, because the library never calls the network; a caller that turns it on accepts the network access.
- `String password()` — The password of an encrypted DOCX (as Word writes it, Agile Encryption): its signatures are read from the decrypted package. Null for a package that is not encrypted; an encrypted one without it is refused.
- `List<X509Certificate> trustedRoots()` — The trusted root certificates. Without them the cryptographic signature is checked, but a certificate is not judged trusted; with them the chain is built against exactly these roots.
- `DocxSignatureReadOptions withCheckRevocation(boolean value)` — Returns a copy with `checkRevocation()` set.
- `DocxSignatureReadOptions withPassword(String value)` — Returns a copy with `password()` set.
- `DocxSignatureReadOptions withTrustedRoots(List<X509Certificate> value)` — Returns a copy with `trustedRoots()` set.

#### DocxSignatureReader

`final class DocxSignatureReader` — Reads and verifies the digital signatures of a DOCX package (OF-E02): the signature parts (`_xmlsignatures/sig*.xml`), their XML signature over the parts of the package and the signed properties.

- `static List<DocxSignatureInfo> read(InputStream input) throws IOException` — Reads the signatures of a package. A package without a signature yields an empty list; a signature that does not verify is returned with `DocxSignatureInfo.isValid()` false and the reasons in `DocxSignatureInfo.problems()`. Input and total decompressed package data are subject to the reader limits.
- `static List<DocxSignatureInfo> read(InputStream input, DocxSignatureReadOptions options) throws IOException` — Reads the signatures and also evaluates the certificate chain against the trusted roots of `options`.
- `static List<DocxSignatureInfo> read(byte[] pkg) throws IOException` — Reads the signatures of a package from its bytes.
- `static List<DocxSignatureInfo> read(byte[] pkg, DocxSignatureReadOptions options) throws IOException` — Reads the signatures and evaluates the certificate chain.

#### DocxWriteOptions

`final class DocxWriteOptions extends WriteOptions<DocxWriteOptions>` — Options for the DOCX writer. Deliberately kept small and optional.

- `new DocxWriteOptions()` — Creates options with default values.
- `static final DocxWriteOptions DEFAULT` — Default options.
- `boolean autoHyphenation()` — Enables the automatic hyphenation of Word (phase AJ, BJ01): the document is written with `w:autoHyphenation`. The library itself does not hyphenate the text of a DOCX.
- `Collection<String> editableRanges()` — Names of bookmark ranges that stay editable for everyone while `protection()` is on (`w:permStart`/`w:permEnd`). A name without a bookmark range is reported and ignored.
- `FontCollection embeddedFonts()` — Fonts to embed in the file (`.odttf` with `w:embedTrueTypeFonts`). Fonts whose licence forbids embedding are skipped and reported. Not applied to a document that adopts a source package.
- `DocxEncryptionOptions encryption()` — Optional encryption of the package (OF-E01): the DOCX is wrapped in an ECMA-376 agile encrypted container and opens with the password only.
- `boolean flatOpc()` — Writes the package as one XML file (Flat OPC, Word's "Word XML Document", `.xml`; ADR-0053) instead of a ZIP package. Cannot be combined with `encryption()` or `signature()`.
- `Length hyphenationZone()` — The distance between the word and the hyphen (phase AJ, BJ01); the default is the Word default of 0.25 inch. Only used with `autoHyphenation()`.
- `DocxProtection protection()` — Editing protection written as `w:documentProtection` (phase AD, AD03). This is protection without encryption. `DocxProtection.NONE` leaves an existing protection from a read source unchanged; `DocxProtection.REMOVE` removes it.
- `String protectionPassword()` — Optional password of the editing protection (phase AD, AD03). The password is stored as a salted hash, never in clear text.
- `DocxSignatureOptions signature()` — Optional digital signature (OF-E02): the finished package gets an OPC signature part. With `encryption()` the signature is added before the package is encrypted.
- `DocumentTemplate template()` — Optional DOCX template. If set, the template's package is adopted, `word/document.xml` is patched and the placeholders are bound; styles of the template are preserved.
- `DocxWriteOptions withAutoHyphenation(boolean value)` — Returns a copy with `autoHyphenation()` set.
- `DocxWriteOptions withEditableRanges(Collection<String> value)` — Returns a copy with `editableRanges()` set.
- `DocxWriteOptions withEmbeddedFonts(FontCollection value)` — Returns a copy with `embeddedFonts()` set.
- `DocxWriteOptions withEncryption(DocxEncryptionOptions value)` — Returns a copy with `encryption()` set.
- `DocxWriteOptions withFlatOpc(boolean value)` — Returns a copy with `flatOpc()` set.
- `DocxWriteOptions withHyphenationZone(Length value)` — Returns a copy with `hyphenationZone()` set.
- `DocxWriteOptions withProtection(DocxProtection value)` — Returns a copy with `protection()` set.
- `DocxWriteOptions withProtectionPassword(String value)` — Returns a copy with `protectionPassword()` set.
- `DocxWriteOptions withSignature(DocxSignatureOptions value)` — Returns a copy with `signature()` set.
- `DocxWriteOptions withTemplate(DocumentTemplate value)` — Returns a copy with `template()` set.

## reglet-odt

### com.maganati.reglet.odt

#### OdtDocumentReader

`final class OdtDocumentReader implements DocumentFormatReader` — Reads an ODT package (subset) into the content model: paragraphs, headings, text with formatting, lists (also nested), tables, page number fields, sections (page/margins/orientation) and metadata from meta.xml. Layout is not preserved; not mappable content is reported instead of dropped silently.

- `new OdtDocumentReader()` — Creates the reader.
- `ReadResult read(InputStream input) throws IOException`
- `ReadResult read(InputStream input, OdtReadOptions options) throws IOException` — Reads an ODT from the stream; an encrypted package is opened with the password of `options` (OF-E05). The stream stays open.

#### OdtDocumentWriter

`final class OdtDocumentWriter implements DocumentFormatWriter` — Writes a `PortableDocument` as ODT directly according to ODF 1.3 (ZIP package with ODF XML). Uses only the Java platform.

- `new OdtDocumentWriter()` — Creates the writer.
- `WriteResult write(PortableDocument document, OutputStream output) throws IOException`
- `WriteResult write(PortableDocument document, OutputStream output, OdtWriteOptions options) throws IOException` — Writes the document as ODT to the stream; the stream stays open.

#### OdtEncryptionOptions

`final class OdtEncryptionOptions implements Cloneable` — ODF 1.3 package encryption (OF-E05). The package is encrypted per file entry with AES-256-CBC and a key derived from the password (SHA-256 start key, PBKDF2-HMAC-SHA1); the manifest carries the parameters and a checksum. The `mimetype` entry and the manifest itself stay unencrypted. Random salts and initialization vectors make the output intentionally not deterministic; the password is never stored in the package.

- `new OdtEncryptionOptions(String password)` — Creates the options with the password that protects the document.
- `int iterationCount()` — The number of PBKDF2 iterations. The default is 100000; a higher value makes guessing the password slower.
- `String password()` — The password that opens the document.
- `OdtEncryptionOptions withIterationCount(int value)` — Returns a copy with `iterationCount()` set.

#### OdtReadOptions

`final class OdtReadOptions implements Cloneable` — Options for the ODT reader.

- `new OdtReadOptions()` — Creates options with default values.
- `static final OdtReadOptions DEFAULT` — Default options.
- `String password()` — The password of an encrypted ODT (OF-E05). A document without encryption ignores it.
- `OdtReadOptions withPassword(String value)` — Returns a copy with `password()` set.

#### OdtSignatureInfo

`record OdtSignatureInfo(X509Certificate certificate, List<String> signedParts, boolean isValid, List<String> problems)` — The result of reading one signature of an ODT package (OF-E05).

- `new OdtSignatureInfo(X509Certificate certificate, List<String> signedParts, boolean isValid, List<String> problems)` — Copies the lists.
- `X509Certificate certificate()`
- `boolean isValid()`
- `List<String> problems()`
- `List<String> signedParts()`
- `String subject()` — The subject of the certificate, for display.

#### OdtSignatureOptions

`final class OdtSignatureOptions implements Cloneable` — The digital signature of an ODT package (OF-E05): an XML signature (XMLDSig, RSA/SHA-256) over every file of the package, stored in `META-INF/documentsignatures.xml`. Java keeps the certificate and its private key apart (C# `X509Certificate2` holds both).

- `new OdtSignatureOptions(X509Certificate certificate, PrivateKey privateKey)` — Creates the options with the certificate of the signer and its RSA private key.
- `List<X509Certificate> additionalCertificates()` — Further certificates of the chain that are embedded in the signature.
- `X509Certificate certificate()` — The certificate of the signer.
- `PrivateKey privateKey()` — The private key of the signer (it must be an RSA key).
- `OdtSignatureOptions withAdditionalCertificates(List<X509Certificate> value)` — Returns a copy with `additionalCertificates()` set.

#### OdtSignatureReader

`final class OdtSignatureReader` — Reads and verifies the digital signatures of an ODT package (OF-E05): the XML signature in `META-INF/documentsignatures.xml` over every file of the package. Binary and encrypted parts are verified as raw octets; XML parts with a C14N transform are canonicalized first. Certificate chain and trust are the caller's responsibility.

- `static List<OdtSignatureInfo> read(InputStream input) throws IOException` — Reads the signatures of a package. A package without a signature yields an empty list; a signature that does not verify is returned with `OdtSignatureInfo.isValid()` false and the reasons in `OdtSignatureInfo.problems()`. The stream stays open.
- `static List<OdtSignatureInfo> read(byte[] packageBytes) throws IOException` — Reads the signatures of a package from its bytes.

#### OdtWriteOptions

`final class OdtWriteOptions extends WriteOptions<OdtWriteOptions>` — Options for the ODT writer. Deliberately kept small and optional.

- `new OdtWriteOptions()` — Creates options with default values.
- `static final OdtWriteOptions DEFAULT` — The default options.
- `boolean autoHyphenation()` — Lets the target program hyphenate the words with its own dictionary (`fo:hyphenate="true"` on the default paragraph style). The soft hyphens of the text remain break opportunities in any case.
- `FontCollection embeddedFonts()` — Fonts to embed in the file: every style of the families the document uses that this collection holds is written to `Fonts/` and declared with `svg:font-face-uri`. Fonts whose licence forbids embedding are skipped and reported.
- `OdtEncryptionOptions encryption()` — Optional encryption of the package (OF-E05): every file entry except the `mimetype` and the manifest is encrypted with AES-256-CBC and a password-derived key. The output is not deterministic (random salt and IV). Encryption cannot be combined with a template.
- `OdtSignatureOptions signature()` — Optional digital signature (OF-E05): the finished package gets `META-INF/documentsignatures.xml` with an XML signature over its parts. With `encryption()` the signature is added after encryption, so encrypted parts are signed in their encrypted form and the signature file stays unencrypted.
- `DocumentTemplate template()` — Optional ODT template. If set, the template's package is adopted, `content.xml` is patched and the placeholders are bound; named styles and page design of the template are preserved.
- `OdtWriteOptions withAutoHyphenation(boolean value)` — Returns a copy with `autoHyphenation()` set.
- `OdtWriteOptions withEmbeddedFonts(FontCollection value)` — Returns a copy with `embeddedFonts()` set.
- `OdtWriteOptions withEncryption(OdtEncryptionOptions value)` — Returns a copy with `encryption()` set.
- `OdtWriteOptions withSignature(OdtSignatureOptions value)` — Returns a copy with `signature()` set.
- `OdtWriteOptions withTemplate(DocumentTemplate value)` — Returns a copy with `template()` set.

## reglet-markdown

### com.maganati.reglet.markdown

#### MarkdownDocumentReader

`final class MarkdownDocumentReader implements DocumentFormatReader` — Reads Markdown into the content model (ADR-0053): CommonMark 0.31.2 with the GFM tables, strikethrough, task list and autolink extensions. The Markdown is turned into HTML and read by the HTML reader, so both map alike: a thematic break is a page break, a task list item starts with ☐ or ☑, images are read from `data:` URIs only (nothing is fetched), raw HTML is read as the HTML reader reads it.

- `new MarkdownDocumentReader()` — Creates the reader.
- `ReadResult read(InputStream input) throws IOException`

#### MarkdownDocumentWriter

`final class MarkdownDocumentWriter implements DocumentFormatWriter` — Writes a `PortableDocument` as Markdown (CommonMark with GFM tables and strikethrough, ADR-0053): headings, paragraphs with bold, italic, strikethrough, code and links, lists, tables, code blocks (paragraphs set in a monospaced font), images as `data:` URIs, footnotes in GFM syntax and page breaks as thematic breaks.

- `new MarkdownDocumentWriter()` — Creates the writer.
- `WriteResult write(PortableDocument document, OutputStream output) throws IOException`
- `WriteResult write(PortableDocument document, OutputStream output, MarkdownWriteOptions options) throws IOException` — Writes the document as UTF-8 Markdown to the stream; null options use `MarkdownWriteOptions.DEFAULT`.

#### MarkdownWriteOptions

`final class MarkdownWriteOptions extends WriteOptions<MarkdownWriteOptions>` — Options for the Markdown writer (ADR-0053).

- `new MarkdownWriteOptions()` — Creates options with default values.
- `static final MarkdownWriteOptions DEFAULT` — The default options.
- `boolean embedImages()` — Whether images are written as `data:` URIs (default); false drops them with a report.
- `MarkdownWriteOptions withEmbedImages(boolean value)` — Returns a copy with `embedImages()` set.

#### TextDocumentReader

`final class TextDocumentReader implements DocumentFormatReader` — Reads plain text into the content model (ADR-0053): each line is a paragraph (an empty line an empty paragraph), a form feed a page break. The character set comes from a byte order mark, else UTF-8, else Windows-1252.

- `new TextDocumentReader()` — Creates the reader.
- `ReadResult read(InputStream input) throws IOException`

#### TextDocumentWriter

`final class TextDocumentWriter implements DocumentFormatWriter` — Writes a `PortableDocument` as UTF-8 plain text (ADR-0053), as Word saves plain text: a line per paragraph and heading, list items with their bullet (•) or number, table cells separated by tabs, a form feed for a page break. Images and other content without text are reported.

- `new TextDocumentWriter()` — Creates the writer.
- `WriteResult write(PortableDocument document, OutputStream output) throws IOException`
- `WriteResult write(PortableDocument document, OutputStream output, TextWriteOptions options) throws IOException` — Writes the document as plain text to the stream; null options use `TextWriteOptions.DEFAULT`.

#### TextWriteOptions

`final class TextWriteOptions extends WriteOptions<TextWriteOptions>` — Options for the plain text writer (ADR-0053).

- `new TextWriteOptions()` — Creates options with default values.
- `static final TextWriteOptions DEFAULT` — The default options.

## reglet-rtf

### com.maganati.reglet.rtf

#### RtfDocumentReader

`final class RtfDocumentReader implements DocumentFormatReader` — Reads RTF into a `com.maganati.reglet.PortableDocument` (ADR-0053 phase 5): paragraphs and headings with their character and paragraph formatting, lists (list table and the older `\pn` lists), tables with merged and nested cells, PNG and JPEG pictures, links, bookmarks, fields with their result, footnotes and endnotes, comments, tracked changes, headers and footers, sections and document properties. What the model cannot hold is reported as a warning.

- `new RtfDocumentReader()` — Creates the reader.
- `ReadResult read(InputStream input) throws IOException`

#### RtfDocumentWriter

`final class RtfDocumentWriter implements DocumentFormatWriter` — Writes a `PortableDocument` as RTF 1.9 (ADR-0053 phase 4): sections with page size, margins, columns, headers and footers; paragraphs and headings with their formatting and named styles; lists through the list table; tables with merged and nested cells; PNG and JPEG pictures; links, bookmarks, fields, footnotes and endnotes, comments and tracked changes. Text outside the ANSI range is escaped as Unicode.

- `new RtfDocumentWriter()` — Creates the writer.
- `WriteResult write(PortableDocument document, OutputStream output) throws IOException`
- `WriteResult write(PortableDocument document, OutputStream output, RtfWriteOptions options) throws IOException` — Writes the document as RTF to the stream; null options use `RtfWriteOptions.DEFAULT`.

#### RtfWriteOptions

`final class RtfWriteOptions extends WriteOptions<RtfWriteOptions>` — Options for the RTF writer (ADR-0053).

- `new RtfWriteOptions()` — Creates options with default values.
- `static final RtfWriteOptions DEFAULT` — The default options.

## reglet-doc

### com.maganati.reglet.doc

#### DocDocumentReader

`final class DocDocumentReader implements DocumentFormatReader` — Reads Word 97–2003 binary documents (`.doc`, MS-DOC) into a `com.maganati.reglet.PortableDocument` (ADR-0053 phase 9): text with its character and paragraph formatting, styles and headings, lists, tables with merged and nested cells, pictures, links and other fields with their result, bookmarks, footnotes and endnotes, comments, tracked changes, headers, footers and sections, and the document properties. The file is translated into the RTF Word would write for it and read as RTF. Encrypted documents and Word 6.0/95 files are refused; what the model cannot hold is reported.

- `new DocDocumentReader()` — Creates the reader.
- `ReadResult read(InputStream input) throws IOException`

## reglet-pdf

### com.maganati.reglet.pdf

#### HtmlOutput

`enum HtmlOutput` — Whether the paged HTML is a whole document or an element to embed in a host page.

- `DOCUMENT` — A complete HTML document.
- `FRAGMENT` — Only the root element and its scoped styles, without html, head and body.

#### PdfAConformance

`enum PdfAConformance` — Desired PDF/A conformance (phase R).

- `NONE` — No PDF/A (standard PDF 1.7).
- `PDF_A2B` — PDF/A-2b (ISO 19005-2, Basic).
- `PDF_A3B` — PDF/A-3b (ISO 19005-3, basic, allows attachments).

#### PdfAnnotation

`final class PdfAnnotation implements Cloneable` — A non-link annotation on a page of the PDF (OF-F01); the position is in points from the lower left corner.

- `new PdfAnnotation()` — Creates a text annotation on page 1.
- `String author()` — The author of the annotation (`/T`).
- `Color color()` — The colour of the annotation (`/C`); null means the viewer default.
- `String content()` — The text of the annotation (`/Contents`); the text of a free text box is drawn on the page.
- `double height()` — The height of the annotation area in points. Default is 18.
- `String icon()` — The icon of a text annotation (`/Name`) or the stamp name of a stamp; ignored for the other kinds.
- `PdfAnnotationKind kind()` — The kind of the annotation.
- `int page()` — The 1-based page the annotation is placed on.
- `String subject()` — The subject of the annotation (`/Subj`).
- `double width()` — The width of the annotation area in points. Default is 18.
- `PdfAnnotation withAuthor(String value)` — Returns a copy with `author()` set.
- `PdfAnnotation withColor(Color value)` — Returns a copy with `color()` set.
- `PdfAnnotation withContent(String value)` — Returns a copy with `content()` set.
- `PdfAnnotation withHeight(double value)` — Returns a copy with `height()` set.
- `PdfAnnotation withIcon(String value)` — Returns a copy with `icon()` set.
- `PdfAnnotation withKind(PdfAnnotationKind value)` — Returns a copy with `kind()` set.
- `PdfAnnotation withPage(int value)` — Returns a copy with `page()` set.
- `PdfAnnotation withSubject(String value)` — Returns a copy with `subject()` set.
- `PdfAnnotation withWidth(double value)` — Returns a copy with `width()` set.
- `PdfAnnotation withX(double value)` — Returns a copy with `x()` set.
- `PdfAnnotation withY(double value)` — Returns a copy with `y()` set.
- `double x()` — The horizontal position of the left edge in points.
- `double y()` — The vertical position of the bottom edge in points.

#### PdfAnnotationKind

`enum PdfAnnotationKind` — The kind of a PDF annotation (OF-F01); hyperlinks are written from the model.

- `TEXT` — A sticky note (`/Text`).
- `HIGHLIGHT` — A highlighted area (`/Highlight`).
- `STAMP` — A stamp over an area (`/Stamp`).
- `FREE_TEXT` — A text box drawn on the page (`/FreeText`).

#### PdfAttachment

`final class PdfAttachment implements Cloneable` — An embedded attachment for PDF/A-3 (phase R, R03).

- `new PdfAttachment(String name, byte[] data)` — Creates an attachment with its file name in the PDF and its data.
- `byte[] data()` — The attachment data.
- `String description()` — Optional description.
- `String mimeType()` — MIME type (e.g. `text/plain`).
- `String name()` — File name in the PDF (also as a Unicode name).
- `String relationship()` — Relationship to the document (AFRelationship, e.g. `Data`, `Source`).
- `PdfAttachment withDescription(String value)` — Returns a copy with `description()` set.
- `PdfAttachment withMimeType(String value)` — Returns a copy with `mimeType()` set.
- `PdfAttachment withRelationship(String value)` — Returns a copy with `relationship()` set.

#### PdfCanvas

`final class PdfCanvas` — A PDF drawn page by page at fixed coordinates, without the flow layout: text, lines, rectangles and images. Units are points, the origin is the top left of the page and y points down. The file is written with the same `PdfWriteOptions` as a flow document.

- `new PdfCanvas()` — Creates an empty canvas document with the default options.
- `new PdfCanvas(PdfWriteOptions options)` — Creates an empty canvas document; the fonts of `PdfWriteOptions.fontCollection()` are drawn and measured.
- `PdfCanvasPage addPage(PageSize size)` — Adds a portrait page.
- `PdfCanvasPage addPage(PageSize size, PageOrientation orientation)` — Adds a page; landscape swaps width and height.
- `double measureText(String text, PdfCanvasFont font, double size)` — The width of a text in points, exactly as `PdfCanvasPage.drawText` draws it.
- `DocumentMetadata metadata()` — Title, author, creator and the other metadata of the file.
- `List<PdfCanvasPage> pages()` — The pages added so far.
- `void setMetadata(DocumentMetadata value)` — Sets the metadata of the file.
- `WriteResult write(OutputStream output) throws IOException` — Writes the pages as PDF.
- `WriteResult writeHtml(OutputStream output, PdfHtmlOptions html) throws IOException` — Writes the pages as paged HTML (ADR-0039): one element per page, every drawing at the coordinates of the PDF.

#### PdfCanvasFont

`record PdfCanvasFont(String family, boolean bold, boolean italic)` — A font of a `PdfCanvas`: a family of the font collection and its style; without a matching font, a standard font is used.

- `new PdfCanvasFont(String family, boolean bold, boolean italic)` — Validates the family.
- `new PdfCanvasFont(String family)` — A regular font of the family.
- `boolean bold()`
- `String family()`
- `boolean italic()`

#### PdfCanvasPage

`final class PdfCanvasPage` — A page of a `PdfCanvas`: coordinates are points from the top left of the page, y down, shifted by `translate`.

- `void drawImage(byte[] data, double x, double y, double imageWidth, double imageHeight)` — Draws a PNG or JPEG image stretched into a rectangle; the same bytes drawn several times are embedded once.
- `void drawLine(double x1, double y1, double x2, double y2)` — Draws a black straight line of width 1.
- `void drawLine(double x1, double y1, double x2, double y2, double lineWidth, Color color)` — Draws a straight line.
- `void drawRectangle(double x, double y, double rectWidth, double rectHeight, Color fill, Color stroke, double strokeWidth)` — Draws a rectangle, filled and/or outlined; with neither colour nothing is drawn.
- `void drawText(String text, PdfCanvasFont font, double size, double x, double y)` — Draws a single line of text in black with its baseline's left end at (x, y).
- `void drawText(String text, PdfCanvasFont font, double size, double x, double y, TextAnchor anchor, Color color)` — Draws a single line of text; line breaks are not interpreted.
- `double height()` — The height of the page in points (after the orientation).
- `double measureText(String text, PdfCanvasFont font, double size)` — The width of a text in points, exactly as `drawText` draws it.
- `PageOrientation orientation()` — The orientation.
- `void restoreState()` — Restores the origin saved by the matching `saveState`.
- `void saveState()` — Saves the current origin.
- `PageSize size()` — The paper size.
- `void translate(double dx, double dy)` — Moves the origin of the following drawing.
- `double width()` — The width of the page in points (after the orientation).

#### PdfCommentMode

`enum PdfCommentMode` — How the comments of a document (ADR-0026) are written into a PDF.

- `NONE` — The comments are not written (default, like a PDF exported from Word).
- `ANNOTATIONS` — Every comment becomes a sticky note at its anchor; the replies follow in its contents.

#### PdfDocumentReader

`final class PdfDocumentReader implements DocumentFormatReader` — Reads PDF files: the text of the pages as paragraphs (optionally with recovered headings, lists, tables, images and formulas), the metadata, the annotations and the plain text per page.

- `new PdfDocumentReader()` — Creates the reader.
- `ReadResult read(InputStream input) throws IOException`
- `ReadResult read(InputStream input, PdfReadOptions options) throws IOException` — Reads a PDF with the given options (password, structure recovery).
- `List<PdfAnnotation> readAnnotations(InputStream input) throws IOException` — The sticky notes, highlights, stamps and free text boxes of the pages.
- `List<PdfAnnotation> readAnnotations(InputStream input, PdfReadOptions options) throws IOException` — The sticky notes, highlights, stamps and free text boxes of the pages.
- `List<String> readPageTexts(InputStream input) throws IOException` — The plain text of every page, line by line.
- `List<String> readPageTexts(InputStream input, PdfReadOptions options) throws IOException` — The plain text of every page, line by line.

#### PdfDocumentTimestamp

`final class PdfDocumentTimestamp` — Adds a document timestamp (PAdES, ETSI.RFC3161) to an existing PDF as an incremental update.

- `static void add(InputStream source, OutputStream destination, PdfTimestampOptions timestamp) throws IOException`
- `static void add(InputStream source, OutputStream destination, PdfTimestampOptions timestamp, PdfReadOptions options) throws IOException`

#### PdfDocumentWriter

`final class PdfDocumentWriter implements DocumentFormatWriter` — Writes a document as PDF 1.7 (tagged, optionally PDF/A, encrypted or signed).

- `new PdfDocumentWriter()` — Creates the writer.
- `WriteResult write(PortableDocument document, OutputStream output) throws IOException`
- `WriteResult write(PortableDocument document, OutputStream output, PdfWriteOptions options) throws IOException` — Writes the document with the given options (null for the defaults).
- `WriteResult writeHtml(PortableDocument document, OutputStream output, PdfWriteOptions options, PdfHtmlOptions html) throws IOException` — Writes the pages as paged HTML (ADR-0039).

#### PdfEncryptionOptions

`final class PdfEncryptionOptions implements Cloneable` — PDF encryption (phase AD, AD02): the standard security handler with revision 6 and AES-256-CBC (`/CFM /AESV3`, ISO 32000-2, 7.6). The document is encrypted with `userPassword()`; `ownerPassword()` may additionally be used to open and administrate it. The file key and every string and stream use random values, so the output is intentionally not deterministic. Encryption and PDF/A are mutually exclusive.

- `new PdfEncryptionOptions()` — Creates options with an empty user password, a random owner password and all permissions.
- `String ownerPassword()` — Owner password. If it is null or empty, a random one is used, so that the permissions also bind whoever can open the file.
- `PdfPermissions permissions()` — Permissions for readers that honour them. Default: `PdfPermissions.ALL`.
- `String userPassword()` — User password; may be empty (the file can then be opened without a password).
- `PdfEncryptionOptions withOwnerPassword(String value)` — Returns a copy with `ownerPassword()` set.
- `PdfEncryptionOptions withPermissions(PdfPermissions value)` — Returns a copy with `permissions()` set.
- `PdfEncryptionOptions withUserPassword(String value)` — Returns a copy with `userPassword()` set.

#### PdfForm

`final class PdfForm` — Reads, fills and flattens the AcroForm fields of an existing PDF (ADR-0052). Filling and flattening append an incremental update, so the original bytes, and a signature over them, stay as they are.

- `static WriteResult fill(InputStream source, OutputStream destination, Map<String, String> values) throws IOException` — Fills fields with Helvetica only; see `fill(InputStream, OutputStream, Map, PdfFormFillOptions)`.
- `static WriteResult fill(InputStream source, OutputStream destination, Map<String, String> values, PdfFormFillOptions options) throws IOException` — Fills fields by their fully qualified names and writes the form with the values and their appearances.
- `static WriteResult flatten(InputStream source, OutputStream destination) throws IOException` — Flattens every field with Helvetica only; see `flatten(InputStream, OutputStream, Collection, PdfFormFillOptions)`.
- `static WriteResult flatten(InputStream source, OutputStream destination, Collection<String> names, PdfFormFillOptions options) throws IOException` — Draws fields into the page content and removes them from the form, so the values cannot be changed any more.
- `static PdfFormReadResult read(InputStream source) throws IOException` — Lists the fields of the form; see `read(InputStream, PdfReadOptions)`.
- `static PdfFormReadResult read(InputStream source, PdfReadOptions options) throws IOException` — Lists the fields of the form.

#### PdfFormField

`record PdfFormField(String name, PdfFormFieldKind kind, String value, List<PdfFormOption> options, boolean readOnly, boolean required, boolean multiline, Integer maxLength, Integer page)` — A field of an existing PDF form (ADR-0052).

- `new PdfFormField(String name, PdfFormFieldKind kind, String value, List<PdfFormOption> options, boolean readOnly, boolean required, boolean multiline, Integer maxLength, Integer page)` — Checks and copies the components.
- `PdfFormFieldKind kind()`
- `Integer maxLength()`
- `boolean multiline()`
- `String name()`
- `List<PdfFormOption> options()`
- `Integer page()`
- `boolean readOnly()`
- `boolean required()`
- `String value()`

#### PdfFormFieldKind

`enum PdfFormFieldKind` — The kind of a field of an existing PDF form (ADR-0052).

- `TEXT` — A text field (`/FT /Tx`).
- `CHECK_BOX` — A check box (`/FT /Btn`).
- `RADIO_BUTTON` — A group of radio buttons that share one value (`/FT /Btn` with the radio flag).
- `COMBO_BOX` — A drop-down list, editable or not (`/FT /Ch` with the combo flag).
- `LIST_BOX` — A list box (`/FT /Ch`).
- `PUSH_BUTTON` — A push button; it has no value.
- `SIGNATURE` — A signature field; it is not filled here.

#### PdfFormFillOptions

`final class PdfFormFillOptions implements Cloneable` — How `PdfForm.fill` draws the values (ADR-0052).

- `new PdfFormFillOptions()` — Creates options with default values.
- `static final PdfFormFillOptions DEFAULT` — The default options: Helvetica only, the empty password.
- `String fontFamily()` — A family of `fonts()` that draws every value, also those Helvetica could show (for one look across the form); null to draw values Helvetica can show in Helvetica.
- `FontCollection fonts()` — Fonts to embed for values Helvetica cannot show (Greek, Cyrillic, Chinese…): the first font of the collection (its default, then its families, then its fallbacks) that has every character of a value draws it, embedded as a subset. Null: such values are reported and not filled.
- `String password()` — The password of an encrypted form (user or owner); null tries the empty password, as forms often have only an owner password. The update is encrypted with the form's own key and method.
- `PdfFormFillOptions withFontFamily(String value)` — Returns a copy with `fontFamily()` set.
- `PdfFormFillOptions withFonts(FontCollection value)` — Returns a copy with `fonts()` set.
- `PdfFormFillOptions withPassword(String value)` — Returns a copy with `password()` set.

#### PdfFormOption

`record PdfFormOption(String text, String exportValue)` — An entry of a choice field or a state of a check box or radio group: what it shows and what it stores.

- `new PdfFormOption(String text, String exportValue)` — Checks the components.
- `String exportValue()`
- `String text()`

#### PdfFormReadResult

`record PdfFormReadResult(List<PdfFormField> fields, List<ReadWarning> warnings)` — The fields of an existing PDF form and what the reader noticed (an XFA form, scripts).

- `new PdfFormReadResult(List<PdfFormField> fields, List<ReadWarning> warnings)` — Copies the lists.
- `List<PdfFormField> fields()`
- `List<ReadWarning> warnings()`

#### PdfHtmlOptions

`final class PdfHtmlOptions implements Cloneable` — Options of the paged HTML (ADR-0039): the pages of the PDF writer as HTML, one element per page, drawn as SVG with real text and the embedded fonts as `@font-face`.

- `new PdfHtmlOptions()` — Creates options with default values.
- `static final PdfHtmlOptions DEFAULT` — The default options.
- `String classPrefix()` — The prefix of every class, font family and id (default `reglet-`).
- `HtmlOutput output()` — A complete document (default) or a fragment for a host page.
- `PdfHtmlOptions withClassPrefix(String value)` — Returns a copy with `classPrefix()` set.
- `PdfHtmlOptions withOutput(HtmlOutput value)` — Returns a copy with `output()` set.

#### PdfInspectedFont

`record PdfInspectedFont(String baseName, String subtype, boolean isEmbedded, boolean isSubset)` — A font of a `PdfInspectedPage`.

- `String baseName()`
- `boolean isEmbedded()`
- `boolean isSubset()`
- `String subtype()`

#### PdfInspectedImage

`record PdfInspectedImage(int pixelWidth, int pixelHeight)` — An image of a `PdfInspectedPage`, in pixels.

- `int pixelHeight()`
- `int pixelWidth()`

#### PdfInspectedPage

`record PdfInspectedPage(double width, double height, List<PdfInspectedFont> fonts, List<PdfInspectedImage> images)` — A page of a `PdfInspection`: its size in points, fonts and images.

- `new PdfInspectedPage(double width, double height, List<PdfInspectedFont> fonts, List<PdfInspectedImage> images)`
- `List<PdfInspectedFont> fonts()`
- `double height()`
- `List<PdfInspectedImage> images()`
- `double width()`

#### PdfInspection

`record PdfInspection(List<PdfInspectedPage> pages)` — The pages of a PDF with their size, fonts and images, without reading the text.

- `new PdfInspection(List<PdfInspectedPage> pages)`
- `List<PdfInspectedPage> pages()`
- `static PdfInspection read(InputStream input) throws IOException`
- `static PdfInspection read(InputStream input, PdfReadOptions options) throws IOException`

#### PdfPageLayout

`enum PdfPageLayout` — The page layout of the PDF viewer (OF-F02, ISO 32000-1 12.3.2).

- `DEFAULT` — The viewer decides (nothing is written).
- `SINGLE_PAGE` — One page at a time.
- `ONE_COLUMN` — One column at a time.
- `TWO_COLUMN_LEFT` — Two columns, the odd pages on the left.
- `TWO_COLUMN_RIGHT` — Two columns, the odd pages on the right.
- `TWO_PAGE_LEFT` — Two pages side by side, the odd pages on the left (PDF 1.5).
- `TWO_PAGE_RIGHT` — Two pages side by side, the odd pages on the right (PDF 1.5).

#### PdfPageMode

`enum PdfPageMode` — The mode the viewer opens the document in (OF-F02, ISO 32000-1 12.3.3).

- `DEFAULT` — No mode is requested (nothing is written).
- `USE_OUTLINES` — The outline (bookmarks) is shown.
- `USE_THUMBNAILS` — The page thumbnails are shown.
- `FULL_SCREEN` — Full screen mode.
- `USE_OPTIONAL_CONTENT` — The optional content groups are shown.
- `USE_ATTACHMENTS` — The attachments are shown.

#### PdfPageOperations

`final class PdfPageOperations` — Extracts and merges pages of PDF files without re-rendering them: the page objects and what they use are copied. Signatures do not survive: their values are left out and the signature fields stay empty.

- `static void extract(InputStream source, List<Integer> pages, OutputStream destination) throws IOException` — Extracts the given pages (1-based) in the given order; a page may repeat.
- `static void extract(InputStream source, int fromPage, int toPage, OutputStream destination) throws IOException` — Extracts the pages fromPage..toPage (1-based, inclusive).
- `static void merge(Iterable<InputStream> sources, OutputStream destination) throws IOException` — Appends the pages of all sources in order; metadata comes from the first.

#### PdfPermissions

`record PdfPermissions(int bits)` — Permissions of an encrypted PDF (ISO 32000-1, 7.6.3.2, the bits of the `/P` entry). They are a declaration to the reader; a reader may ignore them. Combine with `or(PdfPermissions)` (C# flags enum).

- `static final PdfPermissions NONE` — No permission (the document may only be opened).
- `static final PdfPermissions PRINT` — Printing (bit 3).
- `static final PdfPermissions MODIFY_CONTENTS` — Changing the contents (bit 4).
- `static final PdfPermissions COPY` — Copying text and graphics (bit 5).
- `static final PdfPermissions ANNOTATE` — Annotations and form fields (bit 6).
- `static final PdfPermissions FILL_FORMS` — Filling in form fields (bit 9).
- `static final PdfPermissions EXTRACT_FOR_ACCESSIBILITY` — Extraction for accessibility (bit 10).
- `static final PdfPermissions ASSEMBLE` — Assembling the document (bit 11).
- `static final PdfPermissions PRINT_HIGH_QUALITY` — High-quality printing (bit 12).
- `static final PdfPermissions ALL` — All permissions (default).
- `int bits()`
- `boolean has(PdfPermissions flag)` — Whether all flags of `flag` are set (C# `HasFlag`).
- `PdfPermissions or(PdfPermissions other)` — The combination of both permission sets.

#### PdfReadOptions

`final class PdfReadOptions implements Cloneable` — Options for reading PDF files (phase AD).

- `new PdfReadOptions()` — Creates options with default values.
- `static final PdfReadOptions DEFAULT` — The default options.
- `String password()` — User or owner password of an encrypted PDF; without it the empty password is tried.
- `boolean recoverFormulas()` — With `recoverStructure()`: turns display formulas into `Equation` blocks (ADR-0034).
- `boolean recoverStructure()` — Recovers headings, lists, tables, headers/footers and indented paragraphs from the text positions (ADR-0033).
- `PdfReadOptions withPassword(String value)` — Returns a copy with `password()` set.
- `PdfReadOptions withRecoverFormulas(boolean value)` — Returns a copy with `recoverFormulas()` set.
- `PdfReadOptions withRecoverStructure(boolean value)` — Returns a copy with `recoverStructure()` set.

#### PdfRevisionMode

`enum PdfRevisionMode` — Which state of the tracked changes (ADR-0027) a PDF shows.

- `FINAL` — All changes accepted (default, Word's "Final" view).
- `ORIGINAL` — All changes rejected.
- `MARKUP` — Insertions underlined and deletions struck through, one color per author.

#### PdfRewriter

`final class PdfRewriter` — Writes a PDF anew from its reachable objects: unencrypted, without old revisions, optionally with new metadata. Signatures do not survive the rewrite: their values are left out and the signature fields stay empty.

- `static void rewrite(InputStream source, OutputStream destination) throws IOException`
- `static void rewrite(InputStream source, OutputStream destination, DocumentMetadata metadata, PdfReadOptions options) throws IOException`
- `static void rewrite(InputStream source, OutputStream destination, PdfReadOptions options) throws IOException`

#### PdfSignatureInfo

`record PdfSignatureInfo(String fieldName, String subFilter, boolean isDocumentTimestamp, X509Certificate certificate, String signerName, String reason, String location, OffsetDateTime signingTime, OffsetDateTime timestampTime, boolean coversWholeFile, boolean isValid, Boolean isTrusted, List<String> chainProblems, List<String> problems)` — One signature or document timestamp of a PDF.

- `new PdfSignatureInfo(String fieldName, String subFilter, boolean isDocumentTimestamp, X509Certificate certificate, String signerName, String reason, String location, OffsetDateTime signingTime, OffsetDateTime timestampTime, boolean coversWholeFile, boolean isValid, Boolean isTrusted, List<String> chainProblems, List<String> problems)` — Copies the lists.
- `X509Certificate certificate()`
- `List<String> chainProblems()`
- `boolean coversWholeFile()`
- `String fieldName()`
- `boolean isDocumentTimestamp()`
- `Boolean isTrusted()`
- `boolean isValid()`
- `String location()`
- `List<String> problems()`
- `String reason()`
- `String signerName()`
- `OffsetDateTime signingTime()`
- `String subFilter()`
- `String subject()` — The subject of the certificate, for display.
- `OffsetDateTime timestampTime()`

#### PdfSignatureOptions

`final class PdfSignatureOptions implements Cloneable` — The options of a digital signature (phase BJ, BJ02): the document is signed with the RSA private key of the signer; the signature is a detached CMS SignedData (RFC 5652). With `pades()` it follows the PAdES baseline B-B. Java keeps the certificate and its private key apart (C# `X509Certificate2` holds both).

- `new PdfSignatureOptions(X509Certificate certificate, PrivateKey privateKey)` — Creates the options with the certificate of the signer and its RSA private key.
- `List<X509Certificate> additionalCertificates()` — Further certificates of the chain that are embedded with the signature.
- `X509Certificate certificate()` — The certificate of the signer.
- `String location()` — The place of the signature.
- `PdfValidationData longTermValidation()` — Optional validation material (OF-E03) for a B-LT signature; requires `pades()`.
- `String name()` — The name of the signer.
- `boolean pades()` — Whether the signature follows the PAdES baseline (ETSI EN 319 142-1, B-B).
- `PrivateKey privateKey()` — The private key of the signer (it must be an RSA key).
- `String reason()` — The reason of the signature.
- `int reservedSize()` — The reserved size of the signature in bytes (default 8192, at most 1 MiB).
- `PdfTimestampOptions timestamp()` — Optional time-stamp authority (OF-E03): a PAdES baseline B-T signature.
- `PdfSignatureOptions withAdditionalCertificates(List<X509Certificate> value)` — Returns a copy with `additionalCertificates()` set.
- `PdfSignatureOptions withLocation(String value)` — Returns a copy with `location()` set.
- `PdfSignatureOptions withLongTermValidation(PdfValidationData value)` — Returns a copy with `longTermValidation()` set.
- `PdfSignatureOptions withName(String value)` — Returns a copy with `name()` set.
- `PdfSignatureOptions withPades(boolean value)` — Returns a copy with `pades()` set.
- `PdfSignatureOptions withReason(String value)` — Returns a copy with `reason()` set.
- `PdfSignatureOptions withReservedSize(int value)` — Returns a copy with `reservedSize()` set.
- `PdfSignatureOptions withTimestamp(PdfTimestampOptions value)` — Returns a copy with `timestamp()` set.

#### PdfSignatureReadOptions

`final class PdfSignatureReadOptions implements Cloneable` — The settings for reading the signatures of a PDF.

- `new PdfSignatureReadOptions()` — Creates options with default values.
- `static final PdfSignatureReadOptions DEFAULT` — Default options: signatures are verified, the certificate chain is not evaluated.
- `boolean checkRevocation()` — Whether the chain check asks for revocation online (C# `X509RevocationMode.Online`); off by default.
- `String password()` — The password of an encrypted PDF.
- `List<X509Certificate> trustedRoots()` — The trusted roots; without them a certificate is not judged trusted (`PdfSignatureInfo.isTrusted()` is null).
- `PdfSignatureReadOptions withCheckRevocation(boolean value)` — Returns a copy with `checkRevocation()` set.
- `PdfSignatureReadOptions withPassword(String value)` — Returns a copy with `password()` set.
- `PdfSignatureReadOptions withTrustedRoots(List<X509Certificate> value)` — Returns a copy with `trustedRoots()` set.

#### PdfSignatureReader

`final class PdfSignatureReader` — Reads and verifies the signatures and document timestamps of a PDF (PAdES).

- `static List<PdfSignatureInfo> read(InputStream input) throws IOException`
- `static List<PdfSignatureInfo> read(InputStream input, PdfSignatureReadOptions options) throws IOException`
- `static List<PdfSignatureInfo> read(byte[] pdf) throws IOException`
- `static List<PdfSignatureInfo> read(byte[] pdf, PdfSignatureReadOptions options) throws IOException`

#### PdfTimestampOptions

`final class PdfTimestampOptions implements Cloneable` — A time-stamp authority for a PAdES baseline B-T signature (OF-E03): the writer asks it for a timestamp token over the signature value and embeds the token as an unsigned attribute.

- `new PdfTimestampOptions()` — Creates options without a responder or URL.
- `String policy()` — The policy the TSA should apply (RFC 3161 `reqPolicy`); null leaves the choice to the authority.
- `UnaryOperator<byte[]> responder()` — The transport: receives the DER of a `TimeStampReq` (RFC 3161) and returns the DER of the `TimeStampResp`.
- `String url()` — The URL of a TSA (RFC 3161 over HTTP); ignored when `responder()` is set.
- `PdfTimestampOptions withPolicy(String value)` — Returns a copy with `policy()` set.
- `PdfTimestampOptions withResponder(UnaryOperator<byte[]> value)` — Returns a copy with `responder()` set.
- `PdfTimestampOptions withUrl(String value)` — Returns a copy with `url()` set.

#### PdfValidationData

`final class PdfValidationData implements Cloneable` — The validation material for a PAdES baseline B-LT signature (OF-E03): certificates, OCSP responses and CRLs, written as a document security store in an incremental update.

- `new PdfValidationData()` — Creates empty validation data.
- `List<X509Certificate> certificates()` — The certificates of the chain (including the signer's).
- `List<byte[]> crls()` — The DER-encoded certificate revocation lists.
- `List<byte[]> ocspResponses()` — The DER-encoded OCSP responses for the signer's certificate.
- `PdfValidationData withCertificates(List<X509Certificate> value)` — Returns a copy with `certificates()` set.
- `PdfValidationData withCrls(List<byte[]> value)` — Returns a copy with `crls()` set.
- `PdfValidationData withOcspResponses(List<byte[]> value)` — Returns a copy with `ocspResponses()` set.

#### PdfValidator

`final class PdfValidator` — PDF files for the document validator: the header, the end-of-file marker, the cross-references read as the file states them (no repair), every object offset landing on its object header, and a trailer whose /Root is the catalog and whose /Size covers every object; then the structure (`PdfStructure`). An encrypted file gets the first part only (its objects need the password). Internal API for `reglet-validation`; use its `DocumentValidator`.

- `static boolean looksLikePdf(byte[] data)`
- `static String validate(byte[] data, IssueList issues)`

#### PdfViewerPreferences

`record PdfViewerPreferences(int bits)` — The window flags of the PDF viewer (OF-F02, ISO 32000-1 12.3.3); a set of flags (C# `[Flags] enum`).

- `static final PdfViewerPreferences NONE` — No flag is written.
- `static final PdfViewerPreferences HIDE_TOOLBAR` — The toolbar of the viewer is hidden.
- `static final PdfViewerPreferences HIDE_MENU_BAR` — The menu bar of the viewer is hidden.
- `static final PdfViewerPreferences HIDE_WINDOW_UI` — The user interface of the viewer is hidden.
- `static final PdfViewerPreferences FIT_WINDOW` — The page is scaled to the window.
- `static final PdfViewerPreferences CENTER_WINDOW` — The page is centered in the window.
- `static final PdfViewerPreferences FULL_SCREEN` — The document is opened in full screen mode.
- `int bits()`
- `boolean has(PdfViewerPreferences flag)` — Whether all flags of `flag` are set.
- `PdfViewerPreferences or(PdfViewerPreferences other)` — The combination of both flag sets.

#### PdfWriteOptions

`final class PdfWriteOptions extends WriteOptions<PdfWriteOptions>` — Options for the PDF writer. Deliberately kept small and optional.

- `new PdfWriteOptions()` — Creates options with default values.
- `static final PdfWriteOptions DEFAULT` — The default options.
- `List<PdfAnnotation> annotations()` — Optional non-link annotations (OF-F01); an annotation whose page does not exist is reported and skipped.
- `List<PdfAttachment> attachments()` — Optional attachments (phase R, R03); they require PDF/A-3 (or no PDF/A).
- `PdfCommentMode comments()` — How the comments of the document are written (ADR-0026).
- `PdfEncryptionOptions encryption()` — Optional encryption (AES-256, R6). The output is not deterministic; cannot be combined with PDF/A.
- `FontCollection fontCollection()` — Optional font collection with styles per family; only missing attributes are simulated. Merged with `fonts()`; a family may appear in only one of the two.
- `Map<String, byte[]> fonts()` — Optional caller-provided TrueType fonts (font family → bytes), one file per family; bold and italic are synthetic. For real bold/italic files use `fontCollection()`.
- `HyphenationPatterns hyphenation()` — Optional hyphenation patterns; without them only soft hyphens (U+00AD) are break opportunities.
- `byte[] iccProfile()` — Optional ICC output profile for PDF/A; without it a minimal sRGB profile is used.
- `boolean kerning()` — Applies the embedded fonts' kerning (OpenType `kern`); true by default.
- `boolean ligatures()` — Applies the embedded fonts' standard ligatures (OpenType `liga`); the forms Arabic requires stay.
- `PdfPageLayout pageLayout()` — Page layout of the viewer (`/PageLayout`); `PdfPageLayout.DEFAULT` writes nothing.
- `PdfPageMode pageMode()` — Mode the viewer opens the document in (`/PageMode`); `PdfPageMode.DEFAULT` writes nothing.
- `PageTemplate pageTemplate()` — Optional page template (phase S, S04): headers/footers, watermark and page frame.
- `PdfAConformance pdfA()` — Desired PDF/A conformance (phase R). Default: `PdfAConformance.NONE`.
- `boolean pdfUA()` — Claims PDF/UA-1 (ISO 14289-1) in the XMP metadata, which needs every font embedded: give the fonts in `fontCollection()` or `fonts()`. Text in a standard font (Helvetica, Times, Courier), which cannot be embedded, leaves the claim out with a warning. Warns about a missing title or language and images without alternative text. Default: `false`.
- `PdfRevisionMode revisions()` — Which state of the tracked changes the PDF shows (ADR-0027).
- `PdfSignatureOptions signature()` — Optional digital signature (detached CMS SignedData); a signed document is built in memory and cannot be encrypted.
- `PdfViewerPreferences viewerPreferences()` — Window flags of the viewer (`/ViewerPreferences`, OF-F02).
- `PdfWriteOptions withAnnotations(List<PdfAnnotation> value)` — Returns a copy with `annotations()` set.
- `PdfWriteOptions withAttachments(List<PdfAttachment> value)` — Returns a copy with `attachments()` set.
- `PdfWriteOptions withComments(PdfCommentMode value)` — Returns a copy with `comments()` set.
- `PdfWriteOptions withEncryption(PdfEncryptionOptions value)` — Returns a copy with `encryption()` set.
- `PdfWriteOptions withFontCollection(FontCollection value)` — Returns a copy with `fontCollection()` set.
- `PdfWriteOptions withFonts(Map<String, byte[]> value)` — Returns a copy with `fonts()` set.
- `PdfWriteOptions withHyphenation(HyphenationPatterns value)` — Returns a copy with `hyphenation()` set.
- `PdfWriteOptions withIccProfile(byte[] value)` — Returns a copy with `iccProfile()` set.
- `PdfWriteOptions withKerning(boolean value)` — Returns a copy with `kerning()` set.
- `PdfWriteOptions withLigatures(boolean value)` — Returns a copy with `ligatures()` set.
- `PdfWriteOptions withPageLayout(PdfPageLayout value)` — Returns a copy with `pageLayout()` set.
- `PdfWriteOptions withPageMode(PdfPageMode value)` — Returns a copy with `pageMode()` set.
- `PdfWriteOptions withPageTemplate(PageTemplate value)` — Returns a copy with `pageTemplate()` set.
- `PdfWriteOptions withPdfA(PdfAConformance value)` — Returns a copy with `pdfA()` set.
- `PdfWriteOptions withPdfUA(boolean value)` — Returns a copy with `pdfUA()` set.
- `PdfWriteOptions withRevisions(PdfRevisionMode value)` — Returns a copy with `revisions()` set.
- `PdfWriteOptions withSignature(PdfSignatureOptions value)` — Returns a copy with `signature()` set.
- `PdfWriteOptions withViewerPreferences(PdfViewerPreferences value)` — Returns a copy with `viewerPreferences()` set.

#### TextAnchor

`enum TextAnchor` — Which point of the text `PdfCanvasPage.drawText` places at the given position. The line box runs from the ascender above the baseline to the descender below it.

- `BASELINE_LEFT` — Left end of the baseline.
- `BASELINE_CENTER` — Centre of the baseline.
- `BASELINE_RIGHT` — Right end of the baseline.
- `TOP_LEFT` — Top left of the line box (the baseline lies one ascender lower).
- `TOP_CENTER` — Top centre of the line box.
- `TOP_RIGHT` — Top right of the line box.
- `CENTER_LEFT` — Left end of the line box's vertical centre.
- `CENTER` — Centre of the line box.
- `CENTER_RIGHT` — Right end of the line box's vertical centre.

## reglet-imaging

### com.maganati.reglet.imaging

#### DocumentPageImages

`record DocumentPageImages(List<PdfPageImage> pages, List<WriteWarning> warnings)` — Pages of a document drawn as PNG images, with what the PDF writer reported while laying them out.

- `List<PdfPageImage> pages()`
- `List<WriteWarning> warnings()`

#### DocumentRasterizer

`final class DocumentRasterizer` — Draws the pages of a document (read from DOCX, ODT, HTML, RTF, Markdown or built in code) as PNG images, laid out as `PdfDocumentWriter` lays them out and drawn by `PdfRasterizer`. The password of the raster options is not used; encryption and a signature of the write options are ignored.

- `static DocumentPageImages renderPage(PortableDocument document, int pageNumber) throws IOException` — Draws one page, counted from 1; the whole document is laid out to find it.
- `static DocumentPageImages renderPage(PortableDocument document, int pageNumber, PdfRasterOptions options, PdfWriteOptions writeOptions) throws IOException` — Draws one page, counted from 1, with the given resolution, fonts and layout options (null for the defaults).
- `static DocumentPageImages renderPages(PortableDocument document) throws IOException` — Draws every page.
- `static DocumentPageImages renderPages(PortableDocument document, PdfRasterOptions options, PdfWriteOptions writeOptions) throws IOException` — Draws every page with the given resolution, fonts and layout options (null for the defaults).

#### PdfPageImage

`record PdfPageImage(byte[] png, int width, int height, List<ReadWarning> warnings)` — A page drawn as a PNG image.

- `int height()`
- `byte[] png()`
- `List<ReadWarning> warnings()`
- `int width()`

#### PdfRasterOptions

`final class PdfRasterOptions implements Cloneable` — Options for `PdfRasterizer`.

- `new PdfRasterOptions()` — Creates options with default values.
- `static final PdfRasterOptions DEFAULT` — The default options: 96 pixels an inch, no password.
- `FontCollection fontCollection()` — The fonts that stand in for fonts a PDF names but does not embed (Helvetica, Times, Courier and others): the same family, else one of its class (Arial, Liberation Sans and the like), stretched to the PDF's widths. Null for the installed fonts (`FontCollection.fromSystem()`, read once); `FontCollection.EMPTY` leaves such text out with a warning.
- `String password()` — The password of an encrypted PDF, or null.
- `double resolution()` — Pixels an inch (1 to 2,400); 96 by default, as a screen shows a page at 100 %.
- `PdfRasterOptions withFontCollection(FontCollection value)` — Returns a copy with `fontCollection()` set.
- `PdfRasterOptions withPassword(String value)` — Returns a copy with `password()` set.
- `PdfRasterOptions withResolution(double value)` — Returns a copy with `resolution()` set.

#### PdfRasterizer

`final class PdfRasterizer` — Draws PDF pages as PNG images with Reglet's own renderer: filled and stroked paths with anti-aliasing, the non-zero and even-odd rules, line widths, caps, joins and dashes, clipping, form XObjects, annotation appearances, grey, RGB and CMYK colours and constant opacity; text in embedded TrueType, CFF, Type 1 and Type 3 fonts, and in installed fonts for those that are not embedded; images (JPEG, JPEG 2000, JBIG2 and fax images decoded) with their masks; shadings and tiling patterns; spot colours through their tint transforms; blend modes, soft masks and transparency groups.

- `static int countPages(InputStream pdf) throws IOException` — Counts the pages of a PDF.
- `static int countPages(InputStream pdf, PdfRasterOptions options) throws IOException` — Counts the pages of a PDF; of the options (null for the defaults) only the password counts.
- `static PdfPageImage renderPage(InputStream pdf, int pageNumber) throws IOException` — Draws one page, counted from 1.
- `static PdfPageImage renderPage(InputStream pdf, int pageNumber, PdfRasterOptions options) throws IOException` — Draws one page, counted from 1, with the given options (null for the defaults).
- `static List<PdfPageImage> renderPages(InputStream pdf) throws IOException` — Draws every page.
- `static List<PdfPageImage> renderPages(InputStream pdf, PdfRasterOptions options) throws IOException` — Draws every page with the given options (null for the defaults).

#### XpsDocumentWriter

`final class XpsDocumentWriter implements DocumentFormatWriter` — Writes a document as XPS (ECMA-388), laid out as `PdfDocumentWriter` lays it out: the document is written as PDF into memory and each page translated into an XPS fixed page. Paths, strokes, clips, images, text in TrueType fonts (embedded, or the installed font standing in for a standard one), links and the metadata are carried over as XPS; text in other fonts as its outlines; shadings, patterns, blend modes and soft masks as images.

- `new XpsDocumentWriter()` — Creates the writer.
- `WriteResult write(PortableDocument document, OutputStream output) throws IOException`
- `WriteResult write(PortableDocument document, OutputStream output, PdfWriteOptions options) throws IOException` — Writes the document as XPS with the given layout options (null for the defaults); encryption, a signature and PDF/A are ignored.

## reglet-css

### com.maganati.reglet.css

#### HtmlPdfOptions

`record HtmlPdfOptions(PageSize pageSize, PageMargins margins, PdfWriteOptions pdf)` — Options of `HtmlPdfWriter`.

- `new HtmlPdfOptions(PageSize pageSize, PageMargins margins, PdfWriteOptions pdf)` — Creates the options.
- `static final HtmlPdfOptions DEFAULT` — The options with their defaults: A4, 10 mm margins, the default PDF options.
- `PageMargins margins()`
- `PageSize pageSize()`
- `PdfWriteOptions pdf()`
- `HtmlPdfOptions withMargins(PageMargins value)` — These options with other page margins.
- `HtmlPdfOptions withPageSize(PageSize value)` — These options with another paper.
- `HtmlPdfOptions withPdf(PdfWriteOptions value)` — These options with other PDF options.

#### HtmlPdfWriter

`final class HtmlPdfWriter` — Writes HTML as PDF with a CSS layout: the boxes of CSS 2.1 laid out on pages, not mapped to the document model as `com.maganati.reglet.html.HtmlDocumentReader` does: blocks and inline text with the box model (margins that collapse, padding, borders, backgrounds), lists, tables, floats, positioned boxes, flex containers, grids, images from `data:` URIs and pages from `@page` with their margin boxes and named pages. Nothing is fetched: external style sheets and images are left out.

- `new HtmlPdfWriter()` — Creates the writer.
- `WriteResult write(String html, OutputStream output) throws IOException` — Writes an HTML document or fragment as PDF with the default options.
- `WriteResult write(String html, OutputStream output, HtmlPdfOptions options) throws IOException` — Writes an HTML document or fragment as PDF; the result holds the warnings: what the layout left out or laid out otherwise than CSS says.
- `WriteResult write(byte[] html, OutputStream output) throws IOException` — Writes HTML given as bytes with the default options.
- `WriteResult write(byte[] html, OutputStream output, HtmlPdfOptions options) throws IOException` — Writes HTML given as bytes, its encoding taken from a byte order mark or `<meta charset>` (UTF-8 by default).

## reglet-html

### com.maganati.reglet.html

#### HtmlDocumentReader

`final class HtmlDocumentReader implements DocumentFormatReader` — Reads HTML into the content model (ADR-0032): a tolerant subset reader. It maps text, headings, lists, tables, images from `data:` URIs and links; it never fetches anything and drops scripts and styles.

- `new HtmlDocumentReader()` — Creates the reader.
- `ReadResult read(InputStream input) throws IOException`
- `static String toXhtml(String html)` — Writes HTML as XHTML, so an XML parser reads it: the tree as a browser builds it (implied end tags, void elements such as `<meta>` or `<br>`, unquoted attributes, any case) in XML syntax with lowercase names, under `<!DOCTYPE html>`. Comments, scripts and processing instructions are left out, and so are tags and attributes whose names XML cannot take (their content stays). The text and the style sheets are kept.
- `static String toXhtml(byte[] html)` — Writes HTML bytes as XHTML (see `toXhtml(String)`), read in their character set as the reader reads them: a byte order mark, else the `charset` of a meta tag (Windows-1252, ISO-8859-1, UTF-16), else UTF-8. The XHTML is text, so its meta tags name UTF-8, the encoding it is saved in.

#### HtmlDocumentWriter

`final class HtmlDocumentWriter implements DocumentFormatWriter` — Writes a `PortableDocument` as one self-contained UTF-8 HTML5 file (ADR-0032).

- `new HtmlDocumentWriter()` — Creates the writer.
- `WriteResult write(PortableDocument document, OutputStream output) throws IOException`
- `WriteResult write(PortableDocument document, OutputStream output, HtmlWriteOptions options) throws IOException` — Writes the document as HTML to the stream; null options use `HtmlWriteOptions.DEFAULT`.

#### HtmlWriteOptions

`final class HtmlWriteOptions extends WriteOptions<HtmlWriteOptions>` — Options for the HTML writer (ADR-0032).

- `new HtmlWriteOptions()` — Creates options with default values.
- `static final HtmlWriteOptions DEFAULT` — The default options.
- `boolean embedImages()` — Whether images are written as `data:` URIs (default); false drops them with a report.
- `HtmlWriteOptions withEmbedImages(boolean value)` — Returns a copy with `embedImages()` set.

## reglet-fonts

### com.maganati.reglet.fonts

#### FontCollection

`final class FontCollection` — An immutable collection of caller-provided fonts, grouped by family and style (normal, bold, italic, bold-italic). Family names are compared case-insensitively; the empty name stands for the default font of text without its own family. Every change yields a new collection.

- `static final FontCollection EMPTY` — An empty collection.
- `FontCollection add(FontFace face)` — Adds a style under its own family name.
- `FontCollection add(String family, FontFace face)` — Adds a style under a freely chosen family name (e.g. the name used in the document).
- `FontCollection add(String family, FontFace face, boolean bold, boolean italic)` — Adds a style with an explicitly specified style, for example when the information in the font file does not match.
- `FontCollection addDefault(FontFace face)` — Sets the default font for text without its own family (family name "").
- `FontCollection addFallback(FontFace face)` — Adds a style under its own family name and makes the family a fallback (`fallbackFamilies()`), for example a Japanese or Chinese font for text whose font has no East Asian characters. Adding a further style of a family that is a fallback already keeps its place.
- `boolean contains(String family)` — Whether the family is contained in the collection.
- `int count()` — Number of styles across all families.
- `List<FontFace> faces(String family)` — The styles of a family in the order normal, italic, bold, bold-italic (empty if the family is missing).
- `List<String> fallbackFamilies()` — The fallback families in the order they were added (`addFallback(FontFace)`): for a character the requested font does not have, the PDF takes the first of them that has it, as Word falls back to a font of the character's script.
- `Set<String> families()` — The family names of the collection, sorted case-insensitively (the empty name stands for the default font).
- `static FontCollection fromDirectory(Path directory)` — Loads all `.ttf` files and every font of the `.ttc` collections of a directory (non-recursive) under their family name. When several fonts claim the same family and style (Light, Condensed and Regular of one family are all "normal"), one is chosen as described at `fromSystem()`. Fonts that cannot be used (CFF outlines, a corrupted file) are skipped, as in `fromSystem()`: a font directory in the wild usually holds some.
- `static FontCollection fromSystem()` — Loads the installed TrueType fonts from the standard font directories of the platform. Files that are not TrueType outlines or are corrupted are skipped; directories that cannot be read are ignored. When several fonts claim the same family and style, the one whose weight is closest to 400 (700 for bold) wins, then the one with a plain style name (Regular, Bold, Italic, …), then the first in file order. A font's data is read when it is first needed and may be dropped when memory runs short; a font removed meanwhile then gives a `FontException`.
- `FontMatch match(String family, boolean bold, boolean italic)` — Chooses the best style of a family. Order: exact style; for bold-italic first bold, then italic; then normal; finally any style of the family. Missing attributes are marked as synthetic in the result.
- `FontCollection where(Predicate<FontFace> predicate)` — Internal API: a collection with only the faces that satisfy `predicate`.

#### FontEmbeddingPermission

`enum FontEmbeddingPermission` — Embedding right of a font per OS/2 `fsType` (bits 0–3). If several bits are set, the least restrictive right applies.

- `INSTALLABLE` — Installable: embedding without restriction allowed.
- `EDITABLE` — Editable: embedding allowed; the document may be edited.
- `PREVIEW_AND_PRINT` — Preview and print: embedding allowed; the document may only be viewed and printed.
- `RESTRICTED` — Restricted license: the font must not be embedded.

#### FontFace

`final class FontFace` — A validated, caller-provided TrueType font (one style, e.g. "Noto Sans Bold"). Supported are glyf-based TrueType fonts, also from a collection (`.ttc`), of which only the chosen font is kept and embedded; CFF-based OpenType fonts (OTTO) are rejected. The instance is immutable and can be used in parallel.

- `boolean allowsSubsetting()` — Whether the font may be reduced to the used glyphs when embedding (fsType bit 8 not set).
- `int ascent()` — Ascender above the baseline in font units (`hhea.ascender`), as the PDF writer uses it.
- `boolean canEmbed()` — Whether the outlines may be embedded: not for a restricted license and not if the font only allows bitmap embedding (fsType bit 9).
- `boolean canRender(String text)` — Whether the font can render all characters of the text.
- `byte[] data()` — Internal API: the unchanged bytes of the font file, without a copy; do not modify.
- `int descent()` — Descender below the baseline in font units, as a positive value (`-hhea.descender`).
- `FontEmbeddingPermission embedding()` — Embedding right per OS/2 `fsType`.
- `String familyName()` — Family name per font file (typographic family, otherwise name ID 1).
- `TrueTypeFont font()` — Internal API: the parsed font for the writers.
- `int glyphCount()` — Number of glyphs.
- `boolean isBold()` — Whether the file contains a bold style.
- `boolean isItalic()` — Whether the file contains an italic or oblique style.
- `int lineGap()` — Extra gap between lines in font units (`hhea.lineGap`).
- `static FontFace load(byte[] data)` — Loads and validates a font from bytes; of a collection (`.ttc`) its first font. The bytes are copied.
- `static FontFace load(byte[] data, String familyName)` — Loads the font of a family from bytes: of a collection (`.ttc`) the font whose `familyName()` is `familyName` (case-insensitive), such as "Microsoft YaHei" beside "Microsoft YaHei UI".
- `static List<FontFace> loadCollection(byte[] data)` — All fonts of a collection (`.ttc`) in their order there; a single font file gives one.
- `static List<FontFace> loadCollectionFile(Path path)` — All fonts of a collection file (`.ttc`); a single font file gives one.
- `static FontFace loadFile(Path path)` — Loads and validates a font from a file (`.ttf`; of a `.ttc` its first font).
- `static FontFace loadFile(Path path, String familyName)` — Loads the font of a family from a file, for example `loadFile(Path.of("C:/Windows/Fonts/msyh.ttc"), "Microsoft YaHei")`.
- `List<Integer> missingCodePoints(String text)` — The code points of the text without a glyph (deduplicated, in text order).
- `String postScriptName()` — PostScript name per font file.
- `String styleName()` — Style name per font file, e.g. "Bold Italic".
- `boolean supports(int codePoint)` — Whether the font contains a glyph for the code point.
- `int unitsPerEm()` — Font design units per em (`head.unitsPerEm`).
- `int weight()` — Weight (100–900; 400 = normal, 700 = bold).

#### FontMatch

`record FontMatch(FontFace face, boolean syntheticBold, boolean syntheticItalic)` — Result of a font selection: the matching style and the attributes still to be simulated.

- `new FontMatch(FontFace face, boolean syntheticBold, boolean syntheticItalic)` — Checks the face.
- `FontFace face()`
- `boolean syntheticBold()`
- `boolean syntheticItalic()`

## reglet-hyphenation

### com.maganati.reglet.hyphenation

#### HyphenationLanguages

`final class HyphenationLanguages` — The hyphenation patterns that ship with this module: the TeX patterns of the `hyph-utf8` project for several languages, unmodified. Pass the result to `PdfWriteOptions.withHyphenation`. The licences of the patterns are in `THIRD-PARTY-NOTICES.md` of the module.

- `static List<String> available()` — The language keys of the module, for example `de-1996` and `en-US`.
- `static boolean isAvailable(String language)` — Whether patterns exist for the language. Case does not matter; `de`, `de-DE` and `en` name the usual variant.
- `static HyphenationPatterns load(String language)` — Loads the patterns of a language (parsed once, then shared).

## reglet-xlsx

### com.maganati.reglet.xlsx

#### XlsxWorkbookReader

`final class XlsxWorkbookReader` — Reads an XLSX workbook into a `Workbook` (ADR-0043), narrow on purpose: sheets, cells with value, formula (and the value Excel cached for it), number format and style, merged ranges, column widths, row heights and the page setup with print area and repeated rows, PNG and JPEG images, theme and indexed colours (with tint) and the cells of shared formulas. Use `WorksheetCell.formattedText()` for the text Excel shows. Conditional formats, comments and the other features ADR-0043 leaves out are not read.

- `new XlsxWorkbookReader()` — Creates the reader.
- `Workbook read(InputStream input) throws IOException` — Reads a workbook from the stream; the stream stays open. Interrupting the thread cancels the read.

#### XlsxWorkbookWriter

`final class XlsxWorkbookWriter` — Writes a `Workbook` as an XLSX package (SpreadsheetML, ADR-0043): sheets, shared strings, styles, merged ranges, column widths, row heights, images, page setup, print area and repeated rows. Formulas are written without a cached value and Excel recalculates them on load.

- `new XlsxWorkbookWriter()` — Creates the writer.
- `WriteResult write(Workbook workbook, OutputStream output) throws IOException` — Writes the workbook with the default options.
- `WriteResult write(Workbook workbook, OutputStream output, XlsxWriteOptions options) throws IOException` — Writes the workbook to the stream; the stream stays open.

#### XlsxWriteOptions

`final class XlsxWriteOptions extends WriteOptions<XlsxWriteOptions>` — Options for the XLSX writer.

- `new XlsxWriteOptions()` — Creates options with default values.
- `static final XlsxWriteOptions DEFAULT` — Default options.

## reglet-ods

### com.maganati.reglet.ods

#### OdsWorkbookReader

`final class OdsWorkbookReader` — Reads an ODS workbook into a `Workbook` (ADR-0047 step 5), narrow on purpose as the XLSX reader: sheets, cells with value, formula (translated back to Excel's syntax, with the cached value), number format and style, rich text, merged ranges, column widths, row heights, images anchored at cells and the page setup with print area and repeated rows. Charts, comments, conditional formats and the features ADR-0047 leaves out are not read.

- `new OdsWorkbookReader()` — Creates the reader.
- `Workbook read(InputStream input) throws IOException` — Reads a workbook from the stream; the stream stays open. Interrupting the thread cancels the read.

#### OdsWorkbookWriter

`final class OdsWorkbookWriter` — Writes a `Workbook` as ODS (OpenDocument Spreadsheet, LibreOffice Calc; ADR-0047): sheets, text, rich text, numbers, dates, booleans, formulas (translated to OpenFormula without cached values; LibreOffice calculates them on load), cell styles (font, fill, borders, alignment, wrap, indent), merged ranges, column widths and row heights, number formats as ODF data styles, images anchored at cells, and the page setup (paper, orientation, margins, fit to pages, print area, repeated rows).

- `new OdsWorkbookWriter()` — Creates the writer.
- `WriteResult write(Workbook workbook, OutputStream output) throws IOException` — Writes the workbook with the default options.
- `WriteResult write(Workbook workbook, OutputStream output, OdsWriteOptions options) throws IOException` — Writes the workbook to the stream; the stream stays open. Interrupting the thread cancels the write.

#### OdsWriteOptions

`final class OdsWriteOptions extends WriteOptions<OdsWriteOptions>` — Options for the ODS writer.

- `new OdsWriteOptions()` — Creates options with default values.
- `static final OdsWriteOptions DEFAULT` — Default options.

## reglet-validation

### com.maganati.reglet.validation

#### DocumentValidator

`final class DocumentValidator` — Checks a document file for what Word, Excel, LibreOffice or a PDF reader would reject or offer to repair (ADR-0044). The format is recognised from the content: DOCX, XLSX and other Office Open XML packages (package structure and the ECMA-376 Transitional schemas, with markup compatibility as Office 2019 understands it), ODF packages (mimetype, manifest, well-formed XML, the ODF RELAX NG schemas) and PDF (header, cross-references, trailer, catalog, structure). Cancellation: interrupt the thread.

- `new DocumentValidator()` — Creates a validator; it keeps no state between validations.
- `static final int MAX_ISSUES` — The most findings one report collects.
- `ValidationReport validate(InputStream input) throws IOException` — Validates the file in the stream; the stream stays open.

#### ValidationReport

`record ValidationReport(String format, List<ValidationIssue> issues, boolean truncated)` — The result of a validation (ADR-0044).

- `new ValidationReport(String format, List<ValidationIssue> issues, boolean truncated)`
- `new ValidationReport(String format, List<ValidationIssue> issues)` — Creates a report that was not truncated.
- `List<ValidationIssue> errors()` — The errors only.
- `String format()`
- `boolean isValid()` — Whether there is no error (warnings allowed).
- `List<ValidationIssue> issues()`
- `boolean truncated()`
