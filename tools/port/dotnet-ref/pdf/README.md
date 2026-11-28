# .NET-Referenzen für `reglet-pdf`

Je Datei ein `Program.cs` für ein `dotnet run`-Projekt mit `ref.csproj` (verweist auf `Reglet.Pdf`, `Reglet.Html` und
`System.Security.Cryptography.Pkcs` für die Test-TSA). Immer mit `DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=1` laufen lassen;
die Ausgaben gehören nach `reglet-pdf/src/test/resources/parity/` (im Folgenden `<parity>`).

| Datei | Aufruf | Erzeugt |
|---|---|---|
| `writer.cs.example` | `dotnet run -- <parity>/pdf-sample.net.pdf` | Beispiel-PDF, Warnungen, seitengetreues HTML (`….html`, `….html.warnings.txt`) |
| `writer2.cs.example` | `dotnet run -- <parity>/pdf-fonts.net.pdf` | eingebettete macOS-Schriften, PDF/A-2b, Annotationen; HTML als Fragment mit Präfix `x-` |
| `svg.cs.example` | `dotnet run -- <parity>/pdf-svg.net.pdf` | SVG-Bilder (`sample.svg`) |
| `reader.cs.example` | `dotnet run -- <parity>` | je `*.pdf` `<name>.net.txt`: Warnungen und HTML ohne (`!!!`) und mit Struktur- und Formelerkennung (`???`), Seitentexte, Annotationen (`@@@`), Metadaten |
| `ops.cs.example` | `dotnet run -- <parity>` | `ops-*.net.pdf` (Auszug, Zusammenführen, Rewrite) und `ops-inspect.net.txt` |
| `crypto.cs.example` | `dotnet run -- <parity> <pfx-Ordner> make`, danach `dotnet run -- <parity> <pfx-Ordner> reglet-pdf/target` | `signed-net.pdf`, `signed-pades-net.pdf` (Zeitstempel, LTV), `timestamp-net.pdf`, `enc-net.pdf`; Konsolenausgabe = `crypto.net.txt`; zweiter Lauf prüft die `*-java.pdf` aus `PdfCryptoTest` |

`read-lo-*.pdf` entstehen aus den ODT-Testdateien mit `/Applications/LibreOffice.app/Contents/MacOS/soffice --headless --convert-to pdf <datei>.odt`.
Das Testzertifikat ist das aus `reglet-docx` (`cert.der`, `key.der`, gültig ab 2026-11-27 20:28 UTC; die Test-TSA stempelt deshalb
2026-11-28T12:00Z). `signer.pfx` für .NET: `openssl x509 -inform der -in cert.der -out cert.pem`, `openssl pkey -inform der -in key.der -out key.pem`,
`openssl pkcs12 -export -in cert.pem -inkey key.pem -out signer.pfx -passout pass:test`.
Das seitengetreue HTML ist bis auf das Dokument-Token (SHA-256 über die PDF-Bytes) gleich: Javas `Deflater` komprimiert anders als zlib in .NET.
