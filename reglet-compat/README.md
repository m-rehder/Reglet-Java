# reglet-compat

Die C#-Kompatibilitätstests (`tests/Reglet.CompatibilityTests` in Reglet, Stand `3e74158`) als JUnit-Tests. Kein
Produktionscode, nicht veröffentlicht. Die Tests laufen auf dem Classpath und erreichen so interne Typen wie die
C#-Checks mit `InternalsVisibleTo`; package-private Klassen über `Internals.call` (Reflection). Tests, die nur ein
Modul intern brauchen, liegen in dessen Testordner (z. B. `PdfFilterTest` in `reglet-pdf`).

Helfer: `Packages` (TestPackages), `Lists` (TestLists), `PdfStreams`, `TestImages`, `SyntheticFont`
(SyntheticTrueTypeFont, dazu `pdfA()` = PdfAChecks.Font, `subset()` = SubsetChecks.BuildFont), `PackageValidators`
(DocxPackageValidator, OdtPackageValidator), `RenderFixtures`, `Internals` (Reflection, Testzertifikat `cert.der`/`key.der`
statt `CertificateRequest`), `Xml`.

Abweichungen von C#, bewusst: ein undefinierter Enum-Wert (`(Kind)99`) wird in Java zu `null` und damit zu
`NullPointerException`; .NET-Wörterbücher, die der Aufrufer nach der Übergabe ändert, sind in Java Kopien.

| C#-Datei | Java-Test |
|---|---|
| AccessibilityChecks, AlignmentTabChecks, ApiSurfaceChecks | LayoutAndApiTest |
| BuilderChecks, CustomXmlChecks, DocumentBookmarksChecks, ListSuffixChecks, PdfViewerChecks, ReadmeExampleChecks | SmallChecksTest |
| CanvasChecks, ConversionChecks, FieldPolicyChecks | ConversionFieldsCanvasTest |
| DiagnosticsChecks, FontEmbeddingChecks, LargeDocumentChecks, TableConditionalFormatChecks | DiagnosticsAndFontsTest |
| DiagramChecks, FloatAnchorChecks, HeaderFooterChecks | HeadersAnchorsDiagramsTest |
| DocxRoundTripChecks, PackageLeakChecks, RoundedTableCornerChecks | PackageLeakAndRoundTripTest |
| GoldenChecks, TemplateGoldenChecks | GoldenTest (Golden-Dateien aus `fixtures/golden`) |
| HyphenationChecks, MacroChecks, PageBorderChecks | BordersMacrosHyphenationTest |
| ImportFidelityChecks, OdtSignatureChecks | ImportFidelityAndOdtSignatureTest |
| PdfAnnotationChecks, ProtectionChecks, SharedListStyleChecks | AnnotationsProtectionListsTest |
| PdfFilterChecks | reglet-pdf: PdfFilterTest |
| PdfFormChecks | PdfFormTest |
| RevisionChecks | RevisionTest |
| TableStyleChecks | TableStyleTest |
| VisualRegressionChecks | nicht portiert: prüft nur den C#-Testhelfer ImageDiff und einen optionalen externen Renderer |

Schon früher in den Modulen portiert: FacadeChecks, MailMergeChecks, MergeDataSourceChecks, ValidationChecks,
HyphenationLanguagesChecks, die Paritätsdateien der Formate.
