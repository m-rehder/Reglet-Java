# Hardening and operational safety (phase J)

## Package paths (J04)

Internal ZIP entry names are checked via `PackagePath.validate`. Absolute paths, drive
specifiers and parent traversal (`..`) are rejected (`DocumentValidationException`) so that a
package cannot break out of the target tree.

## Resource limits (J05/J06)

`WriteOptions.limits` (`ResourceLimits`) limits image size (`maxImageBytes`,
`maxImagePixels`), blocks (`maxBlocks`), table cells (`maxTableCells`), text length
(`maxTextLength`) and the nesting depth of tables, lists and notes (`maxNestingDepth`, 256 by
default; deeper content would overflow the stack and end the process) and the pages of a PDF (`maxPages`,
100,000 by default: a line taller than the page or a large header repeated on every page can make very many).
The PDF writer checks the cancellation token for every new page, so a time limit also stops one long block.
Headers and footers count.
Exceedances lead to an `ImageException` or `DocumentValidationException` before appreciable memory
is consumed.

## Foreign input when reading

The readers treat every file as untrusted:

- **Compression bombs:** source files are limited to 512 MiB (a `FileInputStream` or
  `ByteArrayInputStream`) or 256 MiB (any other stream) before parsing; ZIP entries
  (DOCX/ODT), decoded PDF streams and the joined content of a PDF page are limited to
  256 MiB; a text run in ODT to `ResourceLimits.DEFAULT.maxTextLength` characters. ToUnicode
  ranges are trimmed to the readable 2-byte codes.
- **Media:** images, previews, charts and embedded objects of one DOCX or ODT may decompress to at most
  256 MiB in total, counted per reference (each reference becomes its own copy). Further media are left out
  with a warning; the budget is charged before decompressing, so nothing beyond it is unpacked.
- **Cell spans:** a table cell spans at most 1000 columns or rows (`TableCell.MAX_SPAN`); the readers bound a larger
  span from a file to it, because the writers lay out a span cell by cell.
- **SVG:** one conversion draws at most 250,000 elements, repeated `<use>` references included (each level of
  references can multiply the work tenfold below the depth limit); the rest is left out with a warning.
- **PDF page size:** a `/MediaBox` side above 14,400 units (ISO 32000-1, annex C) or an empty one is replaced by A4
  with a warning; the structure recovery walks a page in steps of one point.
- **Cycles and depth:** PDF page trees are checked for cycles and a depth of 256; object
  streams must not themselves be compressed. A stack overflow, which would terminate the
  process, is thereby excluded.
- **Style chains:** DOCX `w:basedOn` and ODT `style:parent-style-name` chains are resolved once
  per style, iteratively and memoized, so a file with tens of thousands of chained styles reads in
  linear time without a deep recursion; a missing or cyclic parent ends the chain.
- **PDF object streams:** all object streams of a file may decode to at most 512 MiB in total.
- **Infinite loops:** the PDF lexer advances by at least one byte per token.
- **HTML to PDF (CSS layout):** the HTML parser's limits (elements, nesting 256) apply; boxes count against `maxBlocks`, pages against
  `maxPages`, table cells against `maxTableCells`; lengths are cut at about a kilometre. At most 1,000 floats per document (the others stand
  in the flow, reported). Grids: at most 10,000 explicit tracks an axis, line numbers and spans cut there, the cells the items take count with
  the slots of tables (4,000,000 a document, then refused), placing the items looks at no more than 50,000,000 cells a grid, and an automatic
  repeat takes tracks of at least a pixel. Nothing is fetched.
- **Error types:** damaged files lead to a `DocumentValidationException` (or
  `UnsupportedFeatureException` for deliberately unsupported features), not to arbitrary
  runtime exceptions such as `IndexOutOfBoundsException` or `XmlException`.
- **XML:** DTDs and external entities are disabled (no XXE). Foreign XML may be nested at most
  1024 levels deep, because the cost of loading grows with the square of the depth.
- **Key derivation:** an encrypted file sets how many hash rounds derive its key. DOCX accepts at most
  10,000,000 rounds (the MS-OFFCRYPTO limit), ODT at most 1,000,000 per entry and 50,000,000 for the whole
  package; the writer options have the same limits.
- **Hyperlinks:** DOCX and ODT readers adopt only `http`, `https`, `mailto`, `#bookmark` and relative
  targets; any other scheme or network path is dropped with a warning and the text stays. The model itself
  refuses a script target (`javascript:`, `vbscript:`, `data:`), so no writer can emit one; the HTML writer also
  keeps only the targets the readers adopt.

**Templates:** binding may add at most `ResourceLimits.maxTemplateCharacters` characters (256 MiB by
default), counted over bound values and repeated regions or rows; invalid XML characters in row values
follow `invalidXmlCharacters`. Conditions, regions and placeholders are resolved in linear time.

`DocumentSearch` limits a regular expression to one second per match step, so a backtracking pattern
ends with a `DocumentValidationException`.

## Cancellation (J07)

Cancellation is cooperative through thread interruption (Java's counterpart of a `CancellationToken`): a writer or
reader that runs in a task cancelled with `Future.cancel(true)` (or a thread that is interrupted) stops at defined
points with a `CancellationException`: DOCX per section and per image, ODT per section and per image, PDF per
section and per block. A cancelled job writes no output into a stream.

## Temporary files (J08)

For a stream, output is written into the stream. For a path, the document is written into a temporary file next
to the target (`.<name>.<random>.tmp`) and moved over the target at the end. A failed write (validation error,
cancellation, full disk) therefore neither leaves a half-written file behind nor destroys an existing file at the
target path; the temporary file is deleted.

## Output streams

A `FileOutputStream` is written directly. Any other `OutputStream` (for example the body of an HTTP response) gets
the output only after it was built completely in a memory buffer, so an error or cancellation during the build
leaves the target unchanged. `WriteOptions.withStreamNonSeekableOutput(true)` writes every stream directly, without
the buffer; then an aborted build can leave part of the output in the target.

## Concurrency (J09)

The writers hold **no global state**; object registries, resource management, font caches and
image management are per call. Several documents can therefore be written in parallel and even
simultaneously to different formats; the output is identical to the sequential case.

## Error texts (J10)

Error messages and warnings name the affected format (prefix `DOCX:`, `ODT:`, `PDF:`) and the
feature or the reason, but contain **no** document content (no texts, no metadata values).
Example: `PDF: characters outside WinAnsi are replaced with '?'.`
