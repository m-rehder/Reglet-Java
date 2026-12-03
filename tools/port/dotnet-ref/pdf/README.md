# .NET references for `reglet-pdf`

One `Program.cs` per file for a `dotnet run` project with `ref.csproj` (references `Reglet.Pdf`, `Reglet.Html` and
`System.Security.Cryptography.Pkcs` for the test TSA). Always run with `DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=1`;
the output belongs in `reglet-pdf/src/test/resources/parity/` (below called `<parity>`).

| File | Command | Produces |
|---|---|---|
| `writer.cs.example` | `dotnet run -- <parity>/pdf-sample.net.pdf` | sample PDF, warnings, page-faithful HTML (`….html`, `….html.warnings.txt`) |
| `writer2.cs.example` | `dotnet run -- <parity>/pdf-fonts.net.pdf` | embedded macOS fonts, PDF/A-2b, annotations; HTML as a fragment with prefix `x-` |
| `svg.cs.example` | `dotnet run -- <parity>/pdf-svg.net.pdf` | SVG images (`sample.svg`) |
| `reader.cs.example` | `dotnet run -- <parity>` | per `*.pdf` `<name>.net.txt`: warnings and HTML without (`!!!`) and with structure and equation detection (`???`), page texts, annotations (`@@@`), metadata |
| `ops.cs.example` | `dotnet run -- <parity>` | `ops-*.net.pdf` (extract, merge, rewrite) and `ops-inspect.net.txt` |
| `crypto.cs.example` | `dotnet run -- <parity> <pfx-Ordner> make`, then `dotnet run -- <parity> <pfx-Ordner> reglet-pdf/target` | `signed-net.pdf`, `signed-pades-net.pdf` (timestamp, LTV), `timestamp-net.pdf`, `enc-net.pdf`; console output = `crypto.net.txt`; the second run checks the `*-java.pdf` from `PdfCryptoTest` |

`read-lo-*.pdf` are made from the ODT test files with `/Applications/LibreOffice.app/Contents/MacOS/soffice --headless --convert-to pdf <datei>.odt`.
The test certificate is the one from `reglet-docx` (`cert.der`, `key.der`, valid from 2026-11-27 20:28 UTC; the test TSA therefore stamps
2026-11-28T12:00Z). `signer.pfx` for .NET: `openssl x509 -inform der -in cert.der -out cert.pem`, `openssl pkey -inform der -in key.der -out key.pem`,
`openssl pkcs12 -export -in cert.pem -inkey key.pem -out signer.pfx -passout pass:test`.
The page-faithful HTML is the same except for the document token (SHA-256 over the PDF bytes): Java's `Deflater` compresses differently from zlib in .NET.
