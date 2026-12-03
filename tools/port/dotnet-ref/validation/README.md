# .NET reference for `reglet-validation`

`validation.cs.example` as the `Program.cs` of a `dotnet run` project with `ref.csproj` (references `Reglet.Validation`,
`Reglet.Docx`, `Reglet.Odt`, `Reglet.Xlsx`). Run with `DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=1`:

```
dotnet run -- <repo>/reglet-validation/src/test/resources/parity \
  <repo>/reglet-docx/src/test/resources/parity <repo>/reglet-odt/src/test/resources/parity <repo>/reglet-pdf/src/test/resources/parity
```

The program writes the cases of the C# `ValidationChecks` (and a few more) as files to `parity/cases/` and per folder a
report `cases.net.txt`, `docx.net.txt`, `odt.net.txt`, `pdf.net.txt` (per file `=== name format`, then the findings).
`ValidationParityTest` compares them line by line; only the wording of the XSD findings in OOXML parts is masked, because Java uses the
JDK's validator (Xerces) there. Severity, part and line count there too.
