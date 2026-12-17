package com.maganati.reglet.mcp;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The Reglet MCP server (ADR-0045) over stdio: {@code reglet-mcp [--root <directory>]...}. Tools may read and write files
 * only inside the root directories; without {@code --root} the working directory is the root. One JSON-RPC message per
 * line (MCP stdio transport); requests are answered in order.
 */
public final class McpServer {
    static final String VERSION = "0.1.0";
    private static final List<String> PROTOCOL_VERSIONS = List.of("2025-06-18", "2025-03-26", "2024-11-05");

    private record Tool(String name, String description, boolean readOnly, Map<String, Object> inputSchema, Function<Arguments, String> call) {}

    private final PathPolicy policy;
    private final Map<String, Tool> tools = new LinkedHashMap<>();

    public McpServer(PathPolicy policy) {
        this.policy = policy;
        DocumentTools documents = new DocumentTools(policy);
        add("create_document", "Creates a DOCX, ODT, PDF, HTML, Markdown, text or RTF file (by the extension of output_path) from Markdown (CommonMark with GitHub tables, strikethrough and task lists): headings, **bold**, *italic*, ~~struck~~ and `code`, links, bullet, numbered and task lists, block quotes, code blocks, pipe tables, and --- for a page break.", false,
                schema(required("output_path", string("The file to write, ending in .docx, .xml, .odt, .pdf, .html, .md, .txt or .rtf.")), required("markdown", string("The content as Markdown.")),
                        optional("title", string("The document title (metadata)."), null), optional("overwrite", bool("Replace the file if it exists."), false)),
                a -> documents.createDocument(a.string("output_path"), a.string("markdown"), a.string("title"), a.bool("overwrite")));
        add("convert_document", "Converts a document between DOCX, Word XML (.xml), ODT, PDF, HTML, Markdown, plain text and RTF (and reads Word 97–2003 .doc), or writes it as XPS laid out as its PDF (from the document model, also for HTML); the formats come from the file extensions. HTML to PDF is laid out with CSS as a browser prints it (boxes, tables, floats, positioning, flex containers, @page headers and footers, a tagged PDF); nothing is fetched, pictures come from data: URIs. Other conversions keep the content (text, formatting, tables, lists, pictures), not every layout detail.", false,
                schema(required("input_path", string("The file to read (.docx, .xml, .odt, .pdf, .html, .md, .txt, .rtf or .doc).")), required("output_path", string("The file to write (.docx, .xml, .odt, .pdf, .html, .md, .txt, .rtf or .xps).")),
                        optional("overwrite", bool("Replace the output file if it exists."), false)),
                a -> documents.convertDocument(a.string("input_path"), a.string("output_path"), a.bool("overwrite")));
        add("read_document", "Reads a DOCX, ODT, PDF, HTML, Markdown, text, RTF or DOC file and returns its content as Markdown-like text: headings, paragraphs, lists and tables.", true,
                schema(required("path", string("The file to read (.docx, .xml, .odt, .pdf, .html, .md, .txt, .rtf or .doc).")),
                        optional("max_characters", integer("The most characters to return (default 20000)."), (long) DocumentTools.DEFAULT_MAX_CHARACTERS)),
                a -> documents.readDocument(a.string("path"), a.integer("max_characters", DocumentTools.DEFAULT_MAX_CHARACTERS)));
        add("fill_template", "Fills the {{Name}} placeholders of a DOCX or ODT template with text and writes the result in the same format; styles and layout of the template stay.", false,
                schema(required("template_path", string("The template (.docx or .odt) with placeholders such as {{CustomerName}}.")),
                        required("output_path", string("The file to write; same format as the template.")),
                        required("values", Map.of("type", "object", "additionalProperties", Map.of("type", "string"),
                                "description", "Placeholder names (without braces) and their text; a name must not be blank or contain braces.")),
                        optional("overwrite", bool("Replace the output file if it exists."), false)),
                a -> documents.fillTemplate(a.string("template_path"), a.string("output_path"), a.stringMap("values"), a.bool("overwrite")));
        add("validate_file", "Checks a DOCX, XLSX, ODT/ODS or PDF file for what Word, Excel, LibreOffice or a PDF reader would reject: package structure, the ECMA-376 and ODF schemas, PDF cross-references, page tree, content and fonts. Returns each finding with its part and line.", true,
                schema(required("path", string("The file to check."))),
                a -> documents.validateFile(a.string("path")));
        add("read_workbook", "Reads a workbook (Excel .xlsx or LibreOffice .ods) and returns each sheet as tab-separated rows of the values as the spreadsheet shows them; formulas are shown as =FORMULA when the file has no calculated value.", true,
                schema(required("path", string("The workbook to read (.xlsx or .ods).")), optional("max_rows", integer("The most rows to return per sheet (default 200)."), 200L),
                        optional("max_characters", integer("The most characters to return (default 20000)."), (long) DocumentTools.DEFAULT_MAX_CHARACTERS)),
                a -> documents.readWorkbook(a.string("path"), a.integer("max_rows", 200), a.integer("max_characters", DocumentTools.DEFAULT_MAX_CHARACTERS)));
        Map<String, Object> sheet = Map.of("type", "object", "properties", props(
                optional("name", string("The sheet name: 1-31 characters, none of [ ] : * ? / \\."), null),
                optional("rows", Map.of("type", "array", "description", "The rows, each a list of cell values as text.",
                        "items", Map.of("type", "array", "items", Map.of("type", List.of("string", "null")))), null)));
        add("create_workbook", "Creates a workbook, Excel (.xlsx) or LibreOffice (.ods) by the file extension. Each sheet is a name and rows of cells; a cell that parses as a number (invariant culture, e.g. 12.5) becomes a number, one starting with = becomes a formula (calculated when the spreadsheet opens the file), anything else text. The first row can be a bold header.", false,
                schema(required("output_path", string("The file to write (.xlsx or .ods).")), required("sheets", Map.of("type", "array", "description", "The sheets, in order.", "items", sheet)),
                        optional("header", bool("Make the first row of each sheet a bold, shaded header."), true), optional("overwrite", bool("Replace the file if it exists."), false)),
                a -> documents.createWorkbook(a.string("output_path"), a.sheets("sheets"), a.bool("header", true), a.bool("overwrite")));
        add("merge_pdfs", "Merges the pages of several PDF files into one, in the given order.", false,
                schema(required("input_paths", Map.of("type", "array", "items", Map.of("type", "string"), "description", "The PDF files to merge, in order.")),
                        required("output_path", string("The PDF to write (.pdf).")), optional("overwrite", bool("Replace the output file if it exists."), false)),
                a -> documents.mergePdfs(a.stringList("input_paths"), a.string("output_path"), a.bool("overwrite")));
        add("extract_pdf_pages", "Writes chosen pages of a PDF into a new PDF, e.g. \"1-3,5\" (1-based, in the given order).", false,
                schema(required("input_path", string("The PDF to read.")), required("pages", string("The pages, such as \"2\", \"1-3\" or \"1-3,7,5\".")),
                        required("output_path", string("The PDF to write (.pdf).")), optional("overwrite", bool("Replace the output file if it exists."), false)),
                a -> documents.extractPdfPages(a.string("input_path"), a.string("pages"), a.string("output_path"), a.bool("overwrite")));
        add("render_page", "Draws one page of a PDF, or of a DOCX, DOC, ODT, HTML (laid out with CSS), Markdown, RTF or text file laid out as Reglet writes it as PDF, as a PNG image with Reglet's own renderer: shapes, text (embedded fonts, and installed fonts for fonts a PDF does not embed), images, shadings, patterns, transparency, forms and annotations; the result lists what was left out.", false,
                schema(required("input_path", string("The file to read (.pdf, .docx, .xml, .odt, .html, .md, .rtf, .doc or .txt).")), required("output_path", string("The PNG to write (.png).")),
                        optional("page", integer("The page, counted from 1."), 1L),
                        optional("resolution", Map.of("type", "number", "description", "Pixels an inch, 1 to 600 (96 shows the page as a screen does at 100 %)."), 96L),
                        optional("overwrite", bool("Replace the output file if it exists."), false)),
                a -> documents.renderPage(a.string("input_path"), a.string("output_path"), a.integer("page", 1), a.number("resolution", 96), a.bool("overwrite")));
    }

    public static void main(String[] args) throws IOException {
        List<String> roots = new ArrayList<>();
        for (int index = 0; index < args.length; index++) {
            if (args[index].equals("--root") && index + 1 < args.length) {
                roots.add(args[++index]);
            } else if (args[index].equals("--help") || args[index].equals("-h")) {
                System.err.println("reglet-mcp [--root <directory>]...  MCP server over stdio; tools use files inside the roots (default: the working directory).");
                return;
            } else {
                System.err.println("Unknown argument '" + args[index] + "'. Use --root <directory>.");
                System.exit(2);
            }
        }
        PathPolicy policy;
        try {
            policy = new PathPolicy(roots.isEmpty() ? List.of(Path.of("").toAbsolutePath().toString()) : roots);
        } catch (IllegalArgumentException exception) {
            System.err.println(exception.getMessage());
            System.exit(2);
            return;
        }
        // stdout carries the protocol; anything else printed goes to stderr.
        PrintStream protocol = System.out;
        System.setOut(System.err);
        new McpServer(policy).serve(System.in, protocol);
    }

    /** Answers requests from {@code input} on {@code output} until the input ends. */
    public void serve(InputStream input, OutputStream output) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
        PrintWriter writer = new PrintWriter(new OutputStreamWriter(output, StandardCharsets.UTF_8));
        for (String line; (line = reader.readLine()) != null;) {
            if (line.isBlank()) {
                continue;
            }
            Map<String, Object> response = handle(line);
            if (response != null) {
                writer.print(Json.write(response));
                writer.print('\n');
                writer.flush();
            }
        }
    }

    /** One message; {@code null} for a notification or a response. */
    Map<String, Object> handle(String line) {
        Object message;
        try {
            message = Json.parse(line);
        } catch (IllegalArgumentException exception) {
            return error(null, -32700, "Parse error");
        }
        if (!(message instanceof Map<?, ?> request) || !(request.get("method") instanceof String method)) {
            return message instanceof Map<?, ?> map && map.containsKey("id") && !map.containsKey("result") && !map.containsKey("error")
                    ? error(map.get("id"), -32600, "Invalid Request") : null;
        }
        Object id = request.get("id");
        if (!request.containsKey("id")) {
            return null; // a notification (initialized, cancelled, …)
        }
        Map<?, ?> params = request.get("params") instanceof Map<?, ?> map ? map : Map.of();
        return switch (method) {
            case "initialize" -> result(id, initialize(params));
            case "ping" -> result(id, Map.of());
            case "tools/list" -> result(id, Map.of("tools", tools.values().stream().map(McpServer::describe).toList()));
            case "tools/call" -> call(id, params);
            default -> error(id, -32601, "Method not found: " + method);
        };
    }

    private Map<String, Object> initialize(Map<?, ?> params) {
        Object requested = params.get("protocolVersion");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("protocolVersion", requested instanceof String version && PROTOCOL_VERSIONS.contains(version) ? version : PROTOCOL_VERSIONS.get(0));
        result.put("capabilities", Map.of("tools", Map.of("listChanged", false)));
        result.put("serverInfo", Map.of("name", "reglet", "version", VERSION));
        result.put("instructions", "Reglet creates, converts, reads, fills and validates DOCX, ODT, PDF, HTML and XLSX files without Office or LibreOffice. "
                + "Paths are relative to, and must stay inside: " + String.join(", ", policy.roots().stream().map(Path::toString).toList()) + ".");
        return result;
    }

    private Map<String, Object> call(Object id, Map<?, ?> params) {
        Tool tool = params.get("name") instanceof String name ? tools.get(name) : null;
        if (tool == null) {
            return error(id, -32602, "Unknown tool: '" + params.get("name") + "'");
        }
        Map<?, ?> arguments = params.get("arguments") instanceof Map<?, ?> map ? map : Map.of();
        String text;
        boolean failed = false;
        try {
            text = tool.call().apply(new Arguments(arguments));
        } catch (McpException exception) {
            text = exception.getMessage();
            failed = true;
        } catch (RuntimeException exception) {
            exception.printStackTrace(System.err);
            text = "An error occurred invoking '" + tool.name() + "'.";
            failed = true;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", List.of(Map.of("type", "text", "text", text != null ? text : "")));
        if (failed) {
            result.put("isError", true);
        }
        return result(id, result);
    }

    private static Map<String, Object> describe(Tool tool) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", tool.name());
        entry.put("description", tool.description());
        entry.put("inputSchema", tool.inputSchema());
        entry.put("annotations", tool.readOnly() ? Map.of("readOnlyHint", true, "openWorldHint", false) : Map.of("readOnlyHint", false, "openWorldHint", false));
        return entry;
    }

    private void add(String name, String description, boolean readOnly, Map<String, Object> schema, Function<Arguments, String> call) {
        tools.put(name, new Tool(name, description, readOnly, schema, call));
    }

    private static Map<String, Object> result(Object id, Object result) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("result", result);
        return response;
    }

    private static Map<String, Object> error(Object id, int code, String message) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("error", Map.of("code", code, "message", message));
        return response;
    }

    private record Param(String name, Map<String, Object> schema, boolean required) {}

    private static Param required(String name, Map<String, Object> schema) {
        return new Param(name, schema, true);
    }

    private static Param optional(String name, Map<String, Object> schema, Object defaultValue) {
        Map<String, Object> withDefault = new LinkedHashMap<>(schema);
        withDefault.put("default", defaultValue);
        return new Param(name, withDefault, false);
    }

    private static Map<String, Object> string(String description) {
        return Map.of("type", "string", "description", description);
    }

    private static Map<String, Object> bool(String description) {
        return Map.of("type", "boolean", "description", description);
    }

    private static Map<String, Object> integer(String description) {
        return Map.of("type", "integer", "description", description);
    }

    private static Map<String, Object> props(Param... params) {
        Map<String, Object> properties = new LinkedHashMap<>();
        for (Param param : params) {
            properties.put(param.name(), param.schema());
        }
        return properties;
    }

    private static Map<String, Object> schema(Param... params) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", props(params));
        schema.put("required", java.util.Arrays.stream(params).filter(Param::required).map(Param::name).toList());
        return schema;
    }

    /** The arguments of a tool call, read with the types of its schema. */
    private record Arguments(Map<?, ?> values) {
        String string(String name) {
            Object value = values.get(name);
            if (value != null && !(value instanceof String)) {
                throw new McpException("The argument '" + name + "' must be a string.");
            }
            return (String) value;
        }

        boolean bool(String name) {
            return bool(name, false);
        }

        boolean bool(String name, boolean fallback) {
            Object value = values.get(name);
            if (value == null) {
                return fallback;
            }
            if (!(value instanceof Boolean flag)) {
                throw new McpException("The argument '" + name + "' must be true or false.");
            }
            return flag;
        }

        int integer(String name, int fallback) {
            Object value = values.get(name);
            if (value == null) {
                return fallback;
            }
            if (value instanceof Long number && number >= Integer.MIN_VALUE && number <= Integer.MAX_VALUE) {
                return number.intValue();
            }
            throw new McpException("The argument '" + name + "' must be a whole number.");
        }

        double number(String name, double fallback) {
            Object value = values.get(name);
            if (value != null && !(value instanceof Number)) {
                throw new McpException("The argument '" + name + "' must be a number.");
            }
            return value == null ? fallback : ((Number) value).doubleValue();
        }

        Map<String, String> stringMap(String name) {
            if (values.get(name) == null) {
                return null;
            }
            if (!(values.get(name) instanceof Map<?, ?> map)) {
                throw new McpException("The argument '" + name + "' must be an object of texts.");
            }
            Map<String, String> result = new LinkedHashMap<>();
            map.forEach((key, value) -> {
                if (value != null && !(value instanceof String)) {
                    throw new McpException("The value of '" + key + "' must be a string.");
                }
                result.put((String) key, (String) value);
            });
            return result;
        }

        List<String> stringList(String name) {
            Object value = values.get(name);
            if (value == null) {
                return null;
            }
            if (!(value instanceof List<?> list) || list.stream().anyMatch(item -> !(item instanceof String))) {
                throw new McpException("The argument '" + name + "' must be a list of strings.");
            }
            return list.stream().map(String.class::cast).toList();
        }

        List<DocumentTools.SheetInput> sheets(String name) {
            Object value = values.get(name);
            if (value == null) {
                return null;
            }
            if (!(value instanceof List<?> list)) {
                throw new McpException("The argument '" + name + "' must be a list of sheets.");
            }
            List<DocumentTools.SheetInput> sheets = new ArrayList<>();
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> sheet)) {
                    throw new McpException("A sheet is an object with name and rows.");
                }
                Arguments fields = new Arguments(sheet);
                List<List<String>> rows = null;
                if (sheet.get("rows") instanceof List<?> rowList) {
                    rows = new ArrayList<>();
                    for (Object row : rowList) {
                        if (row == null) {
                            rows.add(null);
                        } else if (row instanceof List<?> cells && cells.stream().allMatch(cell -> cell == null || cell instanceof String)) {
                            rows.add(cells.stream().map(cell -> (String) cell).collect(java.util.stream.Collectors.toCollection(ArrayList::new)));
                        } else {
                            throw new McpException("A row is a list of cell values as text.");
                        }
                    }
                } else if (sheet.get("rows") != null) {
                    throw new McpException("The rows of a sheet are a list.");
                }
                sheets.add(new DocumentTools.SheetInput(fields.string("name"), rows));
            }
            return sheets;
        }
    }
}
