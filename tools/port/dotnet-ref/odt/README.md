# .NET-Referenzen für `reglet-odt`

Je Datei ein `Program.cs` für ein `dotnet run`-Projekt mit `ref.csproj` (verweist auf `Reglet.Odt` und `Reglet.Html`).
Immer mit `DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=1` laufen lassen; die Ausgaben gehören nach `reglet-odt/src/test/resources/parity/`.

| Datei | Aufruf | Erzeugt |
|---|---|---|
| `writer.cs.example` | `dotnet run -- odt-sample.net.txt` | Dump des Beispieldokuments, daneben `….odt` (= `read-sample.odt`) |
| `writer2.cs.example` | `dotnet run -- odt-sample2.net.txt` | Dump des breiten Beispiels (Optionen: `AutoHyphenation`), daneben `….odt` (= `read-sample2.odt`) |
| `reader.cs.example` | `dotnet run -- <Ordner mit .odt>` | je Datei `<name>.net.txt`: Lesewarnungen (`!!!`), HTML, Paket nach Textänderung (`+++`), Paket nach Metadatenänderung (`###`, Teile mit `M/`) |
| `template.cs.example` | `dotnet run -- <Ordner>` | `template.odt` und je Vorlage (`template.odt`, `lo-template.odt`) `<name>.net.txt` |
| `crypto.cs.example` | `dotnet run -- <Ordner> make`, danach `dotnet run -- <Ordner>` | `enc-net.odt`, `signed-net.odt`, `signed-enc-net.odt`; zweiter Lauf prüft `*-java.odt` aus `reglet-odt/target/` |

Die LibreOffice-Dateien (`read-lo-*.odt`, `lo-template.odt`) entstehen aus den DOCX-Testdateien mit
`/Applications/LibreOffice.app/Contents/MacOS/soffice --headless --convert-to odt <datei>.docx`.
Das Testzertifikat ist das aus `reglet-docx` (`cert.der`, `key.der`); `signer.pfx` für .NET wie dort beschrieben.
