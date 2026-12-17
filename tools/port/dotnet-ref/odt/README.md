# .NET references for `reglet-odt`

One `Program.cs` per file for a `dotnet run` project with `ref.csproj` (references `Reglet.Odt` and `Reglet.Html`).
Always run with `DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=1`; the output belongs in `reglet-odt/src/test/resources/parity/`.

| File | Command | Produces |
|---|---|---|
| `writer.cs.example` | `dotnet run -- odt-sample.net.txt` | dump of the sample document, next to it `….odt` (= `read-sample.odt`) |
| `writer2.cs.example` | `dotnet run -- odt-sample2.net.txt` | dump of the broad sample (options: `AutoHyphenation`), next to it `….odt` (= `read-sample2.odt`) |
| `reader.cs.example` | `dotnet run -- <folder with .odt files>` | per file `<name>.net.txt`: read warnings (`!!!`), HTML, package after a text change (`+++`), package after a metadata change (`###`, parts with `M/`) |
| `template.cs.example` | `dotnet run -- <folder>` | `template.odt` and per template (`template.odt`, `lo-template.odt`) `<name>.net.txt` |
| `crypto.cs.example` | `dotnet run -- <folder> make`, then `dotnet run -- <folder>` | `enc-net.odt`, `signed-net.odt`, `signed-enc-net.odt`; the second run checks `*-java.odt` from `reglet-odt/target/` |

The LibreOffice files (`read-lo-*.odt`, `lo-template.odt`) are made from the DOCX test files with
`/Applications/LibreOffice.app/Contents/MacOS/soffice --headless --convert-to odt <file>.docx`.
`crypto.cs.example` reads `read-sample.odt` from the folder; `signed-net.odt` and `signed-enc-net.odt` are still those of .NET 1.13.0
(they only have to open and verify).
The test certificate is the one from `reglet-docx` (`cert.der`, `key.der`); `signer.pfx` for .NET as described there.
