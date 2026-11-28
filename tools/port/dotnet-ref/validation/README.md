# .NET-Referenz für `reglet-validation`

`validation.cs.example` als `Program.cs` eines `dotnet run`-Projekts mit `ref.csproj` (verweist auf `Reglet.Validation`,
`Reglet.Docx`, `Reglet.Odt`, `Reglet.Xlsx`). Mit `DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=1` laufen lassen:

```
dotnet run -- <repo>/reglet-validation/src/test/resources/parity \
  <repo>/reglet-docx/src/test/resources/parity <repo>/reglet-odt/src/test/resources/parity <repo>/reglet-pdf/src/test/resources/parity
```

Das Programm schreibt die Fälle der C#-`ValidationChecks` (und einige mehr) als Dateien nach `parity/cases/` und je Ordner einen
Bericht `cases.net.txt`, `docx.net.txt`, `odt.net.txt`, `pdf.net.txt` (je Datei `=== name format`, dann die Funde).
`ValidationParityTest` vergleicht sie zeilengenau; nur der Wortlaut der XSD-Funde in OOXML-Teilen ist maskiert, weil Java dort den
Validator des JDK (Xerces) nutzt. Schwere, Teil und Zeile zählen auch dort.
