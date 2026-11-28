package com.maganati.reglet.facade;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** The rows or the error of every data source in parity/merge, as .NET prints them (tools/port/dotnet-ref/facade). */
class MergeDataSourceParityTest {
    private interface Call {
        List<Map<String, String>> get() throws IOException;
    }

    @Test
    void matchesDotNet() throws IOException, URISyntaxException {
        Path directory = Path.of(getClass().getResource("/parity/merge").toURI());
        StringBuilder actual = new StringBuilder();
        List<Path> files;
        try (var list = Files.list(directory)) {
            files = list.sorted(Comparator.comparing(path -> path.getFileName().toString())).toList();
        }
        for (Path file : files) {
            String name = file.getFileName().toString();
            Map<String, Call> calls = new LinkedHashMap<>();
            if (name.endsWith(".csv")) {
                calls.put("csv", () -> MergeDataSource.fromCsvFile(file));
                calls.put("csv;", () -> MergeDataSource.fromCsvFile(file, ';'));
            } else if (name.endsWith(".xml")) {
                calls.put("xml", () -> MergeDataSource.fromXmlFile(file));
                calls.put("xml row", () -> MergeDataSource.fromXmlFile(file, "row"));
            } else if (name.endsWith(".json")) {
                calls.put("json", () -> MergeDataSource.fromJsonFile(file));
            } else {
                calls.put("xlsx", () -> MergeDataSource.fromExcelFile(file));
                for (String range : new String[] {"R", "r", "One", "Rev", "NoBang", "none"}) {
                    calls.put("xlsx " + range, () -> MergeDataSource.fromExcelFile(file, range));
                }
            }
            for (Map.Entry<String, Call> call : calls.entrySet()) {
                actual.append(name).append(' ').append(call.getKey()).append(":\n");
                try {
                    for (Map<String, String> row : call.getValue().get()) {
                        actual.append("  {").append(row.entrySet().stream()
                                .map(field -> field.getKey() + "=" + (field.getValue() == null ? "null" : "'" + field.getValue().replace("\n", "\\n") + "'"))
                                .collect(Collectors.joining(", "))).append("}\n");
                    }
                } catch (IOException exception) {
                    actual.append("  error data: ").append(exception.getMessage()).append('\n');
                }
            }
        }
        // The ZIP reader of core words a non-ZIP file differently from .NET's ZipArchive.
        String expected = Files.readString(directory.resolveSibling("merge.net.txt"))
                .replace("Central Directory corrupt.", "The end of the central directory was not found.");
        assertEquals(expected, actual.toString());
    }
}
