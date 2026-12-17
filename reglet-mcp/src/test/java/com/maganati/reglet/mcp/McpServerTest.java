package com.maganati.reglet.mcp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Workbook;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.mcp.DocumentTools.SheetInput;
import com.maganati.reglet.xlsx.XlsxWorkbookWriter;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Port of Reglet.Mcp.Tests: the tools in-process, the path policy, and one session over the stdio protocol. */
class McpServerTest {
    private static final String MARKDOWN = "# Status\n\nAll **good**, *on time* and `ok`.\n\n- one\n- two\n\n1. first\n2. second\n\n| A | B |\n|---|---|\n| 1 | 2 |\n\n---\n\nNext page.";

    @TempDir
    Path root;

    @TempDir
    Path outside;

    private static void throwsMcp(Runnable action, String expected) {
        McpException exception = assertThrows(McpException.class, action::run);
        assertTrue(exception.getMessage().contains(expected), exception.getMessage());
    }

    @Test
    void toolsAndPathPolicy() throws IOException {
        DocumentTools tools = new DocumentTools(new PathPolicy(List.of(root.toString())));

        // Markdown in, every format out; the text comes back with its structure from DOCX and ODT.
        for (String extension : List.of("docx", "odt", "pdf", "html")) {
            String result = tools.createDocument("report." + extension, MARKDOWN, "Report", false);
            assertTrue(result.startsWith("Wrote ") && Files.exists(root.resolve("report." + extension)), result);
        }
        for (String extension : List.of("docx", "odt")) {
            String text = tools.readDocument("report." + extension, DocumentTools.DEFAULT_MAX_CHARACTERS);
            assertTrue(text.contains("# Status") && text.contains("All good, on time and ok.") && text.contains("- one") && text.contains("| A | B |")
                    && text.contains("| 1 | 2 |") && text.contains("Next page."), text);
            String report = tools.validateFile("report." + extension);
            assertTrue(report.contains(": valid,"), report);
        }
        assertTrue(tools.readDocument("report.docx", 100).contains("[… cut at 100"));

        // Conversion, template, workbook, PDF pages.
        assertTrue(tools.convertDocument("report.docx", "converted.odt", false).startsWith("Wrote "));
        assertTrue(tools.convertDocument("report.docx", "converted.xps", false).startsWith("Wrote "));
        for (String extension : List.of("docx", "pdf")) {
            String drawn = tools.renderPage("report." + extension, "page-" + extension + ".png", 1, 48, false);
            assertTrue(drawn.contains("397 × 562 pixels"), drawn);
        }
        Files.writeString(root.resolve("styled.html"), "<style>@page { size: 96pt 72pt; margin: 0 }</style><p style='display: grid; grid-template-columns: subgrid'>Styled</p>");
        String styled = tools.convertDocument("styled.html", "styled.pdf", false);
        assertTrue(styled.contains("laid out with CSS") && styled.contains("layout: HTML to PDF: subgrid"), styled);
        assertTrue(tools.renderPage("styled.html", "styled.png", 1, 72, false).contains("96 × 72 pixels"));
        throwsMcp(() -> tools.renderPage("report.pdf", "page.png", 99, 48, false), "pageNumber");
        throwsMcp(() -> tools.renderPage("report.pdf", "page.png", 1, 601, false), "between 1 and 600");
        throwsMcp(() -> tools.renderPage("report.pdf", "page.jpg", 1, 96, false), ".png");
        tools.createDocument("template.docx", "Dear {{Name}},\n\nyour order {{Order}} ships today.", null, false);
        tools.fillTemplate("template.docx", "letter.docx", Map.of("Name", "Ms Jansen", "Order", "A-1001"), false);
        String letter = tools.readDocument("letter.docx", DocumentTools.DEFAULT_MAX_CHARACTERS);
        assertTrue(letter.contains("Dear Ms Jansen,") && letter.contains("A-1001"), letter);
        throwsMcp(() -> tools.fillTemplate("template.docx", "letter.pdf", Map.of("Name", "x"), false), "same format");

        tools.createWorkbook("sums.xlsx", List.of(new SheetInput("Items", List.of(List.of("Item", "Qty", "Price", "Total"), List.of("Arm", "4", "89.9", "=B2*C2"),
                Arrays.asList("Note", "n/a", null, "")))), true, false);
        String sheet = tools.readWorkbook("sums.xlsx", 200, 20_000);
        assertTrue(sheet.contains("## Items") && sheet.contains("2\tArm\t4\t89.9\t=B2*C2") && sheet.contains("3\tNote\tn/a"), sheet);
        assertTrue(tools.validateFile("sums.xlsx").contains("XLSX: valid"));
        throwsMcp(() -> tools.createWorkbook("bad.xlsx", List.of(new SheetInput("a/b", List.of())), true, false), "not a valid sheet name");
        throwsMcp(() -> tools.createWorkbook("bad.docx", List.of(new SheetInput("S", null)), true, false), ".xlsx or .ods");
        tools.createWorkbook("sums.ods", List.of(new SheetInput("Items", List.of(List.of("Item", "Qty", "Price", "Total"), List.of("Arm", "4", "89.9", "=B2*C2"),
                Arrays.asList("Note", "n/a", null, "")))), true, false);
        assertEquals(sheet, tools.readWorkbook("sums.ods", 200, 20_000), "create_workbook and read_workbook give the same for .ods as for .xlsx");
        assertTrue(tools.validateFile("sums.ods").contains("ODS: valid"), "the ODS workbook is valid");

        assertTrue(tools.readWorkbook("sums.xlsx", 200, 100).length() <= 100 && !tools.readWorkbook("sums.xlsx", 200, 100).isEmpty());
        tools.createWorkbook("long.xlsx", List.of(new SheetInput("Long", List.of(List.of("x".repeat(5_000))))), true, false);
        assertTrue(tools.readWorkbook("long.xlsx", 200, 100).endsWith("[… cut at 100 characters]"), "a long cell is cut");

        // The PDF tools write PDF files only, not a script or a dot file.
        throwsMcp(() -> tools.mergePdfs(List.of("report.pdf"), "run.sh", false), "must end in .pdf");
        throwsMcp(() -> tools.extractPdfPages("report.pdf", "1", ".pdf", false), "must end in .pdf");
        tools.mergePdfs(List.of("report.pdf", "report.pdf"), "both.pdf", false);
        int pages = pdfPages(root.resolve("both.pdf"));
        tools.extractPdfPages("both.pdf", "2-" + pages, "rest.pdf", false);
        assertEquals(pages - 1, pdfPages(root.resolve("rest.pdf")));
        assertEquals(List.of(1, 2, 3, 7, 5), DocumentTools.pageList("1-3,7,5"));
        for (String bad : List.of("0", "3-1", "x", "1-20000", "")) {
            throwsMcp(() -> DocumentTools.pageList(bad), bad.isEmpty() ? "No pages" : "not a page");
        }

        // The path policy: nothing outside the roots, also not through .. or a symbolic link; no silent overwrite.
        Files.writeString(outside.resolve("secret.docx"), "secret");
        throwsMcp(() -> tools.readDocument(outside.resolve("secret.docx").toString(), 100), "outside");
        throwsMcp(() -> tools.readDocument("../" + outside.getFileName() + "/secret.docx", 100), "outside");
        Files.createSymbolicLink(root.resolve("link"), outside);
        Files.createSymbolicLink(root.resolve("file-link.docx"), outside.resolve("secret.docx"));
        throwsMcp(() -> tools.readDocument("link/secret.docx", 100), "outside");
        throwsMcp(() -> tools.createDocument("link/new.docx", "x", null, false), "outside");
        throwsMcp(() -> tools.readDocument("file-link.docx", 100), "outside");
        throwsMcp(() -> tools.createDocument("report.docx", "x", null, false), "overwrite");
        assertTrue(tools.createDocument("report.docx", "x", null, true).startsWith("Wrote "));
        throwsMcp(() -> tools.readDocument("missing.docx", 100), "does not exist");
        throwsMcp(() -> tools.readDocument("sums.xlsx", 100), "");
        Files.write(root.resolve("broken.docx"), new byte[] {1, 2, 3});
        throwsMcp(() -> tools.readDocument("broken.docx", 100), "");
        assertTrue(tools.validateFile("broken.docx").contains("not valid"));
        IllegalArgumentException missingRoot = assertThrows(IllegalArgumentException.class, () -> new PathPolicy(List.of(root.resolve("no-such-folder").toString())));
        assertTrue(missingRoot.getMessage().contains("does not exist"));

        // Audit 2026-11-24: a failed overwrite keeps the old file; a dangling link out of the root is refused; codes stay
        // text; a far-right column does not blow up the text.
        byte[] before = Files.readAllBytes(root.resolve("rest.pdf"));
        throwsMcp(() -> tools.extractPdfPages("both.pdf", "900", "rest.pdf", true), "");
        assertArrayEquals(before, Files.readAllBytes(root.resolve("rest.pdf")));
        try (var files = Files.list(root)) {
            assertTrue(files.noneMatch(path -> path.toString().endsWith(".tmp")), "a failed write leaves no temporary file");
        }
        Files.createSymbolicLink(root.resolve("dangling.docx"), outside.resolve("created-through-link.docx"));
        throwsMcp(() -> tools.createDocument("dangling.docx", "x", null, true), "outside");
        assertFalse(Files.exists(outside.resolve("created-through-link.docx")));

        // Audit 2026-11-28: a link whose target runs through another link out of the root is refused too, for reading,
        // writing and a dangling target.
        Files.createDirectories(root.resolve("folder"));
        Files.createSymbolicLink(root.resolve("folder/out"), Path.of("..", "..", outside.getFileName().toString()));
        Files.createSymbolicLink(root.resolve("chain.docx"), Path.of("folder", "out", "secret.docx"));
        Files.createSymbolicLink(root.resolve("chain-new.docx"), Path.of("folder", "out", "chained.docx"));
        throwsMcp(() -> tools.readDocument("chain.docx", 100), "outside");
        throwsMcp(() -> tools.createDocument("chain-new.docx", "x", null, true), "outside");
        assertFalse(Files.exists(outside.resolve("chained.docx")));
        Files.createSymbolicLink(root.resolve("loop-a"), root.resolve("loop-b"));
        Files.createSymbolicLink(root.resolve("loop-b"), root.resolve("loop-a"));
        throwsMcp(() -> tools.createDocument("loop-a", "x", null, true), "symbolic links");

        String[] values = {"01234", "+4930123", "-012", "0", "0.5", "-0.5", "1e3", " 5 ", "12,5", "NaN"};
        boolean[] numbers = {false, false, false, true, true, true, true, true, false, false};
        for (int index = 0; index < values.length; index++) {
            assertEquals(numbers[index], DocumentTools.number(values[index]) != null, "'" + values[index] + "'");
        }
        tools.createWorkbook("codes.xlsx", List.of(new SheetInput("S", List.of(List.of("Postcode", "Phone"), List.of("01067", "+49 351 1234")))), true, false);
        assertTrue(tools.readWorkbook("codes.xlsx", 200, 20_000).contains("2\t01067\t+49 351 1234"));
        Workbook wide = new Workbook();
        wide.addWorksheet("W").cell(1, 500).setValue("far");
        try (OutputStream file = Files.newOutputStream(root.resolve("wide.xlsx"))) {
            new XlsxWorkbookWriter().write(wide, file);
        }
        String wideText = tools.readWorkbook("wide.xlsx", 200, 20_000);
        assertTrue(wideText.contains("[columns after 200 are not shown]") && wideText.length() < 2000);
    }

    @Test
    void stdioSession() throws Exception {
        new DocumentTools(new PathPolicy(List.of(root.toString()))).createDocument("letter.docx", "Dear Ms Jansen,", null, false);
        PipedOutputStream toServer = new PipedOutputStream();
        PipedInputStream serverIn = new PipedInputStream(toServer, 1 << 16);
        PipedInputStream fromServer = new PipedInputStream(1 << 20);
        PipedOutputStream serverOut = new PipedOutputStream(fromServer);
        McpServer server = new McpServer(new PathPolicy(List.of(root.toString())));
        Thread thread = new Thread(() -> {
            try (InputStream in = serverIn; OutputStream out = serverOut) {
                server.serve(in, out);
            } catch (IOException exception) {
                throw new java.io.UncheckedIOException(exception);
            }
        });
        thread.start();
        BufferedReader responses = new BufferedReader(new InputStreamReader(fromServer, StandardCharsets.UTF_8));
        int[] id = {0};
        java.util.function.BiFunction<String, String, Map<?, ?>> send = (method, params) -> {
            try {
                String request = "{\"jsonrpc\":\"2.0\",\"id\":" + (++id[0]) + ",\"method\":\"" + method + "\"" + (params == null ? "" : ",\"params\":" + params) + "}\n";
                toServer.write(request.getBytes(StandardCharsets.UTF_8));
                toServer.flush();
                for (String line; (line = responses.readLine()) != null;) {
                    Map<?, ?> response = (Map<?, ?>) Json.parse(line);
                    if (Long.valueOf(id[0]).equals(response.get("id"))) {
                        return response;
                    }
                }
                throw new IllegalStateException("The server closed the connection.");
            } catch (IOException exception) {
                throw new java.io.UncheckedIOException(exception);
            }
        };

        Map<?, ?> initialized = send.apply("initialize", "{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{},\"clientInfo\":{\"name\":\"tests\",\"version\":\"1\"}}");
        Map<?, ?> init = (Map<?, ?>) initialized.get("result");
        assertEquals("reglet", ((Map<?, ?>) init.get("serverInfo")).get("name"));
        assertEquals("2025-06-18", init.get("protocolVersion"));
        toServer.write("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}\n".getBytes(StandardCharsets.UTF_8));
        List<?> listed = (List<?>) ((Map<?, ?>) send.apply("tools/list", null).get("result")).get("tools");
        List<String> names = listed.stream().map(tool -> (String) ((Map<?, ?>) tool).get("name")).toList();
        assertTrue(names.containsAll(List.of("create_document", "convert_document", "read_document", "fill_template", "validate_file", "read_workbook",
                "create_workbook", "merge_pdfs", "extract_pdf_pages", "render_page")), names.toString());

        Map<?, ?> call = (Map<?, ?>) send.apply("tools/call", "{\"name\":\"read_document\",\"arguments\":{\"path\":\"letter.docx\"}}").get("result");
        assertTrue(text(call).contains("Ms Jansen"), call.toString());
        assertNull(call.get("isError"));
        Map<?, ?> refused = (Map<?, ?>) send.apply("tools/call", "{\"name\":\"read_document\",\"arguments\":{\"path\":\"/etc/hosts\"}}").get("result");
        assertEquals(Boolean.TRUE, refused.get("isError"), refused.toString());
        assertTrue(text(refused).contains("outside"));
        assertEquals(-32601L, ((Map<?, ?>) send.apply("no/such", null).get("error")).get("code"));
        assertEquals(Map.of(), send.apply("ping", null).get("result"));

        toServer.close();
        thread.join(10_000);
        assertFalse(thread.isAlive(), "the server ends when stdin closes");
    }

    @Test
    void jsonRoundTrips() {
        String text = "{\"a\":[1,-2.5,true,false,null,\"x\\\"\\n\\u00e9\\u2028\"],\"b\":{}}";
        assertEquals("{\"a\":[1,-2.5,true,false,null,\"x\\\"\\né\\u2028\"],\"b\":{}}", Json.write(Json.parse(text)));
        for (String bad : List.of("{", "[1,]", "01", "\"\\x\"", "{} x", "tru")) {
            assertThrows(IllegalArgumentException.class, () -> Json.parse(bad), bad);
        }
    }

    private static String text(Map<?, ?> result) {
        return (String) ((Map<?, ?>) ((List<?>) result.get("content")).get(0)).get("text");
    }

    private static int pdfPages(Path path) throws IOException {
        try (InputStream stream = Files.newInputStream(path)) {
            return DocumentReader.readPdfPages(stream).size();
        }
    }
}
