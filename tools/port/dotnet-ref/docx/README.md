# .NET references for `reglet-docx`

One `Program.cs` per file for a `dotnet run` project with `ref.csproj` (references `Reglet.Docx` and `Reglet.Html`).
Always run with `DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=1`; the output belongs in `reglet-docx/src/test/resources/parity/`.

| File | Command | Produces |
|---|---|---|
| `writer.cs.example` | `dotnet run -- docx-sample.net.txt` | dump of the sample document, next to it `….docx` (= `sample.docx`) |
| `reader.cs.example` | `dotnet run -- <word-like folder> <sample.docx> <target>` | `word-like.docx`, `*.docx.net.txt` (warnings, HTML, package after a change) |
| `merge-number.cs.example` | `dotnet run -- merge-number.net.txt` | 1870 cases of `DocxMergeNumber.TryFormat` (via reflection) |
| `template.cs.example` | `dotnet run -- <target>` | `template.docx`, `template.net.txt` |
| `crypto.cs.example` | `dotnet run -- <folder> make`, then `dotnet run -- <folder>` | `enc-net.docx`, `signed-net.docx`; the second run checks `enc-java.docx`/`signed-java.docx` from `reglet-docx/target/` |

The test certificate (`cert.der`, `key.der`, PKCS#8) is self-signed and only for the tests:
`openssl req -x509 -newkey rsa:2048 -nodes -keyout key.pem -out cert.pem -days 3650 -subj "/CN=Reglet Test"`, plus
`openssl pkcs12 -export … -passout pass:test` for .NET (`signer.pfx`).
