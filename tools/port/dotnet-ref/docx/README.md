# .NET-Referenzen für `reglet-docx`

Je Datei ein `Program.cs` für ein `dotnet run`-Projekt mit `ref.csproj` (verweist auf `Reglet.Docx` und `Reglet.Html`).
Immer mit `DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=1` laufen lassen; die Ausgaben gehören nach `reglet-docx/src/test/resources/parity/`.

| Datei | Aufruf | Erzeugt |
|---|---|---|
| `writer.cs.example` | `dotnet run -- docx-sample.net.txt` | Dump des Beispieldokuments, daneben `….docx` (= `sample.docx`) |
| `reader.cs.example` | `dotnet run -- <word-like-Ordner> <sample.docx> <Ziel>` | `word-like.docx`, `*.docx.net.txt` (Warnungen, HTML, Paket nach einer Änderung) |
| `merge-number.cs.example` | `dotnet run -- merge-number.net.txt` | 1870 Fälle `DocxMergeNumber.TryFormat` (per Reflection) |
| `template.cs.example` | `dotnet run -- <Ziel>` | `template.docx`, `template.net.txt` |
| `crypto.cs.example` | `dotnet run -- <Ordner> make`, danach `dotnet run -- <Ordner>` | `enc-net.docx`, `signed-net.docx`; zweiter Lauf prüft `enc-java.docx`/`signed-java.docx` aus `reglet-docx/target/` |

Das Testzertifikat (`cert.der`, `key.der`, PKCS#8) ist selbstsigniert und nur für die Tests:
`openssl req -x509 -newkey rsa:2048 -nodes -keyout key.pem -out cert.pem -days 3650 -subj "/CN=Reglet Test"`, dazu
`openssl pkcs12 -export … -passout pass:test` für .NET (`signer.pfx`).
