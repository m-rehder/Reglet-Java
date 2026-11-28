package com.maganati.reglet.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.ValidationIssue;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The validator against .NET ({@code tools/port/dotnet-ref/validation/validation.cs.example}): the cases of the C#
 * {@code ValidationChecks} and the parity files of the format modules give the same reports. Schema findings in OOXML
 * parts come from the JDK's validator instead of .NET's, so their wording is masked; their severity, part and line count.
 */
class ValidationParityTest {
    private static final Path PARITY = Path.of("src/test/resources/parity");

    /** The messages Reglet itself writes for OOXML packages; any other in an OOXML report is the schema validator's. */
    private static final Pattern OWN = Pattern.compile("^(The XML is not well-formed|The relationship|Uses the Office extension namespace|The part has no content type"
            + "|An Override names|A relationships part outside|The relationships belong to|The package relationships name no main part|The package has no"
            + "|The part name|'[^']*' is not a valid part name|The part cannot be decompressed|The check stopped|The file is)");

    private static final Pattern ISSUE = Pattern.compile("^(Error|Warning) ([^:]*(?::\\d+)?): (.*)$");

    @ParameterizedTest
    @ValueSource(strings = {"cases", "docx", "odt", "pdf"})
    void reportsMatchDotNet(String set) throws IOException {
        Path folder = set.equals("cases") ? PARITY.resolve("cases") : Path.of("../reglet-" + set + "/src/test/resources/parity");
        StringBuilder report = new StringBuilder();
        List<Path> files;
        try (Stream<Path> listing = Files.list(folder)) {
            files = listing.filter(file -> set.equals("cases") || file.getFileName().toString().matches(".*\\.(docx|xlsx|odt|ods|pdf)$")).sorted().toList();
        }
        for (Path file : files) {
            ValidationReport result = new DocumentValidator().validate(new ByteArrayInputStream(Files.readAllBytes(file)));
            report.append("=== ").append(file.getFileName()).append(' ').append(result.format()).append(result.truncated() ? " truncated" : "").append('\n');
            for (ValidationIssue issue : result.issues()) {
                report.append(issue).append('\n');
            }
        }
        Path target = Path.of("target", set + ".java.txt");
        Files.createDirectories(target.getParent());
        Files.writeString(target, report.toString(), StandardCharsets.UTF_8);
        String expected = Files.readString(PARITY.resolve(set + ".net.txt"), StandardCharsets.UTF_8);
        assertEquals(mask(expected), mask(report.toString()), "Java report in " + target);
    }

    /** Replaces the wording of schema findings in OOXML reports. */
    private static String mask(String report) {
        StringBuilder result = new StringBuilder();
        boolean ooxml = false;
        for (String line : report.split("\n")) {
            if (line.startsWith("=== ")) {
                ooxml = line.matches(".* (DOCX|XLSX|PPTX|OOXML)( truncated)?$");
                result.append(line).append('\n');
                continue;
            }
            var matcher = ISSUE.matcher(line);
            assertTrue(matcher.matches(), line);
            boolean schema = ooxml && !matcher.group(2).startsWith("[package]") && !OWN.matcher(matcher.group(3)).find();
            result.append(schema ? matcher.group(1) + " " + matcher.group(2) + ": <schema>" : line).append('\n');
        }
        return result.toString();
    }
}
