# Reglet guide

Writer options per format, document templates, Excel and LibreOffice workbooks, positioned areas, file validation, HTML laid out with CSS, page images and the MCP server in detail. For a first overview see the
[README](../README.md) and the [example gallery](examples.md).

## Format options

`DocumentWriter.write` accepts optional, format-specific options
(`DocxWriteOptions`, `OdtWriteOptions`, `PdfWriteOptions`, `HtmlWriteOptions`) based on `WriteOptions`. Options are immutable: every
`with…` call returns a changed copy.

- `withUnsupportedContent` (`WARN`/`FAIL`): unsupported features are collected as warnings or
  reported as errors (`UnsupportedFeatureException`) — never silent data loss.
- `withInvalidXmlCharacters` (`REPLACE`/`FAIL`): handling of characters that XML 1.0 forbids.
- `withLimits` (`ResourceLimits`): limits for image size, blocks, table cells, text length.
- `withCollectMetrics`: collects `WriteResult.metrics()` (duration, pages, bytes); default is `false`.
- `withStreamNonSeekableOutput`: also writes directly to a stream that is not a file, without building
  the output completely in memory first.

For Unicode in PDF the caller provides TrueType fonts (glyf-based `.ttf`). With
`FontCollection` (module `reglet-fonts`) real bold/italic files are embedded per
family; missing styles are reproduced synthetically:

```java
FontCollection fonts = FontCollection.EMPTY
    .add(FontFace.loadFile(regularFile))
    .add(FontFace.loadFile(boldFile))
    .addDefault(FontFace.loadFile(regularFile)); // text without its own family

DocumentWriter.write(document, pdf, new PdfWriteOptions().withFontCollection(fonts));
```

`FontFace` validates the file on load and reports family, style, embedding rights and missing
characters (`missingCodePoints`). The simpler variant `PdfWriteOptions.withFonts`
(family → bytes, synthetic styles) is retained. `write` returns a `WriteResult` with the
collected warnings.

Further PDF options are optional:

- `withHyphenation` (`HyphenationPatterns`): the words are broken at the positions that the
  patterns of the caller allow (Liang algorithm, TeX format). The optional module
  `reglet-hyphenation` ships 24 TeX pattern sets for 22 languages (`HyphenationLanguages.load("de")`);
  the other modules ship none. The soft hyphen (`U+00AD`) in the text is a break opportunity in every format.
- `withSignature` (`PdfSignatureOptions`, a certificate and its private key): the document is signed (RSA); the PDF
  carries a detached CMS SignedData (RFC 5652) in its signature dictionary. With `withPades(true)` the signature
  follows the PAdES baseline B-B (ETSI EN 319 142): the signed attributes name the certificate and the catalog holds
  a document security store. `withTimestamp` (`PdfTimestampOptions`, a TSA URL or a responder function) adds an
  RFC 3161 timestamp (B-T); `withLongTermValidation` (`PdfValidationData`) appends the validation material as a
  document security store with a VRI entry in an incremental update (B-LT), and `PdfDocumentTimestamp.add` appends
  a document timestamp. The caller supplies the certificate, the TSA and the validation data; trust and revocation
  are not evaluated.
- `withAnnotations` (`PdfAnnotation`): sticky notes, highlights, stamps and free text boxes;
  `PdfDocumentReader.readAnnotations` reads them back with their page.
- `withViewerPreferences`, `withPageLayout` and `withPageMode`: window flags and opening mode of the viewer;
  `PageTemplate.withPictureWatermark` (PNG/JPEG) draws a picture watermark behind every page.

The DOCX, ODT and PDF writers can protect a document:

- `DocxWriteOptions.withEncryption` (`DocxEncryptionOptions`) wraps the package in the ECMA-376 agile
  container; `DocxReadOptions.withPassword` or `DocumentReader.read(stream, format, password)` opens
  it. `PdfWriteOptions.withEncryption` writes R6/AES-256.
- `DocxWriteOptions.withSignature` (`DocxSignatureOptions`) adds an OPC/XML signature over the parts
  of the package; `DocxSignatureReader.read` verifies it and can check the certificate chain
  against caller-supplied trusted roots. `PdfSignatureReader.read` does the same for PDF
  signatures and document timestamps (byte range, CMS signature, time-stamp token).
- `OdtWriteOptions.withEncryption` (`OdtEncryptionOptions`) encrypts an ODT package as LibreOffice does;
  `OdtReadOptions.withPassword` opens it. `OdtWriteOptions.withSignature` (`OdtSignatureOptions`) signs it, and
  `OdtSignatureReader.read` verifies it.

## Floating images and shapes

A floating `ImageBlock` or `DrawingShape` (`wrap` other than `NONE`) is placed by `offsetX`/`offsetY` from
its column and paragraph. `horizontalRelativeTo` (`PAGE`, `MARGIN`, `COLUMN`, `CHARACTER`) and
`verticalRelativeTo` (`PAGE`, `MARGIN`, `PARAGRAPH`, `LINE`) change what the offsets count from;
`horizontalAlignment` (`LEFT`, `CENTER`, `RIGHT`) and `verticalAlignment` (`TOP`, `CENTER`, `BOTTOM`) replace
the offset. An object anchored to the page lands at the same place whatever paragraph carries it:

```java
ImageBlock image = new ImageBlock(png, ImageMediaType.PNG)
    .withWrap(ImageWrap.IN_FRONT)
    .withHorizontalRelativeTo(HorizontalAnchor.PAGE).withHorizontalAlignment(HorizontalFloatAlignment.RIGHT)
    .withVerticalRelativeTo(VerticalAnchor.PAGE).withOffsetY(Length.fromMillimeters(15));
```

## Positioned areas

`new PositionedArea(width, height, items)` (ADR-0048) is a block of fixed size in the flow whose `DrawingShape` items
(text boxes, rectangles, lines) sit at their `offsetX`/`offsetY` from the area's top left corner, for forms with a
fixed grid. The text of a text box has no inset and is clipped to its box; the PDF moves on by exactly the area's
height, also in a table cell. DOCX and ODT write the area as a group, HTML as a `position:relative` box with
`position:absolute` children, and the HTML reader reads that form back (lengths also in `mm`, `cm` and `in`).

```java
PositionedArea area = new PositionedArea(Length.fromMillimeters(170), Length.fromMillimeters(45), List.of(
    new DrawingShape(ShapeKind.TEXT_BOX, Length.fromMillimeters(85), Length.fromMillimeters(40),
            List.of(new Paragraph(new TextRun("Sample Ltd")), new Paragraph(new TextRun("1 Example Street"))), null)
        .withOffsetX(Length.fromMillimeters(0)).withOffsetY(Length.fromMillimeters(5)),
    new DrawingShape(ShapeKind.RECTANGLE, Length.fromMillimeters(60), Length.fromMillimeters(20))
        .withOffsetX(Length.fromMillimeters(110)).withOffsetY(Length.ZERO).withOutline(new Color(0, 0, 0))));
```

## Drawing a PDF page by page

`PdfCanvas` writes a PDF whose pages are drawn at fixed coordinates instead of laid out: data sheets,
forms, labels. Units are points, the origin is the top left of the page and y points down.

```java
PdfCanvas canvas = new PdfCanvas(new PdfWriteOptions().withFontCollection(fonts));
canvas.setMetadata(new DocumentMetadata().withTitle("Production data sheet").withCreator("Example app 1.0"));
PdfCanvasFont font = new PdfCanvasFont("Narrow Sans");
PdfCanvasPage page = canvas.addPage(PageSize.A3, PageOrientation.LANDSCAPE);
page.translate(20, 20);
page.drawRectangle(0, 0, 120, 20, Color.fromRgb(220, 220, 220), null, 1);
page.drawLine(0, 20, 120, 20, 0.5, null);
page.drawText("Part no.", font, 8, 2, 10, TextAnchor.CENTER_LEFT, null);
page.drawText("Sheet 1", font, 8, page.width() - 40, 10, TextAnchor.CENTER_RIGHT, null);
page.drawImage(png, 600, 40, 300, 200);
canvas.write(stream);
```

- `measureText` (on the canvas, before any page exists, or on a page) returns the width exactly as
  `drawText` draws it: same font, shaping and kerning. Text drawn at `right - measureText(...)` ends at `right`.
- `TextAnchor` places the top, the vertical centre or the baseline of the line box at the point. The
  line box runs from the ascender to the descender of the hhea table; `FontFace.ascent()`, `descent()`
  (positive), `lineGap()` and `unitsPerEm()` give the same values, so a line height is
  `size * (ascent + descent + lineGap) / unitsPerEm`.
- `drawImage` stretches a PNG or JPEG into the rectangle; the same bytes are embedded once.
  `ImageInfo.read(bytes)` gives the pixel size and the DPI from the header without decoding.
- `translate`, `saveState` and `restoreState` move the origin; there is no rotation or clipping.
- The file is written with the same `PdfWriteOptions` as a flow document: embedded and subset fonts,
  PDF/A, encryption, signature, viewer settings.

`PdfInspection.read(stream)` lists per page the size, the fonts (base name without subset prefix,
embedded, subset) and the image XObjects with their pixel size, for tests of written files.

## A preview as paged HTML

`PdfDocumentWriter.writeHtml` writes the pages the PDF writer would produce as HTML, for a preview in a web view
that looks like the saved file: the same page count, page breaks, line breaks, headers, footers with their page
numbers, landscape sections and floating objects. Every page is a `div` with the class `{prefix}page` and the page's
size in points, holding an SVG with the drawing and real text: it can be selected, copied and found, in the order
`PdfDocumentReader` extracts it. The fonts of `PdfWriteOptions.fontCollection` that the pages use are embedded as
`@font-face`, reduced to the characters the pages write with them (whole when the font's licence forbids subsetting); every text run is stretched to the PDF's width, so it ends where it ends in the PDF. `PdfCanvas.writeHtml`
does the same for a canvas.

```java
PdfHtmlOptions html = new PdfHtmlOptions().withOutput(HtmlOutput.FRAGMENT).withClassPrefix("doc-");
new PdfDocumentWriter().writeHtml(document, stream, pdfOptions, html);
canvas.writeHtml(sheetStream, html);
```

A fragment is one `div` with the class `{prefix}document`; its styles select only prefixed classes, and ids and font
families carry a token of the document, so several fragments live on one host page. The host decides the background,
the gap between the pages (`.doc-page { margin: ... }`) and the zoom (CSS `zoom` or `transform` on the root).

## Templates

A DOCX template supplies the design and named placeholders `{{Name}}`. When writing, the
template's package is adopted and its body and referenced headers/footers are patched; styles
and other parts are preserved:

```java
DocumentTemplate template = DocumentTemplate.fromBytes(Files.readAllBytes(letterhead))
    .body("Content")                                  // the document's paragraphs land here
    .bindText("Date", LocalDate.now().toString());

DocumentWriter.write(document, letter, new DocxWriteOptions().withTemplate(template));
```

The same applies to ODT via `OdtWriteOptions.withTemplate` (patch of `content.xml`). For PDF,
`PdfWriteOptions.withPageTemplate` instead defines headers/footers, watermarks and page frames
from the model.

A placeholder that stands alone in a paragraph is replaced by the bound blocks (headings,
lists, tables, images); a placeholder inside a paragraph by inline text. The paragraph and run
styles at the placeholder apply as the basis for the inserted content. If the body placeholder
is missing, the content is appended at the end; unbound placeholders remain and are reported.
The same bindings also replace placeholders in headers and footers. The body placeholder
applies only to the document body.

DOCX templates can also use Word `MERGEFIELD` fields with inline bindings such as `bindText`.
Simple fields and ordinary begin/separate/end fields are supported, including quoted names and
`\* MERGEFORMAT`, `\* Upper`, `\* Lower`, and conditional `\b` / `\f` text. The latter four
require text-only bindings; case switches cannot be combined with `\b` or `\f`.
Names are matched without regard to case. Nested fields, other switches,
block bindings and unbound fields remain unchanged and are reported; Word merge ranges are not
expanded by this feature.

Optionally declare a placeholder type before binding it:

```java
DocumentTemplate checkedTemplate = template
    .declare("Amount", TemplatePlaceholderType.NUMBER)
    .bindText("Amount", "1234.50");
```

Types include text, ISO dates (`yyyy-MM-dd`), invariant decimal numbers, images and fields.
Invalid values throw `IllegalArgumentException`; repeated-row values are checked before writing too.

To repeat several paragraphs or table rows, place `{{Repeat:People}}` and `{{EndRepeat}}` in
their own paragraphs or rows and provide the data with `template.repeatRegion("People", rows)`.
Regions may nest using shared named data sets. Source content that cannot safely be duplicated
is reported and left unexpanded.

For different inner rows per outer row, use `repeatNestedRegion` with `TemplateRegionRow`:

```java
List<TemplateRegionRow> rows = List.of(
    new TemplateRegionRow(Map.of("Customer", "Ada"),
        Map.of("Items", List.of(new TemplateRegionRow(Map.of("Item", "Book"))))));
DocumentTemplate nestedTemplate = template.repeatNestedRegion("Customers", rows);
```

The corresponding `{{Repeat:Items}}` region uses that customer's rows. An explicitly empty inner
set produces no content; an absent set falls back to a shared set registered with `repeatRegion`.

An Excel workbook can supply the rows: the first row of its first sheet (or of a named range,
`MergeDataSource.fromExcelFile(path, rangeName)`) contains the placeholder names:

```java
List<Map<String, String>> customerRows = MergeDataSource.fromExcelFile(customers);
DocumentTemplate customerTemplate = template.repeatRegion("Customers", customerRows);
```

For DOCX files that also need to display in older Word versions, supply a raster preview of an SVG:

```java
ImageBlock logo = new ImageBlock(svgBytes, ImageMediaType.SVG)
    .withRasterFallback(new ImageBlock(pngBytes, ImageMediaType.PNG));
```

## Workbooks (XLSX and ODS)

The module `reglet-xlsx` writes and reads Excel workbooks; `reglet-ods` writes and reads the same workbook as ODS for
LibreOffice Calc. The model lives in `reglet-core` beside the document model,
but unlike a document it is mutable and filled cell by cell:

```java
Workbook workbook = new Workbook();
Worksheet sheet = workbook.addWorksheet("Costs");           // Excel's name rules are checked here
sheet.cell("A1").setValue("Item");
sheet.cell(2, 1).setValue(LocalDate.now());                 // a date gets Excel's short date format
sheet.cell("B2").setFormula("SUM(B3:B9)");                  // calculated by Excel when it opens the file
sheet.setStyle("A1:B1", style -> style.withFont(style.font().withBold(true)).withFill(Color.fromHex("D9D9D9")));
sheet.setOutsideBorder("A1:B9", new CellBorderLine(CellBorderStyle.MEDIUM));
sheet.merge("A10:B10");
sheet.columnWidths().put(1, 30.0);                          // as Excel shows it (Format → Column Width)
sheet.setPageSetup(new SheetPageSetup().withFitToPagesWide(1).withFitToPagesTall(0).withRepeatRows(new SheetPageSetup.Rows(1, 1)));
new XlsxWorkbookWriter().write(workbook, stream);
```

- Formulas are written without a cached value; Excel and LibreOffice calculate them on open. There is no calculation
  engine.
- `XlsxWorkbookReader.read` reads a workbook back: values, formulas (shared formulas expanded), number formats,
  styles with theme and indexed colours resolved, merged ranges, sizes, images and the page setup.
- `cell.formattedText(locale)` gives the text Excel shows for a value and its number format (sections, conditions,
  scientific notation, fractions, dates and elapsed time).
- `cell.evaluate()` calculates a cell for tests: references (also `Sheet2!B3`), `SUM` and `PRODUCT` over ranges,
  `+ - * / ^`, sign, `%` and parentheses; anything beyond throws a `FormulaException` with the reason.
- An indent applies to left or right aligned cells; an indented General cell is written left aligned.
- The module `reglet-ods` writes the same workbook as ODS for LibreOffice Calc (`new OdsWorkbookWriter().write(workbook, stream)`)
  and reads one back (`OdsWorkbookReader`, also LibreOffice's own files): formulas are translated to OpenFormula and
  calculated by LibreOffice on load, number formats become ODF data styles. What ODS cannot show (a defined name in a
  formula, engineering notation, …) is reported as a warning.

## Validating files

The module `reglet-validation` checks a file for what Word, Excel, LibreOffice or a PDF reader would reject:

```java
ValidationReport report = new DocumentValidator().validate(stream);   // the format is recognised from the content
if (!report.isValid()) {
    for (ValidationIssue issue : report.errors()) {
        System.out.println(issue.part() + ":" + issue.line() + " " + issue.message());
    }
}
```

- DOCX, XLSX and other Office Open XML packages: package structure, content types, relationships, and the ECMA-376
  Transitional schemas after markup compatibility as Office 2019 reads it (with the JDK's XML schema validator, so the
  wording of schema findings differs from the .NET version; severity, part and line are the same).
- ODT and ODS: mimetype and manifest, and the ODF 1.3 or 1.4 RELAX NG schema (markup in foreign namespaces, such as
  LibreOffice's `loext`, is removed first).
- PDF: header, cross-references, trailer, stream lengths, page tree, page boxes, content operators, fonts and
  annotations. PDF/A conformance is not checked; use veraPDF for that.
- A warning opens but may lose something; an error is what a program refuses or offers to repair.

## Markdown, RTF and old Word files

The facade reads and writes Markdown (`.md`), plain text (`.txt`) and RTF (`.rtf`) like the other formats and reads
Word 97–2003 files (`.doc`); the format comes from the file extension or a `DocumentFormat`:

```java
ReadResult letter = DocumentReader.read(dir.resolve("letter.rtf")); // also .md, .txt and .doc
DocumentWriter.write(letter.document(), dir.resolve("letter.docx"));
DocumentWriter.write(letter.document(), dir.resolve("letter.md"));
```

- Markdown is CommonMark with GitHub's tables, strikethrough and task lists. A thematic break `---` is a page break; pictures come from
  `data:` URIs only.
- `DocumentFormat.FLAT_OPC` (`.xml`) is a DOCX package as one XML file, Word's "Word XML Document"; `DocxFlatOpc` converts between the two
  without the model.
- BMP, GIF and TIFF pictures are read as PNG, EMF and WMF as SVG; `ImageConversion` does the same for single pictures.

What each format keeps is in the [feature matrix](feature-matrix.md).

## HTML as PDF with CSS

`DocumentReader` maps HTML to the document model, which suits editing. `HtmlPdfWriter` (module `reglet-css`) lays the HTML out as a browser
prints it: the box model, tables, floats, positioned boxes, flex containers and `@page` with its headers, footers and page numbers:

```java
Path html = dir.resolve("invoice.html");
try (OutputStream pdf = Files.newOutputStream(dir.resolve("invoice.pdf"))) {
    HtmlPdfOptions options = HtmlPdfOptions.DEFAULT.withPageSize(PageSize.LETTER);
    WriteResult result = new HtmlPdfWriter().write(Files.readAllBytes(html), pdf, options);
    result.warnings().forEach(warning -> System.out.println(warning.message())); // what CSS asks for and is not drawn
}
```

- The options hold the paper and margins when `@page` gives none (A4 and 10 mm by default) and the `PdfWriteOptions`, for example the fonts
  to embed or PDF/UA.
- Nothing is fetched: pictures come from `data:` URIs, style sheets from `<style>`. Grid containers are laid out as blocks; form controls, inline
  SVG and background images are not drawn. All of it is reported as a warning.

## Pages as images and XPS

The module `reglet-imaging` draws PDF pages as PNG images with its own renderer and writes documents as XPS, laid out as their PDF:

```java
try (InputStream pdf = Files.newInputStream(dir.resolve("report.pdf"))) {
    PdfPageImage page = PdfRasterizer.renderPage(pdf, 1, new PdfRasterOptions().withResolution(150));
    Files.write(dir.resolve("report.png"), page.png());
}

try (OutputStream xps = Files.newOutputStream(dir.resolve("report.xps"))) {
    new XpsDocumentWriter().write(document, xps);
}
```

- `DocumentRasterizer.renderPages` draws a document without writing the PDF first; the result also holds the writer's warnings.
- Fonts a PDF does not embed are drawn with installed ones; `PdfRasterOptions.withFontCollection` replaces them by your own.

## MCP server for AI agents

`reglet-mcp` makes Reglet a tool server for agents over the Model Context Protocol. `tools/mcp-image.sh` builds a
self-contained runtime image (no installed Java needed); setup in [reglet-mcp/README.md](../reglet-mcp/README.md):

```
tools/mcp-image.sh
claude mcp add reglet -- /path/to/reglet-mcp/bin/reglet-mcp --root ~/Documents/reports
```

- Tools: `create_document` (from Markdown: `#` headings, `**bold**`, `*italic*`, `` `code` ``, `-` and `1.` lists, pipe
  tables, `---` page break), `convert_document`, `read_document`, `fill_template`, `validate_file`, `create_workbook`,
  `read_workbook` (both `.xlsx` or `.ods`), `merge_pdfs`, `extract_pdf_pages`, `render_page` (a page as PNG).
- Files are used only inside the `--root` directories (default: the working directory); paths are relative to the
  first root, and neither `..` nor a symbolic link leads out. An existing file is replaced only with `overwrite: true`.
- Errors about the input come back as tool errors the agent can read.
