# Java-Port von Reglet

Referenz: `~/Projects/Reglet` (das .NET-Original), Stand **`3b7588f`** (2026-11-27; Core gegen `d363e51`, dazu `EastAsianLatinSpacing`/`EastAsianDigitSpacing` aus `3b7588f`).
Ziel: dieselbe Funktion und, wo es geht, byte-gleiche Ausgabe wie .NET.

## Entscheidungen

- **Java 21** als Mindestversion (`maven.compiler.release=21`), gebaut und getestet mit JDK 25. Grund: Records, sealed
  Typen und Pattern-Matching-`switch` reichen; 21 erreicht mehr Nutzer als 25.
- **Maven**, ein Modul je .NET-Projekt: `reglet-core`, `reglet-fonts`, `reglet-docx`, `reglet-odt`, `reglet-pdf`,
  `reglet-html`, `reglet-xlsx`, `reglet-ods`, `reglet-validation`, `reglet-hyphenation`, `reglet` (Fassade), später `reglet-mcp`.
  Module kommen erst ins Parent-POM, wenn ihr Port beginnt.
- **Keine Abhängigkeiten** außer JUnit 5 (nur Test). `-Xlint:all -Werror` wie `TreatWarningsAsErrors`.
- groupId `com.maganati` (Entscheidung Maik, 2026-11-27; Domain maganati.com, vor der ersten Veröffentlichung bei Maven Central per DNS-TXT bestätigen),
  Pakete unter `com.maganati.reglet` (Entscheidung Maik, 2026-11-27: Java-Konvention mit Domain-Präfix; kein GitHub-Name im
  Projekt), JPMS-Modul je Maven-Modul (`com.maganati.reglet.core`, `com.maganati.reglet.fonts`, `com.maganati.reglet.xlsx` …).
  Die POM-`url` ist `https://maganati.com`.

## Abbildung C# → Java

| C# | Java |
|---|---|
| `namespace Reglet` (alle Projekte) | `com.maganati.reglet` (Core, öffentlich); Format-Module eigene Pakete `com.maganati.reglet.docx`, `….pdf` … (JPMS verbietet geteilte Pakete) |
| `internal` Typ | `public` Typ in `com.maganati.reglet.internal` (bzw. `….<modul>.internal`), per `exports … to` nur an Geschwistermodule |
| `internal` Member eines öffentlichen Typs | package-private, wenn nur im Paket genutzt; sonst `public` mit Javadoc-Hinweis „Internal API“ |
| `private protected` Konstruktor | package-private Konstruktor |
| `readonly record struct` / `record` | `record` (Validierung im kompakten Konstruktor) |
| Property `Points` | Accessor `points()` (Record) bzw. `getX()`-frei: `x()` |
| `enum` `Points` | `POINTS` |
| `ArgumentOutOfRangeException`/`ArgumentException` | `IllegalArgumentException` |
| `ArgumentNullException` | `NullPointerException` (`Objects.requireNonNull`) |
| `InvalidOperationException` | `IllegalStateException` |
| `ToString("0.###", Invariant)` | `NetFormat.fixed(v, 3)` (15 signifikante Stellen, dann kaufmännisch, „-0“ bleibt) |
| `ReadOnlySpan<byte>` | `byte[]` + Offset/Länge |
| `{ get; init; }` + `with { X = v }` | **Wither** (Entscheidung Maik): Getter `x()`, Kopie `withX(v)`; Klassen mit `implements Cloneable` und privatem `copy()` über `super.clone()` |
| C#-`record` mit init-Props (Wertgleichheit) | `final class` mit Withern **und** `equals`/`hashCode` über alle Felder |
| `abstract class Block`/`Inline` mit `private protected` | `abstract sealed class … permits …` (Liste wächst mit dem Port; erlaubt erschöpfende `switch`) |
| `CancellationToken` | entfällt; Abbruch über Thread-Interrupt (`Thread.interrupted()` → `CancellationException`) |
| `IDocumentReader`/`IDocumentWriter` | `DocumentFormatReader`/`DocumentFormatWriter` (Fassade `DocumentReader`/`DocumentWriter` behält den Namen) |
| `Task<WriteResult> WriteAsync(...)` | synchron `WriteResult write(...)` (die .NET-Writer sind ohnehin synchron) |
| `Stream` | `InputStream`/`OutputStream` (nicht schließen); „seekable“ ≈ `FileOutputStream`/`FileInputStream`/`ByteArrayInputStream` |
| `ZipArchive` (lesen) | eigener `internal.ZipReader` (Zentralverzeichnis, ZIP64), weil `ZipFile` eine Datei braucht |
| `ZipArchive` (schreiben) | `java.util.zip.ZipOutputStream` (Deflate-Bytes weichen von .NET ab; verglichen werden die entpackten Teile) |
| Regex mit Timeout | `java.util.regex` + `CharSequence`, die nach der Frist abbricht (JDK 25 kürzt klassische ReDoS-Muster ab) |
| `DateTimeOffset` | `OffsetDateTime` |
| `DateTime` (Zellwerte) | `LocalDateTime`; `FromOADate`/`ToOADate` → `NetDate` |
| Pfad als `string` (`LoadFile`, `FromDirectory`) | `java.nio.file.Path` |
| `IEnumerable` mit `break` beim Aufrufer (`EnumerateMappings`) | Besucher mit `boolean`-Rückgabe (`forEachMapping`) |
| `TryGetTable(tag, out o, out l)` | `table(tag)` → `Table(offset, length)` oder `null` |
| `ModelCollections.Snapshot` | `List.copyOf` (NPE bei `null`-Elementen) |
| LINQ to XML (`XElement`, `XName`, `W + "p"`) | eigener Baum in `…internal.xml` (`XElement`, `XName`, `W.name("p")`), eigener Parser (`XmlParser`, kein DTD, Tiefenlimit) |
| `XmlWriter` | `…internal.xml.XmlWriter`, byte-gleich zu .NET (Deklaration, `<a />`, Escaping, Namespace-Reihenfolge) |
| `(string?)e.Attribute(n)` | `e.attributeValue(n)` |
| `ToString("R")`, `XmlConvert.ToString(double)` | `NetFormat.roundTrip`, `NetFormat.xmlDouble` |
| `bool?`, `double?`, `Length?` | `Boolean`, `Double`, `Length` (`null` = nicht gesetzt) |
| `X509Certificate2` mit privatem Schlüssel (Signatur) | `X509Certificate` + `PrivateKey` (`DocxSignatureOptions(certificate, privateKey)`) |
| `InvalidDataException` (Fassade, Datenquellen) | `IOException` (die Methoden lesen ohnehin und werfen `IOException`) |
| `IReadOnlyDictionary<string,string?>` mit `OrdinalIgnoreCase` (Datenzeilen) | `TreeMap(String.CASE_INSENSITIVE_ORDER)`, unveränderlich; Reihenfolge alphabetisch statt Einfügereihenfolge (shortcut) |
| `X509RevocationMode` | `boolean checkRevocation` (`NoCheck` = false, `Online` = true) |
| `ref int nextRelationshipIndex` | `int[] next` (ein Element) |
| `new Guid(bytes).ToString("B")`, `Guid.Parse` | `NetGuid` im DOCX-Modul (Byte-Reihenfolge wie .NET) |

## Umbenannte Typen

`IRegletError` → `RegletError`, `IDocumentReader`/`IDocumentWriter` → `DocumentFormatReader`/`DocumentFormatWriter`, `CountingStream` → `CountingOutputStream`, `CommentScan`/`RevisionScan` → `MarkScan.comments()`/`revisions()`, `BidiResult` → `BidiAlgorithm.Result`, `MathBox`/`MathGlyphs`/`MathRule`/`MathPath` → `MathLayout.Box`/`Glyphs`/`Rule`/`Path`, `ModelCollections.Snapshot` → `List.copyOf`, `Workbook[name]` → `worksheet(name)`, `DocumentTemplate.Bind(name, IEnumerable<…>)` → `bindInlines`/`bindBlocks` (Typlöschung), `TryX(out …)` → Rückgabe `null`/`Optional`, `FontCollection.Empty`/`GetFaces` → `EMPTY`/`faces`, `FontFace.GetMissingCodePoints` → `missingCodePoints`, `TrueTypeFont.GetGlyphId`/`GetAdvanceWidth` → `glyphId`/`advanceWidth`, RELAX NG `Pattern` → `RngPattern` (neben `java.util.regex.Pattern`), `FontEmbedding.Select` liefert `FontEmbedding.Selected(family, face)` statt Tupel.

## Reihenfolge

1. Core (Modell, Längen, Farben, Stile, Felder, Bidi, Layout-Helfer, Spreadsheet-Modell)
2. Fonts
3. DOCX, ODT, HTML, XLSX
4. PDF
5. Validation, Hyphenation, Fassade, MCP
6. Veröffentlichung auf Maven Central (Build vorbereitet, Anleitung in `RELEASING.md`): vorher Maik Schritt für Schritt erklären, wie er den Namensraum `com.maganati` bestätigt (Konto auf central.sonatype.com, Namespace anlegen, Prüfcode als TXT-Eintrag im DNS von maganati.com bei manitu.de), dazu GPG-Signatur und Publishing-Plugin

## Stand

- [x] Gerüst, `Length`, `LengthUnit`, `Block`, `PageBreak`, `Inline`, `NetFormat`
- [x] Core Batch 1: einfache Enums, Felder ohne Daten, `ImageCrop`, `DateField`, `TrackedChangeEnd`, `AlphabeticalIndex`, OPC-Konstanten, `CanvasBlock`
- [x] Core Batch 2/3: Felder, Lesezeichen, Exceptions, `Color`, Rahmen, `TextRun`, `ParagraphStyle`, `CharacterStyle`, Tabstopps, `Typography`
- [x] XML-Grundlage: `XmlWriter`, `XElement`-Baum, `XmlParser` (gegen .NET-Ausgaben getestet)
- [x] Core Batch 4–6: Absatz, Listen, Abschnitt, Dokument, Tabellen, Bilder, Builder, Optionen, Metadaten, Formen, Formulare, OLE, Charts, Diagramme (+ Layout), Formeln (+ Layout), Barcodes, QR (gegen .NET geprüft)
- [x] Core Batch 7–9: Stilauflösung, Layout-Helfer, Suche (Regex-Zeitlimit), OPC-Writer, `ZipReader`, `ReaderGuard`, Scans, Lesezeichen/Revisionen bearbeiten, Felder (gegen .NET), Silbentrennung, C14N (gegen .NET), Bidi (500 Fälle gegen .NET)
- [x] Core Batch 10: Vorlagen (`DocumentTemplate`, `Template*`), Tabellenkalkulation (`Workbook`, Formeln, `CellFormatter` gegen 1448 .NET-Fälle)
- [x] **Core vollständig** (2026-11-27)
- [x] Fonts: `reglet-fonts` (`FontFace`, `FontCollection`, `FontMatch`, `FontEmbeddingPermission`; intern `TrueTypeFont`, `FontEmbedding`), 491 macOS-Systemschriften gegen .NET identisch
- [x] XLSX: `reglet-xlsx` (Writer, Reader, `XlsxFormula`, `Palette`), alle 12 Paketteile der Beispielmappe byte-gleich zu .NET
- [x] ODS: `reglet-ods` (Writer, Reader, `OdsFormula`, `OdsNumberFormat`, eigener kleiner Paketschreiber), Stand .NET `34eac9c` (2026-12-01),
  dazu die Workbook-Änderungen bis dahin in core (`CellFormatter`: feste Nenner, Schrägstrich in Anführungszeichen) und xlsx
  (`_xlfn.`-Präfixe, ganze Zeilen/Spalten als Verbund, ausgeblendete Zeilen). Tests: `OdsTest` (alle `OdsChecks`, die
  LibreOffice-Fälle mit `REGLET_SOFFICE`, gegen LibreOffice 26.8 bestanden). `ReaderGuard.LoadXmlPreservingWhitespace` braucht
  Java nicht: `ReaderGuard.loadXml` behält Leerraum schon (gegen .NET geprüft: `XDocument.Load(XmlReader)` behält ihn auch)
- [x] HTML: `reglet-html` (Reader mit tolerantem Parser, Writer), 18 Lese-Fälle und ein Writer-Beispiel identisch zu .NET (Ausgabe und Warnungen); das seitengetreue HTML (`HtmlPagedChecks`, ADR-0039) gehört zum PDF-Modul
- [x] DOCX: `reglet-docx` (Writer, Reader, Chart-Reader, Vorlagen mit Binder und `DocxMergeNumber`, Agile-Verschlüsselung mit MS-CFB, OPC-Signatur). Gegen .NET: Beispieldokument mit 21 Paketteilen byte-gleich; Word-artige Testdatei und Beispiel lesen sich gleich (Warnungen, HTML, Paket nach Änderung); Vorlagenfall mit 11 Teilen gleich; 1870 Zahlenbilder gleich; Verschlüsselung und Signatur über Kreuz (Java öffnet/prüft .NET-Dateien und umgekehrt). Referenzprogramme in `tools/port/dotnet-ref/docx/`
- [x] ODT: `reglet-odt` (Writer, Reader, Chart-Reader, Vorlagen mit Binder, ODF-Verschlüsselung AES-256/PBKDF2, XML-Signatur). Gegen .NET
  (`3e74158`, seit `3b7588f` nur PDF geändert): zwei Writer-Beispiele byte-gleich (10 und 12 Teile), vier Lese-Fälle gleich (Warnungen, HTML,
  Paket nach Text- und Metadatenänderung; zwei davon echte LibreOffice-Dateien), zwei Vorlagen gleich (Reglet und LibreOffice),
  Verschlüsselung und Signatur über Kreuz. Referenzprogramme in `tools/port/dotnet-ref/odt/`
- [x] PDF: `reglet-pdf` (Layout und Writer mit Standard- und eingebetteten Schriften inkl. Shaping, SVG, Bilder, Formulare, Annotationen,
  PDF/A-2b/3b, Verschlüsselung, PAdES-Signatur mit Zeitstempel und LTV; Reader mit Textextraktion, Struktur- und Formelerkennung;
  seitengetreues HTML; Seitenoperationen, Rewriter, Inspektion, Dokument-Zeitstempel, Signaturprüfung). Gegen .NET (`3e74158`): drei
  Writer-Beispiele objektgleich (65/58/43 Objekte nach Inflate), HTML gleich bis auf das Dokument-Token, fünf Lese-Fälle gleich (davon zwei
  LibreOffice-PDFs), Seitenoperationen und Rewrite byte-gleich, Signaturen, Zeitstempel und Verschlüsselung über Kreuz. Referenzprogramme in
  `tools/port/dotnet-ref/pdf/`
- [x] Validation: `reglet-validation` (`DocumentValidator`, `ValidationReport`; OOXML mit Paketprüfung, Markup Compatibility und den
  ECMA-376-Schemas über `javax.xml.validation`, ODF mit eigenem RELAX-NG-Validator gegen ODF 1.3/1.4, PDF-Struktur). `ValidationIssue`
  und `ValidationSeverity` liegen in core (`com.maganati.reglet`), `IssueList` in `internal`, die PDF-Prüfung als `PdfValidator`/`PdfStructure`
  in `reglet-pdf` (braucht dessen Parser). Gegen .NET (`3e74158`): 65 Fälle der C#-`ValidationChecks` und die Paritätsdateien von DOCX, ODT
  und PDF ergeben dieselben Berichte; bei XSD-Funden ist nur der Wortlaut anders (Xerces). Referenz in `tools/port/dotnet-ref/validation/`
- [x] Hyphenation: `reglet-hyphenation` (`HyphenationLanguages` in `com.maganati.reglet.hyphenation`, 24 hyph-utf8-Muster als Ressourcen,
  `THIRD-PARTY-NOTICES.md` im Modul). Alle Sprachen gegen .NET gleich (Musterzahl, Mindestlängen, Trennstellen von 25 Wörtern;
  `tools/port/dotnet-ref/hyphenation/`). Der PDF-Fall der C#-Checks liegt als `PdfHyphenationLanguagesTest` in `reglet-pdf`
- [x] Fassade: Modul `reglet` (JPMS `com.maganati.reglet`), Paket `com.maganati.reglet.facade` (das Paket `com.maganati.reglet` gehört core):
  `DocumentWriter`, `DocumentReader`, `DocumentFormat` (`DOCX`…), `MailMerge.merge`, `MergeDataSource` (CSV, XML, JSON, xlsx samt
  benanntem Bereich), `MergeJsonReader`. Tests: `MergeDataSourceChecks` vollständig, die Fassaden-Fälle von `FacadeChecks` und
  `MailMergeChecks`; 21 Datenquellen mit Grenzfällen ergeben dieselben Zeilen und Meldungen wie .NET (`tools/port/dotnet-ref/facade/`).
  Nachgezogen: alle Vorlagen-Fälle von `MailMergeChecks` (`MailMergeTemplatesTest`, 28) und die formatübergreifenden Fälle von
  `FacadeChecks` (`CrossFormatTest`: Überschriften, Farben, Bildskalierung, Tabellenbreiten, Warnungen, Limits, eingebettete Schrift).
  Dabei gefunden: `DocumentTemplate.snapshotRows`/`TemplateRegionRow` kopierten Zeilen in eine `LinkedHashMap` und verloren den
  Vergleich ohne Groß-/Kleinschreibung (Typprüfung fand `Amount` nicht unter `amount`); jetzt `DocumentTemplate.copyRow`.
  Abweichung bleibt: Java kopiert die Zeilen bei der Übergabe, .NET hält das Wörterbuch des Aufrufers (spätere Änderungen wirken dort)
- [x] MCP: `reglet-mcp` (JPMS `com.maganati.reglet.mcp`), Entscheidung Maik 2026-11-28: **eigenes JSON-RPC über stdio ohne
  Abhängigkeiten** statt MCP-Java-SDK (`Json`, `McpServer` mit initialize/ping/tools/list/tools/call), Werkzeuge wie in .NET
  (`DocumentTools`, `PathPolicy`, `DocumentText`, `MarkdownDocument`). Start:
  `java -p <Modulpfad> -m com.maganati.reglet.mcp/com.maganati.reglet.mcp.McpServer [--root DIR]…`. Tests: `Reglet.Mcp.Tests`
  vollständig (die stdio-Sitzung über Pipes im Prozess, zusätzlich einmal als echter Prozess geprüft). Eingabeschemas von Hand,
  nicht byte-gleich zum .NET-SDK; Anfragen werden der Reihe nach beantwortet, `notifications/cancelled` bricht nichts ab
- [x] C#-Kompatibilitätstests als JUnit: Modul `reglet-compat` (nur Tests, Classpath), Zuordnung in `reglet-compat/README.md`; Stand 2026-11-28: alle 126 Dateien (ohne Program, TestRunner, GoldenPaths; FidelityChecks und VisualRegressionChecks bewusst nicht, siehe README), ohne Abweichung (Golden-Dateien zeichengleich); dabei gefunden: `CertificateChain` prüfte die Gültigkeit des Vertrauensankers nicht, `XmlParser` zählte die Tiefe um eins anders als `XmlReader.Depth` (beides behoben)
- [x] Start von `reglet-mcp`: `tools/mcp-image.sh` baut mit `jlink` ein eigenständiges Abbild (≈ 39 MB, `reglet-mcp/target/reglet-mcp/bin/reglet-mcp`, kein installiertes Java nötig); Anleitung `reglet-mcp/README.md`. Kein Shade-/Assembly-JAR, weil diese Plugins offline nicht vorliegen und das Abbild ohnehin ohne JDK läuft
- [x] Beispiele: Modul `reglet-examples` (nicht veröffentlicht), die 45 Beispiele von `examples/Gallery` nur gegen die öffentliche API;
  `GalleryTest` lässt die ganze Gallery im Build laufen (jede Datei validiert und zurückgelesen). Aufruf in `reglet-examples/README.md`.
  Dabei gefunden: der Validator lehnte `xml:space` auf dem einfach typisierten `<t>` in `sharedStrings.xml` ab (Xerces), .NET erlaubt
  `xml:space`/`xml:lang` auf jedem Element; und `XmlParser` nahm jeden `xml:space`-Wert an, `XmlReader` nur `default`/`preserve`
  (beides behoben, Paritätsfälle `xlsx-xmlattr-*`). `examples/LivePreview` (Blazor im Browser) nicht portiert

## Werkzeuge (`tools/port/`)

- [x] Doku: `README.md`, `llms.txt`, `docs/guide.md`, `docs/examples.md` neu für Java geschrieben; `docs/feature-matrix.md`, `units.md`,
  `fields.md`, `hardening.md` aus .NET übernommen, Bezeichner gegen die Java-API umgesetzt (Abbruch, temporäre Dateien und Ausgabestreams
  an Java angepasst). Jeder Codeblock in README und Guide steht wörtlich in `DocsSnippetsTest` (reglet-examples), der ihn ausführt und
  prüft, dass die Doku ihn unverändert enthält. Nicht übernommen: ADRs (Verweise nennen die
  ADR-Nummer der .NET-Version), `aot-trimming.md`, `packaging.md`, `versioning.md`, `performance.md`, `release-notes.md`,
  `visual-regression.md`, `scope.md`, `build.md`, CONTRIBUTING, SECURITY
- [x] API-Referenz: `docs/api-reference.md`, erzeugt vom Doclet `ApiReference` (reglet-examples, Test-Code, nur `jdk.javadoc`) über
  die unqualifiziert exportierten Pakete der elf Bibliotheksmodule; `ApiReferenceTest` lässt Javadoc laufen und schlägt fehl, wenn
  die Datei veraltet ist (neu schreiben mit `-Dapi.write=true`, Befehl im Kopf der Datei). Wie .NET: eine Zeile je Konstruktor, Feld
  und Methode mit Signatur und erstem Absatz der Doku; Record-Komponenten stehen in der Deklaration
- `gen.py SPEC.py`: erzeugt Wither-Klassen aus einer kompakten Spezifikation (`SPECS = [dict(name=…, fields=[(Typ, name, Doku, Default, Check, Assign, nonnull)], …)]`, Beispiele in der Git-Historie der generierten Klassen). Pfad `BASE` zeigt auf `reglet-core`; für andere Module anpassen.
- `permits.py`: schreibt die `permits`-Listen von `Block` und `Inline` neu; nach jedem neuen Block-/Inline-Typ ausführen.
- `dotnet-ref/`: `ref.csproj` mit `ProjectReference` auf `$(REGLET_REFERENCE)/src/Reglet.Core` (Umgebungsvariable auf das .NET-Checkout setzen, z. B. `export REGLET_REFERENCE=~/Projects/Reglet`); `Program.cs.example` zeigt Reflection auf interne Typen und `ReadOnlySpan`-Delegates. Ins Scratchpad kopieren, `Program.cs` anpassen, `dotnet run -- out.txt`.

## Stolperfallen

- `ZipEntry.setTimeLocal(1980-01-01T00:00)` trifft die JDK-Marke „vor 1980“ und schreibt dann ein UT-Extrafeld in jeden Eintrag
  (ODF verbietet das beim `mimetype`; .NET schreibt keins). Alle Writer nehmen `internal.ZipTimestamp.FIXED` (00:00:02).
  Die Paritätstests vergleichen entpackte Teile und sahen das nicht; `DocumentWriterTest.writesZipEntriesWithoutExtraFields` prüft es.
- Die .NET-Referenzdateien sind in Berlin entstanden; ein Datum ohne Offset liest .NET wie Java als Ortszeit. Surefire setzt
  deshalb `TZ=Europe/Berlin` (sonst schlägt `OdtReaderTest` auf einem UTC-Rechner fehl).
- Linux-Build geprüft auf ava (Ubuntu 26.04, x86_64): JDK 25 und Maven 3.9.16 unter `~/opt`, Repo per `rsync` nach
  `~/Reglet_Java`; `JAVA_HOME=~/opt/jdk-25 MAVEN_OPTS=-Xmx512m ~/opt/maven/bin/mvn -B test -DargLine=-Xmx1536m` (wenig freier
  RAM wegen Strata).

- Testabhängigkeiten liegen im Classpath (unbenanntes Modul) und dürfen nicht auf `exports … to`-Pakete zugreifen: ein Test, der
  `reglet-pdf` aus einem anderen Modul aufruft, scheitert mit `IllegalAccessError`. Solche Tests ins benutzende Modul legen
  (z. B. `PdfHyphenationLanguagesTest` in `reglet-pdf` mit `reglet-hyphenation` als Testabhängigkeit).

- .NET rundet `double` bei benutzerdefinierten Formaten erst auf 15 signifikante Stellen (`1.0005` → `"1.001"`,
  `2.675` → `"2.68"`); `DecimalFormat` rundet den exakten Wert. Deshalb `NetFormat`. Referenzwerte mit `dotnet run`
  erzeugen (dotnet 10 ist installiert).
- `XDocument.Load(XmlReader)` behält Leerraum, `XElement.Parse(string)` verwirft ihn (`<b> </b>` → `<b></b>`, nicht `<b />`).
  Deshalb `XmlParser.parse(…, preserveWhitespace, …)` und das Flag „leerer Inhalt“ im `XElement`.
- `ReaderGuard.MaxXmlDepth` prüft `XmlReader.Depth`: die Wurzel hat Tiefe 0, Text, Leerraum, Kommentare, CDATA und PIs liegen eine Ebene
  unter ihrem Element. 1025 leere Ebenen gehen, 1025 mit Text nicht (`XTreeTest.limitsDepthLikeXmlReader`, mit .NET 10 gemessen).
- `XElement.toString()` ist immer unformatiert; .NET rückt bei `ToString()` ohne Option ein (shortcut im Code).
- .NET-Referenzprogramme immer mit `DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=1` laufen lassen: `$"{x:R}"` formatiert sonst in der
  Systemkultur (de-DE → `42,519…`) und die Referenz ist falsch.
- `Math.Round(x, n)` rundet in .NET kaufmännisch zur geraden Ziffer (`NetMath.round`), nicht wie `Math.round`.
- `DoubleStream.sum()` summiert kompensiert (Kahan) und weicht von .NETs `Sum()` ab → Summen als einfache Schleife.
- Parität mit internen .NET-Typen: per Reflection aus einem kleinen `dotnet run`-Projekt (Scratchpad `ref/`, `ProjectReference` auf `~/Projects/Reglet/src/Reglet.Core`); `ReadOnlySpan`-Methoden über `Delegate.CreateDelegate`. Referenzdateien liegen unter `reglet-core/src/test/resources/parity/`.
- Monats- und Tagesnamen: .NET nimmt die eigenständige CLDR-Form („Dez“), `DateFormatSymbols` die Formatform („Dez.“) → `DateTimeFormatter` mit `LLL`/`LLLL`/`ccc`/`cccc`.
- .NET-Kulturdaten (ICU) für Referenzen nur ohne `DOTNET_SYSTEM_GLOBALIZATION_INVARIANT` erzeugen; Zahlen dann per `ToString("R", InvariantCulture)` ausgeben.
- `FontCollection.families()` ist case-insensitiv sortiert (`TreeMap(CASE_INSENSITIVE_ORDER)`), .NET gibt die Einfügereihenfolge des Dictionarys zurück; intern liest niemand die Reihenfolge.
- Qualifizierte `exports … to` auf ein Modul, das es (noch) nicht gibt, sind eine javac-Warnung (Lint `module`); deshalb `-Xlint:…,-module`. Jedes neue Format-Modul in die `exports … to`-Listen von `reglet-core` (und bei Bedarf `reglet-fonts`) eintragen.
- `WebUtility.HtmlEncode` kodiert mehr als nötig: `'` als `&#39;`, U+00A0–U+00FF und Zeichen außerhalb der BMP als numerische Referenz, ein einzelnes Surrogat wird U+FFFD → `NetText.htmlEncode` (HTML-Writer und seitengetreues HTML).
- Im .NET-HTML-Reader fängt `catch (ArgumentException)` um Tabelle und Bild auch die `DocumentValidationException` des Blocklimits (sie erbt von `ArgumentException`); das Limit wird dort zur Warnung. Im Port bewusst gleich gelassen (Parität), Kommentar im Code.
- Ein Modultest, der ein Geschwistermodul nur im Test braucht (DOCX-Test rendert mit dem HTML-Writer), läuft auf dem Klassenpfad: Surefire-`argLine` mit `--add-exports com.maganati.reglet.core/com.maganati.reglet.internal=ALL-UNNAMED`. `mvn -pl <modul>` ohne `-am` findet die Geschwister offline nicht.
- .NET-Regex mit wiederholter benannter Gruppe (`(?:…(?<format>…)…)*`, ausgewertet über `Groups["format"].Captures`) gibt es in Java nicht; doppelte Gruppennamen auch nicht. Lösung: Kopf matchen, dann die Schalter einzeln mit `\G`-verankertem Muster ab `matcher.find(position)` einsammeln (`DocxTemplateBinder.parseMergeField`).
- .NET-`decimal.ToString("#,##0.00")` rundet halb weg von null und schreibt bei auf null gerundeten negativen Werten kein Minus; `DocxMergeNumber.formatDecimal` bildet das für `0 # . ,` nach (Komma vor dem Dezimalpunkt skaliert um 1000).
- `X509Certificate2` mit Schlüssel → Java braucht Zertifikat und `PrivateKey` getrennt (PKCS#8 per `KeyFactory`).
- Java-`PBEKeySpec` nimmt nur Zeichen; ODF leitet den Schlüssel aus einem binären SHA-256-Startschlüssel ab → PBKDF2-HMAC-SHA1 selbst mit `Mac` (`OdtEncryption.pbkdf2Sha1`).
- `XDocument.Load(XmlReader)` behält Leerraum vor und nach dem Wurzelelement als Textknoten des Dokuments und schreibt ihn wieder (LibreOffice-Manifest: `?>\n<manifest…`); `XmlParser` mit `preserveWhitespace` tut das jetzt auch.
- Gemischter Ternary mit `double`- und `null`-Zweig (`a ? x.points() + y : b ? x.points() : null`) entpackt `null` → NPE; Zweige ausschreiben.
- In ODT-Text steht jedes Leerzeichen als `<text:s/>`; ein Textersatz über zwei Wörter (Manipulationstest der Signatur) findet daher nichts.
- C#-`record` mit `with` kopiert auch private Felder (Budgets, Listen) per Referenz → im Port `ReadContext.copy()` über `clone()`, die veränderlichen Teile bleiben geteilt.
- Hilfsklassen, die aus einer anderen Datei benutzt werden, brauchen in Java eine eigene Datei (Lint `auxiliaryclass`).
- `Deflater` (Java) und zlib (.NET) erzeugen verschiedene Bytes; PDF-Vergleiche deshalb nach Inflate (`PdfDump`), und alles, was über die PDF-Bytes hasht (Token im seitengetreuen HTML), weicht ab.
- C#-`switch` über ein `null`-Enum fällt in `default`, Java wirft NPE → `case null, default ->`.
- C#-Records mit `double`-Feldern vergleichen mit `==`; Java-Records mit `Double.compare` (`-0.0 != 0.0`, `NaN == NaN`) → eigener Vergleich, wo es zählt (`SvgConverter.Matrix.sameAs`).
- .NET-Bug, im Port gleich gelassen: verschachteltes `<svg preserveAspectRatio="none">` wirft in .NET `ArgumentOutOfRangeException` (`align[5..8]`).
- `System.Xml.Schema` gibt es in Java nicht; `javax.xml.validation` (Xerces im JDK) übersetzt die ECMA-376-Schemas, braucht aber ein
  eigenes Schema für den `xml:`-Namensraum (in .NET eingebaut; `schemas/xml.xsd`) und `Locale.ROOT` für englische Meldungen
  (`http://apache.org/xml/properties/locale`). Gefüttert wird per SAX aus dem `XElement`-Baum (Zeile aus einem `LocatorImpl`).
  Xerces meldet einen falschen Wert doppelt (Facette, dann Attribut/Element) und prüft den Inhalt eines unzulässigen Kindes weiter;
  .NET meldet beides einmal → `OoxmlSchemas.Feed` fasst zusammen und schweigt im Teilbaum eines `cvc-complex-type.2.4.a/d`.
- .NET-Klone (`XNode` an neuen Eltern) verlieren die Zeileninfo, `XElement(XElement)` im Port behält sie → `MarkupCompatibility`
  markiert die aus `mc:Choice`/`mc:Fallback` übernommenen Kopien (`Copied`), `PackageXml.line` gibt für sie null.
- XSD-Zeichenklassen-Subtraktion `[\i-[:]]` (ODF-Schema) kann .NET-Regex direkt, Java braucht `[…&&[^:]]` (`Datatype.pattern`).
- `XmlParser` meldete drei Fehler anders als .NET: nicht geschlossener Attributwert („There is an unclosed literal string.“),
  Dateiende im Namen („Unexpected end of file while parsing Name has occurred.“), nicht deklariertes Präfix an der Position des Namens.
- `Files.newOutputStream`/`newInputStream` liefern Channel-Streams, kein `FileOutputStream`/`FileInputStream`; die Writer puffern
  sie dann komplett, die Reader geben ihnen die 256-MiB-Grenze. Pfade deshalb über `WriterOutput.create`/`ReaderGuard.open` öffnen.
- `ConcurrentHashMap` als Intern-Tabelle (`XNamespace`/`XName`) wächst mit jedem fremden Namen; .NET hält sie schwach →
  `WeakInterner` (Audit 2026-11-28).
- Audit 2026-11-28, Abweichung von .NET: `PathPolicy` (MCP) löst den vorhandenen Pfadteil mit `toRealPath()` auf und folgt einem
  Link-Ziel als Ganzes erneut; der C#-Code folgt nur dem letzten Glied und vergleicht unter macOS ohne Groß-/Kleinschreibung,
  so führte eine Link-Kette (`a → sub/x`, `sub → ../außen`) aus der Wurzel. In C# behoben mit `adbb064`.
