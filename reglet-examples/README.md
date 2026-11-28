# Reglet examples

The example gallery, ported from `examples/Gallery` of the .NET version: 45 examples in 11 categories, from "Hello World" to an
invoice, a report and a business letter. Every example uses only the public API. The runner checks every file it writes with
the validator and reads it back, so a broken example cannot pass silently; `GalleryTest` runs the whole gallery in the build; `DocsSnippetsTest` runs the code samples of README.md and docs/guide.md.

```
mvn -o package -DskipTests
CP=$(ls -d */target/classes | tr '\n' ':')
java -cp "$CP" com.maganati.reglet.examples.Gallery --list                 # list all examples
java -cp "$CP" com.maganati.reglet.examples.Gallery --out ./out            # run all into ./out
java -cp "$CP" com.maganati.reglet.examples.Gallery tables --out ./out     # one category (or one example by name)
```

Without `--out` the files go to `reglet-examples` in the temporary directory.

| Category | Source | Shows |
|---|---|---|
| basics | `Basics.java` | writing, reading and converting; DOCX, ODT, PDF, HTML; PDF back to DOCX |
| text | `Text.java` | character and paragraph formatting, styles, lists, links, right-to-left |
| layout | `Layout.java` | page setup, headers and footers, columns, footnotes, table of contents |
| tables | `Tables.java` | simple, formatted (merged cells, shading) and long tables |
| graphics | `Graphics.java` | pictures, shapes, charts, barcodes, flow diagrams, formulas |
| collaboration | `Collaboration.java` | comments with replies, tracked changes |
| automation | `Automation.java` | find and replace, Word templates, mail merge from CSV |
| pdf | `Pdf.java` | watermark, encryption, signature, form fields, merge and split, text extraction, `PdfCanvas`, HTML preview |
| workbooks | `Workbooks.java` | an Excel quotation with formulas and print setup, reading it back |
| validation | `Validation.java` | the document validator, with a planted fault |
| showcase | `Showcase.java` | invoice, report, business letter |

Differences from .NET: the filler text (`Words`) comes from `java.util.Random` and so reads differently; the QR code example
links to `https://maganati.com`; the signature example builds its demo certificate itself (`DemoCertificate`), because the JDK
has no public API to create one. The browser demo `examples/LivePreview` (Blazor WebAssembly) is not ported.
