# Java port of Reglet

Reference: `~/Projects/Reglet` (the .NET original), at **`3b7588f`** (2026-11-27; core against `d363e51`, plus `EastAsianLatinSpacing`/`EastAsianDigitSpacing` from `3b7588f`).
Goal: the same features and, where possible, byte-identical output to .NET.

## Decisions

- **Java 21** as the minimum version (`maven.compiler.release=21`), built and tested with JDK 25. Reason: records, sealed
  types and pattern-matching `switch` are enough; 21 reaches more users than 25.
- **Maven**, one module per .NET project: `reglet-core`, `reglet-fonts`, `reglet-docx`, `reglet-odt`, `reglet-pdf`,
  `reglet-html`, `reglet-xlsx`, `reglet-ods`, `reglet-validation`, `reglet-hyphenation`, `reglet` (facade), later `reglet-mcp`.
  Modules go into the parent POM only when their port starts.
- **No dependencies** except JUnit 5 (test only). `-Xlint:all -Werror` like `TreatWarningsAsErrors`.
- groupId `com.maganati` (Maik's decision, 2026-11-27; domain maganati.com, confirm via DNS TXT before the first release to Maven Central),
  packages under `com.maganati.reglet` (Maik's decision, 2026-11-27: Java convention with a domain prefix; no GitHub name in the
  project), one JPMS module per Maven module (`com.maganati.reglet.core`, `com.maganati.reglet.fonts`, `com.maganati.reglet.xlsx` …).
  The POM `url` is `https://maganati.com`.

## Mapping C# → Java

| C# | Java |
|---|---|
| `namespace Reglet` (all projects) | `com.maganati.reglet` (core, public); format modules have their own packages `com.maganati.reglet.docx`, `….pdf` … (JPMS forbids split packages) |
| `internal` type | `public` type in `com.maganati.reglet.internal` (or `….<module>.internal`), exported via `exports … to` to sibling modules only |
| `internal` member of a public type | package-private if only used in the package; otherwise `public` with the Javadoc note "Internal API" |
| `private protected` constructor | package-private constructor |
| `readonly record struct` / `record` | `record` (validation in the compact constructor) |
| Property `Points` | accessor `points()` (record), or without `get`: `x()` |
| `enum` `Points` | `POINTS` |
| `ArgumentOutOfRangeException`/`ArgumentException` | `IllegalArgumentException` |
| `ArgumentNullException` | `NullPointerException` (`Objects.requireNonNull`) |
| `InvalidOperationException` | `IllegalStateException` |
| `ToString("0.###", Invariant)` | `NetFormat.fixed(v, 3)` (15 significant digits, then rounded half away from zero, "-0" stays) |
| `ReadOnlySpan<byte>` | `byte[]` + offset/length |
| `{ get; init; }` + `with { X = v }` | **Wither** (Maik's decision): getter `x()`, copy `withX(v)`; classes with `implements Cloneable` and a private `copy()` via `super.clone()` |
| C# `record` with init props (value equality) | `final class` with withers **and** `equals`/`hashCode` over all fields |
| `abstract class Block`/`Inline` with `private protected` | `abstract sealed class … permits …` (the list grows with the port; allows exhaustive `switch`) |
| `CancellationToken` | dropped; cancellation via thread interrupt (`Thread.interrupted()` → `CancellationException`) |
| `IDocumentReader`/`IDocumentWriter` | `DocumentFormatReader`/`DocumentFormatWriter` (the facade `DocumentReader`/`DocumentWriter` keeps its name) |
| `Task<WriteResult> WriteAsync(...)` | synchronous `WriteResult write(...)` (the .NET writers are synchronous anyway) |
| `Stream` | `InputStream`/`OutputStream` (do not close); "seekable" ≈ `FileOutputStream`/`FileInputStream`/`ByteArrayInputStream` |
| `ZipArchive` (read) | own `internal.ZipReader` (central directory, ZIP64), because `ZipFile` needs a file |
| `ZipArchive` (write) | `java.util.zip.ZipOutputStream` (deflate bytes differ from .NET; the unpacked parts are compared) |
| Regex with timeout | `java.util.regex` + a `CharSequence` that aborts after the deadline (JDK 25 short-circuits classic ReDoS patterns) |
| `DateTimeOffset` | `OffsetDateTime` |
| `DateTime` (cell values) | `LocalDateTime`; `FromOADate`/`ToOADate` → `NetDate` |
| Path as `string` (`LoadFile`, `FromDirectory`) | `java.nio.file.Path` |
| `IEnumerable` with `break` in the caller (`EnumerateMappings`) | visitor with a `boolean` return (`forEachMapping`) |
| `TryGetTable(tag, out o, out l)` | `table(tag)` → `Table(offset, length)` or `null` |
| `ModelCollections.Snapshot` | `List.copyOf` (NPE on `null` elements) |
| LINQ to XML (`XElement`, `XName`, `W + "p"`) | own tree in `…internal.xml` (`XElement`, `XName`, `W.name("p")`), own parser (`XmlParser`, no DTD, depth limit) |
| `XmlWriter` | `…internal.xml.XmlWriter`, byte-identical to .NET (declaration, `<a />`, escaping, namespace order) |
| `(string?)e.Attribute(n)` | `e.attributeValue(n)` |
| `ToString("R")`, `XmlConvert.ToString(double)` | `NetFormat.roundTrip`, `NetFormat.xmlDouble` |
| `bool?`, `double?`, `Length?` | `Boolean`, `Double`, `Length` (`null` = not set) |
| `X509Certificate2` with private key (signature) | `X509Certificate` + `PrivateKey` (`DocxSignatureOptions(certificate, privateKey)`) |
| `InvalidDataException` (facade, data sources) | `IOException` (the methods read anyway and throw `IOException`) |
| `IReadOnlyDictionary<string,string?>` with `OrdinalIgnoreCase` (data rows) | `TreeMap(String.CASE_INSENSITIVE_ORDER)`, unmodifiable; alphabetical order instead of insertion order (shortcut) |
| `X509RevocationMode` | `boolean checkRevocation` (`NoCheck` = false, `Online` = true) |
| `ref int nextRelationshipIndex` | `int[] next` (one element) |
| `new Guid(bytes).ToString("B")`, `Guid.Parse` | `NetGuid` in the DOCX module (byte order as in .NET) |

## Renamed types

`IRegletError` → `RegletError`, `IDocumentReader`/`IDocumentWriter` → `DocumentFormatReader`/`DocumentFormatWriter`, `CountingStream` → `CountingOutputStream`, `CommentScan`/`RevisionScan` → `MarkScan.comments()`/`revisions()`, `BidiResult` → `BidiAlgorithm.Result`, `MathBox`/`MathGlyphs`/`MathRule`/`MathPath` → `MathLayout.Box`/`Glyphs`/`Rule`/`Path`, `ModelCollections.Snapshot` → `List.copyOf`, `Workbook[name]` → `worksheet(name)`, `DocumentTemplate.Bind(name, IEnumerable<…>)` → `bindInlines`/`bindBlocks` (type erasure), `TryX(out …)` → returns `null`/`Optional`, `FontCollection.Empty`/`GetFaces` → `EMPTY`/`faces`, `FontFace.GetMissingCodePoints` → `missingCodePoints`, `TrueTypeFont.GetGlyphId`/`GetAdvanceWidth` → `glyphId`/`advanceWidth`, RELAX NG `Pattern` → `RngPattern` (next to `java.util.regex.Pattern`), `FontEmbedding.Select` returns `FontEmbedding.Selected(family, face)` instead of a tuple.

## Order

1. Core (model, lengths, colors, styles, fields, bidi, layout helpers, spreadsheet model)
2. Fonts
3. DOCX, ODT, HTML, XLSX
4. PDF
5. Validation, Hyphenation, Facade, MCP
6. Release to Maven Central (build prepared, instructions in `RELEASING.md`): first explain to Maik step by step how he confirms the namespace `com.maganati` (account on central.sonatype.com, create the namespace, verification code as a TXT record in the DNS of maganati.com at manitu.de), plus GPG signing and the publishing plugin

## Status

- [x] Skeleton, `Length`, `LengthUnit`, `Block`, `PageBreak`, `Inline`, `NetFormat`
- [x] Core batch 1: simple enums, fields without data, `ImageCrop`, `DateField`, `TrackedChangeEnd`, `AlphabeticalIndex`, OPC constants, `CanvasBlock`
- [x] Core batch 2/3: fields, bookmarks, exceptions, `Color`, borders, `TextRun`, `ParagraphStyle`, `CharacterStyle`, tab stops, `Typography`
- [x] XML foundation: `XmlWriter`, `XElement` tree, `XmlParser` (tested against .NET output)
- [x] Core batch 4–6: paragraph, lists, section, document, tables, images, builder, options, metadata, shapes, forms, OLE, charts, diagrams (+ layout), equations (+ layout), barcodes, QR (checked against .NET)
- [x] Core batch 7–9: style resolution, layout helpers, search (regex time limit), OPC writer, `ZipReader`, `ReaderGuard`, scans, editing bookmarks/revisions, fields (against .NET), hyphenation, C14N (against .NET), bidi (500 cases against .NET)
- [x] Core batch 10: templates (`DocumentTemplate`, `Template*`), spreadsheets (`Workbook`, formulas, `CellFormatter` against 1448 .NET cases)
- [x] **Core complete** (2026-11-27)
- [x] Fonts: `reglet-fonts` (`FontFace`, `FontCollection`, `FontMatch`, `FontEmbeddingPermission`; internal `TrueTypeFont`, `FontEmbedding`), 491 macOS system fonts identical to .NET
- [x] XLSX: `reglet-xlsx` (writer, reader, `XlsxFormula`, `Palette`), all 12 package parts of the sample workbook byte-identical to .NET
- [x] ODS: `reglet-ods` (writer, reader, `OdsFormula`, `OdsNumberFormat`, own small package writer), at .NET `34eac9c` (2026-12-01),
  plus the workbook changes up to then in core (`CellFormatter`: fixed denominators, slash in quotes) and xlsx
  (`_xlfn.` prefixes, whole rows/columns as a merge, hidden rows). Tests: `OdsTest` (all `OdsChecks`, the
  LibreOffice cases with `REGLET_SOFFICE`, passed against LibreOffice 26.8). Java does not need `ReaderGuard.LoadXmlPreservingWhitespace`:
  `ReaderGuard.loadXml` already keeps whitespace (checked against .NET: `XDocument.Load(XmlReader)` keeps it too)
- [x] HTML: `reglet-html` (reader with a tolerant parser, writer), 18 read cases and one writer sample identical to .NET (output and warnings); the page-faithful HTML (`HtmlPagedChecks`, ADR-0039) belongs to the PDF module
- [x] DOCX: `reglet-docx` (writer, reader, chart reader, templates with binder and `DocxMergeNumber`, Agile encryption with MS-CFB, OPC signature). Against .NET: sample document with 21 package parts byte-identical; Word-like test file and sample read the same (warnings, HTML, package after a change); template case with 11 parts the same; 1870 number pictures the same; encryption and signature crosswise (Java opens/verifies .NET files and vice versa). Reference programs in `tools/port/dotnet-ref/docx/`
- [x] ODT: `reglet-odt` (writer, reader, chart reader, templates with binder, ODF encryption AES-256/PBKDF2, XML signature). Against .NET
  (`3e74158`, since `3b7588f` only PDF changed): two writer samples byte-identical (10 and 12 parts), four read cases the same (warnings, HTML,
  package after a text and a metadata change; two of them real LibreOffice files), two templates the same (Reglet and LibreOffice),
  encryption and signature crosswise. Reference programs in `tools/port/dotnet-ref/odt/`
- [x] PDF: `reglet-pdf` (layout and writer with standard and embedded fonts incl. shaping, SVG, images, forms, annotations,
  PDF/A-2b/3b, encryption, PAdES signature with timestamp and LTV; reader with text extraction, structure and equation detection;
  page-faithful HTML; page operations, rewriter, inspection, document timestamp, signature validation). Against .NET (`3e74158`): three
  writer samples object-identical (65/58/43 objects after inflate), HTML the same except for the document token, five read cases the same (two of them
  LibreOffice PDFs), page operations and rewrite byte-identical, signatures, timestamps and encryption crosswise. Reference programs in
  `tools/port/dotnet-ref/pdf/`
- [x] Validation: `reglet-validation` (`DocumentValidator`, `ValidationReport`; OOXML with package checks, Markup Compatibility and the
  ECMA-376 schemas via `javax.xml.validation`, ODF with an own RELAX NG validator against ODF 1.3/1.4, PDF structure). `ValidationIssue`
  and `ValidationSeverity` live in core (`com.maganati.reglet`), `IssueList` in `internal`, the PDF check as `PdfValidator`/`PdfStructure`
  in `reglet-pdf` (needs its parser). Against .NET (`3e74158`): 65 cases of the C# `ValidationChecks` and the parity files of DOCX, ODT
  and PDF give the same reports; for XSD findings only the wording differs (Xerces). Reference in `tools/port/dotnet-ref/validation/`
- [x] Hyphenation: `reglet-hyphenation` (`HyphenationLanguages` in `com.maganati.reglet.hyphenation`, 24 hyph-utf8 patterns as resources,
  `THIRD-PARTY-NOTICES.md` in the module). All languages the same as .NET (pattern count, minimum lengths, break points of 25 words;
  `tools/port/dotnet-ref/hyphenation/`). The PDF case of the C# checks is `PdfHyphenationLanguagesTest` in `reglet-pdf`
- [x] Facade: module `reglet` (JPMS `com.maganati.reglet`), package `com.maganati.reglet.facade` (the package `com.maganati.reglet` belongs to core):
  `DocumentWriter`, `DocumentReader`, `DocumentFormat` (`DOCX`…), `MailMerge.merge`, `MergeDataSource` (CSV, XML, JSON, xlsx including
  a named range), `MergeJsonReader`. Tests: `MergeDataSourceChecks` complete, the facade cases of `FacadeChecks` and
  `MailMergeChecks`; 21 data sources with edge cases give the same rows and messages as .NET (`tools/port/dotnet-ref/facade/`).
  Added later: all template cases of `MailMergeChecks` (`MailMergeTemplatesTest`, 28) and the cross-format cases of
  `FacadeChecks` (`CrossFormatTest`: headings, colors, image scaling, table widths, warnings, limits, embedded font).
  Found on the way: `DocumentTemplate.snapshotRows`/`TemplateRegionRow` copied rows into a `LinkedHashMap` and lost the
  case-insensitive comparison (the type check did not find `Amount` under `amount`); now `DocumentTemplate.copyRow`.
  Remaining difference: Java copies the rows when they are passed in, .NET keeps the caller's dictionary (later changes take effect there)
- [x] MCP: `reglet-mcp` (JPMS `com.maganati.reglet.mcp`), Maik's decision 2026-11-28: **own JSON-RPC over stdio without
  dependencies** instead of the MCP Java SDK (`Json`, `McpServer` with initialize/ping/tools/list/tools/call), tools as in .NET
  (`DocumentTools`, `PathPolicy`, `DocumentText`, `MarkdownDocument`). Start:
  `java -p <module-path> -m com.maganati.reglet.mcp/com.maganati.reglet.mcp.McpServer [--root DIR]…`. Tests: `Reglet.Mcp.Tests`
  complete (the stdio session over pipes in process, also checked once as a real process). Input schemas by hand,
  not byte-identical to the .NET SDK; requests are answered in order, `notifications/cancelled` cancels nothing
- [x] C# compatibility tests as JUnit: module `reglet-compat` (tests only, classpath), mapping in `reglet-compat/README.md`; as of 2026-11-28: all 126 files (without Program, TestRunner, GoldenPaths; FidelityChecks and VisualRegressionChecks deliberately not, see README), without differences (golden files character-identical); found on the way: `CertificateChain` did not check the validity of the trust anchor, `XmlParser` counted the depth one off from `XmlReader.Depth` (both fixed)
- [x] Starting `reglet-mcp`: `tools/mcp-image.sh` builds a standalone image with `jlink` (≈ 39 MB, `reglet-mcp/target/reglet-mcp/bin/reglet-mcp`, no installed Java needed); instructions in `reglet-mcp/README.md`. No shade/assembly JAR, because these plugins are not available offline and the image runs without a JDK anyway
- [x] Examples: module `reglet-examples` (not published), the 47 examples of `examples/Gallery` against the public API only;
  `GalleryTest` runs the whole gallery in the build (every file validated and read back). Usage in `reglet-examples/README.md`.
  Found on the way: the validator rejected `xml:space` on the simple-typed `<t>` in `sharedStrings.xml` (Xerces), .NET allows
  `xml:space`/`xml:lang` on every element; and `XmlParser` accepted any `xml:space` value, `XmlReader` only `default`/`preserve`
  (both fixed, parity cases `xlsx-xmlattr-*`). `examples/LivePreview` (Blazor in the browser) not ported
- [x] At .NET 1.13.0 (`3ad069b`, 2026-12-04): existing AcroForms (`PdfForm`, ADR-0052), tagged form fields, HTML form controls (ADR-0051), `toXhtml(byte[])`, ODT MultiLine. `PdfFormEditor` mimics .NET's `Dictionary` slot reuse (`NetDictionary`) to keep the bytes; the C# visual regression baselines have no Java counterpart

### Catching up from 1.13.0 (`3ad069b`) to 1.17.0 and later (`0c4c415`, 2026-12-17)

The existing modules first, then the new packages Markdown, RTF, DOC, Imaging and CSS one by one.

- [x] Core: new model properties (`DateField.format`, `PageRefField.result`, `TableOfContents.entries`, `NumberingLevel.label`/
  `legalNumbering`/`leftIndent`/`firstLineIndent`, `ListNumberFormat.DECIMAL_ZERO`, `ParagraphStyle.markBold`,
  `Section.pageNumberFormat`, `DocumentDefaults.addParagraphSpacing`, floating `PositionedArea`), `BlockCollector` and
  `CompoundFile` moved here from DOCX, `ListIndents`, `ListNumbers`, `ListCounters`, `DatePicture`, `TextBoxContent`,
  `ImageConversion` (BMP, GIF, TIFF to PNG; EMF, WMF to SVG). The conversion of 8,268 pictures (fixtures, hand-built records,
  damaged copies) is the same as in .NET, error messages included; 103 of them are in `parity/images/cases.tsv`
  (reference program `tools/port/dotnet-ref/images/Rec.cs`)
- [x] DOCX: Flat OPC (`DocxFlatOpc`, `DocxWriteOptions.flatOpc`), Strict Open XML (`DocxStrict`), style names of ODT
  (`DocxStyleNames`), list labels and indents, tables of contents with entries, groups, canvases and VML text boxes, converted
  pictures. 2,688 files of the corpus read (warnings), written anew, written after an edit and converted to Flat OPC and back
  (10,644 outputs, PNG data compared unpacked): the same as .NET but for two files, one with the declared prefix of an attribute
  chosen differently (same XML), one with tracked changes in a header, where .NET starts their ids at 0 again and Java counts
  on (the id is in a warning). Found on the way: `XmlParser` accepted names such as `<a: …>`, custom XML parts in UTF-16 were
  dropped, and core dates without an offset were taken as UTC instead of local time (all fixed)
- [x] ODT: outlines of custom shapes with their equations, paths, connectors and transforms (`OdtShapeGeometry`), groups as
  `PositionedArea`, growing text frames, tables of contents with entries and page references, list levels, labels and headers,
  date styles (`OdtDates.read`), style names of DOCX (`OdtStyleNames`), converted pictures. 1,035 ODT files of the corpus written
  anew, after an edit and as DOCX, 2,688 DOCX files as ODT (9,447 compared files, lists of warnings included): the same as .NET but for one chart,
  whose small numbers Java wrote as `0.0000909` instead of `9.09E-05` (`NetFormat.roundTrip` changed to the exponent too late
  below and too early above; fixed, measured limits: below 1E-04 and from 1E+17). The comparison found a bug in .NET: the record
  equality of `ParagraphStyle` compared the tab stops by reference, so the ODT writer missed automatic styles (fixed in .NET)
- [x] HTML: page breaks from CSS, the pictures `ImageReading` converts, heading style names, the fixes of the .NET audit. The DOCX
  and ODT files of the corpus as HTML and 3,746 HTML files (the corpus and those outputs) read and written as HTML and DOCX: the
  same as .NET but for the compression of pictures inside SVG and two damaged files, in which the JDK decodes a broken UTF-8
  sequence into another number of replacement characters
- [x] PDF: list labels, indents and suffixes as in DOCX, turned and floating groups, shapes in cells, inline SVG as vectors, CMYK
  JPEG, page number formats, PDF/UA-1 (`PdfWriteOptions.pdfUA`), the second layout pass as the document, the progress of pages,
  the fixes of the .NET audit in forms, updates and font tables. 3,723 DOCX and ODT files of the corpus as PDF (streams inflated):
  the same as .NET but for the text of an SVG error (3 files), files with the time or a GUID of now, and the order of the
  structure elements in 5 files, where .NET reuses the place of a removed entry in its `Dictionary`.
  Not ported: `LayoutPause` (pauses for WebAssembly). With the CSS layout come `PdfTag`, translations, bookmarks of a canvas page
- [x] Facade: `DocumentFormat.FLAT_OPC` (`.xml`), rows of an XML data source in a default namespace. MCP: `max_characters` of
  `read_workbook`, the PDF tools write `.pdf` only. `MARKDOWN`, `TEXT`, `RTF`, `DOC`, the `render_page` tool and XPS come with
  their packages (the order of the enum then follows .NET)
- [x] Checks in `reglet-compat`: `CorpusFindingChecks`, the changed ones of PDF/A and PDF/UA, forms,
  diagrams, bookmarks, diagnostics and the regressions, `FlatOpcChecks`, and of `ImageConversionChecks` and `MetafileChecks` what readers and writers do
  (`ImageImportTest`; decoding and translation are compared with .NET through `parity/images`)
- [x] Markdown and plain text: `reglet-markdown` (the CommonMark examples as in .NET: 651 of 652), `DocumentFormat.MARKDOWN` and
  `TEXT`, the MCP server reads Markdown with it. It hands its HTML to the public HTML reader, so no internals are opened. Against
  .NET: 3,771 Markdown files (119 real ones, the spec examples and mutations of them) read and written as Markdown, text, HTML and
  DOCX, and the 3,723 DOCX and ODT files of the corpus as Markdown and text: the same but for the PNG compression inside SVG
  pictures. Found in .NET on the way: a line starting with a digit of another script refused the whole file (fixed there)
- [x] RTF: `reglet-rtf` (writer and reader, the reader split into `RtfReader`, `RtfTables` and `RtfFormats`), `DocumentFormat.RTF`,
  the MCP tools. New in the core: `Lcids` (the language numbers of .NET's `CultureInfo`, generated from it) and more code pages in
  `Charsets`. 668 RTF files of the corpus read and written as RTF, DOCX and HTML, and the 3,723 DOCX and ODT files written as RTF
  (9,951 compared files, lists of warnings included): the same but for the PNG compression and fields with the time of now.
  Known difference: bytes a code page does not define are private-use characters in .NET, here the byte's number (or a
  substitute), and .NET knows more code pages (EBCDIC, ISCII), which are reported here and read as Windows-1252.
  Found in .NET on the way: a tracked change in a note, header or footer of a DOCX got the id of one in the text, so text after the
  note lost its mark in RTF (fixed there; Java was right). With it the checks that write RTF (`reglet-compat/README.md`)
- [x] DOC: `reglet-doc` (reader), `DocumentFormat.DOC` (read only), the MCP tools. It hands its RTF to the public RTF reader, so no
  internals are opened. 481 DOC files of the corpus (the refused ones included) as RTF, DOCX and HTML and 2,000 damaged copies of
  them as RTF and text: the same but for the PNG compression and, in 10 damaged copies, the refusal: nine have another message, one
  .NET reads because the offset of a mini sector overflows there
- [x] Imaging: `reglet-imaging` (`PdfRasterizer`, `DocumentRasterizer`, `XpsDocumentWriter`), the MCP tool `render_page` and XPS in
  `convert_document`. The PDF object model, the lexer and the fonts of the PDF reader moved to `com.maganati.reglet.pdf.internal`,
  exported to the module. Against .NET: the 3,854 PDFs its raster checks draw (damaged and hostile ones included) at 100 dpi and
  3,767 real ones (the corpus written as PDF, the PDFs of the repositories) at 72 or 110 dpi: every pixel, every warning and every
  XPS part the same, but for one XPS link: .NET leaves out a `mailto:` with several recipients, Java keeps it
- [x] CSS: `reglet-css` (`HtmlPdfWriter`, `HtmlPdfOptions`), HTML to PDF and the page images of HTML in the MCP server. The HTML
  parser, the style sheets and the data URIs of the HTML reader moved to `com.maganati.reglet.html.internal`; a canvas page takes
  drawings, tags and bookmarks through `pdf.internal.PdfCanvasAccess` and `PageDrawing`. The partial class `CssLayout` is three
  classes here (`CssLayout`, `CssTableLayout`, `CssFlexLayout`). Against .NET: the 887 documents of its checks, 6,000 changed copies
  of them (the 887 and 1,500 of the copies also with embedded fonts) and 3,746 HTML files of the corpus: the same PDF (streams inflated) and the same
  warnings but for one `mailto:` link with several recipients (as in XPS), one file of random bytes read as UTF-8 and the
  wording of three XML errors
- [x] CSS grid (.NET `eaecc87`, ADR-0053 phase 15): `CssGrid` (placement), `CssTrackList`, `CssTrack`, `CssGridLine`, `CssTrackSizing`,
  `CssGridProperties` (the cascade) and `CssGridLayout`. Against .NET: 726 grid pages, 3,000 nested grids, 3,000 random and partly
  invalid ones (the first and last group also with embedded fonts), the 936 documents of its checks (`css.zip` renewed) and 1,500
  changed copies of the earlier ones: the same PDF and the same warnings
- [x] Invalid CSS values leave the valid one before them (.NET `c25c138`): `HtmlStyles.allDeclarations`, every declaration of the
  rules and the `style` attribute reaches `CssCascade` (`author`, checks of border, background, font, text-decoration,
  vertical-align, float, flex-flow, display, `currentcolor`), links take their defaults in `contextual`. Against .NET: 4,000 random
  documents with rules and `style`, often invalid and repeated, 1,696 valid/invalid pairs and the 1,017 documents of its checks
  (`css.zip` renewed): the same PDF and the same warnings
- [x] A picture is written once into the PDF, by its type and bytes (.NET `f361bb3`): `PdfImageManager.written`. The
  references `pdf-sample.net.pdf` (with its HTML), `pdf-svg.net.pdf`, `ops-*.net.pdf`, `ops-inspect.net.txt` and `css.zip` are made
  again with .NET; the reader outputs (`*.net.txt`) did not change. Against .NET: 6,716 HTML files, the same PDF and warnings
- [x] CMYK JPEG in PDF/A as RGB, other JPEGs the PDF cannot take left out with a warning (.NET `b5a14eb`): `JpegDecoder`, `JpegImage`
  and the CMYK conversion (`PdfDeviceColors`) move to `reglet-pdf` (`pdf.internal`); `ColorSpace.cmykToRgb` calls it. The PDF/A
  page is drawn as the one with DeviceCMYK, pixel for pixel
- [x] Arrowheads on lines and open paths (.NET `8f4784a`): `ShapeArrow`, `DrawingShape.startArrow()`/`endArrow()` with
  `withStartArrow`/`withEndArrow`; DOCX, ODT (markers), PDF, HTML report; test `DrawingShapeTest.keepsArrowheads`
- [x] Labels on lines and connectors (.NET `e38b129`, `4295bc1`, `abb6c8c`): `DrawingShape.content()` of a line or freeform is
  its label (ODT text of lines, connectors, measure lines and paths; DOCX text of a line or custom path), the PDF measures it,
  HTML places it beside the line in a positioned area; `labelHorizontalAlignment`/`labelVerticalAlignment`/`labelOffsetX`/`Y`
  from ODT's text area alignment and padding, DOCX reports them (`TextBoxContent.hasLabelPlacement` stands in for .NET's
  internal `HasLabelPlacement`); test `DrawingShapeTest.keepsLabels`. The test fix `d765ded` was not needed: the Java test
  already counts the operators by line
- [x] Arrowhead sizes (.NET `f5e6f60`): `ShapeArrowSize`, `DrawingShape.startArrowWidth()`/`startArrowLength()`/
  `endArrowWidth()`/`endArrowLength()`; DOCX `w`/`len`, ODT marker width (a length of its own is reported), the PDF sizes
  heads at two, three or five times the line and stops a straight line under a filled triangle or stealth head; the DOCX
  reader reads `v:line` with its `v:stroke`; test `DrawingShapeTest.keepsArrowSizes`
- [x] Faster headers and footers in PDF (.NET `1a7cf27`): a band with links, form fields, comments, tables of contents or
  fields of constant value is cached per pass (links and widgets added again on each page); a band taller than its third of
  the page stops drawing table rows and cell lines at the cut (`PdfPageRenderer.bandBottom()`/`isBelowBand()`); tests
  `MalformedInputTest.cachedBandKeepsItsLinksAndFields` and `tallBandTableStopsAtTheClip`
- [x] A paragraph in a band is wrapped and drawn only as far as it can show (.NET `77e4a1b`): `bandVisibleAtoms` cuts the
  atoms (also inside a run) after the lines that fit above the clip, the lines below it are not drawn; test
  `MalformedInputTest.longPageNumberFooterStopsAtTheClip`
- [x] RTF writes text boxes, ODT reads a damaged meta.xml, DOCX wrap polygon valid (.NET `6164c66`): a `DrawingShape` with
  content is written as `\shp` with `\shptxt`, anchored in the next paragraph (other shapes with text as text boxes, reported);
  a damaged `meta.xml` is reported instead of refusing the ODT; the closing point of a `wrapThrough` polygon is a `wp:lineTo`;
  tests `RtfTest.writesTextBoxes`, `CorpusFindingTest.readsOdtWithDamagedMeta`, `ImageLayoutTest.keepsTheWrapKind`
- [x] RTF writes the text boxes of a positioned area, DOCX outline level 9 is body text (.NET `cc12610`): each text box of a
  `PositionedArea` is written at the area's offset plus its own, with the area's anchors and wrap (none becomes top and bottom),
  shapes without text are reported; a style's `w:outlineLvl` 6–9 states body text and does not inherit the base's heading
  level, and a paragraph's own outline level comes before its style's; tests `RtfTest.writesTextBoxes`,
  `CorpusFindingTest.readsBodyOutlineLevelAsBodyText`
- [x] ODT list labels ODF cannot keep (.NET `1ddba4f`): a numbered level gets LibreOffice's `loext:num-list-format`
  ("%1%/%2%") only where prefix, display-levels and suffix do not give the pattern back (`OdtListStyles.listFormat`), and
  `loext:is-legal` for legal numbering; the reader takes the list format as the pattern when it has no other `%`, and reads
  `loext:is-legal`; test `ListLabelTest.keepsLabels`
- [x] Stored contents entries in ODT, shown document dates in DOCX, form field values in RTF (.NET `3e7887a`, `75c87c9`): the
  ODT writer writes the stored entries of a `TableOfContents` instead of rebuilding them from headings (the style scans include
  them); a locked DATE field, CREATEDATE and SAVEDATE keep their cached result as a general `Field`, a plain DATE stays a
  `DateField`; the RTF writer writes the value of a text or choice form field as a paragraph; tests
  `CorpusFindingTest.writesOdtContentsEntries`, `keepsShownDocumentDates`, `RtfTest.writesTextBoxes`; the .NET references
  `read-lo-sample`, `read-sample`, `read-sample2` (`.odt.net.txt`) and `enc-net.odt` regenerated with .NET `75c87c9`
- [x] ODT signatures without `dsig:version` (.NET `fca217b`): a new `document-signatures` root has no attributes, as
  LibreOffice writes it; LibreOffice verifies the signature element without the root's declarations, so the prefixed version
  made it report the signature invalid; test in `OdtCryptoTest.signaturesVerifyAcrossDotNet`. `signed-net.odt` and
  `signed-enc-net.odt` are still those of .NET 1.13.0 (with `dsig:version`; they only have to open and verify)
- [x] Page operations and the rewriter leave out the signatures they break (.NET `ceba156`): a field's `/V` whose dictionary has
  `/ByteRange`, the catalog's `/Perms` and `/DSS`, and the AcroForm's `/SigFlags` (`PdfPageOperations.isBrokenSignature`, used
  by both remaps); the signature fields stay empty; test in `PdfLongTermSignatureTest`
- [x] LibreOffice templates (.NET `25e91b0`, `47c68af`): an ODT without `content.xml` but with `styles.xml` is read as an
  empty document (reported); a DOCX content control with `w:temporary` and `w:showingPlcHdr` is read as its text; the plain
  text writer shows a `DocVariableField`'s value from the metadata variables; the ODT reader maps `fo:`/`svg:` in the W3C
  namespaces to the ODF ones on every XML part it reads (`OdtDocumentReader.withOdfNamespaces`); the twelve templates are
  test resources (`compat/libreoffice-templates`, MPL 2.0, with README); tests `LibreOfficeTemplateTest`,
  `CorpusFindingTest.readsLibreOfficeTemplates`
- [x] `DrawingShape.textInsets()` (.NET `ab73390`): read from DOCX `a:bodyPr` lIns/tIns/rIns/bIns and VML `v:textbox inset`
  (missing: Word's defaults), ODT `fo:padding` and its sides (a frame without: none, another shape: null) and RTF
  `dxTextLeft`/`dyTextTop`/`dxTextRight`/`dyTextBottom` (missing: Word's defaults); written to DOCX (scaled with a shrunk
  diagram), ODT (`fo:padding-*`, style name suffix `_I…`) and RTF; the PDF lays the text out inside them; unset changes no
  output; test `DrawingShapeTest.keepsTextInsets`
- [x] `DrawingShape.growsWithText()` (.NET `ded9306`): the height is then the least height. Read from ODT (`fo:min-height`
  on the text box of a frame without `svg:height`, `draw:auto-grow-height="true"`, or `fo:min-height` in a frame's graphic
  style; a zero least height becomes 1 pt; the old height estimate `TextBoxContent.estimateHeight` is gone), DOCX
  `a:spAutoFit` and VML `mso-fit-shape-to-text:t`, RTF `fFitShapeToText`; written to all three (ODT: no `svg:height`,
  `fo:min-height` on `draw:text-box`, `draw:auto-grow-height="true"`, style name suffix `_G`); the PDF makes block and
  floating boxes as tall as their text inside the insets (default 4 pt); tests `DrawingShapeTest.growsWithText` and
  `CorpusFindingTest.readsGrowingOdtFrames`; `reglet-compat` now has `reglet-imaging` as a test dependency
- [x] Word documents (.NET `a7ec507`): the DOCX reader keeps even-page bands only when `settings.xml` turns on
  `w:evenAndOddHeaders`, and a section without a default or even band reference inherits the previous section's; `[trash]/`
  entries are left out of a written DOCX (regenerated and patched paths; an unchanged document still comes back byte for
  byte); the ODT writer turns `draw:decorative` in kept source XML (styles, blocks) into `loext:decorative` on a copy; the
  plain text writer writes a `PageRefField`'s result. Fixtures `compat/word-documents` (public domain, OGL, with README);
  `LibreOfficeTemplateTest` covers both folders (DOCX/ODT output validated unless byte-identical, a changed copy of each DOCX
  validated, the two Word PDFs rewritten and their first page extracted); `CorpusFindingTest.readsWordBandsAsWordShowsThem`
  and the PAGEREF plain-text check; the ODT validator accepts the text-template mimetype
- [x] Kept `numbering.xml` (.NET `e8bcfa4`): generated `w:num` go after the last existing `w:num`, else before
  `w:numIdMacAtCleanup`, else at the end (CT_Numbering order); the DOCX test validator reports a `w:num` after
  `w:numIdMacAtCleanup` (the changed copy of `impact-assessment-template-2023-reforms.docx` tripped it before the fix)
- [x] Text boxes hold lists and tables (.NET `a940eb0`, ADR-0022 amendment): `TextBoxContent.holds` checks a box's
  content (lists and tables of paragraphs, headings and form fields; labels unchanged); `TextBoxContent.flatten` keeps lists
  and tables and recurses into items and cells (nested boxes give their blocks, pictures become paragraphs, empty items and
  cells get an empty paragraph); the DOCX text box reader gets the document numbering, RTF and HTML use flatten/holds;
  `ListScan`, `TableScan` and the ODT table enumeration descend into boxes, positioned areas and shape groups, and the
  column widths of a box's tables are collected at the box width; ODT writes such a box as a Writer text frame (parent
  style `Frame`, declared in styles.xml only when needed, name suffix `_F`, outline as `fo:border`); the RTF writer resets
  the list level inside `\shptxt`; tests `DrawingShapeTest.holdsTablesAndLists` and the frame cases in
  `CorpusFindingTest.readsGrowingOdtFrames` (nested frame in a list item)
- [x] ODT text box default room per side (.NET `6e0d3df`): `fo:padding-left/right/top/bottom="0.14cm"` instead of the
  `fo:padding` shorthand, which LibreOffice ignores on a frame it reads as a drawing shape; `DrawingShapeTest.keepsTextInsets`
- [x] DOCX list item continuation and encrypted signatures (.NET `2198646`): `BlockCollector.continuationLeft` (cleared by
  `add`) is set after a list item to `ListIndents.itemLeft`; a following paragraph without numbering whose left indent (own,
  else its style's) equals it and whose first-line indent is 0 joins the item (`addToLastItem`, its left and first-line
  indents cleared); `DocxSignatureReadOptions.password()` decrypts an Agile-encrypted package before its signatures are
  read, without it an encrypted package is refused ("The DOCX is encrypted; a password is required."); tests
  `CorpusFindingTest.keepsFurtherParagraphsOfListItemsInDocx` and the encrypted case in `DocxSignatureTest`
- [x] `FormField.placeholder()` (.NET `bcce23c`): the DOCX reader takes the shown text of a control with
  `w:showingPlcHdr` (text and drop-down) unless it is empty, the alias or the field name (Reglet's own stand-in); the DOCX
  writer shows `placeholder ?? toolTip ?? name`; HTML writes and reads `placeholder` on text fields (the resize copy keeps
  it); the PDF draws it grey (128,128,128) in an empty text or choice field when the font can encode it; ODT reports it as
  not written; test `CorpusFindingTest.keepsPlaceholdersOfFormFields` (rasterized pages compared)
- [x] RTF text boxes (`\shp` with `\shptxt`) read as floating `DrawingShape`s before their paragraph (.NET `f6154d6`),
  test `RtfTest.readsTextBoxes`
- [x] A justified line with a tab widens only the gaps after its last tab, from the stop to the margin (.NET `ac7584c`). The
  order of the structure elements (.NET `95f52f2`) was right in Java already (`LinkedHashMap`); found by comparing 2,688 DOCX
  written as PDF with .NET, now all equal but for clock-time fields
- [x] Guide, feature matrix, README and `llms.txt` for the new formats and options (the matrix sections from .NET, identifiers converted)

In Java: `ImageConversion.ForReading`/`Decode` → `internal.ImageReading`, `ReaderGuard.Warn` → `internal.WarningList.addOnce` (the
readers create a `WarningList`), `TextBoxContent.Flatten(…, out simplified)` → record `Flat`.

## Tools (`tools/port/`)

- [x] Docs: `README.md`, `llms.txt`, `docs/guide.md`, `docs/examples.md` rewritten for Java; `docs/feature-matrix.md`, `units.md`,
  `fields.md`, `hardening.md` taken from .NET, identifiers converted to the Java API (cancellation, temporary files and output streams
  adapted to Java). Every code block in README and guide appears verbatim in `DocsSnippetsTest` (reglet-examples), which runs it and
  checks that the docs contain it unchanged. Not taken over: ADRs (references give the
  ADR number of the .NET version), `aot-trimming.md`, `packaging.md`, `versioning.md`, `performance.md`, `release-notes.md`,
  `visual-regression.md`, `scope.md`, `build.md`, CONTRIBUTING, SECURITY
- [x] API reference: `docs/api-reference.md`, generated by the doclet `ApiReference` (reglet-examples, test code, only `jdk.javadoc`) over
  the unqualified exported packages of the library modules; `ApiReferenceTest` runs Javadoc and fails if
  the file is out of date (rewrite with `-Dapi.write=true`, command in the file header). As in .NET: one line per constructor, field
  and method with signature and the first paragraph of the docs; record components are in the declaration
- `gen.py SPEC.py`: generates wither classes from a compact specification (`SPECS = [dict(name=…, fields=[(type, name, doc, default, check, assign, nonnull)], …)]`, examples in the Git history of the generated classes). The path `BASE` points to `reglet-core`; adjust it for other modules.
- `permits.py`: rewrites the `permits` lists of `Block` and `Inline`; run it after every new block/inline type.
- `dotnet-ref/`: `ref.csproj` with `ProjectReference` to `$(REGLET_REFERENCE)/src/Reglet.Core` (set the environment variable to the .NET checkout, e.g. `export REGLET_REFERENCE=~/Projects/Reglet`); `Program.cs.example` shows reflection on internal types and `ReadOnlySpan` delegates. Copy it to the scratchpad, adjust `Program.cs`, `dotnet run -- out.txt`.

## Pitfalls

- `ZipEntry.setTimeLocal(1980-01-01T00:00)` hits the JDK's "before 1980" mark and then writes a UT extra field into every entry
  (ODF forbids that for `mimetype`; .NET writes none). All writers use `internal.ZipTimestamp.FIXED` (00:00:02).
  The parity tests compare unpacked parts and did not see this; `DocumentWriterTest.writesZipEntriesWithoutExtraFields` checks it.
- The .NET reference files were made in Berlin; a date without an offset is read as local time by .NET and Java alike. Surefire therefore
  sets `TZ=Europe/Berlin` (otherwise `OdtReaderTest` fails on a UTC machine).
- Linux build checked on ava (Ubuntu 26.04, x86_64): JDK 25 and Maven 3.9.16 under `~/opt`, repo copied with `rsync` to
  `~/Reglet_Java`; `JAVA_HOME=~/opt/jdk-25 MAVEN_OPTS=-Xmx512m ~/opt/maven/bin/mvn -B test -DargLine=-Xmx1536m` (little free
  RAM because of Strata).

- Test dependencies are on the classpath (unnamed module) and must not access `exports … to` packages: a test that
  calls `reglet-pdf` from another module fails with `IllegalAccessError`. Put such tests into the using module
  (e.g. `PdfHyphenationLanguagesTest` in `reglet-pdf` with `reglet-hyphenation` as a test dependency).

- For custom formats .NET first rounds a `double` to 15 significant digits (`1.0005` → `"1.001"`,
  `2.675` → `"2.68"`); `DecimalFormat` rounds the exact value. Hence `NetFormat`. Generate reference values with `dotnet run`
  (dotnet 10 is installed).
- `XDocument.Load(XmlReader)` keeps whitespace, `XElement.Parse(string)` drops it (`<b> </b>` → `<b></b>`, not `<b />`).
  Hence `XmlParser.parse(…, preserveWhitespace, …)` and the "empty content" flag in `XElement`.
- `ReaderGuard.MaxXmlDepth` checks `XmlReader.Depth`: the root has depth 0, text, whitespace, comments, CDATA and PIs are one level
  below their element. 1025 empty levels pass, 1025 with text do not (`XTreeTest.limitsDepthLikeXmlReader`, measured with .NET 10).
- `XElement.toString()` is always unformatted; .NET indents on `ToString()` without an option (shortcut in the code).
- Always run .NET reference programs with `DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=1`: otherwise `$"{x:R}"` formats in the
  system culture (de-DE → `42,519…`) and the reference is wrong.
- In .NET `Math.Round(x, n)` rounds half to even (`NetMath.round`), unlike `Math.round`.
- `DoubleStream.sum()` sums with compensation (Kahan) and differs from .NET's `Sum()` → sums as a plain loop.
- Parity with internal .NET types: via reflection from a small `dotnet run` project (scratchpad `ref/`, `ProjectReference` to `~/Projects/Reglet/src/Reglet.Core`); `ReadOnlySpan` methods via `Delegate.CreateDelegate`. Reference files are under `reglet-core/src/test/resources/parity/`.
- Month and day names: .NET uses the stand-alone CLDR form ("Dez"), `DateFormatSymbols` the format form ("Dez.") → `DateTimeFormatter` with `LLL`/`LLLL`/`ccc`/`cccc`.
- Generate .NET culture data (ICU) for references only without `DOTNET_SYSTEM_GLOBALIZATION_INVARIANT`; then print numbers with `ToString("R", InvariantCulture)`.
- `FontCollection.fromSystem()` keeps what each font says about itself and reads its data when it is needed (`FontFace.scan`, a soft reference); .NET does the same since 2c5aef1, but keeps a font once used, as it has no soft references. With a Java heap of 1.75 GB (a quarter of a 7 GB Mac) the installed fonts of macOS did not fit. `fromDirectory` reads the chosen fonts at once, as .NET.
- `FontCollection.families()` is sorted case-insensitively (`TreeMap(CASE_INSENSITIVE_ORDER)`), .NET returns the insertion order of the dictionary; internally nobody reads the order.
- Qualified `exports … to` a module that does not exist (yet) is a javac warning (lint `module`); hence `-Xlint:…,-module`. Add every new format module to the `exports … to` lists of `reglet-core` (and `reglet-fonts` if needed).
- `WebUtility.HtmlEncode` encodes more than needed: `'` as `&#39;`, U+00A0–U+00FF and characters outside the BMP as numeric references, a lone surrogate becomes U+FFFD → `NetText.htmlEncode` (HTML writer and page-faithful HTML).
- In the .NET HTML reader, `catch (ArgumentException)` around table and image also catches the `DocumentValidationException` of the block limit (it inherits from `ArgumentException`); the limit becomes a warning there. Deliberately kept the same in the port (parity), comment in the code.
- A module test that needs a sibling module only in tests (a DOCX test renders with the HTML writer) runs on the classpath: Surefire `argLine` with `--add-exports com.maganati.reglet.core/com.maganati.reglet.internal=ALL-UNNAMED`. `mvn -pl <modul>` without `-am` does not find the siblings offline.
- .NET regex with a repeated named group (`(?:…(?<format>…)…)*`, evaluated via `Groups["format"].Captures`) does not exist in Java; neither do duplicate group names. Solution: match the head, then collect the switches one by one with a `\G`-anchored pattern from `matcher.find(position)` (`DocxTemplateBinder.parseMergeField`).
- .NET `decimal.ToString("#,##0.00")` rounds half away from zero and writes no minus for negative values rounded to zero; `DocxMergeNumber.formatDecimal` reproduces this for `0 # . ,` (a comma before the decimal point scales by 1000).
- `X509Certificate2` with a key → Java needs the certificate and the `PrivateKey` separately (PKCS#8 via `KeyFactory`).
- Java's `PBEKeySpec` takes only characters; ODF derives the key from a binary SHA-256 start key → PBKDF2-HMAC-SHA1 done by hand with `Mac` (`OdtEncryption.pbkdf2Sha1`).
- `XDocument.Load(XmlReader)` keeps whitespace before and after the root element as text nodes of the document and writes it back (LibreOffice manifest: `?>\n<manifest…`); `XmlParser` with `preserveWhitespace` now does the same.
- A mixed ternary with a `double` and a `null` branch (`a ? x.points() + y : b ? x.points() : null`) unboxes `null` → NPE; write the branches out.
- In ODT text every space is a `<text:s/>`; a text replacement across two words (the signature tampering test) therefore finds nothing.
- C# `record` with `with` also copies private fields (budgets, lists) by reference → in the port `ReadContext.copy()` via `clone()`, the mutable parts stay shared.
- Helper classes used from another file need their own file in Java (lint `auxiliaryclass`).
- `Deflater` (Java) and zlib (.NET) produce different bytes; PDF comparisons therefore after inflate (`PdfDump`), and everything that hashes over the PDF bytes (the token in the page-faithful HTML) differs.
- A C# `switch` over a `null` enum falls into `default`, Java throws an NPE → `case null, default ->`.
- C# records with `double` fields compare with `==`; Java records with `Double.compare` (`-0.0 != 0.0`, `NaN == NaN`) → own comparison where it matters (`SvgConverter.Matrix.sameAs`).
- .NET bug, kept the same in the port: a nested `<svg preserveAspectRatio="none">` throws `ArgumentOutOfRangeException` in .NET (`align[5..8]`).
- `System.Xml.Schema` does not exist in Java; `javax.xml.validation` (Xerces in the JDK) compiles the ECMA-376 schemas, but needs an
  own schema for the `xml:` namespace (built into .NET; `schemas/xml.xsd`) and `Locale.ROOT` for English messages
  (`http://apache.org/xml/properties/locale`). It is fed via SAX from the `XElement` tree (line from a `LocatorImpl`).
  Xerces reports a wrong value twice (facet, then attribute/element) and keeps checking the content of a disallowed child;
  .NET reports both once → `OoxmlSchemas.Feed` merges them and stays silent in the subtree of a `cvc-complex-type.2.4.a/d`.
- .NET clones (`XNode` under a new parent) lose the line info, `XElement(XElement)` in the port keeps it → `MarkupCompatibility`
  marks the copies taken from `mc:Choice`/`mc:Fallback` (`Copied`), `PackageXml.line` returns null for them.
- XSD character class subtraction `[\i-[:]]` (ODF schema) works directly in .NET regex, Java needs `[…&&[^:]]` (`Datatype.pattern`).
- `XmlParser` reported three errors differently from .NET: an unclosed attribute value ("There is an unclosed literal string."),
  end of file in a name ("Unexpected end of file while parsing Name has occurred."), an undeclared prefix at the position of the name.
- `Files.newOutputStream`/`newInputStream` return channel streams, not `FileOutputStream`/`FileInputStream`; the writers then buffer
  them completely, the readers give them the 256 MiB limit. Therefore open paths via `WriterOutput.create`/`ReaderGuard.open`.
- `ConcurrentHashMap` as an intern table (`XNamespace`/`XName`) grows with every foreign name; .NET holds it weakly →
  `WeakInterner` (audit 2026-11-28).
- Audit 2026-11-28, difference from .NET: `PathPolicy` (MCP) resolves the existing part of the path with `toRealPath()` and follows a
  link target again as a whole; the C# code followed only the last link and compared case-insensitively on macOS,
  so a link chain (`a → sub/x`, `sub → ../außen`) led out of the root. Fixed in C# with `adbb064`.
