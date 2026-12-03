# reglet-compat

Die C#-Kompatibilitätstests (`tests/Reglet.CompatibilityTests` in Reglet, Stand `3e74158`) als JUnit-Tests. Kein
Produktionscode, nicht veröffentlicht. Die Tests laufen auf dem Classpath und erreichen so interne Typen wie die
C#-Checks mit `InternalsVisibleTo`; package-private Klassen über `Internals.call` (Reflection). Tests, die nur ein
Modul intern brauchen, liegen in dessen Testordner (z. B. `PdfFilterTest` in `reglet-pdf`).

Helfer: `PreservationDiff` (Teilevergleich zweier Pakete), `DocumentComparer` (Tiefenvergleich per Reflection, Pfade mit den C#-Eigenschaftsnamen; die in C# `internal` Mitglieder sind ausgenommen), `Packages` (TestPackages), `Lists` (TestLists), `PdfStreams`, `TestImages` (dazu `headerOnlyPng` = CreatePng der Writer-Checks), `SyntheticFont`
(SyntheticTrueTypeFont, dazu `pdfA()` = PdfAChecks.Font, `subset()` = SubsetChecks.BuildFont), `PackageValidators`
(DocxPackageValidator, OdtPackageValidator), `RenderFixtures`, `Internals` (Reflection, Testzertifikat `cert.der`/`key.der`
statt `CertificateRequest`), `Xml`. In `reglet-pdf` baut `TestCertificates` selbstsignierte RSA-Zertifikate mit
beliebigem Namen und Gültigkeitszeitraum über `PdfDer` (das JDK hat dafür keine öffentliche API).

Abweichungen von C#, bewusst: ein undefinierter Enum-Wert (`(Kind)99`) wird in Java zu `null` und damit zu
`NullPointerException`; .NET-Wörterbücher, die der Aufrufer nach der Übergabe ändert, sind in Java Kopien.

| C#-Datei | Java-Test |
|---|---|
| AccessibilityChecks, AlignmentTabChecks, ApiSurfaceChecks | LayoutAndApiTest |
| BuilderChecks, CustomXmlChecks, DocumentBookmarksChecks, ListSuffixChecks, PdfViewerChecks, ReadmeExampleChecks | SmallChecksTest |
| CanvasChecks, ConversionChecks, FieldPolicyChecks | ConversionFieldsCanvasTest |
| DiagnosticsChecks, FontEmbeddingChecks, LargeDocumentChecks, TableConditionalFormatChecks | DiagnosticsAndFontsTest |
| DiagramChecks, FloatAnchorChecks, HeaderFooterChecks | HeadersAnchorsDiagramsTest |
| PositionedAreaChecks | PositionedAreaTest |
| DocxRoundTripChecks, PackageLeakChecks, RoundedTableCornerChecks | PackageLeakAndRoundTripTest |
| GoldenChecks, TemplateGoldenChecks | GoldenTest (Golden-Dateien aus `fixtures/golden`) |
| HyphenationChecks, MacroChecks, PageBorderChecks | BordersMacrosHyphenationTest |
| ImportFidelityChecks, OdtSignatureChecks | ImportFidelityAndOdtSignatureTest |
| PdfAnnotationChecks, ProtectionChecks, SharedListStyleChecks | AnnotationsProtectionListsTest |
| PdfFilterChecks | reglet-pdf: PdfFilterTest |
| PdfFormChecks | PdfFormTest |
| RevisionChecks | RevisionTest |
| TableStyleChecks | TableStyleTest |
| CoreModelChecks, EquationChecks | CoreModelAndEquationTest |
| DiagnosticsReportChecks, HtmlPagedChecks | DiagnosticsReportAndHtmlPagedTest |
| FieldChecks, PdfTemplateChecks | FieldsAndPdfTemplatesTest |
| LineNumberChecks, DocxEncryptionChecks | LineNumbersAndDocxEncryptionTest |
| MigraDocParityChecks, FigureIndexChecks | MigraDocAndIndexTest |
| OdtEncryptionChecks, TemplateChecks, ListFormattingChecks | OdtEncryptionTemplatesListsTest |
| PdfSignatureValidatorChecks | PdfSignatureValidatorTest (pyHanko, siehe unten) |
| PdfTimestampChecks, PngDecoderChecks | reglet-pdf: PdfTimestampTest, PdfPngDecoderTest |
| RoundTripChecks, SectionStartChecks | RoundTripAndSectionStartTest (mit DocumentComparer) |
| TableFormattingChecks, SearchChecks | TableFormattingAndSearchTest |
| TableOfContentsChecks, BarcodeChecks | ContentsAndBarcodeTest |
| ChartChecks | ChartTest; NiceScale: reglet-pdf PdfChartPainterTest |
| CorpusChecks, RoundTripCorpus | CorpusTest (Manifest `roundtrip/corpus.txt`, ein DynamicTest je Fall) |
| DrawingShapeChecks | DrawingShapeTest |
| EmbeddedObjectChecks | EmbeddedObjectTest |
| FieldCalculationChecks | FieldCalculationTest |
| HyperlinkChecks | HyperlinkTest |
| ListNumberFormatChecks | ListNumberFormatTest |
| PdfBandChecks | PdfBandTest |
| PdfSignatureReaderChecks, PdfLongTermSignatureChecks | reglet-pdf: PdfSignatureReaderTest, PdfLongTermSignatureTest (Zertifikate aus `TestCertificates`) |
| SubsetChecks | reglet-pdf: TrueTypeSubsetterTest |
| BookmarkChecks | BookmarkTest |
| CharacterFormattingChecks | CharacterFormattingTest (undefinierte Enum-Werte gibt es in Java nicht) |
| CommentChecks | CommentTest |
| MigraDocParity2Checks | MigraDocParity2Test |
| NoteChecks | NoteTest |
| PdfAChecks | PdfATest (veraPDF über `REGLET_VERAPDF`, siehe unten) |
| PdfRewriterChecks, PdfEncryptionChecks | reglet-pdf: PdfRewriterTest, PdfEncryptionTest (AES-256-Testdatei `encryption/aes256-r6.pdf`) |
| TemplateFidelityChecks | TemplateFidelityTest |
| FidelityChecks | nicht portiert: ein Bericht ohne Prüfung (gibt immer 0 zurück), vergleicht mit LibreOffice und schreibt Dateien für Word |
| CharacterStyleChecks | CharacterStyleTest |
| DocumentStructureChecks | DocumentStructureTest; die zwei Gliederungs-Checks mit PdfFile: reglet-pdf PdfOutlineTest |
| OfficeSmokeChecks | OfficeSmokeTest (LibreOffice über `REGLET_SOFFICE`, siehe unten) |
| ParagraphFormattingChecks | ParagraphFormattingTest |
| PdfSignatureChecks | reglet-pdf: PdfSignatureTest (Zertifikatskette über `TestCertificates`) |
| PdfStructureChecks | PdfStructureTest (Formel-PDF als `pdf/own-formula.pdf`) |
| RunFormatChecks | RunFormatTest |
| TableImportChecks | TableImportTest |
| DocxWriterChecks | DocxWriterTest |
| DocxSignatureChecks | DocxSignatureTest (weitere Zertifikate in `docx-signers.p12`; ohne die Stream-Hälfte von RejectsOversizedPackageEntries, ein Java-Stream hat keine Länge) |
| FieldAndTableFixChecks | FieldAndTableFixTest |
| OdtWriterChecks | OdtWriterTest |
| ImageLayoutChecks | ImageLayoutTest (ImageContour über `Internals.call`) |
| LayoutFidelityChecks | LayoutFidelityTest |
| ShapingChecks | reglet-pdf: ShapingTest (eigene GSUB/GPOS/GDEF-Tabellen, BidiCharacterTest-Auszug unter `bidi/`) |
| OdtTemplateChecks | OdtTemplateTest |
| ReaderChecks | ReaderTest |
| NamedStyleChecks | NamedStyleTest |
| RegressionChecks | RegressionTest (PDF-interne Typen über `Internals.call`/`construct`/`get`) |
| SvgChecks | SvgTest (`SvgConverter.tryConvert` über `Internals.call`, optionale Registrare `null` wie die C#-Standardwerte) |
| PdfWriterChecks | reglet-pdf: PdfWriterCompatTest (40, package-private Writer); die zwei formatübergreifenden Fälle: PdfWriterFormatsTest |
| PreservationChecks | PreservationTest (mit dem gemeinsamen Helfer `PreservationDiff`) |
| HtmlChecks | reglet-html: HtmlTest; die Fassaden-Umwandlung: SmallChecksTest |
| WorkbookChecks | reglet-xlsx: XlsxTest (Zahlenformate: reglet-core CellFormatterTest) |
| OdsChecks | reglet-ods: OdsTest (mit Validator und XLSX als Testabhängigkeiten; die LibreOffice-Fälle über `REGLET_SOFFICE`) |
| FontChecks, EastAsianFontChecks | reglet-fonts: FontsTest; die PDF-, DOCX- und ODT-Fälle: FontsInPdfTest |
| MalformedInputChecks | MalformedInputTest; interne Typen: reglet-pdf PdfMalformedInputTest, reglet-docx DocxMalformedInputTest, reglet-odt OdtMalformedInputTest; HTML: reglet-html HtmlTest. Ohne NonSeekableOutputIsWrittenAsynchronously (Java-Writer haben keinen asynchronen Pfad); der Abbruch per Thread-Interrupt statt CancellationToken |
| ReviewFindingChecks | ReviewFindingTest; JsonRejectsInvalidLiteral: reglet MergeDataSourceTest; PngChunkLengthIsValidated: reglet-pdf PdfMalformedInputTest |
| DocxTemplateChecks | DocxTemplateTest (der ODT-Zwilling: OdtTemplateTest) |
| VisualRegressionChecks | nicht portiert: prüft nur den C#-Testhelfer ImageDiff und einen optionalen externen Renderer |

Schon früher in den Modulen portiert: FacadeChecks, MailMergeChecks, MergeDataSourceChecks, ValidationChecks,
HyphenationLanguagesChecks, die Paritätsdateien der Formate.

## Unabhängige Prüfer (optional, wie in C#)

- `REGLET_PYHANKO=<python mit pyhanko>`: `PdfSignatureValidatorTest` lässt eine B-T-Signatur und einen Dokumentzeitstempel von
  pyHanko prüfen (lokale TSA aus pyHanko).
- `REGLET_MSOFFCRYPTO=<python mit msoffcrypto-tool>`: `LineNumbersAndDocxEncryptionTest` lässt eine verschlüsselte DOCX von
  msoffcrypto-tool entschlüsseln.
- `REGLET_XMLDSIG=<python mit lxml und cryptography>`: `DocxSignatureTest` lässt Kanonisierung, Signaturwert und Digests
  einer DOCX-Signatur von lxml prüfen.
- `REGLET_VERAPDF=<veraPDF-Starter>` (z. B. `/opt/homebrew/bin/verapdf`): `PdfATest` lässt elf PDF/A-2b/3b-Proben
  (geschrieben, mit Anmerkungen, extrahiert, zusammengefügt, umgeschrieben) von veraPDF prüfen.
- `REGLET_SOFFICE=<soffice>` (macOS: `/Applications/LibreOffice.app/Contents/MacOS/soffice`): `OfficeSmokeTest` lässt
  LibreOffice das Rundreise-Korpus, eine signierte ODT, Kommentare und Änderungen konvertieren und liest das Ergebnis zurück.

Einrichtung: `uv venv .venv && uv pip install -p .venv pyhanko msoffcrypto-tool lxml cryptography`. Ohne die Variablen werden die
Tests übersprungen. Geprüft am 2026-11-28: alle fünf bestehen.

Bewusste Abweichungen in einzelnen Tests: `limitsRegexTime` nutzt `(.*a){12}x` statt `(a+)+$` (das JDK 25 kürzt das klassische
Muster ab); C#-Standardparameter (z. B. `QrErrorCorrection.Medium`) werden in Java ausdrücklich übergeben.
