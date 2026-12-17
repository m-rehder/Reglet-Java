# reglet-compat

The C# compatibility tests (`tests/Reglet.CompatibilityTests` in Reglet, at `3e74158`) as JUnit tests. No
production code, not published. The tests run on the classpath and so reach internal types like the
C# checks with `InternalsVisibleTo`; package-private classes via `Internals.call` (reflection). Tests that only need one
module's internals live in that module's test folder (e.g. `PdfFilterTest` in `reglet-pdf`).

Helpers: `PreservationDiff` (part comparison of two packages), `DocumentComparer` (deep comparison via reflection, paths with the C# property names; members that are `internal` in C# are excluded), `Packages` (TestPackages), `Lists` (TestLists), `PdfStreams`, `TestImages` (plus `headerOnlyPng` = CreatePng of the writer checks), `SyntheticFont`
(SyntheticTrueTypeFont, plus `pdfA()` = PdfAChecks.Font, `subset()` = SubsetChecks.BuildFont), `PackageValidators`
(DocxPackageValidator, OdtPackageValidator), `RenderFixtures`, `Internals` (reflection, test certificate `cert.der`/`key.der`
instead of `CertificateRequest`), `Xml`. In `reglet-pdf`, `TestCertificates` builds self-signed RSA certificates with
any name and validity period via `PdfDer` (the JDK has no public API for this).

Deliberate differences from C#: an undefined enum value (`(Kind)99`) becomes `null` in Java and thus a
`NullPointerException`; .NET dictionaries that the caller changes after passing them in are copies in Java.

| C# file | Java test |
|---|---|
| AccessibilityChecks, AlignmentTabChecks, ApiSurfaceChecks | LayoutAndApiTest |
| BuilderChecks, CustomXmlChecks, DocumentBookmarksChecks, ListSuffixChecks, PdfViewerChecks, ReadmeExampleChecks | SmallChecksTest |
| CanvasChecks, ConversionChecks, FieldPolicyChecks | ConversionFieldsCanvasTest |
| DiagnosticsChecks, FontEmbeddingChecks, LargeDocumentChecks, TableConditionalFormatChecks | DiagnosticsAndFontsTest |
| DiagramChecks, FloatAnchorChecks, HeaderFooterChecks | HeadersAnchorsDiagramsTest |
| PositionedAreaChecks | PositionedAreaTest |
| DocxRoundTripChecks, PackageLeakChecks, RoundedTableCornerChecks | PackageLeakAndRoundTripTest |
| GoldenChecks, TemplateGoldenChecks | GoldenTest (golden files from `fixtures/golden`) |
| HyphenationChecks, MacroChecks, PageBorderChecks | BordersMacrosHyphenationTest |
| ImportFidelityChecks, OdtSignatureChecks | ImportFidelityAndOdtSignatureTest |
| PdfAnnotationChecks, ProtectionChecks, SharedListStyleChecks | AnnotationsProtectionListsTest |
| PdfFilterChecks | reglet-pdf: PdfFilterTest |
| PdfFormChecks | PdfFormTest (writer, DOCX, ODT); the PDF form cases (ADR-0052, tagging, header fields) in reglet-pdf: PdfFormTest |
| RevisionChecks | RevisionTest |
| TableStyleChecks | TableStyleTest |
| CoreModelChecks, EquationChecks | CoreModelAndEquationTest |
| DiagnosticsReportChecks, HtmlPagedChecks | DiagnosticsReportAndHtmlPagedTest |
| FieldChecks, PdfTemplateChecks | FieldsAndPdfTemplatesTest |
| LineNumberChecks, DocxEncryptionChecks | LineNumbersAndDocxEncryptionTest |
| MigraDocParityChecks, FigureIndexChecks | MigraDocAndIndexTest |
| OdtEncryptionChecks, TemplateChecks, ListFormattingChecks | OdtEncryptionTemplatesListsTest |
| PdfSignatureValidatorChecks | PdfSignatureValidatorTest (pyHanko, see below) |
| PdfTimestampChecks, PngDecoderChecks | reglet-pdf: PdfTimestampTest, PdfPngDecoderTest |
| RoundTripChecks, SectionStartChecks | RoundTripAndSectionStartTest (with DocumentComparer) |
| TableFormattingChecks, SearchChecks | TableFormattingAndSearchTest |
| TableOfContentsChecks, BarcodeChecks | ContentsAndBarcodeTest |
| ChartChecks | ChartTest; NiceScale: reglet-pdf PdfChartPainterTest |
| CorpusChecks, RoundTripCorpus | CorpusTest (manifest `roundtrip/corpus.txt`, one DynamicTest per case) |
| DrawingShapeChecks | DrawingShapeTest |
| EmbeddedObjectChecks | EmbeddedObjectTest |
| FieldCalculationChecks | FieldCalculationTest |
| HyperlinkChecks | HyperlinkTest |
| ListNumberFormatChecks | ListNumberFormatTest |
| PdfBandChecks | PdfBandTest |
| PdfSignatureReaderChecks, PdfLongTermSignatureChecks | reglet-pdf: PdfSignatureReaderTest, PdfLongTermSignatureTest (certificates from `TestCertificates`) |
| SubsetChecks | reglet-pdf: TrueTypeSubsetterTest |
| BookmarkChecks | BookmarkTest |
| CharacterFormattingChecks | CharacterFormattingTest (undefined enum values do not exist in Java) |
| CommentChecks | CommentTest |
| MigraDocParity2Checks | MigraDocParity2Test |
| NoteChecks | NoteTest |
| PdfAChecks | PdfATest (veraPDF via `REGLET_VERAPDF`, see below) |
| PdfRewriterChecks, PdfEncryptionChecks | reglet-pdf: PdfRewriterTest, PdfEncryptionTest (AES-256 test file `encryption/aes256-r6.pdf`) |
| TemplateFidelityChecks | TemplateFidelityTest |
| FidelityChecks | not ported: a report without checks (always returns 0), compares with LibreOffice and writes files for Word |
| CharacterStyleChecks | CharacterStyleTest |
| DocumentStructureChecks | DocumentStructureTest; the two outline checks with PdfFile: reglet-pdf PdfOutlineTest |
| OfficeSmokeChecks | OfficeSmokeTest (LibreOffice via `REGLET_SOFFICE`, see below) |
| ParagraphFormattingChecks | ParagraphFormattingTest |
| PdfSignatureChecks | reglet-pdf: PdfSignatureTest (certificate chain via `TestCertificates`) |
| PdfStructureChecks | PdfStructureTest (equation PDF as `pdf/own-formula.pdf`) |
| RunFormatChecks | RunFormatTest |
| TableImportChecks | TableImportTest |
| DocxWriterChecks | DocxWriterTest |
| DocxSignatureChecks | DocxSignatureTest (more certificates in `docx-signers.p12`; without the stream half of RejectsOversizedPackageEntries, a Java stream has no length) |
| FieldAndTableFixChecks | FieldAndTableFixTest |
| OdtWriterChecks | OdtWriterTest |
| ImageLayoutChecks | ImageLayoutTest (ImageContour via `Internals.call`) |
| LayoutFidelityChecks | LayoutFidelityTest |
| ShapingChecks | reglet-pdf: ShapingTest (own GSUB/GPOS/GDEF tables, BidiCharacterTest excerpt under `bidi/`) |
| OdtTemplateChecks | OdtTemplateTest |
| ReaderChecks | ReaderTest |
| NamedStyleChecks | NamedStyleTest |
| RegressionChecks | RegressionTest (PDF-internal types via `Internals.call`/`construct`/`get`) |
| SvgChecks | SvgTest (`SvgConverter.tryConvert` via `Internals.call`, optional registrars `null` like the C# defaults) |
| PdfWriterChecks | reglet-pdf: PdfWriterCompatTest (40, package-private writer); the two cross-format cases: PdfWriterFormatsTest |
| PreservationChecks | PreservationTest (with the shared helper `PreservationDiff`) |
| HtmlChecks | reglet-html: HtmlTest; the facade conversion: SmallChecksTest |
| WorkbookChecks | reglet-xlsx: XlsxTest (number formats: reglet-core CellFormatterTest) |
| OdsChecks | reglet-ods: OdsTest (with validator and XLSX as test dependencies; the LibreOffice cases via `REGLET_SOFFICE`) |
| FontChecks, EastAsianFontChecks | reglet-fonts: FontsTest; the PDF, DOCX and ODT cases: FontsInPdfTest |
| MarkdownChecks | reglet-markdown: MarkdownTest |
| RtfChecks, RtfReadChecks | reglet-rtf: RtfTest (without the parts that run LibreOffice and TextEdit) |
| DocChecks | reglet-doc: DocTest; the facade: reglet DocumentWriterTest |
| RasterChecks | reglet-imaging: DecoderTest, RasterTest, and RasterParityTest (the PDFs the checks draw, compared with the pixels and XPS of .NET instead of their single assertions and poppler) |
| CssChecks | reglet-css: CssTest, and CssParityTest (the HTML the checks lay out, compared with the PDF and warnings of .NET instead of their single assertions) |
| ListIndentChecks, ContentsTemplateChecks | ListIndentTest |
| ListLabelChecks | ListLabelTest |
| TocCopyChecks | TocCopyTest |
| OdtImportChecks, ImportFixChecks | ImportFixTest |
| CorpusFindingChecks | CorpusFindingTest |
| FlatOpcChecks | FlatOpcTest; reglet-docx: DocxFlatOpcTest |
| ImageConversionChecks, MetafileChecks | ImageImportTest; reglet-core: ImageReadingTest |
| MalformedInputChecks | MalformedInputTest; internal types: reglet-pdf PdfMalformedInputTest, reglet-docx DocxMalformedInputTest, reglet-odt OdtMalformedInputTest; HTML: reglet-html HtmlTest. Without NonSeekableOutputIsWrittenAsynchronously (Java writers have no asynchronous path); cancellation via thread interrupt instead of CancellationToken |
| ReviewFindingChecks | ReviewFindingTest; JsonRejectsInvalidLiteral: reglet MergeDataSourceTest; PngChunkLengthIsValidated: reglet-pdf PdfMalformedInputTest |
| DocxTemplateChecks | DocxTemplateTest (the ODT twin: OdtTemplateTest) |
| VisualRegressionChecks | not ported: only checks the C# test helper ImageDiff and an optional external renderer |

Ported earlier in the modules: FacadeChecks, MailMergeChecks, MergeDataSourceChecks, ValidationChecks,
HyphenationLanguagesChecks, the parity files of the formats.

## Independent checkers (optional, as in C#)

- `REGLET_PYHANKO=<python with pyhanko>`: `PdfSignatureValidatorTest` has pyHanko check a B-T signature and a document timestamp
  (local TSA from pyHanko).
- `REGLET_MSOFFCRYPTO=<python with msoffcrypto-tool>`: `LineNumbersAndDocxEncryptionTest` has msoffcrypto-tool decrypt an
  encrypted DOCX.
- `REGLET_XMLDSIG=<python with lxml and cryptography>`: `DocxSignatureTest` has lxml check the canonicalization, signature value and digests
  of a DOCX signature.
- `REGLET_VERAPDF=<veraPDF launcher>` (e.g. `/opt/homebrew/bin/verapdf`): `PdfATest` has veraPDF check eleven PDF/A-2b/3b samples
  (written, annotated, extracted, merged, rewritten).
- `REGLET_SOFFICE=<soffice>` (macOS: `/Applications/LibreOffice.app/Contents/MacOS/soffice`): `OfficeSmokeTest` has
  LibreOffice convert the round-trip corpus, a signed ODT, comments and changes, and reads the result back.

Setup: `uv venv .venv && uv pip install -p .venv pyhanko msoffcrypto-tool lxml cryptography`. Without the variables the
tests are skipped. Checked on 2026-11-28: all five pass.

Deliberate differences in single tests: `limitsRegexTime` uses `(.*a){12}x` instead of `(a+)+$` (JDK 25 short-circuits the classic
pattern); C# default parameters (e.g. `QrErrorCorrection.Medium`) are passed explicitly in Java.
