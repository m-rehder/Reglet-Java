# Reglet for Java

**Create, read, convert and validate Word, Excel, LibreOffice, PDF, HTML, Markdown and RTF files in Java — with no dependencies.**

Reglet builds documents from one format-neutral model and writes them as **DOCX** (Word), **ODT** (LibreOffice),
**PDF** and **HTML**. It reads the same formats back, so it also converts between them. Beside documents it writes
and reads **workbooks** for Excel (XLSX) and LibreOffice Calc (ODS), and it **validates** DOCX, XLSX, ODT, ODS and PDF
files against their standards. It needs nothing but the JDK: no Office installation, no LibreOffice, no browser, no native libraries.

This is the Java port of Reglet for .NET: the same model, the same features and, where possible, byte for byte
the same files (deviations are listed in [PORTING.md](PORTING.md)).

*A reglet is the strip of wood a printer puts between paragraphs of metal type.*

## Install

Reglet needs Java 21 or later and runs on Windows, macOS and Linux. It is on Maven Central:

```xml
<dependency>
  <groupId>com.maganati</groupId>
  <artifactId>reglet</artifactId>
  <version>0.4.0</version>
</dependency>
```

`reglet` is the facade (`DocumentWriter`, `DocumentReader`, mail merge) and brings the DOCX, ODT, PDF, HTML, Markdown, RTF, DOC and font
modules with it; workbooks (`reglet-xlsx`, `reglet-ods`), the validator (`reglet-validation`), page images and XPS
(`reglet-imaging`), HTML laid out with CSS (`reglet-css`) and the hyphenation patterns (`reglet-hyphenation`) are dependencies of their own. Every module is a JPMS module and can be used on its own:

| Module | Contents |
| --- | --- |
| `reglet-core` | the document model, the workbook model, templates, search, fields |
| `reglet-docx`, `reglet-odt`, `reglet-pdf`, `reglet-html` | the writers and readers per format |
| `reglet-markdown` | Markdown (CommonMark with GitHub tables, strikethrough, task lists) and plain text, read and written |
| `reglet-rtf` | RTF 1.9, read and written |
| `reglet-doc` | Word 97–2003 (`.doc`), read |
| `reglet-imaging` | PDF pages and documents as PNG images, documents as XPS (optional) |
| `reglet-css` | HTML laid out with CSS as PDF, as a browser prints it (optional) |
| `reglet-fonts` | TrueType and OpenType fonts for the PDF |
| `reglet-xlsx` | Excel workbooks |
| `reglet-ods` | the same workbooks as ODS for LibreOffice Calc |
| `reglet-validation` | the document validator |
| `reglet-hyphenation` | hyphenation patterns of 24 languages (optional) |
| `reglet-mcp` | an MCP server for AI agents (see [reglet-mcp/README.md](reglet-mcp/README.md)) |

## Quick start

```java
PortableDocument document = PortableDocument.create()
    .metadata("Monthly report", "Example Ltd")
    .heading("March 2026")
    .paragraph(p -> p.text("Status: ").bold("on track"))
    .bulletList("Layout finished", "Proofs sent", "Printing next week")
    .table(t -> t.header("Metric", "Value").row("Pages", "40").row("Pictures", "12"))
    .build();

DocumentWriter.write(document, dir.resolve("report.docx"));
DocumentWriter.write(document, dir.resolve("report.odt"));
DocumentWriter.write(document, dir.resolve("report.pdf"));

// Read any supported file and save it in another format.
ReadResult read = DocumentReader.read(dir.resolve("report.docx"));
DocumentWriter.write(read.document(), dir.resolve("report.html"));
```

Workbooks (`reglet-xlsx`, `reglet-ods`) and validation (`reglet-validation`) in code:

```java
Workbook workbook = new Workbook();
Worksheet sheet = workbook.addWorksheet("Quotation");
sheet.cell("A1").setValue("Monitor arm");
sheet.cell("B1").setValue(4);
sheet.cell("C1").setValue(89.90);
sheet.cell("D1").setFormula("B1*C1");
sheet.cell("D1").setStyle(new CellStyle().withNumberFormat("#,##0.00").withFont(new CellFont().withBold(true)));
try (OutputStream file = Files.newOutputStream(dir.resolve("quotation.xlsx"))) {
    new XlsxWorkbookWriter().write(workbook, file);
}

// reglet-ods: the same workbook for LibreOffice Calc
try (OutputStream file = Files.newOutputStream(dir.resolve("quotation.ods"))) {
    new OdsWorkbookWriter().write(workbook, file);
}

try (InputStream input = Files.newInputStream(dir.resolve("report.docx"))) {
    ValidationReport report = new DocumentValidator().validate(input);
    for (ValidationIssue issue : report.issues()) {
        System.out.println(issue); // Error word/document.xml:12: The element ... is not allowed here
    }
}
```

Every writer returns the list of things a format could not show (for example a chart in HTML), so nothing is lost
silently.

## What it can do

| Area | Features |
| --- | --- |
| Text | Character and paragraph formatting, named styles, lists, links and bookmarks, right-to-left scripts, hyphenation |
| Layout | Page sizes and margins, sections, headers and footers, columns, footnotes and endnotes, table of contents, fields |
| Tables | Column widths (absolute, in percent of the table, fixed past the margin, or by content), widths up to 600 %, merged cells, shading, borders or none, cell padding per axis, table indent, rows kept on one page, repeating header rows, nested tables |
| Graphics | Pictures (PNG, JPEG, SVG; in the flow, floating or in a line of text), shapes and text boxes (floating, anchored to the page, margin or paragraph; with lists and tables inside), positioned areas with text and shapes at fixed places in the flow, editable charts, barcodes and QR codes, flow diagrams, formulas |
| Collaboration | Comments with replies, tracked changes |
| Automation | Find and replace, templates with placeholders and repeating rows, mail merge from CSV, JSON, XML or Excel |
| PDF | Embedded fonts with an East Asian font and fallback fonts for characters the named font lacks, PDF/A, encryption, digital signatures (incl. PAdES), form fields (written, and existing forms read, filled and flattened with `PdfForm`), watermarks, merge and split, text extraction, structure recovery (PDF to DOCX), pages drawn at fixed coordinates with text measurement (`PdfCanvas`), inspection of fonts and images for tests |
| HTML | Simple editable HTML in and out (`<style>` rules by type, class and id applied; margins as paragraph spacing, `table-layout: fixed`, absolute table widths; `HtmlDocumentReader.toXhtml` turns HTML 4 into XHTML; form controls as fillable form fields; tables read as a browser shows them, with percent column widths; page number fields read from `<span data-field="page">`); a page-faithful preview with the PDF's layout and embedded fonts, as a page or a fragment for a host page |
| HTML with CSS | `HtmlPdfWriter` (`reglet-css`) lays HTML out as PDF as a browser prints it: box model, tables, floats, positioning, flex containers and grids, `@page` with margin boxes and named pages, a tagged PDF; nothing is fetched |
| Markdown, RTF, DOC | Markdown (CommonMark with GitHub tables, strikethrough and task lists), plain text and RTF read and written, Word 97–2003 (`.doc`) read, DOCX as one XML file (Flat OPC) |
| Page images | PDF pages and documents as PNG with an own renderer, documents as XPS (`reglet-imaging`); BMP, GIF, TIFF, EMF and WMF pictures converted |
| Security | Encrypted DOCX and ODT, signed DOCX and ODT, limits against malicious input |
| Validation | `DocumentValidator` checks DOCX, XLSX, ODT/ODS and PDF files for what Word, Excel, LibreOffice and PDF readers reject: package structure, content types and relationships, the ECMA-376 schemas with Office's markup compatibility, ODF mimetype, manifest and the ODF 1.3/1.4 RELAX NG schemas, PDF cross-references, page tree, content streams and fonts; findings with part and line |
| AI agents | An MCP server (`reglet-mcp`) gives agents ten tools: create documents from Markdown, convert, read, fill templates, validate, create and read workbooks (XLSX or ODS), merge and split PDFs, draw a page as PNG; files only inside the directories it is given |
| Workbooks | Excel (XLSX) workbooks written and read: sheets, text, numbers, dates, rich text, formulas recalculated on open, number formats, fonts, fills, borders, alignment, merged cells, column widths and row heights, images, page setup with fit to page, print area and repeated rows; values formatted as Excel shows them |

The exact state of every feature per format is in the [feature matrix](docs/feature-matrix.md).

## Examples

The [example gallery](docs/examples.md) has forty-seven runnable examples — from "Hello World" to a complete invoice, a
report, a business letter and a calculation workbook (module `reglet-examples`):

```
mvn -o package -DskipTests
CP=$(ls -d */target/classes | tr '\n' ':')
java -cp "$CP" com.maganati.reglet.examples.Gallery --list
java -cp "$CP" com.maganati.reglet.examples.Gallery --out ./out
```

## Documentation

- [Example gallery](docs/examples.md) — what each example shows and where its code is.
- [Guide](docs/guide.md) — writer options per format, templates, workbooks and validation in detail.
- [API reference](docs/api-reference.md) — every public type and member on one line each, generated; made for
  search and for coding agents.
- [Feature matrix](docs/feature-matrix.md) — what each format supports, known limits.
- [Fields](docs/fields.md), [units](docs/units.md), [hardening](docs/hardening.md).
- [PORTING.md](PORTING.md) — how the port maps C# to Java, decisions and pitfalls.
- [llms.txt](llms.txt) — a short overview for coding agents.

## What Reglet is not

- Not a pixel-perfect Word or LibreOffice layout engine: the content is the same in every format, line and page breaks
  can differ with fonts and programs.
- Reading keeps the content and its formatting, not every detail of a foreign file; what cannot be mapped is reported.
- No OCR: a scanned PDF has no text to recover.

## Building

```
mvn -o test
```

The build compiles with `-Xlint:all -Werror` and runs about 1,300 tests, among them the compatibility tests ported
from the .NET version (`reglet-compat`) and the whole example gallery. Tests with external checkers (LibreOffice,
veraPDF, pyHanko, msoffcrypto-tool, an XML signature check) run when their environment variables are set; see
[reglet-compat/README.md](reglet-compat/README.md). Publishing is described in [RELEASING.md](RELEASING.md).

## Support

Reglet is free and stays free. If it saves you time, you can [buy me a coffee on Ko-fi](https://ko-fi.com/mrehder).

## License

Reglet is licensed under the [MIT License](LICENSE). It contains data from the Unicode Character Database, Adobe's
font metrics for the PDF standard fonts and the hyphenation patterns of hyph-utf8; see
[THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) and [reglet-hyphenation/THIRD-PARTY-NOTICES.md](reglet-hyphenation/THIRD-PARTY-NOTICES.md). The modules have no dependencies beyond the JDK.
