# Reglet MCP server

`reglet-mcp` lets AI agents (Claude, Copilot, Cursor and any other MCP client) create, convert, read, fill and validate
office documents: DOCX, ODT, PDF, HTML, and Excel or LibreOffice workbooks. It runs locally over stdio and needs neither Office nor
LibreOffice; it is the Java port of Reglet's MCP server.

## Build

```
tools/mcp-image.sh
```

The script builds a self-contained runtime image with `jlink` (about 40 MB) at `reglet-mcp/target/reglet-mcp`; its
launcher `bin/reglet-mcp` needs no installed Java. Building needs JDK 21 or later and Maven. Without the image the server
also runs from the module path:
`java -p <module path> -m com.maganati.reglet.mcp/com.maganati.reglet.mcp.McpServer --root <directory>`.

## Configure

The server may read and write files only inside the directories given with `--root` (several allowed); without one
it uses the directory it is started in. Paths the agent passes are relative to the first root.

Claude Code:

```
claude mcp add reglet -- /path/to/reglet-mcp/bin/reglet-mcp --root ~/Documents/reports
```

Claude Desktop and other clients (`mcpServers` in their JSON configuration):

```json
{
  "mcpServers": {
    "reglet": { "command": "/path/to/reglet-mcp/bin/reglet-mcp", "args": ["--root", "/Users/me/Documents/reports"] }
  }
}
```

## Tools

| Tool | What it does |
| --- | --- |
| `create_document` | Writes DOCX, ODT, PDF, HTML, Markdown, text or RTF from Markdown (CommonMark with GitHub tables, strikethrough and task lists; `---` is a page break). |
| `convert_document` | Converts between DOCX, Word XML (`.xml`), ODT, PDF, HTML, Markdown, plain text and RTF; reads Word 97–2003 (`.doc`) and writes XPS (`.xps`). HTML becomes PDF laid out with CSS, as a browser prints it. |
| `read_document` | Returns a document's content as Markdown-like text. |
| `fill_template` | Fills the `{{Name}}` placeholders of a DOCX or ODT template; its styles stay. |
| `validate_file` | Checks DOCX, XLSX, ODT/ODS or PDF against the standards, with part and line of each finding. |
| `create_workbook` | Writes an Excel (.xlsx) or LibreOffice (.ods) workbook from rows of values; `=` starts a formula. |
| `read_workbook` | Returns each sheet of an .xlsx or .ods as rows of the values the spreadsheet shows. |
| `merge_pdfs` | Merges PDFs into one. |
| `extract_pdf_pages` | Writes chosen pages of a PDF into a new one. |
| `render_page` | Draws a page of a PDF, DOCX, DOC, ODT, HTML (laid out with CSS), Markdown, RTF or text file as a PNG image (shapes, text, images, shadings, patterns, transparency). |

## Safety

- No path outside the roots is used, also not through `..` or a symbolic link.
- An existing file is replaced only when the agent passes `overwrite: true`, and only after the new file was written
  completely; a failed write leaves the old file as it was.
- In workbooks, values with leading zeros or a leading `+` (postcodes, phone numbers) stay text.
- The readers are hardened against hostile files (size, depth and decoding budgets); a broken file is a tool error,
  not a crash.
- Nothing is fetched from the network, and no other program is started.

The server speaks JSON-RPC over stdio itself and has no dependencies besides Reglet and the JDK. The schemas and
hyphenation patterns Reglet carries are listed in `THIRD-PARTY-NOTICES.md` of the repository.
